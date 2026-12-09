package com.zyvo.oracamera.camera2

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.media.MediaRecorder
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import android.util.Range
import android.util.Size
import android.view.Surface
import android.view.TextureView
import com.zyvo.oracamera.capabilities.DeviceCapabilityManager
import com.zyvo.oracamera.core.*
import com.zyvo.oracamera.zoom.SmoothZoomController
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

class OraCameraEngine(private val context: Context) {

    interface Callback {
        fun onState(state: CameraUiState)
        fun onToast(msg: String)
        fun onError(msg: String)
        fun onPhotoSaved(path: String)
        fun onVideoSaved(path: String)
    }

    private val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val capsManager = DeviceCapabilityManager(context)
    val zoom = SmoothZoomController()

    var capabilities: DeviceCapabilities = DeviceCapabilities()
        private set

    private var cameraDevice: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var previewRequestBuilder: CaptureRequest.Builder? = null
    private var imageReaderJpeg: ImageReader? = null
    private var imageReaderRaw: ImageReader? = null
    private var mediaRecorder: MediaRecorder? = null
    private var currentVideoFile: File? = null

    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private val cameraOpenCloseLock = Semaphore(1)

    private var currentCameraId: String? = null
    private var currentLens: LensInfo? = null
    private var isFront = false
    private var textureView: TextureView? = null
    private var previewSize: Size = Size(1920, 1080)
    private var jpegSize: Size = Size(1920, 1080)
    private var rawSize: Size? = null

    // state
    private var mode: CameraMode = CameraMode.PHOTO
    private var flash: FlashMode = FlashMode.OFF
    private var profile: ColorProfile = ColorProfile.ORA_NATURAL
    private var hdrEnabled = false
    private var rawEnabled = false
    private var targetPreviewFps = 30
    private var selectedVideoMode: VideoModeOption? = null

    // pro controls
    private var manualIso: Int? = null
    private var manualShutterNs: Long? = null
    private var manualFocus: Float? = null
    private var wbKelvin: Int = 5600
    private var evSteps: Int = 0

    // fps metering
    @Volatile private var frameCount = 0
    @Volatile private var lastFpsTs = System.nanoTime()
    @Volatile private var measuredFps = 0

    // zoom animation
    private var targetZoom = 1f
    private val ioExecutor = Executors.newSingleThreadExecutor()

    var callback: Callback? = null

    fun detectCapabilities(): DeviceCapabilities {
        capabilities = capsManager.detect()
        selectedVideoMode = capabilities.supportedVideoModes.firstOrNull { it.label.contains("1080p 30") }
            ?: capabilities.supportedVideoModes.firstOrNull()
        targetPreviewFps = chooseTargetPreviewFps()
        return capabilities
    }

    fun bindTextureView(tv: TextureView) {
        textureView = tv
    }

    fun startBackgroundThread() {
        if (cameraThread != null) return
        cameraThread = HandlerThread("OraCamera2").also { it.start() }
        cameraHandler = Handler(cameraThread!!.looper)
    }

    fun stopBackgroundThread() {
        cameraThread?.quitSafely()
        try { cameraThread?.join(); } catch (_: InterruptedException) {}
        cameraThread = null
        cameraHandler = null
    }

    fun openCamera(facingBack: Boolean = true) {
        if (textureView == null) return
        startBackgroundThread()
        if (capabilities.lenses.isEmpty()) detectCapabilities()
        isFront = !facingBack
        currentCameraId = if (facingBack) capabilities.backCameraId else capabilities.frontCameraId
        if (currentCameraId == null) currentCameraId = capabilities.lenses.firstOrNull()?.cameraId
        val id = currentCameraId ?: run { callback?.onError("No camera found"); return }
        currentLens = capabilities.lenses.firstOrNull { it.cameraId == id }
        configureForCamera(id)
        openCameraInternal(id)
    }

    @SuppressLint("MissingPermission")
    private fun openCameraInternal(id: String) {
        try {
            if (!cameraOpenCloseLock.tryAcquire(2500, TimeUnit.MILLISECONDS)) {
                callback?.onError("Camera open timeout")
                return
            }
            val stateCb = object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    cameraOpenCloseLock.release()
                    cameraDevice = camera
                    createSession()
                }
                override fun onDisconnected(camera: CameraDevice) {
                    cameraOpenCloseLock.release()
                    camera.close(); cameraDevice = null
                    callback?.onError("Camera disconnected")
                }
                override fun onError(camera: CameraDevice, error: Int) {
                    cameraOpenCloseLock.release()
                    camera.close(); cameraDevice = null
                    callback?.onError("Camera error: $error")
                }
            }
            cm.openCamera(id, stateCb, cameraHandler)
        } catch (se: SecurityException) {
            cameraOpenCloseLock.release()
            callback?.onError("Camera permission missing")
        } catch (e: Exception) {
            cameraOpenCloseLock.release()
            callback?.onError("Open camera failed: ${e.message}")
        }
    }

    private fun configureForCamera(id: String) {
        val c = cm.getCameraCharacteristics(id)
        val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val previewSizes = map?.getOutputSizes(SurfaceTexture::class.java)?.toList() ?: listOf(Size(1920, 1080))
        previewSize = choosePreviewSize(previewSizes)
        val jpegSizes = map?.getOutputSizes(ImageFormat.JPEG)?.toList() ?: listOf(Size(1920, 1080))
        jpegSize = jpegSizes.maxByOrNull { it.width.toLong() * it.height.toLong() } ?: Size(1920, 1080)
        rawSize = map?.getOutputSizes(ImageFormat.RAW_SENSOR)?.maxByOrNull { it.width.toLong() * it.height.toLong() }

        zoom.configure(c)
        // heuristic switch points from focal lengths if available (logical multi-cam)
        val focals = currentLens?.focalLengthsMm?.distinct()?.sorted() ?: emptyList()
        if (focals.size > 1) {
            val base = focals.minOrNull() ?: 1f
            zoom.setSwitchPoints(focals.map { it / base })
        } else {
            zoom.setSwitchPoints(emptyList())
        }
        targetZoom = 1f.coerceIn(zoom.min(), zoom.max())
        zoom.setZoom(targetZoom)
        publishState()
    }

    private fun choosePreviewSize(sizes: List<Size>): Size {
        // Prefer 16:9 around 1080p/720p for stability.
        val preferred = sizes.filter { abs(it.width.toFloat() / it.height - 16f / 9f) < 0.2f }
        val pool = if (preferred.isNotEmpty()) preferred else sizes
        return pool.minByOrNull { abs(it.width - 1920) + abs(it.height - 1080) }
            ?: pool.maxByOrNull { it.width * it.height } ?: Size(1280, 720)
    }

    private fun chooseTargetPreviewFps(): Int {
        val max = capabilities.maxPreviewFps
        return when {
            max >= 120 -> 60 // default to 60 for stability; user can push 120 if supported
            max >= 60 -> 60
            else -> 30
        }
    }

    fun setTargetPreviewFps(fps: Int) {
        targetPreviewFps = fps.coerceIn(15, capabilities.maxPreviewFps.coerceAtLeast(30))
        if (cameraDevice != null) createSession()
    }

    private fun createSession() {
        val device = cameraDevice ?: return
        val tv = textureView ?: return
        val texture = tv.surfaceTexture ?: return
        closeSessionOnly()
        try {
            texture.setDefaultBufferSize(previewSize.width, previewSize.height)
            val previewSurface = Surface(texture)

            imageReaderJpeg?.close()
            imageReaderJpeg = ImageReader.newInstance(jpegSize.width, jpegSize.height, ImageFormat.JPEG, 2).apply {
                setOnImageAvailableListener({ reader ->
                    val img = reader.acquireNextImage() ?: return@setOnImageAvailableListener
                    val buf = img.planes[0].buffer
                    val bytes = ByteArray(buf.remaining())
                    buf.get(bytes)
                    img.close()
                    val consumer = jpegConsumer
                    if (consumer != null) {
                        consumer(bytes)
                    } else {
                        ioExecutor.execute { saveBytes(bytes, "IMG", "jpg") }
                    }
                }, cameraHandler)
            }

            if (capabilities.supportsRaw && rawSize != null) {
                imageReaderRaw?.close()
                imageReaderRaw = ImageReader.newInstance(rawSize!!.width, rawSize!!.height, ImageFormat.RAW_SENSOR, 2).apply {
                    setOnImageAvailableListener({ reader ->
                        val img = reader.acquireNextImage() ?: return@setOnImageAvailableListener
                        ioExecutor.execute { saveRawDng(img) }
                    }, cameraHandler)
                }
            }

            val surfaces = mutableListOf(previewSurface, imageReaderJpeg!!.surface)
            if (rawEnabled && imageReaderRaw != null) surfaces += imageReaderRaw!!.surface

            val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(previewSurface)
                applyCommonControls(this)
            }
            previewRequestBuilder = builder

            val stateCb = object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    if (cameraDevice == null) return
                    session = s
                    try {
                        s.setRepeatingRequest(builder.build(), frameCallback, cameraHandler)
                        publishState("Preview ready")
                    } catch (e: Exception) {
                        callback?.onError("Preview start failed: ${e.message}")
                    }
                }
                override fun onConfigureFailed(s: CameraCaptureSession) {
                    callback?.onError("Camera session config failed")
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val outConfigs = surfaces.map { OutputConfiguration(it) }
                val sessionConfig = SessionConfiguration(
                    SessionConfiguration.SESSION_REGULAR,
                    outConfigs,
                    Executors.newSingleThreadExecutor(),
                    stateCb
                )
                device.createCaptureSession(sessionConfig)
            } else {
                @Suppress("DEPRECATION")
                device.createCaptureSession(surfaces, stateCb, cameraHandler)
            }
        } catch (e: Exception) {
            callback?.onError("Session error: ${e.message}")
        }
    }

    private val frameCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
            frameCount++
            val now = System.nanoTime()
            val dt = (now - lastFpsTs) / 1_000_000_000.0
            if (dt >= 1.0) {
                measuredFps = (frameCount / dt).roundToInt()
                frameCount = 0
                lastFpsTs = now
                publishState()
            }
            // smooth zoom stepping
            if (abs(targetZoom - zoom.current()) > 0.003f) {
                val st = zoom.stepToward(targetZoom, 1f / max(15, measuredFps).toFloat())
                applyZoomToRepeating(st)
            }
        }
    }

    private fun applyCommonControls(builder: CaptureRequest.Builder) {
        builder.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
        // fps range
        val ranges = capabilities.supportedPreviewFpsRanges
        val pick = ranges.filter { it.upper >= targetPreviewFps && it.lower <= targetPreviewFps }
            .minByOrNull { it.upper - it.lower }
            ?: ranges.filter { it.upper == targetPreviewFps }.firstOrNull()
            ?: ranges.firstOrNull { it.upper >= 30 } ?: Range(30, 30)
        builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, pick)

        // AF/AE
        if (capabilities.supportsAf) {
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
        }
        builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
        val ev = capabilities.exposureCompRange?.let { evSteps.coerceIn(it.lower, it.upper) } ?: 0
        builder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, ev)

        // flash
        when (flash) {
            FlashMode.OFF -> { builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON); builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF) }
            FlashMode.ON -> { builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH); }
            FlashMode.AUTO -> { builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH); }
            FlashMode.TORCH -> { builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON); builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH) }
        }

        // color profile basic tuning (real capture request params, not fake post)
        when (profile) {
            ColorProfile.ORA_NATURAL -> {
                builder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
                builder.set(CaptureRequest.CONTROL_EFFECT_MODE, CaptureRequest.CONTROL_EFFECT_MODE_OFF)
                builder.set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY)
                builder.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_HIGH_QUALITY)
            }
            ColorProfile.ORA_VIVID -> {
                builder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
                builder.set(CaptureRequest.CONTROL_EFFECT_MODE, CaptureRequest.CONTROL_EFFECT_MODE_OFF)
                builder.set(CaptureRequest.CONTROL_SCENE_MODE, CaptureRequest.CONTROL_SCENE_MODE_ACTION)
                builder.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_USE_SCENE_MODE)
                builder.set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY)
                builder.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_HIGH_QUALITY)
            }
            ColorProfile.ORA_CINEMATIC -> {
                builder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
                builder.set(CaptureRequest.CONTROL_EFFECT_MODE, CaptureRequest.CONTROL_EFFECT_MODE_OFF)
                builder.set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY)
                builder.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_FAST)
            }
        }

        // HDR scene mode (only if supported)
        if (hdrEnabled && capabilities.supportsHdrSceneMode) {
            builder.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_USE_SCENE_MODE)
            builder.set(CaptureRequest.CONTROL_SCENE_MODE, CaptureRequest.CONTROL_SCENE_MODE_HDR)
        }

        // manual PRO
        if (mode == CameraMode.PRO && capabilities.supportsManualSensor) {
            val iso = manualIso
            val shutter = manualShutterNs
            if (iso != null && shutter != null) {
                builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                builder.set(CaptureRequest.SENSOR_SENSITIVITY, iso.coerceInRange(capabilities.isoRange))
                builder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, shutter.coerceInRange(capabilities.exposureRange))
            }
            val fd = manualFocus
            if (fd != null && capabilities.focusDistanceRange != null) {
                builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                builder.set(CaptureRequest.LENS_FOCUS_DISTANCE, fd.coerceIn(capabilities.focusDistanceRange.lower, capabilities.focusDistanceRange.upper))
            }
        }

        // zoom
        val z = zoom.state()
        if (z.useRatioApi && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, z.currentRatio)
        } else {
            z.activeRect?.let { builder.set(CaptureRequest.SCALER_CROP_REGION, it) }
        }
    }

    private fun applyZoomToRepeating(st: SmoothZoomController.ZoomState) {
        val b = previewRequestBuilder ?: return
        val s = session ?: return
        try {
            if (st.useRatioApi && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                b.set(CaptureRequest.CONTROL_ZOOM_RATIO, st.currentRatio)
            } else {
                st.activeRect?.let { b.set(CaptureRequest.SCALER_CROP_REGION, it) }
            }
            s.setRepeatingRequest(b.build(), frameCallback, cameraHandler)
        } catch (_: Exception) { /* session may be closing */ }
    }

    fun setZoomRatio(ratio: Float) {
        targetZoom = zoom.snapToStep(ratio)
        publishState()
    }

    fun pinchZoom(scale: Float) {
        targetZoom = (zoom.current() * scale).coerceIn(zoom.min(), zoom.max())
        publishState()
    }

    fun onTapFocus(x: Float, y: Float, viewW: Int, viewH: Int) {
        val device = cameraDevice ?: return
        val s = session ?: return
        val b = previewRequestBuilder ?: return
        val sensor = currentCharacteristics()?.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return
        val nx = (x / viewW).coerceIn(0f, 1f)
        val ny = (y / viewH).coerceIn(0f, 1f)
        val sensorX = (nx * sensor.width()).toInt() + sensor.left
        val sensorY = (ny * sensor.height()).toInt() + sensor.top
        val half = max(sensor.width(), sensor.height()) / 20
        val rect = Rect(
            (sensorX - half).coerceIn(sensor.left, sensor.right),
            (sensorY - half).coerceIn(sensor.top, sensor.bottom),
            (sensorX + half).coerceIn(sensor.left, sensor.right),
            (sensorY + half).coerceIn(sensor.top, sensor.bottom)
        )
        val meter = MeteringRectangle(rect, MeteringRectangle.METERING_WEIGHT_MAX - 1)
        try {
            b.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(meter))
            b.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(meter))
            b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
            b.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START)
            b.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_START)
            s.capture(b.build(), object : CameraCaptureSession.CaptureCallback() {}, cameraHandler)
            b.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE)
            b.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_IDLE)
            s.setRepeatingRequest(b.build(), frameCallback, cameraHandler)
        } catch (_: Exception) { }
    }

    fun takePhoto() {
        val device = cameraDevice ?: return
        val s = session ?: return
        val reader = imageReaderJpeg ?: return
        if (mode == CameraMode.NIGHT) {
            takeNightBurst()
            return
        }
        if (hdrEnabled) {
            takeHdrBurst()
            return
        }
        try {
            val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(reader.surface)
                applyCommonControls(this)
                set(CaptureRequest.JPEG_QUALITY, 95.toByte())
                set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation())
                set(CaptureRequest.CONTROL_CAPTURE_INTENT, CameraMetadata.CONTROL_CAPTURE_INTENT_STILL_CAPTURE)
            }
            if (rawEnabled && imageReaderRaw != null && capabilities.supportsRaw) {
                builder.addTarget(imageReaderRaw!!.surface)
            }
            publishState(capturing = true)
            s.capture(builder.build(), object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                    lastTotalResult = result
                    publishState(capturing = false)
                    restartPreview()
                }
                override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) {
                    publishState(capturing = false)
                    callback?.onError("Capture failed (${failure.reason})")
                    restartPreview()
                }
            }, cameraHandler)
        } catch (e: Exception) {
            publishState(capturing = false)
            callback?.onError("Photo error: ${e.message}")
        }
    }

    private fun takeHdrBurst() {
        // Real exposure-bracket burst (AE compensation). Merge is a baseline exposure-fusion
        // in OraHdrProcessor; if device lacks compensation range, we fall back to single frame.
        val device = cameraDevice ?: return
        val s = session ?: return
        val reader = imageReaderJpeg ?: return
        val range = capabilities.exposureCompRange ?: Range(0, 0)
        val exposures = listOf(0, range.lower.coerceAtLeast(-2), range.upper.coerceAtMost(2)).distinct()
        if (exposures.size <= 1) { takeSinglePhoto(); return }
        publishState(capturing = true, processing = true, msg = "HDR bracket x${exposures.size}...")
        val frames = mutableListOf<ByteArray>()
        jpegConsumer = { bytes -> synchronized(frames) { frames += bytes } }
        fun captureIndex(i: Int) {
            if (i >= exposures.size) {
                cameraHandler?.postDelayed({
                    jpegConsumer = null
                    val copy = synchronized(frames) { frames.toList() }
                    ioExecutor.execute {
                        val out = com.zyvo.oracamera.hdr.OraHdrProcessor.mergeJpegFrames(copy)
                        saveBytes(out, "HDR", "jpg")
                        publishState(capturing = false, processing = false, msg = "HDR saved")
                        cameraHandler?.post { restartPreview() }
                    }
                }, 350)
                return
            }
            try {
                val b = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                    addTarget(reader.surface)
                    applyCommonControls(this)
                    set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, exposures[i].coerceIn(range.lower, range.upper))
                    set(CaptureRequest.JPEG_QUALITY, 95.toByte())
                    set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation())
                    set(CaptureRequest.CONTROL_CAPTURE_INTENT, CameraMetadata.CONTROL_CAPTURE_INTENT_STILL_CAPTURE)
                }
                s.capture(b.build(), object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                        captureIndex(i + 1)
                    }
                    override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) {
                        captureIndex(i + 1)
                    }
                }, cameraHandler)
            } catch (_: Exception) { captureIndex(i + 1) }
        }
        captureIndex(0)
    }

    private fun takeNightBurst() {
        // Night: multi-frame burst at current exposure, merged by OraNightProcessor.
        val device = cameraDevice ?: return
        val s = session ?: return
        val reader = imageReaderJpeg ?: return
        val count = 4
        publishState(capturing = true, processing = true, msg = "Night burst x$count...")
        val frames = mutableListOf<ByteArray>()
        jpegConsumer = { bytes -> synchronized(frames) { frames += bytes } }
        fun captureIndex(i: Int) {
            if (i >= count) {
                cameraHandler?.postDelayed({
                    jpegConsumer = null
                    val copy = synchronized(frames) { frames.toList() }
                    ioExecutor.execute {
                        val out = com.zyvo.oracamera.night.OraNightProcessor.mergeJpegFrames(copy)
                        saveBytes(out, "NIGHT", "jpg")
                        publishState(capturing = false, processing = false, msg = "Night photo saved")
                        cameraHandler?.post { restartPreview() }
                    }
                }, 400)
                return
            }
            try {
                val b = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                    addTarget(reader.surface)
                    applyCommonControls(this)
                    set(CaptureRequest.JPEG_QUALITY, 96.toByte())
                    set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation())
                    set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY)
                    set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_HIGH_QUALITY)
                    set(CaptureRequest.CONTROL_CAPTURE_INTENT, CameraMetadata.CONTROL_CAPTURE_INTENT_STILL_CAPTURE)
                }
                s.capture(b.build(), object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                        captureIndex(i + 1)
                    }
                    override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) {
                        captureIndex(i + 1)
                    }
                }, cameraHandler)
            } catch (_: Exception) { captureIndex(i + 1) }
        }
        captureIndex(0)
    }

    private fun takeSinglePhoto() {
        val device = cameraDevice ?: return
        val s = session ?: return
        val reader = imageReaderJpeg ?: return
        try {
            val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(reader.surface)
                applyCommonControls(this)
                set(CaptureRequest.JPEG_QUALITY, 95.toByte())
                set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation())
                set(CaptureRequest.CONTROL_CAPTURE_INTENT, CameraMetadata.CONTROL_CAPTURE_INTENT_STILL_CAPTURE)
            }
            publishState(capturing = true)
            s.capture(builder.build(), object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                    publishState(capturing = false)
                    restartPreview()
                }
                override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) {
                    publishState(capturing = false)
                    callback?.onError("Capture failed (${failure.reason})")
                    restartPreview()
                }
            }, cameraHandler)
        } catch (e: Exception) { publishState(capturing = false); callback?.onError("Photo error: ${e.message}") }
    }

    fun startVideoRecording() {
        val device = cameraDevice ?: return
        val tv = textureView ?: return
        val texture = tv.surfaceTexture ?: return
        if (isRecording()) { callback?.onToast("Already recording"); return }
        try {
            closeSessionOnly()
            val videoMode = selectedVideoMode ?: capabilities.supportedVideoModes.firstOrNull() ?: VideoModeOption("1080p 30fps", 1920, 1080, 30)
            texture.setDefaultBufferSize(videoMode.width, videoMode.height)
            val previewSurface = Surface(texture)

            val name = "ORA_VID_${timestamp()}.mp4"
            val outFile = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), name)
            currentVideoFile = outFile

            val recorder = MediaRecorder().apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setVideoSource(MediaRecorder.VideoSource.SURFACE)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setOutputFile(outFile.absolutePath)
                setVideoEncodingBitRate(estimateBitrate(videoMode))
                setVideoFrameRate(videoMode.fps.coerceAtMost(60)) // MediaRecorder stable path
                setVideoSize(videoMode.width, videoMode.height)
                setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(128000)
                setAudioSamplingRate(44100)
                setOrientationHint(jpegOrientation())
                prepare()
            }
            mediaRecorder = recorder
            val recorderSurface = recorder.surface

            val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                addTarget(previewSurface)
                addTarget(recorderSurface)
                applyCommonControls(this)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
            }

            val surfaces = listOf(previewSurface, recorderSurface)
            val stateCb = object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    session = s
                    previewRequestBuilder = builder
                    try {
                        s.setRepeatingRequest(builder.build(), frameCallback, cameraHandler)
                        recorder.start()
                        recordingFlag = true
                        publishState(recording = true, msg = "Recording ${videoMode.label}")
                    } catch (e: Exception) {
                        callback?.onError("Record start failed: ${e.message}")
                        stopVideoRecording()
                    }
                }
                override fun onConfigureFailed(s: CameraCaptureSession) { callback?.onError("Video session failed") }
            }
            @Suppress("DEPRECATION")
            device.createCaptureSession(surfaces, stateCb, cameraHandler)
        } catch (e: Exception) {
            callback?.onError("Video setup failed: ${e.message}")
            cleanupRecorder()
        }
    }

    fun stopVideoRecording() {
        val was = recordingFlag
        recordingFlag = false
        try {
            session?.stopRepeating()
            session?.abortCaptures()
        } catch (_: Exception) {}
        cleanupRecorder()
        if (was) {
            val path = currentVideoFile?.absolutePath
            if (path != null) {
                // move to MediaStore for gallery visibility
                ioExecutor.execute { exportVideoToMediaStore(currentVideoFile!!) }
            }
            callback?.onToast("Video saved")
        }
        // return to preview
        createSession()
        publishState(recording = false)
    }

    private var recordingFlag = false
    fun isRecording() = recordingFlag

    private fun cleanupRecorder() {
        try { mediaRecorder?.stop() } catch (_: Exception) {}
        try { mediaRecorder?.reset() } catch (_: Exception) {}
        try { mediaRecorder?.release() } catch (_: Exception) {}
        mediaRecorder = null
    }

    private fun estimateBitrate(mode: VideoModeOption): Int = when {
        mode.height >= 2160 -> 45_000_000
        mode.height >= 1080 && mode.fps >= 60 -> 20_000_000
        mode.height >= 1080 -> 12_000_000
        else -> 6_000_000
    }

    private fun exportVideoToMediaStore(file: File) {
        try {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/ORA_CAMERA")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
            }
            val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return
            context.contentResolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { inp -> inp.copyTo(out) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear(); values.put(MediaStore.Video.Media.IS_PENDING, 0)
                context.contentResolver.update(uri, values, null, null)
            }
            callback?.onVideoSaved(uri.toString())
        } catch (e: Exception) {
            callback?.onError("Video export failed: ${e.message}")
        }
    }

    private fun saveJpegImage(img: Image) {
        try {
            val buf = img.planes[0].buffer
            val bytes = ByteArray(buf.remaining())
            buf.get(bytes)
            img.close()
            saveBytes(bytes, "IMG", "jpg")
        } catch (e: Exception) {
            try { img.close() } catch (_: Exception) {}
            callback?.onError("Save failed: ${e.message}")
        }
    }

    private fun saveRawDng(img: Image) {
        try {
            val c = currentCharacteristics() ?: run { img.close(); return }
            val result = lastTotalResult
            if (result == null) { img.close(); callback?.onToast("RAW skipped (no capture result)"); return }
            val name = "ORA_RAW_${timestamp()}.dng"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/x-adobe-dng")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/ORA_CAMERA")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    android.hardware.camera2.DngCreator(c, result).use { dng ->
                        dng.writeImage(out, img)
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    values.clear(); values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    context.contentResolver.update(uri, values, null, null)
                }
                callback?.onToast("RAW DNG saved")
            }
            img.close()
        } catch (e: Exception) {
            try { img.close() } catch (_: Exception) {}
            callback?.onError("RAW save failed: ${e.message}")
        }
    }

    @Volatile private var lastTotalResult: TotalCaptureResult? = null

    private fun saveBytes(bytes: ByteArray, prefix: String, ext: String) {
        try {
            val name = "ORA_${prefix}_${timestamp()}.$ext"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, if (ext == "jpg") "image/jpeg" else "image/$ext")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/ORA_CAMERA")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    values.clear(); values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    context.contentResolver.update(uri, values, null, null)
                }
                callback?.onPhotoSaved(uri.toString())
                callback?.onToast("Photo saved")
            } else {
                // fallback to app-private
                val f = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), name)
                FileOutputStream(f).use { it.write(bytes) }
                callback?.onPhotoSaved(f.absolutePath)
                callback?.onToast("Photo saved")
            }
        } catch (e: Exception) {
            callback?.onError("Save failed: ${e.message}")
        }
    }

    @Volatile private var jpegConsumer: ((ByteArray) -> Unit)? = null

    // burst collection (HDR/Night)
    @Volatile private var collectRemaining = 0
    private val collectedFrames = mutableListOf<ByteArray>()
    @Volatile private var collectKind = ""

    private fun restartPreview() {
        val b = previewRequestBuilder ?: return
        val s = session ?: return
        try {
            s.setRepeatingRequest(b.build(), frameCallback, cameraHandler)
        } catch (_: Exception) {}
    }

    // controls
    fun setMode(m: CameraMode) { mode = m; publishState() }
    fun mode() = mode
    fun setFlash(f: FlashMode) { flash = f; applyAndRepeat(); publishState() }
    fun flash() = flash
    fun cycleFlash() { flash = when (flash) { FlashMode.OFF -> FlashMode.AUTO; FlashMode.AUTO -> FlashMode.ON; FlashMode.ON -> FlashMode.TORCH; FlashMode.TORCH -> FlashMode.OFF }; applyAndRepeat(); publishState() }
    fun setColorProfile(p: ColorProfile) { profile = p; applyAndRepeat(); publishState() }
    fun colorProfile() = profile
    fun setHdrEnabled(v: Boolean) { hdrEnabled = v; applyAndRepeat(); publishState() }
    fun setRawEnabled(v: Boolean) {
        val nv = v && capabilities.supportsRaw
        if (nv == rawEnabled) { publishState(); return }
        rawEnabled = nv
        publishState("RAW ${if (rawEnabled) "ON" else "OFF"}")
        // recreate session to add/remove RAW surface
        cameraHandler?.post { createSession() }
    }
    fun setGrid(v: Boolean) { /* ui only */ }
    fun setVideoMode(option: VideoModeOption) { selectedVideoMode = option; publishState() }

    fun setProIso(v: Int?) { manualIso = v; applyAndRepeat(); publishState() }
    fun setProShutter(v: Long?) { manualShutterNs = v; applyAndRepeat(); publishState() }
    fun setProFocus(v: Float?) { manualFocus = v; applyAndRepeat(); publishState() }
    fun setProEv(v: Int) { evSteps = v; applyAndRepeat(); publishState() }

    fun switchCamera() {
        val next = !isFront
        closeCamera()
        openCamera(next)
    }

    private fun applyAndRepeat() {
        val b = previewRequestBuilder ?: return
        val s = session ?: return
        try {
            applyCommonControls(b)
            s.setRepeatingRequest(b.build(), frameCallback, cameraHandler)
        } catch (_: Exception) {}
    }

    private fun currentCharacteristics(): CameraCharacteristics? {
        val id = currentCameraId ?: return null
        return try { cm.getCameraCharacteristics(id) } catch (_: Exception) { null }
    }

    private fun jpegOrientation(): Int {
        val sensor = currentCharacteristics()?.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        return if (isFront) (sensor + 270) % 360 else (sensor + 90) % 360
    }

    private fun timestamp(): String = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())

    private fun displayRefreshRate(): Int {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                context.display?.refreshRate?.toInt() ?: 60
            } else {
                val wm = context.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
                @Suppress("DEPRECATION") wm.defaultDisplay.refreshRate.toInt()
            }
        } catch (_: Exception) { 60 }
    }

    private fun publishState(msg: String? = null, capturing: Boolean = false, processing: Boolean = false, recording: Boolean = recordingFlag) {
        val z = zoom.state()
        val state = CameraUiState(
            mode = mode,
            colorProfile = profile,
            flashMode = flash,
            lensFacingBack = !isFront,
            zoomRatio = z.currentRatio,
            minZoom = z.minRatio,
            maxZoom = z.maxRatio,
            availableZoomSteps = SmoothZoomController.defaultSteps(z.minRatio, z.maxRatio),
            isRecording = recording,
            isCapturing = capturing,
            isProcessing = processing,
            lastToast = msg,
            previewFps = measuredFps,
            displayRefreshRate = displayRefreshRate(),
            targetPreviewFps = targetPreviewFps,
            hdrEnabled = hdrEnabled,
            rawEnabled = rawEnabled,
            proIso = manualIso,
            proShutterNs = manualShutterNs,
            proFocusDistance = manualFocus,
            proWbKelvin = wbKelvin,
            proEv = evSteps,
            selectedVideoMode = selectedVideoMode,
            capabilitiesSummary = DeviceCapabilityManager.summarize(capabilities),
            lastSavedPath = null,
            supportsManualSensor = capabilities.supportsManualSensor,
            supportsRaw = capabilities.supportsRaw,
            isoRange = capabilities.isoRange?.let { it.lower to it.upper },
            exposureRangeNs = capabilities.exposureRange?.let { it.lower to it.upper },
            focusRange = capabilities.focusDistanceRange?.let { it.lower to it.upper },
            evRange = capabilities.exposureCompRange?.let { it.lower to it.upper }
        )
        callback?.onState(state)
        msg?.let { callback?.onToast(it) }
    }

    fun currentState(): CameraUiState {
        val z = zoom.state()
        return CameraUiState(
            mode = mode, colorProfile = profile, flashMode = flash,
            lensFacingBack = !isFront, zoomRatio = z.currentRatio, minZoom = z.minRatio, maxZoom = z.maxRatio,
            availableZoomSteps = SmoothZoomController.defaultSteps(z.minRatio, z.maxRatio),
            isRecording = recordingFlag, previewFps = measuredFps,
            displayRefreshRate = displayRefreshRate(),
            targetPreviewFps = targetPreviewFps, hdrEnabled = hdrEnabled, rawEnabled = rawEnabled,
            proIso = manualIso, proShutterNs = manualShutterNs, proFocusDistance = manualFocus,
            proWbKelvin = wbKelvin, proEv = evSteps, selectedVideoMode = selectedVideoMode,
            capabilitiesSummary = DeviceCapabilityManager.summarize(capabilities),
            supportsManualSensor = capabilities.supportsManualSensor, supportsRaw = capabilities.supportsRaw,
            isoRange = capabilities.isoRange?.let { it.lower to it.upper },
            exposureRangeNs = capabilities.exposureRange?.let { it.lower to it.upper },
            focusRange = capabilities.focusDistanceRange?.let { it.lower to it.upper },
            evRange = capabilities.exposureCompRange?.let { it.lower to it.upper }
        )
    }

    fun closeSessionOnly() {
        try { session?.close() } catch (_: Exception) {}
        session = null
    }

    fun closeCamera() {
        try { cameraOpenCloseLock.acquire() } catch (_: InterruptedException) {}
        try {
            closeSessionOnly()
            cameraDevice?.close()
            cameraDevice = null
            imageReaderJpeg?.close(); imageReaderJpeg = null
            imageReaderRaw?.close(); imageReaderRaw = null
            cleanupRecorder()
        } finally {
            cameraOpenCloseLock.release()
        }
    }
}

private fun Int.coerceInRange(r: Range<Int>?): Int = r?.let { coerceIn(it.lower, it.upper) } ?: this
private fun Long.coerceInRange(r: Range<Long>?): Long = r?.let { coerceIn(it.lower, it.upper) } ?: this
