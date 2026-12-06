package com.efwiz.searsher.camera

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.params.StreamConfigurationMap
import android.util.Size
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import java.util.Locale
import kotlin.math.abs

data class CameraLensOption(
    val key: String,
    val label: String,
    val facing: Int,
    val selector: CameraSelector,
    val physicalCameraId: String? = null,
    val logicalCameraId: String? = null,
    val zoomRatio: Float? = null,
    val isPhysical: Boolean = false
)

fun discoverCameraLenses(
    context: Context,
    provider: ProcessCameraProvider,
    facing: Int
): List<CameraLensOption> {
    val matching = provider.availableCameraInfos.filter { it.lensFacing == facing }
    val logicalInfo = matching.firstOrNull() ?: return emptyList()
    val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    val logicalId = runCatching { Camera2CameraInfo.from(logicalInfo).cameraId }.getOrNull()
    val logicalCharacteristics = logicalId?.let {
        runCatching { cameraManager.getCameraCharacteristics(it) }.getOrNull()
    }

    val focalLengths = logicalCharacteristics
        ?.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
        ?.sorted()
        .orEmpty()
    val referenceFocalLength = focalLengths.getOrNull(focalLengths.size / 2) ?: 4.5f

    val result = mutableListOf(
        CameraLensOption(
            key = "main-$facing",
            label = if (facing == CameraSelector.LENS_FACING_FRONT) "Фронтальная" else "Основная · 1×",
            facing = facing,
            selector = logicalInfo.cameraSelector,
            logicalCameraId = logicalId
        )
    )

    val seenIds = HashSet<String>()
    if (facing == CameraSelector.LENS_FACING_BACK &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
        logicalCharacteristics != null
    ) {
        val physicalIds = runCatching { logicalCharacteristics.physicalCameraIds }.getOrDefault(emptySet())
        physicalIds.forEach { physicalId ->
            val physicalCharacteristics = runCatching {
                cameraManager.getCameraCharacteristics(physicalId)
            }.getOrNull() ?: return@forEach
            val focal = physicalCharacteristics
                .get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
                ?.firstOrNull() ?: return@forEach
            val ratio = focal / referenceFocalLength.coerceAtLeast(0.1f)
            if (ratio in 0.15f..4.5f && abs(ratio - 1f) > 0.12f) {
                val label = when {
                    ratio < 0.88f -> "${formatRatio(ratio)}× · Ультраширик"
                    ratio > 1.25f -> "${formatRatio(ratio)}× · Телефото"
                    else -> "${formatRatio(ratio)}× · Доп. модуль"
                }
                result += CameraLensOption(
                    key = "physical-$physicalId",
                    label = label,
                    facing = facing,
                    selector = logicalInfo.cameraSelector,
                    physicalCameraId = physicalId,
                    logicalCameraId = logicalId,
                    isPhysical = true
                )
                seenIds += physicalId
            }
        }
    }

    // Some vendor stacks expose the auxiliary lens as a separate CameraX camera.
    matching.drop(1).forEachIndexed { index, info ->
        val id = runCatching { Camera2CameraInfo.from(info).cameraId }.getOrNull() ?: return@forEachIndexed
        if (id in seenIds) return@forEachIndexed
        val characteristics = runCatching { cameraManager.getCameraCharacteristics(id) }.getOrNull()
        val focal = characteristics
            ?.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
            ?.firstOrNull()
        val ratio = if (focal != null) focal / referenceFocalLength.coerceAtLeast(0.1f) else 1f
        val label = when {
            ratio < 0.88f -> "${formatRatio(ratio)}× · Ультраширик"
            ratio > 1.25f -> "${formatRatio(ratio)}× · Телефото"
            else -> "Дополнительная камера ${index + 1}"
        }
        result += CameraLensOption(
            key = "standalone-$id",
            label = label,
            facing = facing,
            selector = info.cameraSelector,
            logicalCameraId = id
        )
        seenIds += id
    }

    // Fallback: some firmware hides physical IDs but exposes a sub-1x zoom range
    // on the logical camera. CameraX then lets the camera HAL select the wide module.
    if (facing == CameraSelector.LENS_FACING_BACK &&
        result.none { it.label.contains("Ультраширик") } &&
        logicalCharacteristics != null &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    ) {
        val range = logicalCharacteristics.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
        val minimum = range?.lower ?: 1f
        if (minimum in 0.35f..0.92f) {
            result += CameraLensOption(
                key = "logical-wide",
                label = "${formatRatio(minimum)}× · Ультраширик (авто)",
                facing = facing,
                selector = logicalInfo.cameraSelector,
                logicalCameraId = logicalId,
                zoomRatio = minimum
            )
        }
    }

    return result
}

private fun formatRatio(value: Float): String =
    String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')


/**
 * Returns common YUV_420_888 sizes that Camera2 reports for the selected module.
 * The list is deliberately capped at practical tracker resolutions.
 */
fun availableAnalysisResolutions(
    context: Context,
    lens: CameraLensOption
): List<Size> {
    val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    val cameraIds = listOfNotNull(lens.physicalCameraId, lens.logicalCameraId).distinct()
    val reported = cameraIds.asSequence()
        .mapNotNull { id ->
            runCatching { manager.getCameraCharacteristics(id) }.getOrNull()
        }
        .mapNotNull { characteristics ->
            characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        }
        .flatMap { map ->
            (map.getOutputSizes(ImageFormat.YUV_420_888) ?: emptyArray()).asSequence()
        }
        .filter { it.width >= 160 && it.height >= 120 && it.width <= 1920 && it.height <= 1080 }
        .distinctBy { it.width to it.height }
        .toList()

    val preferred = listOf(
        160 to 120,
        176 to 144,
        320 to 240,
        640 to 480,
        854 to 480,
        1280 to 720,
        1280 to 960,
        1920 to 1080
    )
    val selected = preferred.mapNotNull { (width, height) ->
        reported.firstOrNull { it.width == width && it.height == height }
    }.toMutableList()

    // Preserve other camera-reported low-size streams for devices exposing unusual YUV modes.
    reported.filter { it.width < 320 || it.height < 240 }
        .sortedBy { it.width.toLong() * it.height }
        .forEach { size -> if (selected.none { it.width == size.width && it.height == size.height }) selected += size }

    if (selected.isEmpty()) {
        selected += reported
            .sortedBy { it.width.toLong() * it.height }
            .take(6)
    }
    return selected.distinctBy { it.width to it.height }
        .sortedBy { it.width.toLong() * it.height }
}
