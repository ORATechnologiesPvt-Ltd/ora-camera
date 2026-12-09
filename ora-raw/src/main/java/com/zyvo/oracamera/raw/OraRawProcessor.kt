package com.zyvo.oracamera.raw

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.DngCreator
import android.media.Image
import java.io.OutputStream

/**
 * RAW/DNG helper. Real DNG write is performed by camera engine when device supports RAW_SENSOR.
 */
object OraRawProcessor {
    fun writeDng(characteristics: CameraCharacteristics, result: CaptureResult, image: Image, out: OutputStream) {
        DngCreator(characteristics, result).use { it.writeImage(out, image) }
    }
}
