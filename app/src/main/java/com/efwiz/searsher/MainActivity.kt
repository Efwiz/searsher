package com.efwiz.searsher

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Paint
import android.graphics.Typeface
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Range
import android.util.Size
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwitchCamera
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.efwiz.searsher.diagnostics.DiagnosticLog
import com.efwiz.searsher.tracking.AppSettings
import com.efwiz.searsher.tracking.HandFrame
import com.efwiz.searsher.tracking.HandLandmarkTopology
import com.efwiz.searsher.tracking.HandTrackingEngine
import com.efwiz.searsher.tracking.TrackedHand
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DiagnosticLog.initialize(this)
        setContent { SearsherApp() }
    }
}

@Composable
private fun SearsherTheme(settings: AppSettings, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val dark = when (settings.themeMode) {
        1 -> false
        2 -> true
        else -> systemDark
    }
    val scheme = if (settings.dynamicColors && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else if (dark) {
        darkColorScheme(
            primary = Color(0xFF80DEEA),
            secondary = Color(0xFFFFB74D),
            surface = Color(0xFF17151C),
            background = Color(0xFF111016)
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF006874),
            secondary = Color(0xFF8A5100),
            primaryContainer = Color(0xFFB2EBF2),
            background = Color(0xFFF6FAFB),
            surface = Color(0xFFFFFFFF)
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable
private fun SearsherApp() {
    val context = LocalContext.current
    val preferences = remember(context) {
        context.getSharedPreferences("searsher_hand_settings", Context.MODE_PRIVATE)
    }
    var settings by remember { mutableStateOf(AppSettings.load(preferences)) }
    LaunchedEffect(settings) { settings.save(preferences) }

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasPermission = granted }

    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    SearsherTheme(settings) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            if (hasPermission) {
                HandTrackerScreen(settings, onSettingsChange = { settings = it })
            } else {
                PermissionScreen { permissionLauncher.launch(Manifest.permission.CAMERA) }
            }
        }
    }
}

@Composable
private fun PermissionScreen(onRequestPermission: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Surface(
            modifier = Modifier.size(100.dp),
            shape = RoundedCornerShape(34.dp),
            color = MaterialTheme.colorScheme.primaryContainer
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Default.CameraAlt,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(46.dp)
                )
            }
        }
        Spacer(Modifier.height(24.dp))
        Text("Камера нужна для трекинга рук", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            "Распознавание выполняется локально на телефоне. Searsher не сохраняет кадры и не отправляет видео в сеть.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onRequestPermission) { Text("Разрешить камеру") }
    }
}

@Composable
private fun HandTrackerScreen(
    settings: AppSettings,
    onSettingsChange: (AppSettings) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiHandler = remember { Handler(Looper.getMainLooper()) }
    val currentSettings by rememberUpdatedState(settings)

    var selectedPage by remember { mutableStateOf(0) }
    var provider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    var isFrontCamera by remember { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var handFrame by remember { mutableStateOf<HandFrame?>(null) }
    var cameraFps by remember { mutableStateOf(0f) }
    var inferenceLatency by remember { mutableStateOf(0f) }
    var activeDelegate by remember { mutableStateOf("Запуск…") }
    var captureModeLabel by remember { mutableStateOf("Камера") }

    LaunchedEffect(context) {
        runCatching { awaitCameraProvider(context) }
            .onSuccess { provider = it }
            .onFailure {
                DiagnosticLog.recordError("camera_provider_init", it)
                cameraError = "Не удалось открыть CameraX: " + (it.localizedMessage ?: "ошибка")
            }
    }

    LaunchedEffect(
        provider,
        previewView,
        lifecycleOwner,
        isFrontCamera,
        settings.inputWidth,
        settings.inputHeight,
        settings.maxHands,
        settings.useGpu,
        settings.request60Fps,
        selectedPage
    ) {
        if (selectedPage != 0) return@LaunchedEffect
        val cameraProvider = provider ?: return@LaunchedEffect
        val view = previewView ?: return@LaunchedEffect
        val selector = if (isFrontCamera) {
            CameraSelector.DEFAULT_FRONT_CAMERA
        } else {
            CameraSelector.DEFAULT_BACK_CAMERA
        }

        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread({
                runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY) }
                runnable.run()
            }, "Searsher-HandAnalyzer").apply { priority = Thread.MAX_PRIORITY }
        }
        val previewBuilder = Preview.Builder()
        val analysisBuilder = ImageAnalysis.Builder()
            .setTargetResolution(Size(settings.inputWidth, settings.inputHeight))
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            // MediaPipe's Android image path requires RGBA_8888. HandTrackingEngine
            // repacks padded CameraX rows before creating its MPImage. 
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)

        val fpsRange = preferredFpsRange(context, isFrontCamera, settings.request60Fps)
        captureModeLabel = when {
            fpsRange == null -> "Auto FPS"
            fpsRange.upper >= 60 -> "60 FPS · запрос"
            else -> "30 FPS · запрос"
        }
        if (fpsRange != null) {
            Camera2Interop.Extender(previewBuilder).setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange
            )
            Camera2Interop.Extender(analysisBuilder).setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange
            )
        }

        val preview = previewBuilder.build()
        val analysis = analysisBuilder.build()
        view.scaleType = PreviewView.ScaleType.FILL_CENTER
        view.implementationMode = PreviewView.ImplementationMode.PERFORMANCE
        preview.setSurfaceProvider(view.surfaceProvider)

        var engine: HandTrackingEngine? = null
        var initializationFailed = false
        val active = AtomicBoolean(true)
        var fpsFrames = 0
        var fpsWindowStart = SystemClock.elapsedRealtime()
        var measuredCameraFps = 0f
        var lastDiagnosticNs = 0L
        var lastHandDiagnosticNs = 0L

        analysis.setAnalyzer(executor) { image ->
            val now = SystemClock.elapsedRealtime()
            val frameWidth = image.width
            val frameHeight = image.height
            fpsFrames++
            if (now - fpsWindowStart >= 1000L) {
                measuredCameraFps = fpsFrames * 1000f / (now - fpsWindowStart).toFloat()
                fpsFrames = 0
                fpsWindowStart = now
                val fpsSnapshot = measuredCameraFps
                uiHandler.post {
                    if (active.get()) cameraFps = fpsSnapshot
                }
            }

            if (initializationFailed) {
                image.close()
                return@setAnalyzer
            }

            try {
                if (engine == null) {
                    engine = HandTrackingEngine(
                        context = context.applicationContext,
                        maxHands = currentSettings.maxHands,
                        preferGpu = currentSettings.useGpu,
                        onResult = { frame ->
                            if (active.get()) {
                                val displayFrame = if (isFrontCamera) {
                                    frame.copy(hands = frame.hands.map { hand ->
                                        hand.copy(handedness = when (hand.handedness) {
                                            "Left" -> "Right"
                                            "Right" -> "Left"
                                            else -> hand.handedness
                                        })
                                    })
                                } else frame

                                val resultTimeNs = SystemClock.elapsedRealtimeNanos()
                                if (resultTimeNs - lastHandDiagnosticNs >= 1_000_000_000L) {
                                    lastHandDiagnosticNs = resultTimeNs
                                    val handSummary = displayFrame.hands.joinToString(";") { hand ->
                                        val coords = hand.landmarks.joinToString("|") { point ->
                                            String.format(Locale.US, "%.3f,%.3f,%.3f", point.x, point.y, point.z)
                                        }
                                        hand.handedness + ":" + coords
                                    }
                                    DiagnosticLog.record(
                                        "HAND_RESULT hands=${displayFrame.hands.size} latencyMs=" +
                                            String.format(Locale.US, "%.1f", displayFrame.latencyMs) +
                                            " landmarks=[$handSummary]"
                                    )
                                }

                                uiHandler.post {
                                    if (active.get()) {
                                        handFrame = displayFrame
                                        inferenceLatency = displayFrame.latencyMs
                                    }
                                }
                            }
                        },
                        onError = { error ->
                            DiagnosticLog.recordError("hand_analyzer", error)
                            uiHandler.post {
                                if (active.get()) cameraError =
                                    error.localizedMessage ?: "Ошибка анализа изображения"
                            }
                        }
                    )
                    val actualDelegate = engine?.delegateName ?: "CPU"
                    uiHandler.post {
                        if (active.get()) activeDelegate = actualDelegate
                    }
                }
                engine?.analyze(image)
            } catch (error: Throwable) {
                image.close()
                initializationFailed = true
                DiagnosticLog.recordError("hand_engine_create", error)
                uiHandler.post {
                    if (active.get()) cameraError =
                        error.localizedMessage ?: "Не удалось инициализировать трекер"
                }
            }

            if (now - lastDiagnosticNs >= 1_000_000_000L) {
                lastDiagnosticNs = now
                DiagnosticLog.record(
                    "CAMERA_FRAME facing=" + (if (isFrontCamera) "front" else "back") +
                        " resolution=" + frameWidth + "x" + frameHeight +
                        " fps=" + String.format(Locale.US, "%.1f", measuredCameraFps) +
                        " delegate=" + (engine?.delegateName ?: "initializing")
                )
            }
        }

        var bound = false
        try {
            cameraProvider.unbindAll()
            cameraProvider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
            bound = true
            cameraError = null
            handFrame = null
            DiagnosticLog.record(
                "CAMERA_BOUND facing=" + (if (isFrontCamera) "front" else "back") +
                    " requested=" + settings.inputWidth + "x" + settings.inputHeight +
                    " capture=" + captureModeLabel
            )
        } catch (error: Exception) {
            DiagnosticLog.recordError("camera_bind", error)
            cameraError = "Не удалось запустить камеру: " + (error.localizedMessage ?: "CameraX")
        }

        try {
            awaitCancellation()
        } finally {
            active.set(false)
            analysis.clearAnalyzer()
            if (bound) runCatching { cameraProvider.unbind(preview, analysis) }
            runCatching {
                executor.submit { engine?.close() }.get(2, TimeUnit.SECONDS)
            }
            executor.shutdownNow()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedPage == 0,
                    onClick = { selectedPage = 0 },
                    icon = { Icon(Icons.Default.CameraAlt, contentDescription = null) },
                    label = { Text("Камера") }
                )
                NavigationBarItem(
                    selected = selectedPage == 1,
                    onClick = { selectedPage = 1 },
                    icon = { Icon(Icons.Default.Tune, contentDescription = null) },
                    label = { Text("Настройки") }
                )
                NavigationBarItem(
                    selected = selectedPage == 2,
                    onClick = { selectedPage = 2 },
                    icon = { Icon(Icons.Default.AutoAwesome, contentDescription = null) },
                    label = { Text("M3E") }
                )
            }
        }
    ) { padding ->
        if (selectedPage == 0) {
            CameraPage(
                modifier = Modifier.padding(padding),
                previewView = previewView,
                onPreviewReady = { previewView = it },
                isFrontCamera = isFrontCamera,
                onFlipCamera = { isFrontCamera = !isFrontCamera },
                frame = handFrame,
                fps = cameraFps,
                latencyMs = inferenceLatency,
                delegateName = activeDelegate,
                captureModeLabel = captureModeLabel,
                cameraError = cameraError,
                settings = settings,
                onOpenSettings = { selectedPage = 1 }
            )
        } else if (selectedPage == 1) {
            SettingsPage(
                modifier = Modifier.padding(padding),
                settings = settings,
                onChange = onSettingsChange,
                onReset = { onSettingsChange(AppSettings()) },
                onExportDiagnostics = { DiagnosticLog.share(context) }
            )
        } else {
            M3EPlayground()
        }
    }
}

@Composable
private fun CameraPage(
    modifier: Modifier,
    previewView: PreviewView?,
    onPreviewReady: (PreviewView) -> Unit,
    isFrontCamera: Boolean,
    onFlipCamera: () -> Unit,
    frame: HandFrame?,
    fps: Float,
    latencyMs: Float,
    delegateName: String,
    captureModeLabel: String,
    cameraError: String?,
    settings: AppSettings,
    onOpenSettings: () -> Unit
) {
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(
                modifier = Modifier.size(46.dp),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("Searsher", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    "HAND · FINGER · PALM TRACKER",
                    style = MaterialTheme.typography.labelSmall,
                    letterSpacing = 0.8.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(50)) {
                Text(
                    captureModeLabel,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold
                )
            }
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Default.Settings, contentDescription = "Настройки")
            }
        }

        Box(
            modifier = Modifier.fillMaxWidth().aspectRatio(0.76f)
                .clip(RoundedCornerShape(28.dp))
                .background(Color(0xFF090B0E))
        ) {
            AndroidView(
                factory = { viewContext ->
                    PreviewView(viewContext).apply {
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                        implementationMode = PreviewView.ImplementationMode.PERFORMANCE
                        onPreviewReady(this)
                    }
                },
                update = { onPreviewReady(it) },
                modifier = Modifier.fillMaxSize()
            )
            if (frame != null) {
                HandOverlayCanvas(
                    frame = frame,
                    mirrorX = isFrontCamera,
                    settings = settings,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Surface(
                modifier = Modifier.align(Alignment.TopStart).padding(10.dp),
                color = Color.Black.copy(alpha = 0.48f),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    when {
                        cameraError != null -> "ОШИБКА"
                        frame == null -> "ОЖИДАНИЕ"
                        frame.hands.isEmpty() -> "РУКИ НЕ НАЙДЕНЫ"
                        else -> frame.hands.size.toString() + " HAND"
                    },
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold
                )
            }
            IconButton(
                onClick = onFlipCamera,
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)
                    .background(Color.Black.copy(alpha = 0.48f), RoundedCornerShape(50))
            ) {
                Icon(Icons.Default.SwitchCamera, contentDescription = "Сменить камеру", tint = Color.White)
            }
        }

        if (cameraError != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                shape = RoundedCornerShape(18.dp)
            ) {
                Text(
                    cameraError,
                    modifier = Modifier.padding(14.dp),
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        }

        if (settings.showStats) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                StatTile("TRACK FPS", String.format(Locale.US, "%.1f", fps), Modifier.weight(1f))
                StatTile("LATENCY", String.format(Locale.US, "%.1f ms", latencyMs), Modifier.weight(1f))
                StatTile("HANDS", (frame?.hands?.size ?: 0).toString(), Modifier.weight(1f))
            }
        }

        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("MediaPipe Hand Landmarker", modifier = Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    Text(
                        delegateName,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
                Text(
                    when {
                        frame == null -> "Подготовка модели и камеры…"
                        frame.hands.isEmpty() -> "Покажи ладонь целиком и держи её в пределах кадра"
                        else -> frame.hands.joinToString("  ·  ") {
                            it.handedness + " " + (it.confidence * 100).toInt() + "%"
                        }
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "21 точка на кисть · 5 кончиков пальцев · суставы и фаланги",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun HandOverlayCanvas(
    frame: HandFrame,
    mirrorX: Boolean,
    settings: AppSettings,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val imageWidth = frame.imageWidth.coerceAtLeast(1).toFloat()
        val imageHeight = frame.imageHeight.coerceAtLeast(1).toFloat()
        val scale = max(size.width / imageWidth, size.height / imageHeight)
        val renderedWidth = imageWidth * scale
        val renderedHeight = imageHeight * scale
        val offsetX = (size.width - renderedWidth) * 0.5f
        val offsetY = (size.height - renderedHeight) * 0.5f

        frame.hands.forEach { hand ->
            if (hand.landmarks.size < 21) return@forEach
            val handColor = if (hand.handedness.equals("Left", true)) {
                Color(0xFF80DEEA)
            } else {
                Color(0xFFFFC078)
            }
            val points = hand.landmarks.map { point ->
                val x = if (mirrorX) 1f - point.x else point.x
                Offset(offsetX + x * renderedWidth, offsetY + point.y * renderedHeight)
            }

            if (settings.showPalmArea) {
                val contour = HandLandmarkTopology.palmContour
                val palmPath = Path().apply {
                    moveTo(points[contour.first()].x, points[contour.first()].y)
                    contour.drop(1).forEach { index -> lineTo(points[index].x, points[index].y) }
                    close()
                }
                drawPath(palmPath, handColor.copy(alpha = 0.19f))
                drawPath(palmPath, handColor.copy(alpha = 0.85f), style = Stroke(width = 2.dp.toPx()))
            }

            if (settings.showSkeleton) {
                HandLandmarkTopology.connections.forEach { (start, end) ->
                    drawLine(
                        color = handColor,
                        start = points[start],
                        end = points[end],
                        strokeWidth = 2.8.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }

            if (settings.showLandmarks) {
                points.forEachIndexed { index, point ->
                    val isTip = index in HandLandmarkTopology.fingertips
                    drawCircle(
                        color = if (isTip) Color.White else handColor,
                        radius = if (isTip) 5.2.dp.toPx() else 3.2.dp.toPx(),
                        center = point
                    )
                    if (isTip) {
                        drawCircle(
                            color = handColor,
                            radius = 7.5.dp.toPx(),
                            center = point,
                            style = Stroke(width = 1.8.dp.toPx())
                        )
                    }
                }
            }

            val wrist = points[0]
            val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.WHITE
                textSize = 12.sp.toPx()
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setShadowLayer(4f, 0f, 1f, android.graphics.Color.BLACK)
            }
            val label = hand.handedness + " · " + (hand.confidence * 100).toInt() + "%"
            drawContext.canvas.nativeCanvas.drawText(label, wrist.x + 8.dp.toPx(), wrist.y - 8.dp.toPx(), labelPaint)
        }
    }
}

@Composable
private fun StatTile(title: String, value: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(17.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(title, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SettingsPage(
    modifier: Modifier,
    settings: AppSettings,
    onChange: (AppSettings) -> Unit,
    onReset: () -> Unit,
    onExportDiagnostics: () -> Unit
) {
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(13.dp)
    ) {
        Text("Настройки", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)

        SettingsCard(
            icon = { Icon(Icons.Default.Visibility, contentDescription = null) },
            title = "Трекинг рук",
            subtitle = "Количество кистей и ускорение"
        ) {
            Text("Максимум рук в кадре", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = settings.maxHands == 1,
                    onClick = { onChange(settings.copy(maxHands = 1)) },
                    label = { Text("1 · быстрее") }
                )
                FilterChip(
                    selected = settings.maxHands == 2,
                    onClick = { onChange(settings.copy(maxHands = 2)) },
                    label = { Text("2 руки") }
                )
            }
            SettingsSwitch(
                title = "GPU-ускорение",
                description = "Сначала пробует GPU delegate MediaPipe. Если он не запускается, автоматически используется CPU.",
                checked = settings.useGpu,
                onCheckedChange = { onChange(settings.copy(useGpu = it)) }
            )
            SettingsSwitch(
                title = "Запрашивать 60 FPS",
                description = "Просит камеру работать на 60 кадрах/с, если выбранный модуль это поддерживает. Фактический FPS показывается на экране.",
                checked = settings.request60Fps,
                onCheckedChange = { onChange(settings.copy(request60Fps = it)) }
            )
            Text("Разрешение входа камеры", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = settings.inputWidth == 320,
                    onClick = { onChange(settings.copy(inputWidth = 320, inputHeight = 240)) },
                    label = { Text("320 × 240 · легче") }
                )
                FilterChip(
                    selected = settings.inputWidth == 640,
                    onClick = { onChange(settings.copy(inputWidth = 640, inputHeight = 480)) },
                    label = { Text("640 × 480 · точнее") }
                )
            }
            Text(
                "Для максимальной скорости начни с 320 × 240 и одной руки. Для маленьких или далеко расположенных кистей выбери 640 × 480.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
        }

        SettingsCard(
            icon = { Icon(Icons.Default.Tune, contentDescription = null) },
            title = "Визуализация",
            subtitle = "Что рисовать поверх камеры"
        ) {
            SettingsSwitch(
                title = "Контур ладони",
                description = "Подсвечивает область основания кисти.",
                checked = settings.showPalmArea,
                onCheckedChange = { onChange(settings.copy(showPalmArea = it)) }
            )
            SettingsSwitch(
                title = "Скелет и фаланги",
                description = "Показывает кости-сегменты между суставными точками.",
                checked = settings.showSkeleton,
                onCheckedChange = { onChange(settings.copy(showSkeleton = it)) }
            )
            SettingsSwitch(
                title = "Суставы и кончики",
                description = "Отмечает все 21 landmarks и выделяет кончики пяти пальцев.",
                checked = settings.showLandmarks,
                onCheckedChange = { onChange(settings.copy(showLandmarks = it)) }
            )
            SettingsSwitch(
                title = "FPS и задержка",
                description = "Показывает реальную частоту кадров и время до результата модели.",
                checked = settings.showStats,
                onCheckedChange = { onChange(settings.copy(showStats = it)) }
            )
        }

        SettingsCard(
            icon = { Icon(Icons.Default.AutoAwesome, contentDescription = null) },
            title = "Внешний вид",
            subtitle = "Тема приложения"
        ) {
            SettingsSwitch(
                title = "Динамические цвета",
                description = "Использовать системную палитру Android 12+.",
                checked = settings.dynamicColors,
                onCheckedChange = { onChange(settings.copy(dynamicColors = it)) }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                FilterChip(selected = settings.themeMode == 0, onClick = { onChange(settings.copy(themeMode = 0)) }, label = { Text("Система") })
                FilterChip(selected = settings.themeMode == 1, onClick = { onChange(settings.copy(themeMode = 1)) }, label = { Text("Светлая") })
                FilterChip(selected = settings.themeMode == 2, onClick = { onChange(settings.copy(themeMode = 2)) }, label = { Text("Тёмная") })
            }
        }

        SettingsCard(
            icon = { Icon(Icons.Default.BugReport, contentDescription = null) },
            title = "Диагностика",
            subtitle = "Для разбора проблем с трекингом"
        ) {
            Text(
                "Лог содержит данные устройства, FPS камеры, задержку MediaPipe, выбранный делегат, количество рук и координаты landmarks. Кадры камеры не сохраняются.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            Button(
                onClick = onExportDiagnostics,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp)
            ) {
                Text("Экспортировать диагностический лог")
            }
        }

        Button(
            onClick = onReset,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
            )
        ) {
            Icon(Icons.Default.Refresh, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Сбросить настройки")
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun SettingsCard(
    icon: @Composable () -> Unit,
    title: String,
    subtitle: String,
    content: @Composable () -> Unit
) {
    Card(
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    modifier = Modifier.size(40.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Box(contentAlignment = Alignment.Center) { icon() }
                }
                Column {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            content()
        }
    }
}

@Composable
private fun SettingsSwitch(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(description, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun preferredFpsRange(
    context: Context,
    frontCamera: Boolean,
    request60Fps: Boolean
): Range<Int>? {
    val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    val expectedFacing = if (frontCamera) {
        CameraCharacteristics.LENS_FACING_FRONT
    } else {
        CameraCharacteristics.LENS_FACING_BACK
    }
    val cameraId = manager.cameraIdList.firstOrNull { id ->
        runCatching {
            manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == expectedFacing
        }.getOrDefault(false)
    } ?: return null

    val ranges = runCatching {
        manager.getCameraCharacteristics(cameraId)
            .get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
    }.getOrNull() ?: return null

    if (request60Fps) {
        return ranges.firstOrNull { it.lower == 60 && it.upper == 60 }
            ?: ranges.filter { it.lower <= 60 && it.upper >= 60 }.minByOrNull { it.upper - it.lower }
            ?: ranges.firstOrNull { it.lower == 30 && it.upper == 30 }
            ?: ranges.filter { it.lower <= 30 && it.upper >= 30 }.minByOrNull { it.upper - it.lower }
    }

    return ranges.firstOrNull { it.lower == 30 && it.upper == 30 }
        ?: ranges.filter { it.lower <= 30 && it.upper >= 30 }.minByOrNull { it.upper - it.lower }
}

private suspend fun awaitCameraProvider(context: Context): ProcessCameraProvider =
    suspendCancellableCoroutine { continuation ->
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            {
                try {
                    continuation.resume(future.get())
                } catch (error: Exception) {
                    continuation.resumeWithException(error)
                }
            },
            ContextCompat.getMainExecutor(context)
        )
        continuation.invokeOnCancellation { future.cancel(true) }
    }
