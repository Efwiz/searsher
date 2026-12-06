package com.efwiz.searsher

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Size
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.SwitchCamera
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.efwiz.searsher.camera.CameraLensOption
import com.efwiz.searsher.camera.discoverCameraLenses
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
        setContent {
            SearsherTheme {
                SearsherApp()
            }
        }
    }
}

@Composable
private fun SearsherTheme(content: @Composable () -> Unit) {
    val colors = lightColorScheme(
        primary = Color(0xFF6750A4),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFEADDFF),
        onPrimaryContainer = Color(0xFF21005D),
        secondary = Color(0xFF006B60),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFB7F0E7),
        background = Color(0xFFF8F6FC),
        surface = Color(0xFFFFFFFF),
        surfaceVariant = Color(0xFFF0ECF5),
        onSurface = Color(0xFF1D1B20),
        onSurfaceVariant = Color(0xFF49454F),
        outline = Color(0xFF79747E)
    )
    MaterialTheme(colorScheme = colors, content = content)
}

@Composable
private fun SearsherApp() {
    val context = LocalContext.current
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
    }

    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    if (hasPermission) {
        CameraTrackerScreen()
    } else {
        PermissionScreen(
            onRequestPermission = {
                permissionLauncher.launch(Manifest.permission.CAMERA)
            }
        )
    }
}

@Composable
private fun PermissionScreen(onRequestPermission: () -> Unit) {
    Scaffold(containerColor = Color(0xFFF8F6FC)) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(28.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                modifier = Modifier.size(92.dp),
                shape = CircleShape,
                color = Color(0xFFEADDFF)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Default.CameraAlt,
                        contentDescription = null,
                        tint = Color(0xFF6750A4),
                        modifier = Modifier.size(42.dp)
                    )
                }
            }
            Spacer(Modifier.height(22.dp))
            Text("Нужен доступ к камере", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(
                "Searsher использует изображение только для поиска выбранных цветов на устройстве. Видео не сохраняется и никуда не отправляется.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(22.dp))
            Button(onClick = onRequestPermission) {
                Text("Разрешить камеру")
            }
        }
    }
}

@Composable
private fun CameraTrackerScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val engine = remember { ColorTrackingEngine() }
    val uiHandler = remember { Handler(Looper.getMainLooper()) }

    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    var facing by remember { mutableStateOf(CameraSelector.LENS_FACING_BACK) }
    var lensOptions by remember { mutableStateOf<List<CameraLensOption>>(emptyList()) }
    var selectedLens by remember { mutableStateOf<CameraLensOption?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var targets by remember { mutableStateOf<List<TrackSeed>>(emptyList()) }
    var results by remember { mutableStateOf<List<TrackResult>>(emptyList()) }
    var hint by remember { mutableStateOf("Нажми на объект в окне камеры, чтобы добавить его цвет") }

    LaunchedEffect(context) {
        try {
            cameraProvider = awaitCameraProvider(context)
        } catch (error: Exception) {
            cameraError = "Не удалось подготовить камеру: ${error.localizedMessage ?: "неизвестная ошибка"}"
        }
    }

    LaunchedEffect(cameraProvider, facing) {
        val provider = cameraProvider ?: return@LaunchedEffect
        val discovered = discoverCameraLenses(provider, facing)
        lensOptions = discovered
        selectedLens = discovered.firstOrNull()
        if (discovered.isEmpty()) {
            cameraError = if (facing == CameraSelector.LENS_FACING_FRONT) {
                "Фронтальная камера не найдена"
            } else {
                "Задняя камера не найдена"
            }
        } else {
            cameraError = null
        }
    }

    LaunchedEffect(cameraProvider, previewView, selectedLens, lifecycleOwner) {
        val provider = cameraProvider ?: return@LaunchedEffect
        val view = previewView ?: return@LaunchedEffect
        val lens = selectedLens ?: return@LaunchedEffect

        val executor = Executors.newSingleThreadExecutor()
        val preview = Preview.Builder()
            .setTargetResolution(Size(480, 640))
            .build()
        val analysis = ImageAnalysis.Builder()
            .setTargetResolution(Size(480, 640))
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()

        view.scaleType = PreviewView.ScaleType.FILL_CENTER
        view.implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        preview.setSurfaceProvider(view.surfaceProvider)

        var lastUiUpdate = 0L
        analysis.setAnalyzer(executor) { image ->
            try {
                val newResults = engine.analyze(
                    image = image,
                    mirrorX = lens.facing == CameraSelector.LENS_FACING_FRONT
                )
                val now = SystemClock.elapsedRealtime()
                if (now - lastUiUpdate >= 75L) {
                    lastUiUpdate = now
                    uiHandler.post { results = newResults }
                }
            } catch (_: Exception) {
                // A single malformed frame must not stop the camera analysis pipeline.
            } finally {
                image.close()
            }
        }

        var bound = false
        try {
            provider.unbindAll()
            provider.bindToLifecycle(lifecycleOwner, lens.selector, preview, analysis)
            bound = true
            cameraError = null
        } catch (firstError: Exception) {
            val fallback = lensOptions.firstOrNull()
            if (lens.isPhysical && fallback != null && fallback.key != lens.key) {
                try {
                    provider.bindToLifecycle(lifecycleOwner, fallback.selector, preview, analysis)
                    bound = true
                    cameraError = "Этот модуль недоступен в текущей конфигурации. Включена основная камера."
                    uiHandler.post { selectedLens = fallback }
                } catch (fallbackError: Exception) {
                    cameraError = "Камера не запустилась: ${fallbackError.localizedMessage ?: "ошибка CameraX"}"
                }
            } else {
                cameraError = "Камера не запустилась: ${firstError.localizedMessage ?: "ошибка CameraX"}"
            }
        }

        try {
            awaitCancellation()
        } finally {
            if (bound) runCatching { provider.unbind(preview, analysis) }
            executor.shutdownNow()
        }
    }

    fun addTargetAt(x: Float, y: Float) {
        if (targets.size >= 8) {
            hint = "Можно отслеживать до 8 цветов одновременно"
            return
        }
        val sampled = engine.sampleAt(x, y)
        if (sampled == null) {
            hint = "Подожди, пока камера передаст первый кадр"
            return
        }
        val hsv = FloatArray(3)
        AndroidColor.colorToHSV(sampled, hsv)
        val seed = TrackSeed(
            id = SystemClock.elapsedRealtimeNanos(),
            name = "Цвет ${targets.size + 1}",
            colorArgb = sampled,
            hue = hsv[0],
            saturation = hsv[1],
            value = hsv[2],
            startX = x.coerceIn(0f, 1f),
            startY = y.coerceIn(0f, 1f)
        )
        targets = targets + seed
        engine.setTargets(targets)
        hint = "${seed.name} сохранён · касайся других областей, чтобы добавить ещё"
    }

    fun removeTarget(id: Long) {
        targets = targets.filterNot { it.id == id }
        engine.setTargets(targets)
        results = results.filterNot { it.id == id }
        hint = "Цвет удалён"
    }

    Scaffold(containerColor = Color(0xFFF8F6FC)) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Header(
                targetCount = targets.size,
                onFlipCamera = {
                    facing = if (facing == CameraSelector.LENS_FACING_BACK) {
                        CameraSelector.LENS_FACING_FRONT
                    } else {
                        CameraSelector.LENS_FACING_BACK
                    }
                }
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.75f)
                    .clip(RoundedCornerShape(30.dp))
                    .background(Color(0xFF17151B))
                    .pointerInput(targets.size) {
                        detectTapGestures { offset ->
                            if (size.width > 0 && size.height > 0) {
                                val normalizedX = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                val normalizedY = (offset.y / size.height.toFloat()).coerceIn(0f, 1f)
                                addTargetAt(normalizedX, normalizedY)
                            }
                        }
                    }
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { viewContext ->
                        PreviewView(viewContext).apply {
                            scaleType = PreviewView.ScaleType.FILL_CENTER
                            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                            previewView = this
                        }
                    },
                    update = { previewView = it }
                )

                Canvas(Modifier.fillMaxSize()) {
                    results.forEach { result ->
                        val seed = targets.firstOrNull { it.id == result.id } ?: return@forEach
                        val color = Color(seed.colorArgb)
                        if (result.visible) {
                            val left = result.left * size.width
                            val top = result.top * size.height
                            val right = result.right * size.width
                            val bottom = result.bottom * size.height
                            drawRoundRect(
                                color = color,
                                topLeft = Offset(left, top),
                                size = ComposeSize(
                                    (right - left).coerceAtLeast(1f),
                                    (bottom - top).coerceAtLeast(1f)
                                ),
                                cornerRadius = CornerRadius(14.dp.toPx()),
                                style = Stroke(width = 2.5.dp.toPx())
                            )
                            drawCircle(
                                color = color,
                                radius = 7.dp.toPx(),
                                center = Offset(
                                    result.centerX * size.width,
                                    result.centerY * size.height
                                )
                            )
                            drawCircle(
                                color = Color.White,
                                radius = 2.2.dp.toPx(),
                                center = Offset(
                                    result.centerX * size.width,
                                    result.centerY * size.height
                                )
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(14.dp)
                ) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.48f),
                        shape = RoundedCornerShape(50)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF64D99A))
                            )
                            Text(
                                "LIVE",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp
                            )
                        }
                    }
                }

                if (targets.isEmpty()) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(14.dp),
                        shape = RoundedCornerShape(50),
                        color = Color.Black.copy(alpha = 0.52f)
                    ) {
                        Text(
                            "Коснись цвета на изображении",
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            fontSize = 13.sp
                        )
                    }
                }

                if (cameraError != null) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(22.dp),
                        shape = RoundedCornerShape(20.dp),
                        color = Color(0xFF2C2931).copy(alpha = 0.92f)
                    ) {
                        Text(
                            cameraError.orEmpty(),
                            color = Color.White,
                            modifier = Modifier.padding(16.dp),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }

            Text(
                hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("Камера", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    FilterChip(
                        selected = facing == CameraSelector.LENS_FACING_BACK,
                        onClick = { facing = CameraSelector.LENS_FACING_BACK },
                        label = { Text("Задняя") },
                        leadingIcon = if (facing == CameraSelector.LENS_FACING_BACK) {
                            { Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        } else null
                    )
                    FilterChip(
                        selected = facing == CameraSelector.LENS_FACING_FRONT,
                        onClick = { facing = CameraSelector.LENS_FACING_FRONT },
                        label = { Text("Передняя") },
                        leadingIcon = if (facing == CameraSelector.LENS_FACING_FRONT) {
                            { Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        } else null
                    )
                }
                Text(
                    "Модуль объектива",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    lensOptions.forEach { option ->
                        FilterChip(
                            selected = selectedLens?.key == option.key,
                            onClick = { selectedLens = option },
                            label = { Text(option.label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        )
                    }
                }
                if (facing == CameraSelector.LENS_FACING_BACK && lensOptions.size == 1) {
                    Text(
                        "Прошивка не предоставила дополнительные физические объективы через CameraX.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Отслеживание", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(
                        "Несколько цветов одновременно",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color(0xFFEADDFF)
                ) {
                    Text(
                        "${targets.size}/8",
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
                        color = Color(0xFF4F378B),
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (targets.isEmpty()) {
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Surface(
                            modifier = Modifier.size(46.dp),
                            shape = RoundedCornerShape(16.dp),
                            color = Color(0xFFEDE7F6)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.Add,
                                    contentDescription = null,
                                    tint = Color(0xFF6750A4)
                                )
                            }
                        }
                        Column {
                            Text("Добавь первый цвет", fontWeight = FontWeight.SemiBold)
                            Text(
                                "Пипетка усредняет небольшой участок вокруг касания.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                targets.forEach { target ->
                    val tracking = results.firstOrNull { it.id == target.id }
                    Card(
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color(target.colorArgb))
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(target.name, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${hexColor(target.colorArgb)}  ·  ${if (tracking?.visible == true) "найден" else "поиск"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (tracking?.visible == true) {
                                Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = "Объект найден",
                                    tint = Color(0xFF16845D),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            IconButton(onClick = { removeTarget(target.id) }) {
                                Icon(
                                    Icons.Default.DeleteOutline,
                                    contentDescription = "Удалить цвет",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                Button(
                    onClick = {
                        targets = emptyList()
                        engine.setTargets(emptyList())
                        results = emptyList()
                        hint = "Список цветов очищен"
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFEDE7F6),
                        contentColor = Color(0xFF4F378B)
                    )
                ) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Очистить все цвета")
                }
            }

            Text(
                "Обработка происходит на устройстве. Для более точного трекинга выбирай контрастный цвет и держи его в кадре.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 10.dp)
            )
        }
    }
}

@Composable
private fun Header(targetCount: Int, onFlipCamera: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            modifier = Modifier.size(48.dp),
            shape = RoundedCornerShape(17.dp),
            color = Color(0xFFEADDFF)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Default.CameraAlt,
                    contentDescription = null,
                    tint = Color(0xFF6750A4),
                    modifier = Modifier.size(25.dp)
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text("Searsher", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(
                "CAMERA COLOR TRACKER",
                style = MaterialTheme.typography.labelSmall,
                letterSpacing = 1.1.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Surface(
            shape = RoundedCornerShape(50),
            color = Color(0xFFE4F4EB)
        ) {
            Text(
                "$targetCount актив.",
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                color = Color(0xFF176B4B),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        IconButton(onClick = onFlipCamera) {
            Icon(Icons.Default.SwitchCamera, contentDescription = "Сменить камеру")
        }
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
