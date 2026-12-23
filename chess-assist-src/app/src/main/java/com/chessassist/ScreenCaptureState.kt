package com.chessassist

import android.graphics.Bitmap
import android.graphics.RectF

data class ScreenOverlayData(
    val boardBounds: RectF,
    val bestMove: String,
    val attackers: Set<String>,
    val threatened: Set<String>,
    val orientation: String,
    val evaluation: String
)

object ScreenCaptureState {
    @Volatile var isCapturing: Boolean = false
    @Volatile var overlayData: ScreenOverlayData? = null
    @Volatile var sideToMove: String = "w"
    @Volatile var userSide: String? = null
    @Volatile var lastPlacement: String? = null
    @Volatile var showArrows: Boolean = true
    @Volatile var showThreatened: Boolean = true
    @Volatile var showAttackers: Boolean = true
    @Volatile var showEvaluation: Boolean = true
    @Volatile var depthLevel: Int = 3
    @Volatile var frameGeneration: Long = 0L
    @Volatile private var latestFrame: Bitmap? = null

    fun engineDepth(): Int = when (depthLevel.coerceIn(1, 6)) {
        1 -> 5
        2 -> 8
        3 -> 11
        4 -> 15
        5 -> 19
        else -> 24
    }

    @Synchronized
    fun updateFrame(frame: Bitmap) {
        val previous = latestFrame
        latestFrame = frame
        frameGeneration++
        if (previous !== frame && previous?.isRecycled == false) previous.recycle()
    }

    @Synchronized
    fun copyLatestFrame(): Bitmap? =
        latestFrame?.takeIf { !it.isRecycled }?.copy(Bitmap.Config.ARGB_8888, false)

    @Synchronized
    fun clearFrame() {
        val previous = latestFrame
        latestFrame = null
        if (previous?.isRecycled == false) previous.recycle()
    }
}
