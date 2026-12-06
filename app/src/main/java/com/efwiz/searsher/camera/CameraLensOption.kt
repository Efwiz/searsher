package com.efwiz.searsher.camera

import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import java.util.Locale
import kotlin.math.abs

data class CameraLensOption(
    val key: String,
    val label: String,
    val zoomRatio: Float,
    val facing: Int,
    val selector: CameraSelector,
    val isPhysical: Boolean
)

fun discoverCameraLenses(
    provider: ProcessCameraProvider,
    facing: Int
): List<CameraLensOption> {
    val matching = provider.availableCameraInfos.filter { it.lensFacing == facing }
    val logical = matching.firstOrNull() ?: return emptyList()
    val result = mutableListOf(
        CameraLensOption(
            key = "logical-$facing",
            label = if (facing == CameraSelector.LENS_FACING_FRONT) "1× · Фронтальная" else "1× · Основная",
            zoomRatio = 1f,
            facing = facing,
            selector = logical.cameraSelector,
            isPhysical = false
        )
    )

    if (facing == CameraSelector.LENS_FACING_BACK) {
        logical.physicalCameraInfos
            .map { info -> info to runCatching { info.intrinsicZoomRatio }.getOrDefault(1f) }
            .filter { (_, ratio) -> abs(ratio - 1f) > 0.08f }
            .sortedBy { (_, ratio) -> ratio }
            .forEachIndexed { index, (physical, ratio) ->
                val label = when {
                    ratio < 1f -> "${String.format(Locale.getDefault(), "%.1f", ratio)}× · Ультраширик"
                    else -> "${String.format(Locale.getDefault(), "%.1f", ratio)}× · Телефото"
                }
                result += CameraLensOption(
                    key = "physical-$facing-$index",
                    label = label,
                    zoomRatio = ratio,
                    facing = facing,
                    selector = physical.cameraSelector,
                    isPhysical = true
                )
            }
    }

    // Some devices expose auxiliary cameras as independent CameraX entries.
    matching.drop(1).forEachIndexed { index, info ->
        val ratio = runCatching { info.intrinsicZoomRatio }.getOrDefault(1f)
        if (result.none { abs(it.zoomRatio - ratio) < 0.08f }) {
            result += CameraLensOption(
                key = "separate-$facing-$index",
                label = if (ratio < 1f) "${String.format(Locale.getDefault(), "%.1f", ratio)}× · Широкоугольный"
                        else "${String.format(Locale.getDefault(), "%.1f", ratio)}× · Камера",
                zoomRatio = ratio,
                facing = facing,
                selector = info.cameraSelector,
                isPhysical = false
            )
        }
    }

    return result
}
