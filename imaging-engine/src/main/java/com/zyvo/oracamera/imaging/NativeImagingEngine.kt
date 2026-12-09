package com.zyvo.oracamera.imaging

object NativeImagingEngine {
    private var loaded = false

    fun ensureLoaded(): Boolean {
        if (loaded) return true
        loaded = try {
            System.loadLibrary("oracamera")
            true
        } catch (_: Throwable) {
            false
        }
        return loaded
    }

    external fun nativeVersion(): String
    external fun enhanceNv21(data: ByteArray, width: Int, height: Int, contrast: Float, brightness: Float)

    fun version(): String = if (ensureLoaded()) {
        try { nativeVersion() } catch (_: Throwable) { "unavailable" }
    } else "unavailable"
}
