package com.zyvo.oracamera.core

import android.util.Size

enum class CameraMode(val label: String) {
    PHOTO("PHOTO"),
    VIDEO("VIDEO"),
    PORTRAIT("PORTRAIT"),
    NIGHT("NIGHT"),
    PRO("PRO"),
    SLOW_MOTION("SLOW MOTION"),
    TIME_LAPSE("TIME-LAPSE"),
    PANORAMA("PANORAMA")
}

enum class ColorProfile(val label: String) {
    ORA_NATURAL("NATURAL"),
    ORA_VIVID("VIVID"),
    ORA_CINEMATIC("CINEMATIC")
}

enum class FlashMode(val label: String) { OFF("OFF"), ON("ON"), AUTO("AUTO"), TORCH("TORCH") }

data class LensInfo(
    val cameraId: String,
    val facing: Int,
    val focalLengthsMm: List<Float>,
    val isLogical: Boolean,
    val physicalIds: Set<String>,
    val minZoom: Float,
    val maxZoom: Float,
    val hasOis: Boolean,
    val hasEis: Boolean,
    val supportsRaw: Boolean,
    val supportsRaw10: Boolean,
    val hardwareLevel: Int,
    val sensorSizeMm: String?,
    val activeArraySize: android.graphics.Rect?
)

data class VideoModeOption(
    val label: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val isHighSpeed: Boolean = false
)

data class DeviceCapabilities(
    val lenses: List<LensInfo> = emptyList(),
    val backCameraId: String? = null,
    val frontCameraId: String? = null,
    val supportedPhotoSizes: List<Size> = emptyList(),
    val supportedVideoModes: List<VideoModeOption> = emptyList(),
    val supportedPreviewFpsRanges: List<android.util.Range<Int>> = emptyList(),
    val maxPreviewFps: Int = 30,
    val supportsManualSensor: Boolean = false,
    val supportsRaw: Boolean = false,
    val isoRange: android.util.Range<Int>? = null,
    val exposureRange: android.util.Range<Long>? = null,
    val exposureCompRange: android.util.Range<Int>? = null,
    val exposureStep: Double = 0.0,
    val focusDistanceRange: android.util.Range<Float>? = null,
    val supportsAf: Boolean = true,
    val supportsOis: Boolean = false,
    val supportsEis: Boolean = false,
    val supportsHdrSceneMode: Boolean = false,
    val supports10Bit: Boolean = false,
    val hardwareLevelLabel: String = "UNKNOWN",
    val logicalMultiCamera: Boolean = false,
    val zoomRatioRange: android.util.Range<Float>? = null,
    val maxDigitalZoom: Float = 1f
)

data class CameraUiState(
    val mode: CameraMode = CameraMode.PHOTO,
    val colorProfile: ColorProfile = ColorProfile.ORA_NATURAL,
    val flashMode: FlashMode = FlashMode.OFF,
    val lensFacingBack: Boolean = true,
    val zoomRatio: Float = 1f,
    val minZoom: Float = 1f,
    val maxZoom: Float = 1f,
    val availableZoomSteps: List<Float> = listOf(1f),
    val isRecording: Boolean = false,
    val isCapturing: Boolean = false,
    val isProcessing: Boolean = false,
    val lastToast: String? = null,
    val previewFps: Int = 0,
    val displayRefreshRate: Int = 60,
    val targetPreviewFps: Int = 30,
    val hdrEnabled: Boolean = false,
    val rawEnabled: Boolean = false,
    val showGrid: Boolean = false,
    val proIso: Int? = null,
    val proShutterNs: Long? = null,
    val proFocusDistance: Float? = null,
    val proWbKelvin: Int = 5600,
    val proEv: Int = 0,
    val selectedVideoMode: VideoModeOption? = null,
    val capabilitiesSummary: String = "Detecting device...",
    val lastSavedPath: String? = null,
    val benchmarkReport: String = "",
    val supportsManualSensor: Boolean = false,
    val supportsRaw: Boolean = false,
    val isoRange: Pair<Int, Int>? = null,
    val exposureRangeNs: Pair<Long, Long>? = null,
    val focusRange: Pair<Float, Float>? = null,
    val evRange: Pair<Int, Int>? = null
)
