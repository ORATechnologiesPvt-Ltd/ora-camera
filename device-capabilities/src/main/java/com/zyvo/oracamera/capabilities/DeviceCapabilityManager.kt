package com.zyvo.oracamera.capabilities

import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.params.StreamConfigurationMap
import android.os.Build
import android.util.Range
import android.util.Size
import com.zyvo.oracamera.core.DeviceCapabilities
import com.zyvo.oracamera.core.LensInfo
import com.zyvo.oracamera.core.VideoModeOption
import kotlin.math.roundToInt

/**
 * Probes real Camera2 characteristics. Never invents capabilities.
 */
class DeviceCapabilityManager(private val context: Context) {

    fun detect(): DeviceCapabilities {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val lenses = mutableListOf<LensInfo>()
        var backId: String? = null
        var frontId: String? = null
        var photoSizes: List<Size> = emptyList()
        var videoModes: List<VideoModeOption> = emptyList()
        var fpsRanges: List<Range<Int>> = emptyList()
        var maxPreviewFps = 30
        var supportsManual = false
        var supportsRaw = false
        var isoRange: Range<Int>? = null
        var exposureRange: Range<Long>? = null
        var exposureCompRange: Range<Int>? = null
        var exposureStep = 0.0
        var focusRange: Range<Float>? = null
        var supportsAf = true
        var supportsOis = false
        var supportsEis = false
        var supportsHdr = false
        var supports10Bit = false
        var hwLevelLabel = "UNKNOWN"
        var logicalMulti = false
        var zoomRatioRange: Range<Float>? = null
        var maxDigitalZoom = 1f

        for (id in cm.cameraIdList) {
            val c = cm.getCameraCharacteristics(id)
            val facing = c.get(CameraCharacteristics.LENS_FACING) ?: continue
            val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toList() ?: emptyList()
            val hwLevel = c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)
                ?: CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY
            val map: StreamConfigurationMap? = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val focalLengths = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.toList() ?: emptyList()
            val physicalIds = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) c.physicalCameraIds else emptySet()
            val isLogical = physicalIds.isNotEmpty()
            val hasOis = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
                ?.contains(CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON) == true
            val hasEis = c.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
                ?.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON) == true
            val supportsRawCap = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW)
            val supportsRaw10 = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW)
                && map?.getOutputSizes(ImageFormat.RAW10)?.isNotEmpty() == true
            val minFocus = c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
            val hyper = c.get(CameraCharacteristics.LENS_INFO_HYPERFOCAL_DISTANCE) ?: 0f
            val afModes = c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.toList() ?: emptyList()
            val afAvailable = afModes.any { it != CameraMetadata.CONTROL_AF_MODE_OFF }
            val maxZd = c.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f
            val zrr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
            } else null
            val activeArray = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
            val sensorSize = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            val sensorStr = sensorSize?.let { "${"%.2f".format(it.width)}x${"%.2f".format(it.height)}mm" }

            lenses += LensInfo(
                cameraId = id,
                facing = facing,
                focalLengthsMm = focalLengths,
                isLogical = isLogical,
                physicalIds = physicalIds,
                minZoom = zrr?.lower ?: 1f,
                maxZoom = zrr?.upper ?: maxZd,
                hasOis = hasOis,
                hasEis = hasEis,
                supportsRaw = supportsRawCap,
                supportsRaw10 = supportsRaw10,
                hardwareLevel = hwLevel,
                sensorSizeMm = sensorStr,
                activeArraySize = activeArray
            )

            val isBack = facing == CameraCharacteristics.LENS_FACING_BACK
            val isFront = facing == CameraCharacteristics.LENS_FACING_FRONT
            if (isBack && backId == null) backId = id
            if (isFront && frontId == null) frontId = id

            // Prefer back camera as primary for detailed capabilities.
            val primary = (isBack && id == backId) || (backId == null && id == frontId)
            if (!primary) continue

            photoSizes = (map?.getOutputSizes(ImageFormat.JPEG)?.toList() ?: emptyList())
                .sortedByDescending { it.width.toLong() * it.height.toLong() }
            fpsRanges = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.toList() ?: emptyList()
            maxPreviewFps = fpsRanges.map { it.upper }.maxOrNull() ?: 30
            supportsManual = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)
            supportsRaw = supportsRawCap
            isoRange = c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            exposureRange = c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            exposureCompRange = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
            val step = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)
            exposureStep = step?.let { it.numerator.toDouble() / it.denominator.toDouble() } ?: 0.0
            val minFd = c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)
            if (minFd != null && minFd > 0f) focusRange = Range(0f, minFd)
            supportsAf = afAvailable
            supportsOis = hasOis
            supportsEis = hasEis
            val sceneModes = c.get(CameraCharacteristics.CONTROL_AVAILABLE_SCENE_MODES)?.toList() ?: emptyList()
            supportsHdr = sceneModes.contains(CameraMetadata.CONTROL_SCENE_MODE_HDR)
            supports10Bit = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_DYNAMIC_RANGE_TEN_BIT)
            hwLevelLabel = hwLevelName(hwLevel)
            logicalMulti = isLogical
            zoomRatioRange = zrr
            maxDigitalZoom = maxZd

            videoModes = buildVideoModes(map, fpsRanges, c)
        }

        return DeviceCapabilities(
            lenses = lenses,
            backCameraId = backId,
            frontCameraId = frontId,
            supportedPhotoSizes = photoSizes,
            supportedVideoModes = videoModes,
            supportedPreviewFpsRanges = fpsRanges,
            maxPreviewFps = maxPreviewFps,
            supportsManualSensor = supportsManual,
            supportsRaw = supportsRaw,
            isoRange = isoRange,
            exposureRange = exposureRange,
            exposureCompRange = exposureCompRange,
            exposureStep = exposureStep,
            focusDistanceRange = focusRange,
            supportsAf = supportsAf,
            supportsOis = supportsOis,
            supportsEis = supportsEis,
            supportsHdrSceneMode = supportsHdr,
            supports10Bit = supports10Bit,
            hardwareLevelLabel = hwLevelLabel,
            logicalMultiCamera = logicalMulti,
            zoomRatioRange = zoomRatioRange,
            maxDigitalZoom = maxDigitalZoom
        )
    }

    private fun buildVideoModes(
        map: StreamConfigurationMap?,
        fpsRanges: List<Range<Int>>,
        c: CameraCharacteristics
    ): List<VideoModeOption> {
        val out = mutableListOf<VideoModeOption>()
        val sizes = map?.getOutputSizes(android.media.MediaRecorder::class.java)?.toList() ?: emptyList()
        fun hasSize(w: Int, h: Int) = sizes.any { it.width == w && it.height == h }
        val maxFps = fpsRanges.map { it.upper }.maxOrNull() ?: 30
        if (hasSize(1280, 720)) out += VideoModeOption("720p 30fps", 1280, 720, 30)
        if (hasSize(1920, 1080)) out += VideoModeOption("1080p 30fps", 1920, 1080, 30)
        if (hasSize(1920, 1080) && maxFps >= 60) out += VideoModeOption("1080p 60fps", 1920, 1080, 60)
        if (hasSize(3840, 2160)) out += VideoModeOption("4K 30fps", 3840, 2160, 30)
        if (hasSize(3840, 2160) && maxFps >= 60) out += VideoModeOption("4K 60fps", 3840, 2160, 60)

        // High speed (real, hardware-reported only)
        val hsMap = map?.highSpeedVideoSizes?.toList() ?: emptyList()
        for (s in hsMap) {
            val hsFps = map?.getHighSpeedVideoFpsRangesFor(s)?.map { it.upper }?.maxOrNull() ?: continue
            if (hsFps >= 120) {
                val label = "${s.height}p ${hsFps}fps (HS)"
                out += VideoModeOption(label, s.width, s.height, hsFps, isHighSpeed = true)
            } else if (hsFps >= 60) {
                val label = "${s.height}p ${hsFps}fps (HS)"
                out += VideoModeOption(label, s.width, s.height, hsFps, isHighSpeed = true)
            }
        }
        // De-dup by label, keep stable order
        return out.distinctBy { it.label }
    }

    private fun hwLevelName(level: Int): String = when (level) {
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
        else -> "LEVEL_$level"
    }

    companion object {
        fun summarize(c: DeviceCapabilities): String {
            val back = c.lenses.firstOrNull { it.facing == CameraCharacteristics.LENS_FACING_BACK }
            val zoom = c.zoomRatioRange?.let { "${"%.1f".format(it.lower)}x-${"%.1f".format(it.upper)}x" }
                ?: "1.0x-${"%.1f".format(c.maxDigitalZoom)}x"
            return buildString {
                append("HW ${c.hardwareLevelLabel}")
                append(" • preview<=${c.maxPreviewFps}fps")
                append(" • zoom $zoom")
                if (c.supportsRaw) append(" • RAW")
                if (c.supportsManualSensor) append(" • MANUAL")
                if (back?.hasOis == true) append(" • OIS")
                if (c.logicalMultiCamera) append(" • multi-cam")
            }
        }
    }
}
