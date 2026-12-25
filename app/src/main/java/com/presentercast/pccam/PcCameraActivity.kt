package com.presentercast.pccam

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.util.Size
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.FlashlightOff
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.Executors

/**
 * Native "Use as PC Camera" activity for SmartCast Android v1.2.0.
 *
 * - Scans SmartCast Desktop's QR code directly (works over Phone Hotspot OR same Wi-Fi, zero Chrome
 *   overlay blocks, zero browser SSL prompts).
 * - Also accepts direct USB ADB launch via `EXTRA_PC_URL` (`http://127.0.0.1:<port>/cam?token=...`).
 * - Includes Front/Back lens flip, 720p/1080p switch, Torch toggle, and OLED Black Dim Mode.
 */
class PcCameraActivity : ComponentActivity() {

    private val analysisExecutor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val initialUrl = intent?.getStringExtra(EXTRA_PC_URL).orEmpty()

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF38BDF8),
                    secondary = Color(0xFF818CF8),
                    background = Color(0xFF060B17),
                    surface = Color(0xFF0F172A)
                )
            ) {
                PcCameraScreen(
                    initialPairingUrl = initialUrl,
                    analysisExecutor = analysisExecutor,
                    onSetDimBrightness = { dim ->
                        val lp = window.attributes
                        lp.screenBrightness = if (dim) 0.01f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                        window.attributes = lp
                    },
                    onClose = { finish() }
                )
            }
        }
    }

    override fun onDestroy() {
        analysisExecutor.shutdownNow()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PC_URL = "pc_url"

        fun createIntent(context: Context, pairingUrl: String? = null): Intent =
            Intent(context, PcCameraActivity::class.java).apply {
                if (!pairingUrl.isNullOrBlank()) {
                    putExtra(EXTRA_PC_URL, pairingUrl)
                }
            }
    }
}

@Composable
private fun PcCameraScreen(
    initialPairingUrl: String,
    analysisExecutor: java.util.concurrent.ExecutorService,
    onSetDimBrightness: (Boolean) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    var activeEndpoint by remember { mutableStateOf<PcCamEndpoint?>(null) }
    var streamState by remember { mutableStateOf<PcCamStreamState>(PcCamStreamState.Disconnected) }
    var parseError by remember { mutableStateOf<String?>(null) }
    var useFrontCamera by remember { mutableStateOf(true) }
    var is1080p by remember { mutableStateOf(false) }
    var torchOn by remember { mutableStateOf(false) }
    var hasFlashUnit by remember { mutableStateOf(false) }
    var dimScreen by remember { mutableStateOf(false) }
    var showManualPaste by remember { mutableStateOf(false) }
    var manualUrlInput by remember { mutableStateOf(initialPairingUrl) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var lastQrScanMs by remember { mutableLongStateOf(0L) }

    val qrDecoder = remember { PcCamQrDecoder() }
    val streamer = remember {
        PcCamStreamer { next ->
            ContextCompat.getMainExecutor(context).execute {
                streamState = next
            }
        }
    }

    fun connectToUrl(raw: String) {
        val parsed = PcCamProtocol.parsePairingUrl(raw)
        parsed.onSuccess { ep ->
            parseError = null
            showManualPaste = false
            activeEndpoint = ep
            // Switch to front lens by default when entering streaming mode
            useFrontCamera = true
            torchOn = false
            streamer.connect(
                target = ep,
                qualityLabel = if (is1080p) "1080p" else "720p",
                lensLabel = "front"
            )
        }.onFailure { err ->
            parseError = err.message ?: "Invalid SmartCast QR code."
        }
    }

    fun stopStreaming() {
        dimScreen = false
        onSetDimBrightness(false)
        torchOn = false
        boundCamera?.cameraControl?.enableTorch(false)
        streamer.disconnect()
        activeEndpoint = null
        streamState = PcCamStreamState.Disconnected
    }

    // Auto-connect if launched via USB ADB intent with `pc_url`
    LaunchedEffect(initialPairingUrl, hasCameraPermission) {
        if (hasCameraPermission && initialPairingUrl.isNotBlank() && activeEndpoint == null) {
            connectToUrl(initialPairingUrl)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            onSetDimBrightness(false)
            streamer.disconnect()
        }
    }

    LaunchedEffect(dimScreen) {
        onSetDimBrightness(dimScreen)
    }

    val isPairingMode = activeEndpoint == null

    if (!hasCameraPermission) {
        Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF060B17)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.Rounded.QrCodeScanner,
                    contentDescription = null,
                    tint = Color(0xFF38BDF8),
                    modifier = Modifier.size(56.dp)
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    "Camera Permission Needed",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Allow SmartCast to use your camera to scan SmartCast Desktop's QR code and stream directly to your PC over Hotspot, Wi-Fi, or USB.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFF94A3B8),
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(20.dp))
                Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                    Text("Allow Camera")
                }
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = onClose) {
                    Text("Back")
                }
            }
        }
        return
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        // Live CameraX Preview + Analysis (Back camera in QR scan mode; selectable in Streaming mode)
        val effectiveLensFacing = if (isPairingMode) {
            CameraSelector.LENS_FACING_BACK
        } else if (useFrontCamera) {
            CameraSelector.LENS_FACING_FRONT
        } else {
            CameraSelector.LENS_FACING_BACK
        }

        val targetResolution = remember(isPairingMode, is1080p) {
            when {
                isPairingMode -> Size(1280, 720)
                is1080p -> Size(1920, 1080)
                else -> Size(1280, 720)
            }
        }

        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PreviewView(ctx).apply {
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                }
            },
            update = { previewView ->
                val tagKey = "$effectiveLensFacing:${targetResolution.width}x${targetResolution.height}:$isPairingMode"
                if (previewView.tag == tagKey) return@AndroidView
                previewView.tag = tagKey

                val providerFuture = ProcessCameraProvider.getInstance(context)
                providerFuture.addListener({
                    runCatching {
                        val cameraProvider = providerFuture.get()
                        cameraProvider.unbindAll()

                        val selector = CameraSelector.Builder()
                            .requireLensFacing(effectiveLensFacing)
                            .build()

                        val preview = Preview.Builder().build().also {
                            it.surfaceProvider = previewView.surfaceProvider
                        }

                        val resolutionSelector = ResolutionSelector.Builder()
                            .setResolutionStrategy(
                                ResolutionStrategy(
                                    targetResolution,
                                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                                )
                            )
                            .build()

                        val analysis = ImageAnalysis.Builder()
                            .setResolutionSelector(resolutionSelector)
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()

                        analysis.setAnalyzer(analysisExecutor) { image ->
                            try {
                                if (activeEndpoint == null) {
                                    // QR scan mode (~5 scans/sec)
                                    val now = SystemClock.uptimeMillis()
                                    if (now - lastQrScanMs >= 200L) {
                                        lastQrScanMs = now
                                        val decoded = qrDecoder.decode(image)
                                        if (!decoded.isNullOrBlank()) {
                                            ContextCompat.getMainExecutor(context).execute {
                                                if (activeEndpoint == null) {
                                                    connectToUrl(decoded)
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    streamer.submitCameraFrame(image)
                                }
                            } finally {
                                image.close()
                            }
                        }

                        val camera = cameraProvider.bindToLifecycle(
                            lifecycleOwner,
                            selector,
                            preview,
                            analysis
                        )
                        boundCamera = camera
                        hasFlashUnit = camera.cameraInfo.hasFlashUnit()
                        if (!hasFlashUnit) {
                            torchOn = false
                        } else {
                            camera.cameraControl.enableTorch(torchOn)
                        }
                    }
                }, ContextCompat.getMainExecutor(context))
            }
        )

        // Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .background(Color(0x99060B17))
                .padding(horizontal = 12.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = {
                    stopStreaming()
                    onClose()
                }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White
                    )
                }
                Column {
                    Text(
                        "SmartCast PC Camera",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        if (isPairingMode) "Scan QR on SmartCast Desktop"
                        else "${if (is1080p) "1080p" else "720p"} · ${if (useFrontCamera) "Front" else "Back"} Lens",
                        color = Color(0xFF94A3B8),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            StatusPill(state = streamState, isPairing = isPairingMode)
        }

        // Center QR Scanner Reticle (when Pairing)
        if (isPairingMode && !showManualPaste) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(230.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .border(BorderStroke(3.dp, Color(0xFF38BDF8)), RoundedCornerShape(24.dp))
                        .background(Color(0x1438BDF8))
                )
                Spacer(Modifier.height(16.dp))
                Surface(
                    color = Color(0xCC0F172A),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(
                        "Point at SmartCast Desktop → Phone Camera QR code.\nWorks over Phone Hotspot, Wi-Fi, or USB — zero browser popups.",
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                    )
                }
                if (parseError != null) {
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        color = Color(0xDD7F1D1D),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            parseError.orEmpty(),
                            color = Color.White,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        }

        // Optional Manual Link Paste Card
        if (isPairingMode && showManualPaste) {
            Surface(
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .padding(20.dp),
                color = Color(0xF00F172A),
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, Color(0x4438BDF8))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "Paste SmartCast Desktop Pairing URL",
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                    OutlinedTextField(
                        value = manualUrlInput,
                        onValueChange = { manualUrlInput = it },
                        placeholder = { Text("https://10.x.x.x:64156/cam?token=...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (parseError != null) {
                        Text(parseError.orEmpty(), color = Color(0xFFFCA5A5), style = MaterialTheme.typography.bodySmall)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { connectToUrl(manualUrlInput) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Connect")
                        }
                        OutlinedButton(onClick = { showManualPaste = false }) {
                            Text("Scan QR")
                        }
                    }
                }
            }
        }

        // Expired / Error Overlay in Streaming Mode
        if (!isPairingMode && (streamState is PcCamStreamState.Expired || streamState is PcCamStreamState.Error)) {
            val msg = when (val s = streamState) {
                is PcCamStreamState.Expired -> s.message
                is PcCamStreamState.Error -> s.message
                else -> ""
            }
            Surface(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
                color = Color(0xEE0F172A),
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, Color(0x66F87171))
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        msg,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (streamState is PcCamStreamState.Error) {
                            Button(onClick = {
                                activeEndpoint?.let { ep ->
                                    streamer.connect(
                                        ep,
                                        if (is1080p) "1080p" else "720p",
                                        if (useFrontCamera) "front" else "back"
                                    )
                                }
                            }) {
                                Text("Reconnect")
                            }
                        }
                        OutlinedButton(onClick = { stopStreaming() }) {
                            Text("Scan New QR")
                        }
                    }
                }
            }
        }

        // Bottom Controls Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(Color(0xCC060B17))
                .padding(horizontal = 14.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isPairingMode) {
                FilledTonalButton(
                    onClick = { showManualPaste = !showManualPaste },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (showManualPaste) "Back to QR Scanner" else "Paste Pairing Link Manually")
                }
            } else {
                FilledTonalButton(
                    onClick = {
                        useFrontCamera = !useFrontCamera
                        torchOn = false
                        streamer.updateMeta(
                            if (is1080p) "1080p" else "720p",
                            if (useFrontCamera) "front" else "back"
                        )
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Cameraswitch, contentDescription = null, modifier = Modifier.size(18.dp))
                }

                FilledTonalButton(
                    onClick = {
                        is1080p = !is1080p
                        streamer.updateMeta(
                            if (is1080p) "1080p" else "720p",
                            if (useFrontCamera) "front" else "back"
                        )
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (is1080p) "1080p" else "720p", maxLines = 1)
                }

                FilledTonalButton(
                    onClick = {
                        if (hasFlashUnit) {
                            torchOn = !torchOn
                            boundCamera?.cameraControl?.enableTorch(torchOn)
                        }
                    },
                    enabled = hasFlashUnit && !useFrontCamera,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = if (torchOn) Icons.Rounded.FlashlightOn else Icons.Rounded.FlashlightOff,
                        contentDescription = "Torch",
                        modifier = Modifier.size(18.dp)
                    )
                }

                FilledTonalButton(
                    onClick = { dimScreen = true },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Bedtime, contentDescription = "Dim Screen", modifier = Modifier.size(18.dp))
                }

                Button(
                    onClick = { stopStreaming() },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Stop, contentDescription = "Disconnect", modifier = Modifier.size(18.dp))
                }
            }
        }

        // OLED Black Dim Screen Curtain (keeps phone cool & battery-safe while streaming)
        if (dimScreen && !isPairingMode) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .pointerInput(Unit) {
                        detectTapGestures(onDoubleTap = { dimScreen = false })
                    }
                    .clickable { dimScreen = false },
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "SmartCast PC Camera Active",
                        color = Color(0xFF334155),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Screen dimmed to keep phone cool · Tap anywhere to wake",
                        color = Color(0xFF1E293B),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusPill(state: PcCamStreamState, isPairing: Boolean) {
    val (dotColor, text) = when {
        isPairing -> Color(0xFF38BDF8) to "Scan QR"
        state is PcCamStreamState.Live -> Color(0xFF22C55E) to "Live · ${state.fps} fps"
        state is PcCamStreamState.Connecting -> Color(0xFFF59E0B) to "Connecting…"
        state is PcCamStreamState.Expired -> Color(0xFFEF4444) to "Expired"
        state is PcCamStreamState.Error -> Color(0xFFEF4444) to "Error"
        else -> Color(0xFF64748B) to "Idle"
    }
    Surface(
        color = Color(0xCC0F172A),
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, Color(0x33FFFFFF))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(text, color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
        }
    }
}
