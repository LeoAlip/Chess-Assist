package com.chessassist

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.TextView
import androidx.core.app.NotificationCompat
import android.content.pm.ServiceInfo
import java.nio.ByteBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * User-consented screen capture session. Captured frames stay in process memory;
 * this service does not record, upload, or transmit the screen.
 */
class ScreenCaptureService : Service() {
    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var overlayView: TextView? = null
    private var chessOverlayView: ChessBoardOverlayView? = null
    private var windowManager: WindowManager? = null
    private var lastFrameAt = 0L
    private var stopping = false
    private val analysisScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var scanJob: Job? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopCapture()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_UPDATE_OVERLAY) {
            chessOverlayView?.update(ScreenCaptureState.overlayData)
            ScreenCaptureState.overlayData?.let { data ->
                overlayView?.text = "CHESS ASSIST  •  ${data.bestMove}  •  ${data.evaluation}   ×"
            }
            return START_STICKY
        }

        if (ScreenCaptureState.isCapturing) return START_STICKY
        stopping = false

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        if (resultCode == 0 || data == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        createNotificationChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, data)
            val metrics = resources.displayMetrics
            val width = metrics.widthPixels.coerceAtLeast(1)
            val height = metrics.heightPixels.coerceAtLeast(1)
            val density = metrics.densityDpi

            reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            reader?.setOnImageAvailableListener({ imageReader ->
                val now = SystemClock.elapsedRealtime()
                if (now - lastFrameAt < 650L) {
                    imageReader.acquireLatestImage()?.close()
                    return@setOnImageAvailableListener
                }
                val image = imageReader.acquireLatestImage() ?: return@setOnImageAvailableListener
                lastFrameAt = now
                try {
                    ScreenCaptureState.updateFrame(imageToBitmap(image))
                } catch (_: Exception) {
                    // A later frame can recover from transient buffer layout changes.
                } finally {
                    image.close()
                }
            }, Handler(Looper.getMainLooper()))

            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    stopCapture()
                }
            }, Handler(Looper.getMainLooper()))

            virtualDisplay = projection?.createVirtualDisplay(
                "ChessAssistCapture",
                width,
                height,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader?.surface,
                null,
                null
            )
            ScreenCaptureState.isCapturing = true
            showFloatingController()
        } catch (_: Exception) {
            stopCapture()
        }
        return START_NOT_STICKY
    }

    private fun imageToBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        val buffer: ByteBuffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val paddedWidth = rowStride / pixelStride
        val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        buffer.rewind()
        padded.copyPixelsFromBuffer(buffer)
        val cropped = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        if (cropped !== padded) padded.recycle()
        return cropped
    }

    private fun showFloatingController() {
        if (!android.provider.Settings.canDrawOverlays(this)) return
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        windowManager = wm
        val boardOverlay = ChessBoardOverlayView(this)
        val boardParams = LayoutParams(
            LayoutParams.MATCH_PARENT,
            LayoutParams.MATCH_PARENT,
            LayoutParams.TYPE_APPLICATION_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        try {
            wm.addView(boardOverlay, boardParams)
            chessOverlayView = boardOverlay
            boardOverlay.update(ScreenCaptureState.overlayData)
        } catch (_: Exception) {
            chessOverlayView = null
        }

        val pill = TextView(this).apply {
            text = ScreenCaptureState.overlayData?.let { "CHESS ASSIST  •  ${it.bestMove}  •  ${it.evaluation}  •  TAP TO SCAN" } ?: "CHESS ASSIST  •  TAP TO SCAN  •  HOLD TO STOP"
            textSize = 12f
            setTextColor(android.graphics.Color.WHITE)
            setPadding(16, 11, 16, 11)
            background = GradientDrawable().apply {
                setColor(android.graphics.Color.argb(235, 20, 30, 38))
                cornerRadius = 28f
                setStroke(2, android.graphics.Color.rgb(50, 216, 255))
            }
            elevation = 12f
            contentDescription = "Tap to scan the chessboard; long-press to stop screen capture"
            setOnClickListener { scanLatestFrame() }
            setOnLongClickListener { stopCapture(); true }
        }
        val params = LayoutParams(
            LayoutParams.WRAP_CONTENT,
            LayoutParams.WRAP_CONTENT,
            LayoutParams.TYPE_APPLICATION_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 18
            y = 160
        }
        try {
            wm.addView(pill, params)
            overlayView = pill
        } catch (_: Exception) {
            overlayView = null
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Chess Assist screen capture",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Shown while Chess Assist is capturing the screen." }
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("Chess Assist is capturing")
            .setContentText("Tap the floating control or Stop to end screen capture.")
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()

    private fun stopCapture() {
        if (stopping) return
        stopping = true
        ScreenCaptureState.isCapturing = false
        virtualDisplay?.release()
        virtualDisplay = null
        reader?.setOnImageAvailableListener(null, null)
        reader?.close()
        reader = null
        val activeProjection = projection
        projection = null
        activeProjection?.stop()
        overlayView?.let { view ->
            try { windowManager?.removeView(view) } catch (_: Exception) { }
        }
        overlayView = null
        chessOverlayView?.let { view ->
            try { windowManager?.removeView(view) } catch (_: Exception) { }
        }
        chessOverlayView = null
        ScreenCaptureState.overlayData = null
        ScreenCaptureState.lastPlacement = null
        ScreenCaptureState.clearFrame()
        scanJob?.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun scanLatestFrame() {
        if (!ScreenCaptureState.isCapturing || scanJob?.isActive == true) return
        val frame = ScreenCaptureState.copyLatestFrame()
        if (frame == null) {
            overlayView?.text = "NO FRAME YET  •  TRY AGAIN"
            return
        }
        scanJob = analysisScope.launch {
            try {
                val scan = BoardRecognizer.recognize(this@ScreenCaptureService, frame)
                if (scan == null) {
                    mainHandler.post { overlayView?.text = "BOARD NOT FOUND  •  TAP TO RETRY" }
                    return@launch
                }
                if (!scan.reliable) {
                    mainHandler.post { overlayView?.text = "LOW CONFIDENCE  •  CHECK BOARD" }
                    return@launch
                }

                val previousPlacement = ScreenCaptureState.lastPlacement
                if (previousPlacement != null && previousPlacement != scan.placement) {
                    ScreenCaptureState.sideToMove = if (ScreenCaptureState.sideToMove == "w") "b" else "w"
                }
                ScreenCaptureState.lastPlacement = scan.placement
                val fen = scan.placement + " " + ScreenCaptureState.sideToMove + " - - 0 1"
                val analysis = analysePosition(fen, 12)
                val highlights = computeAttackHighlights(fen)
                val data = ScreenOverlayData(
                    boardBounds = scan.bounds,
                    bestMove = analysis.bestMove,
                    attackers = highlights.first,
                    threatened = highlights.second,
                    orientation = scan.orientation,
                    evaluation = analysis.evaluation
                )
                ScreenCaptureState.overlayData = data
                mainHandler.post {
                    chessOverlayView?.update(data)
                    overlayView?.text = "CHESS ASSIST  •  ${analysis.bestMove}  •  ${analysis.evaluation}  •  TAP TO SCAN"
                }
            } catch (_: Exception) {
                mainHandler.post { overlayView?.text = "SCAN FAILED  •  TAP TO RETRY" }
            } finally {
                if (!frame.isRecycled) frame.recycle()
            }
        }
    }

    override fun onDestroy() {
        if (ScreenCaptureState.isCapturing) stopCapture()
        analysisScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.chessassist.action.STOP_CAPTURE"
        const val ACTION_UPDATE_OVERLAY = "com.chessassist.action.UPDATE_OVERLAY"
        const val EXTRA_RESULT_CODE = "capture_result_code"
        const val EXTRA_RESULT_DATA = "capture_result_data"
        private const val CHANNEL_ID = "chess_assist_capture"
        private const val NOTIFICATION_ID = 6204
    }
}
