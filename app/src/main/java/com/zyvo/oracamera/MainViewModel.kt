package com.zyvo.oracamera

import android.app.Application
import android.view.TextureView
import androidx.lifecycle.AndroidViewModel
import com.zyvo.oracamera.camera2.OraCameraEngine
import com.zyvo.oracamera.core.CameraMode
import com.zyvo.oracamera.core.CameraUiState
import com.zyvo.oracamera.core.ColorProfile
import com.zyvo.oracamera.core.FlashMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class MainViewModel(app: Application) : AndroidViewModel(app) {

    val engine = OraCameraEngine(app.applicationContext)

    private val _ui = MutableStateFlow(CameraUiState())
    val ui: StateFlow<CameraUiState> = _ui.asStateFlow()

    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _lastMediaUri = MutableStateFlow<String?>(null)
    val lastMediaUri: StateFlow<String?> = _lastMediaUri.asStateFlow()

    init {
        engine.callback = object : OraCameraEngine.Callback {
            override fun onState(state: CameraUiState) { _ui.value = state }
            override fun onToast(msg: String) { _toast.value = msg }
            override fun onError(msg: String) { _error.value = msg }
            override fun onPhotoSaved(path: String) { _lastMediaUri.value = path }
            override fun onVideoSaved(path: String) { _lastMediaUri.value = path }
        }
        val caps = engine.detectCapabilities()
        _ui.update { it.copy(capabilitiesSummary = com.zyvo.oracamera.capabilities.DeviceCapabilityManager.summarize(caps)) }
    }

    fun bindTexture(tv: TextureView) { engine.bindTextureView(tv) }
    fun openCamera(back: Boolean = true) { engine.openCamera(back) }
    fun closeCamera() { engine.closeCamera() }

    fun setMode(mode: CameraMode) { engine.setMode(mode); _ui.update { it.copy(mode = mode) } }
    fun cycleFlash() { engine.cycleFlash() }
    fun setProfile(p: ColorProfile) { engine.setColorProfile(p) }
    fun toggleHdr() { val v = !_ui.value.hdrEnabled; engine.setHdrEnabled(v); _ui.update { it.copy(hdrEnabled = v) } }
    fun toggleRaw() { val v = !_ui.value.rawEnabled; engine.setRawEnabled(v); _ui.update { it.copy(rawEnabled = v) } }
    fun toggleGrid() { _ui.update { it.copy(showGrid = !it.showGrid) } }

    fun setZoom(ratio: Float) { engine.setZoomRatio(ratio) }
    fun pinch(scale: Float) { engine.pinchZoom(scale) }
    fun tapFocus(x: Float, y: Float, w: Int, h: Int) { engine.onTapFocus(x, y, w, h) }

    fun shutter() {
        val s = _ui.value
        when (s.mode) {
            CameraMode.VIDEO, CameraMode.SLOW_MOTION, CameraMode.TIME_LAPSE -> {
                if (engine.isRecording()) engine.stopVideoRecording() else engine.startVideoRecording()
            }
            else -> engine.takePhoto()
        }
    }

    fun switchCamera() { engine.switchCamera() }

    fun setVideoModeLabel(label: String) {
        val opt = engine.capabilities.supportedVideoModes.firstOrNull { it.label == label } ?: return
        engine.setVideoMode(opt); _ui.update { it.copy(selectedVideoMode = opt) }
    }

    fun setIso(v: Int?) { engine.setProIso(v); _ui.update { it.copy(proIso = v) } }
    fun setShutter(v: Long?) { engine.setProShutter(v); _ui.update { it.copy(proShutterNs = v) } }
    fun setFocus(v: Float?) { engine.setProFocus(v); _ui.update { it.copy(proFocusDistance = v) } }
    fun setEv(v: Int) { engine.setProEv(v); _ui.update { it.copy(proEv = v) } }
    fun setTargetFps(fps: Int) { engine.setTargetPreviewFps(fps) }

    fun consumeToast() { _toast.value = null }
    fun consumeError() { _error.value = null }
}
