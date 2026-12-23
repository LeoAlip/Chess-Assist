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
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.SeekBar
import android.widget.Switch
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
    private var lastScannedGeneration = -1L
    private var candidatePlacement: String? = null
    private var candidatePlacementFrames = 0
    private var lastAnalyzedPlacement: String? = null
    private var lastAnalysisAt = 0L
    private var menuWindow: PopupWindow? = null
    private val autoScan = object : Runnable { override fun run() { if (ScreenCaptureState.isCapturing) { scanLatestFrame(); mainHandler.postDelayed(this, 850L) } } }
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
                overlayView?.contentDescription = "Chess Assist. ${data.bestMove}. ${data.evaluation}"
            }
            return START_STICKY
        }

        if (ScreenCaptureState.isCapturing) return START_STICKY
        stopping = false
        // Keep the detected player side across capture sessions and app restarts.
        if (ScreenCaptureState.userSide == null) {
            ScreenCaptureState.userSide = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_USER_SIDE, null)
        }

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
            mainHandler.postDelayed(autoScan, 900L)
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
            text = "C"; textSize = 20f; gravity = Gravity.CENTER
            setTextColor(android.graphics.Color.WHITE)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(android.graphics.Color.rgb(20,30,38)); setStroke(2, android.graphics.Color.rgb(50,216,255)) }
            elevation = 14f; contentDescription = "Chess Assist menu. Drag to move."
        }
        val params = LayoutParams(dp(54), dp(54), LayoutParams.TYPE_APPLICATION_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCH_MODAL or LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.END; x = 20; y = 180 }
        var downX = 0f; var downY = 0f; var initialX = 0; var initialY = 0; var dragged = false
        pill.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> { downX=event.rawX; downY=event.rawY; initialX=params.x; initialY=params.y; dragged=false; true }
                MotionEvent.ACTION_MOVE -> {
                    val dx=(event.rawX-downX).toInt(); val dy=(event.rawY-downY).toInt()
                    if (kotlin.math.abs(dx)+kotlin.math.abs(dy)>10) dragged=true
                    if (dragged) { params.x=(initialX-dx).coerceAtLeast(0); params.y=(initialY+dy).coerceAtLeast(0); try { wm.updateViewLayout(pill,params) } catch (_:Exception) {} }
                    true
                }
                MotionEvent.ACTION_UP -> { if (!dragged) showSettingsMenu(pill); true }
                else -> true
            }
        }
        try { wm.addView(pill,params); overlayView=pill } catch (_:Exception) { overlayView=null }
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
        mainHandler.removeCallbacks(autoScan)
        menuWindow?.dismiss(); menuWindow=null
        ScreenCaptureState.overlayData = null
        ScreenCaptureState.lastPlacement = null
        candidatePlacement = null
        candidatePlacementFrames = 0
        lastAnalyzedPlacement = null
        lastAnalysisAt = 0L
        // Do not clear userSide here: board orientation identifies the bottom side,
        // and that choice is saved for the next assistance session.
        ScreenCaptureState.clearFrame()
        scanJob?.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }


    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun showSettingsMenu(anchor: View) {
        if (menuWindow?.isShowing == true) { menuWindow?.dismiss(); menuWindow=null; return }
        val panel = LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL; setPadding(dp(16),dp(12),dp(16),dp(12))
            background=GradientDrawable().apply { setColor(android.graphics.Color.rgb(18,27,34)); cornerRadius=dp(16).toFloat(); setStroke(dp(1),android.graphics.Color.rgb(50,216,255)) }
        }
        fun label(value:String,size:Float=14f) {
            panel.addView(TextView(this).apply { text=value; textSize=size; setTextColor(android.graphics.Color.WHITE); setPadding(0,dp(5),0,dp(5)) })
        }
        fun toggle(title:String,initial:Boolean,changed:(Boolean)->Unit) {
            panel.addView(Switch(this).apply { text=title; textSize=13f; setTextColor(android.graphics.Color.WHITE); isChecked=initial; setOnCheckedChangeListener { _,v -> changed(v); chessOverlayView?.invalidate() } })
        }
        label("CHESS ASSIST",17f)
        toggle("Best-move arrows",ScreenCaptureState.showArrows) { ScreenCaptureState.showArrows=it }
        toggle("Threatened pieces",ScreenCaptureState.showThreatened) { ScreenCaptureState.showThreatened=it }
        toggle("Opponent attack highlights",ScreenCaptureState.showAttackers) { ScreenCaptureState.showAttackers=it }
        toggle("Evaluation bar",ScreenCaptureState.showEvaluation) { ScreenCaptureState.showEvaluation=it }
        val elo=listOf("700+","1000+","1200+","1500+","1800+","2000+")
        label("ENGINE STRENGTH  •  LEVEL ${ScreenCaptureState.depthLevel}")
        val strength=TextView(this).apply { text="Approx. Elo target: ${elo[ScreenCaptureState.depthLevel-1]}"; textSize=12f; setTextColor(android.graphics.Color.LTGRAY) }
        panel.addView(strength)
        panel.addView(SeekBar(this).apply {
            max=5; progress=ScreenCaptureState.depthLevel-1
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar:SeekBar?,progress:Int,fromUser:Boolean) {
                    ScreenCaptureState.depthLevel=progress+1
                    strength.text="Approx. Elo target: ${elo[progress]}"
                }
                override fun onStartTrackingTouch(seekBar:SeekBar?) {}
                override fun onStopTrackingTouch(seekBar:SeekBar?) {}
            })
        })
        val savedSide = ScreenCaptureState.userSide
        label("Player side saved: ${when (savedSide) { "b" -> "Black"; "w" -> "White"; else -> "Not detected yet" }}",12f)
        label("Bottom of detected board: ${if (ScreenCaptureState.overlayData?.orientation == "black") "Black" else "White"}",11f)
        val popup=PopupWindow(panel,dp(270),WindowManager.LayoutParams.WRAP_CONTENT,true).apply {
            isOutsideTouchable=true; setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            elevation=dp(12).toFloat(); setOnDismissListener { menuWindow=null }
        }
        menuWindow=popup
        try { popup.showAtLocation(anchor,Gravity.TOP or Gravity.END,16,240) } catch (_:Exception) { menuWindow=null }
    }

    private fun scanLatestFrame() {
        if (!ScreenCaptureState.isCapturing || scanJob?.isActive == true) return
        val generation = ScreenCaptureState.frameGeneration
        if (generation == lastScannedGeneration) return
        val frame = ScreenCaptureState.copyLatestFrame()
        if (frame == null) {
            overlayView?.contentDescription = "No screen frame yet"
            return
        }
        lastScannedGeneration = generation
        scanJob = analysisScope.launch {
            try {
                val scan = BoardRecognizer.recognize(this@ScreenCaptureService, frame)
                if (scan == null) {
                    mainHandler.post { overlayView?.contentDescription = "Chessboard not found yet" }
                    return@launch
                }
                if (!scan.reliable) {
                    mainHandler.post { overlayView?.contentDescription = "Board recognition confidence is low" }
                    return@launch
                }

                if (ScreenCaptureState.userSide == null) {
                    // BoardRecognizer normalizes the board and reports which color is at the bottom.
                    val detectedSide = if (scan.orientation == "black") "b" else "w"
                    ScreenCaptureState.userSide = detectedSide
                    getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                        .putString(KEY_USER_SIDE, detectedSide).apply()
                }
                // Require two matching recognitions before accepting a position.
                if (candidatePlacement != scan.placement) {
                    candidatePlacement = scan.placement
                    candidatePlacementFrames = 1
                    return@launch
                }
                candidatePlacementFrames++
                if (candidatePlacementFrames < 2) return@launch

                val previousPlacement = ScreenCaptureState.lastPlacement
                val positionChanged = previousPlacement != scan.placement
                if (positionChanged && previousPlacement != null) {
                    // Infer turn from a legal move, not from any temporary pixel change.
                    inferNextSideToMove(previousPlacement, scan.placement)?.let {
                        ScreenCaptureState.sideToMove = it
                    }
                }
                ScreenCaptureState.lastPlacement = scan.placement

                // Refresh the unchanged position every four seconds while a player is thinking.
                val now = SystemClock.elapsedRealtime()
                val shouldAnalyse = positionChanged ||
                    lastAnalyzedPlacement != scan.placement ||
                    now - lastAnalysisAt >= 4000L
                if (!shouldAnalyse) return@launch

                val fen = scan.placement + " " + ScreenCaptureState.sideToMove + " - - 0 1"
                val analysis = analysePosition(fen, ScreenCaptureState.engineDepth())
                val userSide = ScreenCaptureState.userSide ?: "w"
                val userCanPlayThisMove = bestMoveStartsForSide(fen, analysis.bestMove, userSide)
                val highlights = computeAttackHighlightsForSide(fen, userSide)
                val data = ScreenOverlayData(
                    boardBounds = scan.bounds,
                    bestMove = if (userCanPlayThisMove) analysis.bestMove else "",
                    attackers = highlights.first,
                    threatened = highlights.second,
                    orientation = scan.orientation,
                    evaluation = analysis.evaluation
                )
                lastAnalyzedPlacement = scan.placement
                lastAnalysisAt = now
                ScreenCaptureState.overlayData = data
                mainHandler.post {
                    chessOverlayView?.update(data)
                    overlayView?.contentDescription = if (userCanPlayThisMove) {
                        "Chess Assist. Your move: ${analysis.bestMove}. Evaluation ${analysis.evaluation}"
                    } else {
                        "Chess Assist is analysing the opponent's turn. Evaluation ${analysis.evaluation}"
                    }
                }
            } catch (_: Exception) {
                mainHandler.post { overlayView?.contentDescription = "Scan failed. Waiting for next automatic scan" }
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
        private const val PREFS_NAME = "chess_assist_preferences"
        private const val KEY_USER_SIDE = "detected_player_side"
    }
}
