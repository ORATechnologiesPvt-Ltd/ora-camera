package com.zyvo.oracamera.zoom

import android.graphics.Rect
import android.hardware.camera2.CameraCharacteristics
import android.os.Build
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Smooth zoom controller. Uses CONTROL_ZOOM_RATIO when available,
 * otherwise SCALER_CROP_REGION. Never claims optical zoom beyond hardware.
 */
class SmoothZoomController {

    data class ZoomState(
        val currentRatio: Float = 1f,
        val minRatio: Float = 1f,
        val maxRatio: Float = 1f,
        val activeRect: Rect? = null,
        val useRatioApi: Boolean = false
    )

    private var minRatio = 1f
    private var maxRatio = 1f
    private var current = 1f
    private var sensorArray: Rect = Rect(0, 0, 0, 0)
    private var useRatioApi = false
    private var maxDigitalZoom = 1f

    // Lens-switch hysteresis (for logical multi-camera / reported focal lengths).
    private var switchPoints: List<Float> = emptyList()
    private val hysteresis = 0.08f

    fun configure(
        characteristics: CameraCharacteristics,
        logicalZoomRange: ClosedFloatingPointRange<Float>? = null
    ) {
        sensorArray = characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: Rect(0, 0, 0, 0)
        maxDigitalZoom = characteristics.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f
        val ratioRange = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            characteristics.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
        } else null
        useRatioApi = ratioRange != null
        minRatio = logicalZoomRange?.start ?: ratioRange?.lower ?: 1f
        maxRatio = logicalZoomRange?.endInclusive ?: ratioRange?.upper ?: maxDigitalZoom
        current = current.coerceIn(minRatio, maxRatio).takeIf { it > 0f } ?: minRatio
    }

    fun setSwitchPoints(points: List<Float>) {
        switchPoints = points.filter { it > 0f }.sorted()
    }

    fun state(): ZoomState = ZoomState(current, minRatio, maxRatio, cropRectFor(current), useRatioApi)

    fun min() = minRatio
    fun max() = maxRatio
    fun current() = current
    fun useRatioApi() = useRatioApi

    /** Immediate set (clamped). */
    fun setZoom(target: Float): ZoomState {
        current = target.coerceIn(minRatio, maxRatio)
        return state()
    }

    /**
     * Smooth step toward target. deltaSeconds from frame pacing.
     * Velocity-aware: bigger distance => faster, but clamped for stability.
     */
    fun stepToward(target: Float, deltaSeconds: Float, speed: Float = 6.0f): ZoomState {
        val t = target.coerceIn(minRatio, maxRatio)
        val diff = t - current
        if (abs(diff) < 0.001f) {
            current = t
            return state()
        }
        // velocity-aware interpolation (frame-synchronized)
        val step = diff * min(1f, speed * deltaSeconds)
        val maxStep = 0.18f * max(1f, current) * deltaSeconds * 10f
        current += step.coerceIn(-maxStep, maxStep)
        // snap when very close
        if (abs(t - current) < 0.002f) current = t
        return state()
    }

    fun pinchScale(scaleFactor: Float): ZoomState {
        // scaleFactor > 1 => zoom in
        return setZoom(current * scaleFactor)
    }

    /**
     * Snap to a requested step, but apply hysteresis around switch points
     * to avoid visible jumps when crossing lens thresholds.
     */
    fun snapToStep(requested: Float): Float {
        val r = requested.coerceIn(minRatio, maxRatio)
        if (switchPoints.isEmpty()) return r
        var chosen = r
        for (p in switchPoints) {
            val band = hysteresis * p
            if (abs(r - p) < band) {
                // stay on current side unless clearly past band
                chosen = if (current < p - band) (p - band) else if (current > p + band) (p + band) else current
            }
        }
        return chosen.coerceIn(minRatio, maxRatio)
    }

    fun cropRectFor(ratio: Float): Rect? {
        if (useRatioApi) return null
        if (sensorArray.width() == 0 || sensorArray.height() == 0) return null
        val r = ratio.coerceIn(minRatio, maxRatio)
        val centerX = sensorArray.centerX()
        val centerY = sensorArray.centerY()
        val deltaX = ((0.5f * sensorArray.width()) / r).toInt()
        val deltaY = ((0.5f * sensorArray.height()) / r).toInt()
        return Rect(centerX - deltaX, centerY - deltaY, centerX + deltaX, centerY + deltaY)
    }

    companion object {
        fun defaultSteps(minZ: Float, maxZ: Float): List<Float> {
            val candidates = listOf(0.5f, 1f, 2f, 3f, 5f, 10f)
            val steps = candidates.filter { it >= minZ - 0.01f && it <= maxZ + 0.01f }.toMutableList()
            if (steps.isEmpty()) steps += minZ
            if (!steps.any { abs(it - 1f) < 0.05f } && minZ <= 1f && maxZ >= 1f) steps += 1f
            return steps.sorted()
        }

        fun formatRatio(r: Float): String {
            val rounded = r.roundToInt()
            return if (r < 1f) String.format("%.1fx", r)
            else if (abs(r - rounded) < 0.05f) "${rounded}x"
            else String.format("%.1fx", r)
        }
    }
}
