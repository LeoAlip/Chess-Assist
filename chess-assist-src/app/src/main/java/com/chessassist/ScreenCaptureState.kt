package com.chessassist

import android.graphics.Bitmap

/**
 * In-process status and latest sampled frame from the user's explicitly approved
 * MediaProjection session. Frames are kept in memory only and are never uploaded.
 */
object ScreenCaptureState {
    @Volatile var isCapturing: Boolean = false
    @Volatile private var latestFrame: Bitmap? = null

    @Synchronized
    fun updateFrame(frame: Bitmap) {
        val previous = latestFrame
        latestFrame = frame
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
