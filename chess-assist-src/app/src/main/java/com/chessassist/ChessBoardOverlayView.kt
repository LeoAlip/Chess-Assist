package com.chessassist

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Transparent, touch-through layer. Captured-screen coordinates are translated into this window's coordinates. */
class ChessBoardOverlayView(context: Context) : View(context) {
    private var data: ScreenOverlayData? = null
    private val redPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 77, 98); style = Paint.Style.STROKE; strokeWidth = 4.5f }
    private val greenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(55, 235, 155); style = Paint.Style.STROKE; strokeWidth = 4.5f }
    private val bluePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(50, 216, 255); style = Paint.Style.STROKE; strokeWidth = 7f
        strokeCap = Paint.Cap.ROUND; setShadowLayer(10f, 0f, 0f, Color.rgb(50, 216, 255))
    }
    private val arrowHeadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(50, 216, 255); style = Paint.Style.FILL
        setShadowLayer(8f, 0f, 0f, Color.rgb(50, 216, 255))
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(220, 16, 25, 32); style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 30f
        typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
    }

    init { setWillNotDraw(false); setLayerType(LAYER_TYPE_SOFTWARE, null) }

    fun update(value: ScreenOverlayData?) { data = value; invalidate() }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val overlay = data ?: return
        val board = RectF(overlay.boardBounds)
        if (board.width() <= 0f || board.height() <= 0f) return

        // MediaProjection coordinates include system bars; overlay windows can have a different origin.
        val location = IntArray(2)
        getLocationOnScreen(location)
        canvas.save()
        canvas.translate(-location[0].toFloat(), -location[1].toFloat())

        val tileW = board.width() / 8f
        val tileH = board.height() / 8f
        fun squareRect(square: String): RectF? {
            if (square.length != 2 || square[0] !in 'A'..'H' || square[1] !in '1'..'8') return null
            val file = square[0] - 'A'
            val rank = square[1].digitToInt()
            val col = if (overlay.orientation == "black") 7 - file else file
            val row = if (overlay.orientation == "black") rank - 1 else 8 - rank
            return RectF(board.left + col * tileW + 3f, board.top + row * tileH + 3f,
                board.left + (col + 1) * tileW - 3f, board.top + (row + 1) * tileH - 3f)
        }

        if (ScreenCaptureState.showAttackers) overlay.attackers.forEach { squareRect(it)?.let { r -> canvas.drawRoundRect(r, 10f, 10f, greenPaint) } }
        if (ScreenCaptureState.showThreatened) overlay.threatened.forEach { squareRect(it)?.let { r -> canvas.drawRoundRect(r, 10f, 10f, redPaint) } }

        if (ScreenCaptureState.showArrows) {
            val move = overlay.bestMove
            if (move.length >= 4) {
                val from = squareCenter(move.substring(0, 2), board, overlay.orientation)
                val to = squareCenter(move.substring(2, 4), board, overlay.orientation)
                if (from != null && to != null) {
                    val angle = atan2(to.y - from.y, to.x - from.x)
                    val headLength = (tileW * 0.34f).coerceAtLeast(16f)
                    val tip = android.graphics.PointF(to.x - cos(angle) * headLength, to.y - sin(angle) * headLength)
                    canvas.drawLine(from.x, from.y, tip.x, tip.y, bluePaint)
                    val wing = 0.55f
                    val left = android.graphics.PointF(tip.x - cos(angle - wing) * headLength, tip.y - sin(angle - wing) * headLength)
                    val right = android.graphics.PointF(tip.x - cos(angle + wing) * headLength, tip.y - sin(angle + wing) * headLength)
                    val path = android.graphics.Path().apply { moveTo(to.x, to.y); lineTo(left.x, left.y); lineTo(right.x, right.y); close() }
                    canvas.drawPath(path, arrowHeadPaint)
                }
            }
        }

        if (ScreenCaptureState.showEvaluation) {
            val score = overlay.evaluation.toFloatOrNull() ?: 0f
            val whiteShare = (0.5f + score / 12f).coerceIn(0.03f, 0.97f)
            val bar = RectF((board.left - 13f).coerceAtLeast(2f), board.top, board.left - 5f, board.bottom)
            canvas.drawRoundRect(bar, 4f, 4f, badgePaint)
            val whiteBar = RectF(bar.left, bar.bottom - bar.height() * whiteShare, bar.right, bar.bottom)
            canvas.drawRoundRect(whiteBar, 4f, 4f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
            val badge = "SF  •  ${overlay.bestMove}  •  ${overlay.evaluation}"
            val badgeWidth = textPaint.measureText(badge) + 28f
            val badgeTop = (board.top - 42f).coerceAtLeast(4f)
            canvas.drawRoundRect(RectF(board.left, badgeTop, board.left + badgeWidth, badgeTop + 36f), 10f, 10f, badgePaint)
            canvas.drawText(badge, board.left + 12f, badgeTop + 25f, textPaint)
        }
        canvas.restore()
    }

    private fun squareCenter(square: String, board: RectF, orientation: String): android.graphics.PointF? {
        if (square.length != 2 || square[0] !in 'a'..'h' || square[1] !in '1'..'8') return null
        val file = square[0] - 'a'
        val rank = square[1].digitToInt()
        val col = if (orientation == "black") 7 - file else file
        val row = if (orientation == "black") rank - 1 else 8 - rank
        return android.graphics.PointF(board.left + (col + 0.5f) * board.width() / 8f,
            board.top + (row + 0.5f) * board.height() / 8f)
    }
}
