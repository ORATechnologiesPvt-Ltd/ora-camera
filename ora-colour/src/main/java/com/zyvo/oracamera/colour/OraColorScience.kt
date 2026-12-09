package com.zyvo.oracamera.colour

import android.hardware.camera2.CaptureRequest
import com.zyvo.oracamera.core.ColorProfile

/**
 * ORA Color Science mapping (real capture-request level tuning).
 * Natural is default. No artificial oversaturation.
 */
object OraColorScience {

    data class ProfileTuning(
        val contrast: Float,
        val saturation: Float,
        val sharpness: Float,
        val noiseReduction: Int
    )

    fun tuningFor(profile: ColorProfile): ProfileTuning = when (profile) {
        ColorProfile.ORA_NATURAL -> ProfileTuning(1.00f, 1.00f, 1.00f, CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY)
        ColorProfile.ORA_VIVID -> ProfileTuning(1.08f, 1.18f, 1.10f, CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY)
        ColorProfile.ORA_CINEMATIC -> ProfileTuning(1.12f, 0.92f, 0.90f, CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY)
    }
}
