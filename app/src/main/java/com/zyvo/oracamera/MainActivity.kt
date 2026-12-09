package com.zyvo.oracamera

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.TextureView
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.zyvo.oracamera.core.CameraMode
import com.zyvo.oracamera.core.CameraUiState
import com.zyvo.oracamera.core.ColorProfile
import com.zyvo.oracamera.core.FlashMode
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = OraAmber,
                secondary = OraAmber,
                background = OraBg,
                surface = OraSurface,
                onPrimary = Color.Black,
                onBackground = OraText,
                onSurface = OraText
            )) {
                Surface(modifier = Modifier.fillMaxSize(), color = OraBg) {
                    CameraApp(vm)
                }
            }
        }
    }
}

private val OraBg = Color(0xFF101113)
private val OraSurface = Color(0xFF1A1B1E)
private val OraAmber = Color(0xFFFF9F0A)
private val OraAmberDim = Color(0x33FF9F0A)
private val OraText = Color(0xFFF2F2F4)
private val OraMuted = Color(0xFF9A9AA0)

@Composable
fun CameraApp(vm: MainViewModel) {
    val ctx = LocalContext.current
    val ui by vm.ui.collectAsState()
    val toast by vm.toast.collectAsState()
    val err by vm.error.collectAsState()
    val lastUri by vm.lastMediaUri.collectAsState()

    val needed = remember {
        mutableListOf(
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO
        ).apply {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                add(Manifest.permission.READ_MEDIA_IMAGES)
                add(Manifest.permission.READ_MEDIA_VIDEO)
            } else if (android.os.Build.VERSION.SDK_INT <= 28) {
                add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            } else {
                add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }.toTypedArray()
    }

    var granted by remember { mutableStateOf(needed.all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        granted = needed.all { res[it] == true || ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }
    }

    LaunchedEffect(Unit) { if (!granted) launcher.launch(needed) }

    LaunchedEffect(toast) {
        toast?.let { Toast.makeText(ctx, it, Toast.LENGTH_SHORT).show(); vm.consumeToast() }
    }
    LaunchedEffect(err) {
        err?.let { Toast.makeText(ctx, it, Toast.LENGTH_LONG).show(); vm.consumeError() }
    }

    if (!granted) {
        PermissionScreen(onGrant = { launcher.launch(needed) })
    } else {
        CameraScreen(vm = vm, ui = ui, lastUri = lastUri)
    }
}

@Composable
fun PermissionScreen(onGrant: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().background(OraBg).padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(Icons.Default.CameraAlt, contentDescription = null, tint = OraAmber, modifier = Modifier.size(72.dp))
        Spacer(Modifier.height(16.dp))
        Text("ORA CAMERA", color = OraText, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text("Camera aur audio permission chahiye photo/video ke liye. Storage access sirf media save/gallery ke liye.", color = OraMuted, fontSize = 14.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        Button(onClick = onGrant, colors = ButtonDefaults.buttonColors(containerColor = OraAmber), shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth().height(56.dp)) {
            Text("Allow Permissions", color = Color.Black, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun CameraScreen(vm: MainViewModel, ui: CameraUiState, lastUri: String?) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var textureView by remember { mutableStateOf<TextureView?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var showPro by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner, textureView) {
        val obs = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    if (textureView?.isAvailable == true) vm.openCamera(ui.lensFacingBack)
                }
                Lifecycle.Event.ON_PAUSE -> vm.closeCamera()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(obs)
            vm.closeCamera()
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(OraBg).statusBarsPadding().navigationBarsPadding()) {
        TopBar(ui = ui, onFlash = { vm.cycleFlash() }, onHdr = { vm.toggleHdr() }, onSettings = { showSettings = !showSettings })
        Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp)) {
            CameraPreview(
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp)),
                onTextureReady = { tv ->
                    textureView = tv
                    vm.bindTexture(tv)
                    vm.openCamera(ui.lensFacingBack)
                },
                onTap = { x, y, w, h -> vm.tapFocus(x, y, w, h) },
                onScale = { vm.pinch(it) }
            )
            if (ui.showGrid) GridOverlay(Modifier.matchParentSize().clip(RoundedCornerShape(18.dp)))
            // FPS badge
            Box(modifier = Modifier.align(Alignment.TopStart).padding(10.dp).background(Color(0x88000000), RoundedCornerShape(10.dp)).padding(horizontal = 8.dp, vertical = 4.dp)) {
                Text("PREVIEW ${ui.previewFps}fps / DISP ${ui.displayRefreshRate}Hz", color = OraAmber, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
            // EV / zoom info
            Box(modifier = Modifier.align(Alignment.TopEnd).padding(10.dp).background(Color(0x88000000), RoundedCornerShape(10.dp)).padding(horizontal = 8.dp, vertical = 4.dp)) {
                Text(ui.colorProfile.label, color = OraText, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            }
            // focus hint
            if (ui.isProcessing) {
                Box(modifier = Modifier.align(Alignment.Center).background(Color(0x99000000), RoundedCornerShape(12.dp)).padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Text("Processing...", color = OraAmber, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        ZoomRow(ui = ui, onZoom = { vm.setZoom(it) })
        ModeRow(ui = ui, onMode = { vm.setMode(it); showPro = it == CameraMode.PRO })

        if (showPro || ui.mode == CameraMode.PRO) {
            ProPanel(ui = ui, vm = vm)
        }
        if (showSettings) {
            SettingsPanel(ui = ui, vm = vm)
        }

        BottomBar(
            ui = ui,
            lastUri = lastUri,
            onGallery = { openGallery(ctx) },
            onShutter = { vm.shutter() },
            onSwitch = { vm.switchCamera() }
        )
    }
}

@Composable
fun TopBar(ui: CameraUiState, onFlash: () -> Unit, onHdr: () -> Unit, onSettings: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        IconButton(onClick = onFlash, modifier = Modifier.size(40.dp).background(Color(0x1AFFFFFF), CircleShape)) {
            val icon = when (ui.flashMode) {
                FlashMode.OFF -> Icons.Default.FlashOff
                FlashMode.ON -> Icons.Default.FlashOn
                FlashMode.AUTO -> Icons.Default.FlashAuto
                FlashMode.TORCH -> Icons.Default.Highlight
            }
            Icon(icon, contentDescription = "Flash", tint = if (ui.flashMode == FlashMode.OFF) OraText else OraAmber)
        }
        Box(modifier = Modifier.background(OraAmberDim, RoundedCornerShape(20.dp)).clickable { onHdr() }.padding(horizontal = 14.dp, vertical = 7.dp)) {
            Text(if (ui.hdrEnabled) "HDR ON" else "HDR OFF", color = OraAmber, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        }
        IconButton(onClick = onSettings, modifier = Modifier.size(40.dp).background(Color(0x1AFFFFFF), CircleShape)) {
            Icon(Icons.Default.Settings, contentDescription = "Settings", tint = OraText)
        }
    }
}

@Composable
fun CameraPreview(modifier: Modifier, onTextureReady: (TextureView) -> Unit, onTap: (Float, Float, Int, Int) -> Unit, onScale: (Float) -> Unit) {
    var viewW by remember { mutableStateOf(1) }
    var viewH by remember { mutableStateOf(1) }
    AndroidView(
        modifier = modifier
            .pointerInput(Unit) {
                detectTransformGestures { _, _, zoom, _ ->
                    if (zoom != 1f) onScale(zoom)
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    onTap(offset.x, offset.y, viewW, viewH)
                }
            },
        factory = { context ->
            TextureView(context).apply {
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                        viewW = width; viewH = height
                        onTextureReady(this@apply)
                    }
                    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) { viewW = width; viewH = height }
                    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean = true
                    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
                }
            }
        },
        update = { tv ->
            viewW = tv.width.coerceAtLeast(1)
            viewH = tv.height.coerceAtLeast(1)
        }
    )
}

@Composable
fun GridOverlay(modifier: Modifier) {
    androidx.compose.foundation.Canvas(modifier = modifier) {
        val w = size.width; val h = size.height
        val color = Color.White.copy(alpha = 0.25f)
        drawLine(color, androidx.compose.ui.geometry.Offset(w / 3, 0f), androidx.compose.ui.geometry.Offset(w / 3, h), strokeWidth = 1f)
        drawLine(color, androidx.compose.ui.geometry.Offset(2 * w / 3, 0f), androidx.compose.ui.geometry.Offset(2 * w / 3, h), strokeWidth = 1f)
        drawLine(color, androidx.compose.ui.geometry.Offset(0f, h / 3), androidx.compose.ui.geometry.Offset(w, h / 3), strokeWidth = 1f)
        drawLine(color, androidx.compose.ui.geometry.Offset(0f, 2 * h / 3), androidx.compose.ui.geometry.Offset(w, 2 * h / 3), strokeWidth = 1f)
    }
}

@Composable
fun ZoomRow(ui: CameraUiState, onZoom: (Float) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        ui.availableZoomSteps.forEach { step ->
            val active = kotlin.math.abs(ui.zoomRatio - step) < 0.15f || (step == 1f && ui.zoomRatio in 0.9f..1.15f && ui.availableZoomSteps.minOrNull() == 1f)
            val selected = kotlin.math.abs(ui.zoomRatio - step) < 0.18f
            Box(
                modifier = Modifier.padding(horizontal = 5.dp).size(if (selected) 42.dp else 38.dp)
                    .clip(CircleShape)
                    .background(if (selected) OraAmber else Color(0x1AFFFFFF))
                    .clickable { onZoom(step) },
                contentAlignment = Alignment.Center
            ) {
                val label = if (step < 1f) String.format("%.1f", step) else if (kotlin.math.abs(step - step.roundToInt()) < 0.05f) "${step.roundToInt()}x" else String.format("%.1fx", step)
                Text(label.replace("x", if (step == 1f) "x" else ""), color = if (selected) Color.Black else OraText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
    // zoom slider
    if (ui.maxZoom > ui.minZoom) {
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(String.format("%.1fx", ui.minZoom), color = OraMuted, fontSize = 10.sp)
            Slider(
                value = ui.zoomRatio.coerceIn(ui.minZoom, ui.maxZoom),
                onValueChange = { onZoom(it) },
                valueRange = ui.minZoom..ui.maxZoom,
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                colors = SliderDefaults.colors(thumbColor = OraAmber, activeTrackColor = OraAmber, inactiveTrackColor = Color(0x33FFFFFF))
            )
            Text(String.format("%.1fx", ui.maxZoom), color = OraMuted, fontSize = 10.sp)
        }
    }
}

@Composable
fun ModeRow(ui: CameraUiState, onMode: (CameraMode) -> Unit) {
    val modes = listOf(CameraMode.NIGHT, CameraMode.PORTRAIT, CameraMode.PHOTO, CameraMode.VIDEO, CameraMode.PRO)
    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.Center) {
        modes.forEach { m ->
            val selected = ui.mode == m
            Column(modifier = Modifier.padding(horizontal = 10.dp).clickable { onMode(m) }, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(m.label, color = if (selected) OraAmber else OraMuted, fontSize = 11.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, letterSpacing = 0.5.sp)
                if (selected) Box(modifier = Modifier.padding(top = 4.dp).size(5.dp).clip(CircleShape).background(OraAmber))
            }
        }
    }
    // Pro readout strip
    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
        ProStat("ISO", ui.proIso?.toString() ?: "AUTO")
        ProStat("S", ui.proShutterNs?.let { formatShutter(it) } ?: "AUTO")
        ProStat("WB", "${ui.proWbKelvin}K")
        ProStat("EV", String.format("%+.1f", ui.proEv * 0.33f))
    }
}

@Composable
fun ProStat(k: String, v: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(k, color = OraMuted, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
        Text(v, color = OraAmber, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

fun formatShutter(ns: Long): String {
    val sec = ns / 1_000_000_000.0
    return if (sec >= 1.0) String.format("%.1fs", sec) else "1/${(1.0 / sec).roundToInt()}"
}

@Composable
fun ProPanel(ui: CameraUiState, vm: MainViewModel) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp).background(OraSurface, RoundedCornerShape(14.dp)).padding(12.dp)) {
        Text("PRO CONTROLS", color = OraAmber, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        Spacer(Modifier.height(8.dp))
        val isoRange = ui.isoRange
        val expRange = ui.exposureRangeNs
        val focusRange = ui.focusRange
        val evRange = ui.evRange

        if (!ui.supportsManualSensor) {
            Text("Manual sensor controls is device par limited/unsupported hain. Available controls hi dikh rahe hain.", color = OraMuted, fontSize = 12.sp)
        }

        // EV always useful
        if (evRange != null) {
            val (minEv, maxEv) = evRange
            Text("Exposure Compensation: ${ui.proEv}", color = OraText, fontSize = 12.sp)
            Slider(value = ui.proEv.toFloat(), onValueChange = { vm.setEv(it.roundToInt()) }, valueRange = minEv.toFloat()..maxEv.toFloat(), steps = (maxEv - minEv - 1).coerceAtLeast(0),
                colors = SliderDefaults.colors(thumbColor = OraAmber, activeTrackColor = OraAmber))
        }

        if (ui.supportsManualSensor && isoRange != null) {
            val (minIso, maxIso) = isoRange
            val isoVal = (ui.proIso ?: minIso).toFloat()
            Text("ISO: ${ui.proIso ?: "AUTO"} (${minIso}-${maxIso})", color = OraText, fontSize = 12.sp)
            Slider(value = isoVal, onValueChange = { vm.setIso(it.roundToInt()) }, valueRange = minIso.toFloat()..maxIso.toFloat(),
                colors = SliderDefaults.colors(thumbColor = OraAmber, activeTrackColor = OraAmber))
        }
        if (ui.supportsManualSensor && expRange != null) {
            val (minS, maxS) = expRange
            val sVal = (ui.proShutterNs ?: minS).toFloat()
            Text("Shutter: ${ui.proShutterNs?.let { formatShutter(it) } ?: "AUTO"}", color = OraText, fontSize = 12.sp)
            Slider(value = sVal, onValueChange = { vm.setShutter(it.toLong()) }, valueRange = minS.toFloat()..maxS.toFloat(),
                colors = SliderDefaults.colors(thumbColor = OraAmber, activeTrackColor = OraAmber))
        }
        if (focusRange != null) {
            val (minF, maxF) = focusRange
            val fVal = (ui.proFocusDistance ?: 0f)
            Text("Manual Focus: ${if (ui.proFocusDistance == null) "AUTO" else String.format("%.2f", fVal)}", color = OraText, fontSize = 12.sp)
            Slider(value = fVal, onValueChange = { vm.setFocus(it) }, valueRange = minF..maxF,
                colors = SliderDefaults.colors(thumbColor = OraAmber, activeTrackColor = OraAmber))
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.setIso(null); vm.setShutter(null); vm.setFocus(null) }, modifier = Modifier.weight(1f)) { Text("AUTO", color = OraAmber) }
            OutlinedButton(onClick = { vm.toggleRaw() }, modifier = Modifier.weight(1f), border = androidx.compose.foundation.BorderStroke(1.dp, if (ui.rawEnabled) OraAmber else OraMuted)) {
                Text(if (ui.rawEnabled) "RAW ON" else "RAW OFF", color = if (ui.rawEnabled) OraAmber else OraMuted)
            }
        }
        if (!ui.supportsRaw) Text("RAW/DNG is device par supported nahi mila.", color = OraMuted, fontSize = 11.sp)
    }
}

@Composable
fun SettingsPanel(ui: CameraUiState, vm: MainViewModel) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp).background(OraSurface, RoundedCornerShape(14.dp)).padding(12.dp)) {
        Text("SETTINGS / MODES", color = OraAmber, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        Spacer(Modifier.height(8.dp))
        Text("Color Profile", color = OraMuted, fontSize = 11.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
            ColorProfile.values().forEach { p ->
                val sel = ui.colorProfile == p
                Box(modifier = Modifier.clip(RoundedCornerShape(16.dp)).background(if (sel) OraAmberDim else Color.Transparent).border(1.dp, if (sel) OraAmber else Color(0x33FFFFFF), RoundedCornerShape(16.dp)).clickable { vm.setProfile(p) }.padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Text(p.label, color = if (sel) OraAmber else OraText, fontSize = 11.sp)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text("Preview FPS target (actual device-supported): ${ui.targetPreviewFps}fps (max ${ui.previewFps.coerceAtLeast(ui.targetPreviewFps)}/${ui.displayRefreshRate}Hz display)", color = OraMuted, fontSize = 11.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
            listOf(30, 60, 120).forEach { fps ->
                val supported = fps <= 120 // actual clamp in engine; honest label shown below
                val sel = ui.targetPreviewFps == fps
                Box(modifier = Modifier.clip(RoundedCornerShape(16.dp)).background(if (sel) OraAmberDim else Color.Transparent).border(1.dp, if (sel) OraAmber else Color(0x33FFFFFF), RoundedCornerShape(16.dp)).clickable { vm.setTargetFps(fps) }.padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Text("${fps}fps", color = if (sel) OraAmber else OraText, fontSize = 11.sp)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text("Video mode (hardware reported)", color = OraMuted, fontSize = 11.sp)
        Column(modifier = Modifier.padding(top = 6.dp)) {
            val vmModes = vm.engine.capabilities.supportedVideoModes
            if (vmModes.isEmpty()) Text("No video modes reported", color = OraMuted, fontSize = 12.sp)
            vmModes.forEach { m ->
                val sel = ui.selectedVideoMode?.label == m.label
                Row(modifier = Modifier.fillMaxWidth().clickable { vm.setVideoModeLabel(m.label) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(if (sel) OraAmber else Color(0x44FFFFFF)))
                    Spacer(Modifier.width(10.dp))
                    Text(m.label + if (m.isHighSpeed) " [real HS]" else "", color = if (sel) OraAmber else OraText, fontSize = 12.sp)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.toggleGrid() }) { Text(if (ui.showGrid) "Grid ON" else "Grid OFF", color = OraAmber) }
        }
        Spacer(Modifier.height(8.dp))
        Text(ui.capabilitiesSummary, color = OraMuted, fontSize = 11.sp, lineHeight = 15.sp)
    }
}

@Composable
fun BottomBar(ui: CameraUiState, lastUri: String?, onGallery: () -> Unit, onShutter: () -> Unit, onSwitch: () -> Unit) {
    val ctx = LocalContext.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        // Gallery thumbnail / shortcut
        Box(
            modifier = Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF2A2D2A)).border(2.dp, Color(0x44FFFFFF), RoundedCornerShape(14.dp)).clickable { onGallery() },
            contentAlignment = Alignment.Center
        ) {
            if (lastUri != null) {
                // simple indicator that last media exists
                Icon(Icons.Default.Photo, contentDescription = "Gallery", tint = OraAmber, modifier = Modifier.size(24.dp))
            } else {
                Icon(Icons.Default.PhotoLibrary, contentDescription = "Gallery", tint = OraText, modifier = Modifier.size(24.dp))
            }
        }

        // Shutter
        val isVideo = ui.mode == CameraMode.VIDEO || ui.mode == CameraMode.SLOW_MOTION || ui.mode == CameraMode.TIME_LAPSE
        val recording = ui.isRecording
        Box(
            modifier = Modifier.size(78.dp).clip(CircleShape).border(3.dp, if (recording) Color(0xFFFF4444) else OraAmber, CircleShape).clickable { onShutter() },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier.size(62.dp).clip(CircleShape).background(
                    when {
                        recording -> Color(0xFFFF4444)
                        isVideo -> Color(0xFFFF5555)
                        ui.isCapturing -> OraMuted
                        else -> Color.White
                    }
                )
            )
            if (recording) {
                Box(modifier = Modifier.size(20.dp).clip(RoundedCornerShape(4.dp)).background(Color.White))
            }
        }

        // Switch camera
        Box(
            modifier = Modifier.size(52.dp).clip(CircleShape).background(Color(0x1AFFFFFF)).clickable { onSwitch() },
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.Cameraswitch, contentDescription = "Switch", tint = OraText, modifier = Modifier.size(26.dp))
        }
    }
    // status line
    Text(
        text = if (ui.isRecording) "REC • ${ui.selectedVideoMode?.label ?: "video"}" else ui.capabilitiesSummary,
        color = OraMuted,
        fontSize = 10.sp,
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        textAlign = TextAlign.Center
    )
}

fun openGallery(context: android.content.Context) {
    try {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            type = "image/*"
            data = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (_: Exception) {
        try {
            val intent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_APP_GALLERY)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(context, "Gallery app nahi mili", Toast.LENGTH_SHORT).show()
        }
    }
}
