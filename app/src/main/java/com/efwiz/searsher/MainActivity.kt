package com.efwiz.searsher

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Process as AndroidProcess
import android.os.Looper
import android.os.SystemClock
import android.util.Range
import android.util.Size
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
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
import androidx.compose.material3.Slider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as ComposeSize
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.efwiz.searsher.camera.CameraLensOption
import com.efwiz.searsher.camera.discoverCameraLenses
import com.efwiz.searsher.camera.availableAnalysisResolutions
import com.efwiz.searsher.diagnostics.DiagnosticLog
import com.efwiz.searsher.tracking.AnalysisSnapshot
import com.efwiz.searsher.tracking.AppSettings
import com.efwiz.searsher.tracking.ColorTrackingEngine
import com.efwiz.searsher.tracking.TrackResult
import com.efwiz.searsher.tracking.TrackSeed
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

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
            primary = Color(0xFFD0BCFF),
            secondary = Color(0xFF80D8CB),
            surface = Color(0xFF17151C),
            background = Color(0xFF111016)
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF6750A4),
            secondary = Color(0xFF006B60),
            primaryContainer = Color(0xFFEADDFF),
            background = Color(0xFFF7F5FA),
            surface = Color(0xFFFFFBFF)
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable
private fun SearsherApp() {
    val context = LocalContext.current
    val preferences = remember(context) {
        context.getSharedPreferences("searsher_settings", Context.MODE_PRIVATE)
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
                CameraTrackerScreen(
                    settings = settings,
                    onSettingsChange = { settings = it }
                )
            } else {
                PermissionScreen {
                    permissionLauncher.launch(Manifest.permission.CAMERA)
                }
            }
        }
    }
}

@Composable
private fun PermissionScreen(onRequestPermission: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(28.dp),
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
        Text("Камера нужна для трекинга", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            "Изображение обрабатывается локально на телефоне. Searsher не записывает видео и не отправляет кадры в сеть.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onRequestPermission) { Text("Разрешить камеру") }
    }
}

@OptIn(ExperimentalCamera2Interop::class)
@Composable
private fun CameraTrackerScreen(
    settings: AppSettings,
    onSettingsChange: (AppSettings) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val engine = remember { ColorTrackingEngine() }
    val uiHandler = remember { Handler(Looper.getMainLooper()) }
    val currentSettings by rememberUpdatedState(settings)

    var selectedPage by remember { mutableStateOf(0) }
    var provider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    var facing by remember { mutableStateOf(CameraSelector.LENS_FACING_BACK) }
    var lensOptions by remember { mutableStateOf<List<CameraLensOption>>(emptyList()) }
    var selectedLens by remember { mutableStateOf<CameraLensOption?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var analysisResolutions by remember { mutableStateOf<List<Size>>(listOf(Size(640, 480))) }
    var captureModeLabel by remember { mutableStateOf("30 FPS") }
    var targets by remember { mutableStateOf<List<TrackSeed>>(emptyList()) }
    var results by remember { mutableStateOf<List<TrackResult>>(emptyList()) }
    var currentFps by remember { mutableStateOf(0f) }
    var processingMs by remember { mutableStateOf(0f) }
    var hint by remember { mutableStateOf("Коснись цвета на изображении, чтобы добавить цель") }

    LaunchedEffect(context) {
        runCatching { awaitCameraProvider(context) }
            .onSuccess { provider = it }
            .onFailure {
                DiagnosticLog.recordError("camera_provider_init", it)
                cameraError = "Не удалось открыть CameraX: ${it.localizedMessage ?: "ошибка"}"
            }
    }

    LaunchedEffect(provider, facing) {
        val cameraProvider = provider ?: return@LaunchedEffect
        val discovered = runCatching {
            discoverCameraLenses(context, cameraProvider, facing)
        }.getOrElse { emptyList() }
        lensOptions = discovered
        selectedLens = discovered.firstOrNull()
        cameraError = if (discovered.isEmpty()) {
            if (facing == CameraSelector.LENS_FACING_FRONT) "Фронтальная камера не найдена"
            else "Задняя камера не найдена"
        } else null
    }

    LaunchedEffect(provider, selectedLens) {
        val lens = selectedLens ?: return@LaunchedEffect
        val available = runCatching { availableAnalysisResolutions(context, lens) }
            .getOrDefault(emptyList())
        analysisResolutions = available.ifEmpty { listOf(Size(640, 480)) }

        val currentIsAvailable = analysisResolutions.any {
            it.width == settings.analysisWidth && it.height == settings.analysisHeight
        }
        if (!currentIsAvailable) {
            val fallback = analysisResolutions.minByOrNull {
                kotlin.math.abs(it.width * it.height - 640 * 480)
            }
            if (fallback != null) {
                onSettingsChange(settings.copy(
                    analysisWidth = fallback.width,
                    analysisHeight = fallback.height
                ))
            }
        }
    }

    LaunchedEffect(
        provider,
        previewView,
        selectedLens,
        lifecycleOwner,
        settings.analysisWidth,
        settings.analysisHeight,
        settings.experimental60Fps,
        settings.motionBlurAssist
    ) {
        val cameraProvider = provider ?: return@LaunchedEffect
        val view = previewView ?: return@LaunchedEffect
        val lens = selectedLens ?: return@LaunchedEffect

        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread({
                runCatching { AndroidProcess.setThreadPriority(AndroidProcess.THREAD_PRIORITY_DISPLAY) }
                runnable.run()
            }, "Searsher-Analyzer").apply { priority = Thread.MAX_PRIORITY }
        }
        val previewBuilder = Preview.Builder()
        val analysisBuilder = ImageAnalysis.Builder()
            .setTargetResolution(Size(settings.analysisWidth, settings.analysisHeight))
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)

        if (lens.physicalCameraId != null) {
            Camera2Interop.Extender(previewBuilder).setPhysicalCameraId(lens.physicalCameraId)
            Camera2Interop.Extender(analysisBuilder).setPhysicalCameraId(lens.physicalCameraId)
        }

        val fpsRange = preferredFpsRange(context, lens, settings.experimental60Fps)
        captureModeLabel = when {
            !settings.experimental60Fps -> "30 FPS"
            fpsRange == null -> "60 FPS недоступны"
            fpsRange.upper >= 60 -> if (fpsRange.lower == 60) "60 FPS · fixed" else "60 FPS · range"
            else -> "60 недоступны · 30 FPS"
        }
        val exposureCompensation = if (settings.motionBlurAssist) {
            reducedMotionBlurExposureCompensation(context, lens)
        } else null
        if (fpsRange != null) {
            Camera2Interop.Extender(previewBuilder).setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
                fpsRange
            )
            Camera2Interop.Extender(analysisBuilder).setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
                fpsRange
            )
        }
        if (exposureCompensation != null && exposureCompensation != 0) {
            Camera2Interop.Extender(previewBuilder).setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,
                exposureCompensation
            )
            Camera2Interop.Extender(analysisBuilder).setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,
                exposureCompensation
            )
        }

        val preview = previewBuilder.build()
        val analysis = analysisBuilder.build()
        view.scaleType = PreviewView.ScaleType.FILL_CENTER
        view.implementationMode = PreviewView.ImplementationMode.PERFORMANCE
        preview.setSurfaceProvider(view.surfaceProvider)

        var lastUiPostNs = 0L
        var lastDiagnosticPostNs = 0L
        analysis.setAnalyzer(executor) { image ->
            try {
                val snapshot: AnalysisSnapshot = engine.analyze(
                    image = image,
                    mirrorX = lens.facing == CameraSelector.LENS_FACING_FRONT,
                    config = currentSettings.trackerConfig()
                )
                val nowNs = SystemClock.elapsedRealtimeNanos()
                if (nowNs - lastDiagnosticPostNs >= 1_000_000_000L) {
                    lastDiagnosticPostNs = nowNs
                    val targetSummary = snapshot.results.joinToString(separator = ";") { result ->
                        "${result.id}:visible=${result.visible},x=${"%.3f".format(Locale.US, result.centerX)},y=${"%.3f".format(Locale.US, result.centerY)},confidence=${"%.2f".format(Locale.US, result.confidence)}"
                    }
                    DiagnosticLog.record(
                        "FRAME camera=${lens.key} input=${image.width}x${image.height} requested=${currentSettings.analysisWidth}x${currentSettings.analysisHeight} processingScale=${currentSettings.processingScale} quality=${currentSettings.quality} gpuEnabled=${currentSettings.gpuTracking} fps=${"%.1f".format(Locale.US, snapshot.fps)} processingMs=${"%.2f".format(Locale.US, snapshot.processingMs)} backend=${engine.backendInfo} targets=[${targetSummary}]"
                    )
                }
                // Publish overlay states at 30 or 60 Hz; analysis continues for every available camera frame.
                val overlayIntervalNs = if (currentSettings.experimental60Fps) 16_666_667L else 33_333_333L
                if (nowNs - lastUiPostNs >= overlayIntervalNs) {
                    lastUiPostNs = nowNs
                    uiHandler.post {
                        results = snapshot.results
                        currentFps = snapshot.fps
                        processingMs = snapshot.processingMs
                    }
                }
            } catch (error: Exception) {
                DiagnosticLog.recordError("image_analyzer", error)
                // Keep the pipeline alive when an individual vendor frame is malformed.
            } finally {
                image.close()
            }
        }

        var bound = false
        try {
            cameraProvider.unbindAll()
            val camera = cameraProvider.bindToLifecycle(
                lifecycleOwner,
                lens.selector,
                preview,
                analysis
            )
            bound = true
            lens.zoomRatio?.let { ratio ->
                runCatching { camera.cameraControl.setZoomRatio(ratio) }
            }
            cameraError = null
            DiagnosticLog.record("CAMERA_BOUND lens=${lens.key} capture=${captureModeLabel} input=${settings.analysisWidth}x${settings.analysisHeight} processingScale=${settings.processingScale}")
        } catch (error: Exception) {
            DiagnosticLog.recordError("camera_bind lens=${lens.key}", error)
            cameraError = "Не удалось запустить этот модуль: ${error.localizedMessage ?: "CameraX"}"
        }

        try {
            awaitCancellation()
        } finally {
            analysis.clearAnalyzer()
            if (bound) runCatching { cameraProvider.unbind(preview, analysis) }
            executor.shutdownNow()
        }
    }

    fun addTargetAt(x: Float, y: Float) {
        if (targets.size >= 12) {
            hint = "Достигнут лимит · можно отслеживать до 12 цветов"
            return
        }
        val halfSize = 0.025f
        val left = (x - halfSize).coerceIn(0f, 1f)
        val top = (y - halfSize).coerceIn(0f, 1f)
        val right = (x + halfSize).coerceIn(0f, 1f)
        val bottom = (y + halfSize).coerceIn(0f, 1f)
        val sample = engine.sampleRegion(left, top, right, bottom)
        if (sample == null) {
            DiagnosticLog.record("TARGET_ADD_FAILED type=tap reason=no_current_frame x=$x y=$y")
            hint = "Подожди первый кадр камеры и нажми ещё раз"
            return
        }
        val sampled = sample.colorArgb
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(sampled, hsv)
        val seed = TrackSeed(
            id = SystemClock.elapsedRealtimeNanos(),
            name = "Цвет ${targets.size + 1}",
            colorArgb = sampled,
            hue = hsv[0],
            saturation = hsv[1],
            value = hsv[2],
            startX = x.coerceIn(0f, 1f),
            startY = y.coerceIn(0f, 1f),
            regionWidth = (right - left).coerceAtLeast(0.01f),
            regionHeight = (bottom - top).coerceAtLeast(0.01f),
            patchSignature = sample.signature
        )
        targets = targets + seed
        engine.setTargets(targets)
        DiagnosticLog.record("TARGET_ADDED type=tap id=${seed.id} x=$x y=$y color=#${Integer.toHexString(sampled)} patch=${seed.regionWidth}x${seed.regionHeight}")
        hint = "${seed.name} добавлен · отслеживаю небольшой фрагмент вокруг точки"
    }

    fun addTargetInRegion(left: Float, top: Float, right: Float, bottom: Float) {
        if (targets.size >= 12) {
            hint = "Достигнут лимит · можно отслеживать до 12 целей"
            return
        }
        val sample = engine.sampleRegion(left, top, right, bottom)
        if (sample == null) {
            DiagnosticLog.record("TARGET_ADD_FAILED type=region reason=invalid_or_no_frame rect=$left,$top,$right,$bottom")
            hint = "Выдели область чуть крупнее и попробуй ещё раз"
            return
        }
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(sample.colorArgb, hsv)
        val seed = TrackSeed(
            id = SystemClock.elapsedRealtimeNanos(),
            name = "Область ${targets.size + 1}",
            colorArgb = sample.colorArgb,
            hue = hsv[0],
            saturation = hsv[1],
            value = hsv[2],
            startX = ((left + right) * 0.5f).coerceIn(0f, 1f),
            startY = ((top + bottom) * 0.5f).coerceIn(0f, 1f),
            regionWidth = (right - left).coerceIn(0.01f, 1f),
            regionHeight = (bottom - top).coerceIn(0.01f, 1f),
            patchSignature = sample.signature
        )
        targets = targets + seed
        engine.setTargets(targets)
        DiagnosticLog.record("TARGET_ADDED type=region id=${seed.id} rect=$left,$top,$right,$bottom color=#${Integer.toHexString(sample.colorArgb)} patch=${seed.regionWidth}x${seed.regionHeight}")
        hint = "${seed.name} добавлена · отслеживаю весь выбранный фрагмент"
    }

    fun removeTarget(id: Long) {
        DiagnosticLog.record("TARGET_REMOVED id=$id")
        targets = targets.filterNot { it.id == id }
        engine.setTargets(targets)
        results = results.filterNot { it.id == id }
        hint = "Цвет удалён"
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
            }
        }
    ) { padding ->
        if (selectedPage == 0) {
            CameraPage(
                modifier = Modifier.padding(padding),
                facing = facing,
                lensOptions = lensOptions,
                selectedLens = selectedLens,
                cameraError = cameraError,
                targetCount = targets.size,
                targets = targets,
                results = results,
                fps = currentFps,
                processingMs = processingMs,
                captureModeLabel = captureModeLabel,
                backendInfo = if (settings.gpuTracking && engine.gpuAvailable) engine.backendInfo else engine.cpuBackendInfo,
                settings = settings,
                hint = hint,
                onFacingChange = { facing = it },
                onLensSelected = { selectedLens = it },
                onFlipCamera = {
                    facing = if (facing == CameraSelector.LENS_FACING_BACK) {
                        CameraSelector.LENS_FACING_FRONT
                    } else CameraSelector.LENS_FACING_BACK
                },
                onPreviewReady = { previewView = it },
                onTap = { x, y -> addTargetAt(x, y) },
                onSelectRegion = { left, top, right, bottom ->
                    addTargetInRegion(left, top, right, bottom)
                },
                onRemove = { removeTarget(it) },
                onClear = {
                    targets = emptyList()
                    engine.setTargets(emptyList())
                    results = emptyList()
                    hint = "Все цвета очищены"
                },
                onOpenSettings = { selectedPage = 1 }
            )
        } else {
            SettingsPage(
                modifier = Modifier.padding(padding),
                settings = settings,
                analysisResolutions = analysisResolutions,
                onChange = onSettingsChange,
                onReset = { onSettingsChange(AppSettings()) },
                onExportDiagnostics = { DiagnosticLog.share(context) }
            )
        }
    }
}

@Composable
private fun CameraPage(
    modifier: Modifier,
    facing: Int,
    lensOptions: List<CameraLensOption>,
    selectedLens: CameraLensOption?,
    cameraError: String?,
    targetCount: Int,
    targets: List<TrackSeed>,
    results: List<TrackResult>,
    fps: Float,
    processingMs: Float,
    captureModeLabel: String,
    backendInfo: String,
    settings: AppSettings,
    hint: String,
    onFacingChange: (Int) -> Unit,
    onLensSelected: (CameraLensOption) -> Unit,
    onFlipCamera: () -> Unit,
    onPreviewReady: (PreviewView) -> Unit,
    onTap: (Float, Float) -> Unit,
    onSelectRegion: (Float, Float, Float, Float) -> Unit,
    onRemove: (Long) -> Unit,
    onClear: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnSelectRegion by rememberUpdatedState(onSelectRegion)
    var selectionStart by remember { mutableStateOf<Offset?>(null) }
    var selectionEnd by remember { mutableStateOf<Offset?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                modifier = Modifier.size(48.dp),
                shape = RoundedCornerShape(17.dp),
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(25.dp)
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("Searsher", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    "LIVE COLOR TRACKER",
                    style = MaterialTheme.typography.labelSmall,
                    letterSpacing = 1.2.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(50)
            ) {
                Text(
                    captureModeLabel,
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    style = MaterialTheme.typography.labelMedium
                )
            }
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Default.Settings, contentDescription = "Настройки")
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.76f)
                .clip(RoundedCornerShape(32.dp))
                .background(Color(0xFF17151C))
                .pointerInput(Unit) {
                    val previewSize = size
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var end = down.position
                        var dragged = false
                        var pressed = true
                        while (pressed) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null) {
                                pressed = false
                            } else {
                                end = change.position
                                if ((end - down.position).getDistance() > viewConfiguration.touchSlop) {
                                    dragged = true
                                    selectionStart = down.position
                                    selectionEnd = end
                                    change.consume()
                                }
                                pressed = change.pressed
                            }
                        }

                        if (previewSize.width > 0 && previewSize.height > 0) {
                            if (dragged) {
                                val left = (minOf(down.position.x, end.x) / previewSize.width).coerceIn(0f, 1f)
                                val top = (minOf(down.position.y, end.y) / previewSize.height).coerceIn(0f, 1f)
                                val right = (maxOf(down.position.x, end.x) / previewSize.width).coerceIn(0f, 1f)
                                val bottom = (maxOf(down.position.y, end.y) / previewSize.height).coerceIn(0f, 1f)
                                selectionStart = null
                                selectionEnd = null
                                if (right - left >= 0.045f && bottom - top >= 0.045f) {
                                    currentOnSelectRegion(left, top, right, bottom)
                                } else {
                                    currentOnTap(
                                        (end.x / previewSize.width).coerceIn(0f, 1f),
                                        (end.y / previewSize.height).coerceIn(0f, 1f)
                                    )
                                }
                            } else {
                                currentOnTap(
                                    (down.position.x / previewSize.width).coerceIn(0f, 1f),
                                    (down.position.y / previewSize.height).coerceIn(0f, 1f)
                                )
                            }
                        }
                    }
                }
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { viewContext ->
                    PreviewView(viewContext).apply {
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                        implementationMode = PreviewView.ImplementationMode.PERFORMANCE
                        onPreviewReady(this)
                    }
                },
                update = { onPreviewReady(it) }
            )

            Canvas(Modifier.fillMaxSize()) {
                val dragStart = selectionStart
                val dragEnd = selectionEnd
                if (dragStart != null && dragEnd != null) {
                    val left = minOf(dragStart.x, dragEnd.x)
                    val top = minOf(dragStart.y, dragEnd.y)
                    val width = kotlin.math.abs(dragEnd.x - dragStart.x)
                    val height = kotlin.math.abs(dragEnd.y - dragStart.y)
                    drawRect(
                        color = Color(0xFF36BFD5).copy(alpha = 0.14f),
                        topLeft = Offset(left, top),
                        size = ComposeSize(width, height)
                    )
                    drawRect(
                        color = Color(0xFF36BFD5),
                        topLeft = Offset(left, top),
                        size = ComposeSize(width, height),
                        style = Stroke(width = 2.5.dp.toPx())
                    )
                }

                targets.forEach { seed ->
                    val result = results.firstOrNull { it.id == seed.id } ?: return@forEach
                    if (!result.visible) return@forEach
                    val tint = Color(seed.colorArgb)
                    if (settings.showBoxes) {
                        drawRoundRect(
                            color = tint,
                            topLeft = Offset(result.left * size.width, result.top * size.height),
                            size = ComposeSize(
                                ((result.right - result.left) * size.width).coerceAtLeast(1f),
                                ((result.bottom - result.top) * size.height).coerceAtLeast(1f)
                            ),
                            cornerRadius = CornerRadius(14.dp.toPx()),
                            style = Stroke(width = 2.5.dp.toPx())
                        )
                    }
                    drawCircle(
                        color = tint,
                        radius = 8.dp.toPx(),
                        center = Offset(result.centerX * size.width, result.centerY * size.height)
                    )
                    drawCircle(
                        color = Color.White,
                        radius = 2.5.dp.toPx(),
                        center = Offset(result.centerX * size.width, result.centerY * size.height)
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(14.dp),
                color = Color.Black.copy(alpha = 0.52f),
                shape = RoundedCornerShape(50)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(Color(0xFF64D99A)))
                    Text("LIVE", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp, letterSpacing = 1.sp)
                }
            }

            if (targets.isEmpty()) {
                Surface(
                    modifier = Modifier.align(Alignment.BottomCenter).padding(14.dp),
                    color = Color.Black.copy(alpha = 0.58f),
                    shape = RoundedCornerShape(50)
                ) {
                    Text(
                        "Нажми — точка · протяни — выделить объект или грань",
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 15.dp, vertical = 10.dp),
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }

            if (cameraError != null) {
                Surface(
                    modifier = Modifier.align(Alignment.Center).padding(20.dp),
                    color = Color(0xFF302B35).copy(alpha = 0.94f),
                    shape = RoundedCornerShape(22.dp)
                ) {
                    Text(
                        cameraError,
                        modifier = Modifier.padding(16.dp),
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }

        if (settings.showStats) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                MetricCard(
                    modifier = Modifier.weight(1f),
                    label = "Частота",
                    value = if (fps > 0f) String.format(Locale.US, "%.1f FPS", fps) else "ожидание",
                    icon = { Icon(Icons.Default.Speed, contentDescription = null) }
                )
                MetricCard(
                    modifier = Modifier.weight(1f),
                    label = "Обработка кадра",
                    value = String.format(Locale.US, "%.1f мс", processingMs),
                    icon = { Icon(Icons.Default.Visibility, contentDescription = null) }
                )
                MetricCard(
                    modifier = Modifier.weight(1f),
                    label = "Цели",
                    value = "$targetCount / 12",
                    icon = { Icon(Icons.Default.Palette, contentDescription = null) }
                )
            }
        }

        Text(
            "Обработчик: $backendInfo",
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(hint, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)

        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("Камера", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = facing == CameraSelector.LENS_FACING_BACK,
                    onClick = { onFacingChange(CameraSelector.LENS_FACING_BACK) },
                    label = { Text("Задняя") }
                )
                FilterChip(
                    selected = facing == CameraSelector.LENS_FACING_FRONT,
                    onClick = { onFacingChange(CameraSelector.LENS_FACING_FRONT) },
                    label = { Text("Передняя") }
                )
                IconButton(onClick = onFlipCamera) {
                    Icon(Icons.Default.SwitchCamera, contentDescription = "Переключить камеру")
                }
            }
            Text("Физический объектив", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                lensOptions.forEach { lens ->
                    FilterChip(
                        selected = selectedLens?.key == lens.key,
                        onClick = { onLensSelected(lens) },
                        label = { Text(lens.label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    )
                }
            }
            if (facing == CameraSelector.LENS_FACING_BACK && lensOptions.none { it.label.contains("Ультраширик") }) {
                Text(
                    "HyperOS не раскрыла отдельный ультраширокий модуль через Camera2. Searsher ищет и физические камеры, и диапазон зума логической камеры.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Отслеживаемые цвета", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("До 12 цветовых целей одновременно", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (targets.isNotEmpty()) {
                IconButton(onClick = onClear) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = "Очистить все")
                }
            }
        }

        if (targets.isEmpty()) {
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(17.dp),
                    horizontalArrangement = Arrangement.spacedBy(13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        modifier = Modifier.size(44.dp),
                        shape = RoundedCornerShape(15.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    Column {
                        Text("Добавь первую цель", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Коснись цвета в окне камеры. Трекер будет искать его рядом с исходной точкой.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            targets.forEach { seed ->
                val result = results.firstOrNull { it.id == seed.id }
                Card(
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(Color(seed.colorArgb))
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(seed.name, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${hexColor(seed.colorArgb)} · ${if (result?.visible == true) "найден" else "поиск"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (result?.visible == true) {
                            Text(
                                "${(result.confidence * 100).toInt()}%",
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        IconButton(onClick = { onRemove(seed.id) }) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = "Удалить цвет")
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun MetricCard(
    modifier: Modifier = Modifier,
    label: String,
    value: String,
    icon: @Composable () -> Unit
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier.padding(11.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                icon()
                Spacer(Modifier.width(5.dp))
                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

@Composable
private fun SettingsPage(
    modifier: Modifier,
    settings: AppSettings,
    analysisResolutions: List<Size>,
    onChange: (AppSettings) -> Unit,
    onReset: () -> Unit,
    onExportDiagnostics: () -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Настройки", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text(
                "Точная настройка трекинга и производительности",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium
            )
        }

        SettingsCard(
            icon = { Icon(Icons.Default.Speed, contentDescription = null) },
            title = "Производительность",
            subtitle = if (settings.experimental60Fps) "Экспериментальный запрос 60 FPS" else "30 FPS · стандартный профиль"
        ) {
            SettingsSwitch(
                title = "Экспериментальный профиль 60 FPS",
                description = "Запрашивает у камеры 60 кадров/с и обновляет рамки с интервалом до 16,7 мс. Требует поддержки сенсора и комбинации разрешения.",
                checked = settings.experimental60Fps,
                onCheckedChange = { onChange(settings.copy(experimental60Fps = it)) }
            )
            Text(
                "Разрешение входного потока",
                fontWeight = FontWeight.SemiBold
            )
            Text(
                "По умолчанию 640 × 480. В режиме «Максимум» используется адаптивная детализация: приложение старается держать обработку в пределах 30 мс на кадр.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                analysisResolutions.forEach { resolution ->
                    val selected = settings.analysisWidth == resolution.width &&
                        settings.analysisHeight == resolution.height
                    FilterChip(
                        selected = selected,
                        onClick = {
                            onChange(settings.copy(
                                analysisWidth = resolution.width,
                                analysisHeight = resolution.height
                            ))
                        },
                        label = {
                            Text(resolutionLabel(resolution))
                        }
                    )
                }
            }
            SettingsSwitch(
                title = "GPU compute · OpenGL ES 3.1",
                description = "Сравнивать целые области на графическом процессоре. При отсутствии поддержки используется C++ CPU.",
                checked = settings.gpuTracking,
                onCheckedChange = { onChange(settings.copy(gpuTracking = it)) }
            )
            Text("Разрешение обработки", fontWeight = FontWeight.SemiBold)
            Text(
                "Уменьшает изображение до анализа. Низкие режимы экономят вычисления: 320×240, 160×120 и 80×60 при входе 640×480.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                listOf(1, 2, 4, 8).forEach { scale ->
                    FilterChip(
                        selected = settings.processingScale == scale,
                        onClick = { onChange(settings.copy(processingScale = scale)) },
                        label = {
                            Text(processingScaleLabel(settings.analysisWidth, settings.analysisHeight, scale))
                        }
                    )
                }
            }
            SettingsSwitch(
                title = "Помощь при быстром движении",
                description = "Прогнозирует положение цели и временно расширяет допуск цвета при быстром движении и смазе. Камера слегка уменьшает экспозицию, если это поддерживается.",
                checked = settings.motionBlurAssist,
                onCheckedChange = { onChange(settings.copy(motionBlurAssist = it)) }
            )
            Text("Детализация обработки", fontWeight = FontWeight.SemiBold)
            Text(
                when (settings.quality) {
                    0 -> "Быстро · меньше вычислений, крупнее пиксели"
                    1 -> "Сбалансировано · средняя нагрузка"
                    else -> "Максимум · полная детализация с автоадаптацией"
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                FilterChip(
                    selected = settings.quality == 0,
                    onClick = { onChange(settings.copy(quality = 0)) },
                    label = { Text("Быстро") }
                )
                FilterChip(
                    selected = settings.quality == 1,
                    onClick = { onChange(settings.copy(quality = 1)) },
                    label = { Text("Баланс") }
                )
                FilterChip(
                    selected = settings.quality == 2,
                    onClick = { onChange(settings.copy(quality = 2)) },
                    label = { Text("Максимум") }
                )
            }
            Text(
                "В режиме «Максимум» анализатор начинает с полной детализации и автоматически меняет шаг выборки, чтобы удерживать обработку около бюджета 30 FPS. Камера и система Android сохраняют собственные ограничения частоты и температуры.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        SettingsCard(
            icon = { Icon(Icons.Default.Palette, contentDescription = null) },
            title = "Точность цвета",
            subtitle = "Отсекаем похожие, но не те оттенки"
        ) {
            SettingSlider(
                title = "Допуск оттенка",
                valueText = "${settings.hueTolerance.toInt()}°",
                description = "Насколько может отличаться сам цветовой тон. Меньше — строже.",
                value = settings.hueTolerance,
                range = 2f..35f,
                onValueChange = { onChange(settings.copy(hueTolerance = it)) }
            )
            SettingSlider(
                title = "Допуск насыщенности",
                valueText = String.format(Locale.US, "%.2f", settings.saturationTolerance),
                description = "Помогает не путать яркий цвет с бледным или сероватым.",
                value = settings.saturationTolerance,
                range = 0.03f..0.50f,
                onValueChange = { onChange(settings.copy(saturationTolerance = it)) }
            )
            SettingSlider(
                title = "Погрешность освещения",
                valueText = String.format(Locale.US, "%.2f EV", settings.lightingToleranceEv),
                description = "Разрешённое изменение яркости при той же цветовой цели. Увеличь, если объект уходит в тень.",
                value = settings.lightingToleranceEv,
                range = 0f..1.8f,
                onValueChange = { onChange(settings.copy(lightingToleranceEv = it)) }
            )
            SettingSlider(
                title = "Минимальный размер области",
                valueText = String.format(Locale.US, "%.3f%%", settings.minRegionPercent),
                description = "Отбрасывает маленькие цветовые пятна и шум.",
                value = settings.minRegionPercent,
                range = 0.005f..0.20f,
                onValueChange = { onChange(settings.copy(minRegionPercent = it)) }
            )
        }

        SettingsCard(
            icon = { Icon(Icons.Default.Visibility, contentDescription = null) },
            title = "Плавность и поиск",
            subtitle = "Как вести рамку и находить потерянный объект"
        ) {
            SettingSlider(
                title = "Сглаживание движения",
                valueText = "${(settings.smoothing * 100).toInt()}%",
                description = "Больше — плавнее, но с небольшим запаздыванием.",
                value = settings.smoothing,
                range = 0f..0.90f,
                onValueChange = { onChange(settings.copy(smoothing = it)) }
            )
            SettingSlider(
                title = "Радиус поиска",
                valueText = "${(settings.searchRadius * 100).toInt()}%",
                description = "Размер области рядом с прошлой позицией, где ищется тот же цвет.",
                value = settings.searchRadius,
                range = 0.08f..0.50f,
                onValueChange = { onChange(settings.copy(searchRadius = it)) }
            )
            SettingsSwitch(
                title = "Автопоиск при потере",
                description = "После нескольких неудачных кадров повторно ищет цвет по всему изображению.",
                checked = settings.autoReacquire,
                onCheckedChange = { onChange(settings.copy(autoReacquire = it)) }
            )
            SettingsSwitch(
                title = "Показывать рамки",
                description = "Рисовать контур области вместе с центральной меткой.",
                checked = settings.showBoxes,
                onCheckedChange = { onChange(settings.copy(showBoxes = it)) }
            )
            SettingsSwitch(
                title = "Показывать FPS и время анализа",
                description = "Выводить фактическую частоту поступающих кадров и длительность обработки.",
                checked = settings.showStats,
                onCheckedChange = { onChange(settings.copy(showStats = it)) }
            )
        }

        SettingsCard(
            icon = { Icon(Icons.Default.AutoAwesome, contentDescription = null) },
            title = "Внешний вид",
            subtitle = "Динамическая палитра и оформление"
        ) {
            SettingsSwitch(
                title = "Цвета обоев · Tonal Spot",
                description = "Использовать системную палитру Android 12+ и цвета обоев телефона.",
                checked = settings.dynamicColors,
                onCheckedChange = { onChange(settings.copy(dynamicColors = it)) }
            )
            Text("Тема приложения", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                FilterChip(selected = settings.themeMode == 0, onClick = { onChange(settings.copy(themeMode = 0)) }, label = { Text("Система") })
                FilterChip(selected = settings.themeMode == 1, onClick = { onChange(settings.copy(themeMode = 1)) }, label = { Text("Светлая") })
                FilterChip(selected = settings.themeMode == 2, onClick = { onChange(settings.copy(themeMode = 2)) }, label = { Text("Тёмная") })
            }
        }

        SettingsCard(
            icon = { Icon(Icons.Default.BugReport, contentDescription = null) },
            title = "Диагностика",
            subtitle = "Лог для разбора ошибок трекинга"
        ) {
            Text(
                "Сохраняются FPS, время обработки, разрешение, выбранная камера, координаты и уверенность трекера, а также ошибки. Фото и видео с камеры в лог не записываются.",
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
            shape = RoundedCornerShape(20.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
            )
        ) {
            Icon(Icons.Default.Refresh, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Сбросить настройки")
        }

        Text(
            "Подсказка: начни с «Максимум», допуска оттенка 9°, насыщенности 0.18 и освещения 0.65 EV. Для очень контрастного объекта уменьши допуски.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))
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
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(17.dp),
            verticalArrangement = Arrangement.spacedBy(13.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    modifier = Modifier.size(42.dp),
                    shape = RoundedCornerShape(15.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        icon()
                    }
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
private fun SettingSlider(
    title: String,
    valueText: String,
    description: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            Text(valueText, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range
        )
        Text(description, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun SettingsSwitch(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(description, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun preferredFpsRange(
    context: Context,
    lens: CameraLensOption,
    experimental60Fps: Boolean
): Range<Int>? {
    val cameraId = lens.physicalCameraId ?: lens.logicalCameraId ?: return null
    val manager = context.getSystemService(Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager
    val characteristics = runCatching { manager.getCameraCharacteristics(cameraId) }.getOrNull() ?: return null
    val available = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
        ?: return null

    if (experimental60Fps) {
        return available.firstOrNull { it.lower == 60 && it.upper == 60 }
            ?: available
                .filter { it.lower <= 60 && it.upper >= 60 && it.upper >= 60 }
                .minByOrNull { it.upper - it.lower }
            ?: available.firstOrNull { it.lower == 30 && it.upper == 30 }
            ?: available.filter { it.lower <= 30 && it.upper >= 30 }.minByOrNull { it.upper - it.lower }
    }

    return available.firstOrNull { it.lower == 30 && it.upper == 30 }
        ?: available.filter { it.lower <= 30 && it.upper >= 30 }.minByOrNull { it.upper - it.lower }
}

private fun reducedMotionBlurExposureCompensation(
    context: Context,
    lens: CameraLensOption
): Int? {
    val cameraId = lens.physicalCameraId ?: lens.logicalCameraId ?: return null
    val manager = context.getSystemService(Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager
    val characteristics = runCatching { manager.getCameraCharacteristics(cameraId) }.getOrNull() ?: return null
    val range = characteristics.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE) ?: return null
    if (range.lower >= 0) return null
    return (-1).coerceIn(range.lower, range.upper)
}

private fun resolutionLabel(size: Size): String = when {
    size.width == 640 && size.height == 480 -> "480p · 640×480"
    size.width == 320 && size.height == 240 -> "240p · 320×240"
    else -> "${size.width}×${size.height}"
}

private fun processingScaleLabel(width: Int, height: Int, scale: Int): String {
    val outputWidth = (width + scale - 1) / scale
    val outputHeight = (height + scale - 1) / scale
    return when {
        scale == 1 -> "Вход · ${outputWidth}×${outputHeight}"
        else -> "${outputWidth}×${outputHeight}"
    }
}

private fun hexColor(color: Int): String =
    String.format(Locale.US, "#%06X", 0xFFFFFF and color)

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
