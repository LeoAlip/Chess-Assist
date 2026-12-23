package com.chessassist

import android.graphics.Bitmap

/**
 * In-process status and latest sampled frame from the user's explicitly approved
 * MediaProjection session. Frames are kept in memory only and are never uploaded.
 */
object ScreenCaptureState {
    @Volatile var isCapturing: Boolean = false
    @Volatile var latestFrame: Bitmap? = null
}
