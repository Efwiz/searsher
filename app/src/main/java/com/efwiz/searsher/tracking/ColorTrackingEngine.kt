package com.efwiz.searsher.tracking

import androidx.camera.core.ImageProxy
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val PATCH_GRID = 6
private const val PATCH_CHANNELS = 4
private const val PATCH_ERROR_LIMIT = 0.32f

data class TrackSeed(
    val id: Long,
    val name: String,
    val colorArgb: Int,
    val hue: Float,
    val saturation: Float,
    val value: Float,
    val startX: Float,
    val startY: Float,
    val regionWidth: Float = 0f,
    val regionHeight: Float = 0f,
    val patchSignature: FloatArray? = null
)

data class RegionSample(
    val colorArgb: Int,
    val signature: FloatArray
)

data class TrackResult(
    val id: Long,
    val centerX: Float,
    val centerY: Float,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val visible: Boolean,
    val confidence: Float
)

data class AnalysisSnapshot(
    val results: List<TrackResult>,
    val fps: Float,
    val processingMs: Float
)

private class HsvFrame(
    var width: Int,
    var height: Int,
    val hue: ByteArray,
    val saturation: ByteArray,
    val value: ByteArray,
    val red: ByteArray,
    val green: ByteArray,
    val blue: ByteArray,
    var hasHsv: Boolean = false
) {
    val count: Int get() = width * height
}

private data class Candidate(
    val centerX: Float,
    val centerY: Float,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val confidence: Float,
    val score: Float
)

private data class TrackMemory(
    var x: Float,
    var y: Float,
    var lostFrames: Int = 0,
    var confidence: Float = 1f,
    var velocityX: Float = 0f,
    var velocityY: Float = 0f
)

/**
 * Single-threaded analyzer. Region targets use a compact 6x6 color/texture
 * signature, so the expensive per-pixel HSV segmentation is skipped entirely
 * when all active targets are selected regions.
 */
class ColorTrackingEngine {
    private val nativeTracker = runCatching { NativeTracker() }.getOrNull()
    val gpuAvailable: Boolean get() = nativeTracker?.gpuAvailable == true
    val cpuBackendInfo: String
        get() = if (nativeTracker?.available == true) "C++ CPU" else "Kotlin fallback"
    val backendInfo: String
        get() = when {
            nativeTracker?.gpuActive == true -> "GPU compute · ${nativeTracker.backendInfo}"
            nativeTracker?.gpuAvailable == true -> "GPU готов · ${nativeTracker.backendInfo}"
            nativeTracker?.available == true -> "C++ CPU · fallback"
            else -> "Kotlin fallback"
        }

    private val targets = AtomicReference<List<TrackSeed>>(emptyList())
    private var latestFrame: HsvFrame? = null
    private var spareFrame: HsvFrame? = null
    private val memories = HashMap<Long, TrackMemory>()

    private var mask = ByteArray(0)
    private var visited = IntArray(0)
    private var queue = IntArray(0)
    private var errorMap = FloatArray(0)
    private var visitStamp = 1

    private var lastFrameNs = 0L
    private var smoothedFps = 0f
    private var adaptivePixelStep = 1
    private var adaptiveCooldown = 0

    fun setTargets(value: List<TrackSeed>) {
        targets.set(value.toList())
    }

    @Synchronized
    fun sampleAt(normalizedX: Float, normalizedY: Float): Int? {
        nativeTracker?.sampleRegion(
            (normalizedX - 0.025f).coerceIn(0f, 1f),
            (normalizedY - 0.025f).coerceIn(0f, 1f),
            (normalizedX + 0.025f).coerceIn(0f, 1f),
            (normalizedY + 0.025f).coerceIn(0f, 1f)
        )?.let { return it.colorArgb }

        val frame = latestFrame ?: return null
        val centerX = (normalizedX.coerceIn(0f, 1f) * (frame.width - 1)).toInt()
        val centerY = (normalizedY.coerceIn(0f, 1f) * (frame.height - 1)).toInt()

        var red = 0
        var green = 0
        var blue = 0
        var count = 0
        for (dy in -2..2) {
            val y = centerY + dy
            if (y !in 0 until frame.height) continue
            for (dx in -2..2) {
                val x = centerX + dx
                if (x !in 0 until frame.width) continue
                val index = y * frame.width + x
                red += frame.red[index].toInt() and 0xff
                green += frame.green[index].toInt() and 0xff
                blue += frame.blue[index].toInt() and 0xff
                count++
            }
        }
        if (count == 0) return null
        return android.graphics.Color.rgb(red / count, green / count, blue / count)
    }

    @Synchronized
    fun sampleRegion(
        normalizedLeft: Float,
        normalizedTop: Float,
        normalizedRight: Float,
        normalizedBottom: Float
    ): RegionSample? {
        nativeTracker?.sampleRegion(normalizedLeft, normalizedTop, normalizedRight, normalizedBottom)
            ?.let { return it }
        val frame = latestFrame ?: return null
        val left = (normalizedLeft.coerceIn(0f, 1f) * (frame.width - 1)).toInt()
        val top = (normalizedTop.coerceIn(0f, 1f) * (frame.height - 1)).toInt()
        val right = (normalizedRight.coerceIn(0f, 1f) * (frame.width - 1)).toInt()
        val bottom = (normalizedBottom.coerceIn(0f, 1f) * (frame.height - 1)).toInt()
        if (right - left < 2 || bottom - top < 2) return null

        val signature = FloatArray(PATCH_GRID * PATCH_GRID * PATCH_CHANNELS)
        var signatureIndex = 0
        var totalRed = 0
        var totalGreen = 0
        var totalBlue = 0
        var totalSamples = 0

        for (row in 0 until PATCH_GRID) {
            for (column in 0 until PATCH_GRID) {
                val centerX = left + (((column + 0.5f) / PATCH_GRID) * (right - left)).roundToInt()
                val centerY = top + (((row + 0.5f) / PATCH_GRID) * (bottom - top)).roundToInt()
                var cellRed = 0
                var cellGreen = 0
                var cellBlue = 0
                var cellSamples = 0
                for (offsetY in 0..1) {
                    for (offsetX in 0..1) {
                        val x = (centerX + offsetX).coerceIn(left, right)
                        val y = (centerY + offsetY).coerceIn(top, bottom)
                        val index = y * frame.width + x
                        cellRed += frame.red[index].toInt() and 0xff
                        cellGreen += frame.green[index].toInt() and 0xff
                        cellBlue += frame.blue[index].toInt() and 0xff
                        cellSamples++
                    }
                }
                val red = cellRed / cellSamples
                val green = cellGreen / cellSamples
                val blue = cellBlue / cellSamples
                totalRed += red
                totalGreen += green
                totalBlue += blue
                totalSamples++

                val sum = max(1, red + green + blue).toFloat()
                signature[signatureIndex++] = red / sum
                signature[signatureIndex++] = green / sum
                signature[signatureIndex++] = blue / sum
                signature[signatureIndex++] = (red + green + blue) / 765f
            }
        }

        if (totalSamples == 0) return null
        return RegionSample(
            colorArgb = android.graphics.Color.rgb(
                totalRed / totalSamples,
                totalGreen / totalSamples,
                totalBlue / totalSamples
            ),
            signature = signature
        )
    }

    @Synchronized
    fun analyze(
        image: ImageProxy,
        mirrorX: Boolean,
        config: TrackerConfig
    ): AnalysisSnapshot {
        val nativeSnapshot = analyzeWithNative(image, mirrorX, config)
        if (nativeSnapshot != null) return nativeSnapshot

        val startNs = System.nanoTime()
        val activeTargets = targets.get()
        val needsHsv = activeTargets.any { it.patchSignature == null }
        val baseStep = config.pixelStep.coerceIn(1, 6)
        adaptivePixelStep = adaptivePixelStep.coerceIn(baseStep, 4)
        val frame = buildFrame(image, mirrorX, adaptivePixelStep * config.processingScale, needsHsv)
            ?: return AnalysisSnapshot(emptyList(), 0f, 0f)
        val previousFrame = latestFrame
        latestFrame = frame
        spareFrame = previousFrame

        if (needsHsv) ensureScratch(frame.count)

        val activeIds = HashSet<Long>(activeTargets.size)
        activeTargets.forEach { activeIds.add(it.id) }
        memories.keys.retainAll(activeIds)

        val results = ArrayList<TrackResult>(activeTargets.size)
        for (seed in activeTargets) {
            val memory = memories.getOrPut(seed.id) {
                TrackMemory(seed.startX.coerceIn(0f, 1f), seed.startY.coerceIn(0f, 1f))
            }
            val predictedX = (memory.x + memory.velocityX).coerceIn(0f, 1f)
            val predictedY = (memory.y + memory.velocityY).coerceIn(0f, 1f)

            // A lost patch is reacquired only in a gradually widened local window.
            // Never scan the full screen for a similar-looking texture.
            val searchRadius = if (config.allowGlobalReacquire && memory.lostFrames > 0) {
                (config.searchRadius + (memory.lostFrames.coerceAtMost(7) * 0.025f))
                    .coerceAtMost(0.42f)
            } else config.searchRadius
            val searchConfig = if (searchRadius == config.searchRadius) config
                else config.copy(searchRadius = searchRadius)

            val candidate = if (seed.patchSignature != null) {
                findPatchCandidate(frame, seed, predictedX, predictedY, searchConfig, roiOnly = true)
            } else {
                val local = findCandidate(
                    frame, seed, predictedX, predictedY, searchConfig,
                    roiOnly = true,
                    maximumDistance = searchRadius * 1.65f
                )
                if (local == null && config.allowGlobalReacquire &&
                    memory.lostFrames >= config.reacquireAfterFrames
                ) {
                    findCandidate(
                        frame, seed, predictedX, predictedY, config,
                        roiOnly = false,
                        maximumDistance = 0.72f
                    )
                } else local
            }

            if (candidate == null) {
                memory.lostFrames++
                memory.velocityX *= 0.72f
                memory.velocityY *= 0.72f
                val halfWidth = if (seed.patchSignature != null) seed.regionWidth * 0.5f else 0.018f
                val halfHeight = if (seed.patchSignature != null) seed.regionHeight * 0.5f else 0.018f
                results += TrackResult(
                    id = seed.id,
                    centerX = memory.x,
                    centerY = memory.y,
                    left = (memory.x - halfWidth).coerceIn(0f, 1f),
                    top = (memory.y - halfHeight).coerceIn(0f, 1f),
                    right = (memory.x + halfWidth).coerceIn(0f, 1f),
                    bottom = (memory.y + halfHeight).coerceIn(0f, 1f),
                    visible = false,
                    confidence = 0f
                )
                continue
            }

            memory.lostFrames = 0
            memory.confidence = candidate.confidence
            val previousX = memory.x
            val previousY = memory.y
            val alpha = (1f - config.smoothing.coerceIn(0f, 0.90f)).coerceIn(0.08f, 1f)
            memory.x += (candidate.centerX - memory.x) * alpha
            memory.y += (candidate.centerY - memory.y) * alpha
            memory.velocityX = memory.velocityX * 0.45f + (memory.x - previousX) * 0.55f
            memory.velocityY = memory.velocityY * 0.45f + (memory.y - previousY) * 0.55f

            val pad = if (seed.patchSignature != null) 0f else 1f / max(1, frame.width.coerceAtMost(frame.height))
            results += TrackResult(
                id = seed.id,
                centerX = memory.x,
                centerY = memory.y,
                left = (candidate.left.toFloat() / frame.width - pad).coerceIn(0f, 1f),
                top = (candidate.top.toFloat() / frame.height - pad).coerceIn(0f, 1f),
                right = ((candidate.right + 1f) / frame.width + pad).coerceIn(0f, 1f),
                bottom = ((candidate.bottom + 1f) / frame.height + pad).coerceIn(0f, 1f),
                visible = true,
                confidence = candidate.confidence
            )
        }

        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000f
        updateAdaptiveStep(elapsedMs, baseStep)

        val nowNs = System.nanoTime()
        if (lastFrameNs != 0L) {
            val instantFps = (1_000_000_000f / (nowNs - lastFrameNs).coerceAtLeast(1L))
                .coerceIn(0f, 120f)
            smoothedFps = if (smoothedFps == 0f) instantFps
            else smoothedFps * 0.72f + instantFps * 0.28f
        }
        lastFrameNs = nowNs
        return AnalysisSnapshot(results, smoothedFps, elapsedMs)
    }

    private fun analyzeWithNative(
        image: ImageProxy,
        mirrorX: Boolean,
        config: TrackerConfig
    ): AnalysisSnapshot? {
        val tracker = nativeTracker ?: return null
        if (!tracker.available) return null

        val activeTargets = targets.get()
        if (activeTargets.any { it.patchSignature?.size != PATCH_GRID * PATCH_GRID * PATCH_CHANNELS }) {
            return null
        }

        val baseStep = config.pixelStep.coerceIn(1, 6)
        adaptivePixelStep = adaptivePixelStep.coerceIn(baseStep, 4)
        val packed = FloatArray(activeTargets.size * 149)
        activeTargets.forEachIndexed { index, seed ->
            val memory = memories.getOrPut(seed.id) {
                TrackMemory(seed.startX.coerceIn(0f, 1f), seed.startY.coerceIn(0f, 1f))
            }
            val offset = index * 149
            packed[offset] = (memory.x + memory.velocityX).coerceIn(0f, 1f)
            packed[offset + 1] = (memory.y + memory.velocityY).coerceIn(0f, 1f)
            packed[offset + 2] = seed.regionWidth.coerceIn(0.01f, 1f)
            packed[offset + 3] = seed.regionHeight.coerceIn(0.01f, 1f)
            packed[offset + 4] = if (config.allowGlobalReacquire && memory.lostFrames > 0) {
                (config.searchRadius + (memory.lostFrames.coerceAtMost(7) * 0.025f)).coerceAtMost(0.42f)
            } else config.searchRadius
            seed.patchSignature!!.copyInto(packed, offset + 5)
        }

        val startNs = System.nanoTime()
        val output = tracker.process(
            image = image,
            mirrorX = mirrorX,
            scale = config.processingScale * adaptivePixelStep,
            packedTargets = packed,
            preferGpu = config.preferGpu
        ) ?: return null
        if (output.size != activeTargets.size * 8) return null

        val activeIds = HashSet<Long>(activeTargets.size)
        activeTargets.forEach { activeIds.add(it.id) }
        memories.keys.retainAll(activeIds)

        val results = ArrayList<TrackResult>(activeTargets.size)
        activeTargets.forEachIndexed { index, seed ->
            val memory = memories.getOrPut(seed.id) {
                TrackMemory(seed.startX.coerceIn(0f, 1f), seed.startY.coerceIn(0f, 1f))
            }
            val offset = index * 8
            if (output[offset] < 0.5f || output[offset + 7] < 0.52f) {
                memory.lostFrames++
                memory.velocityX *= 0.72f
                memory.velocityY *= 0.72f
                results += TrackResult(
                    id = seed.id,
                    centerX = memory.x,
                    centerY = memory.y,
                    left = (memory.x - seed.regionWidth * 0.5f).coerceIn(0f, 1f),
                    top = (memory.y - seed.regionHeight * 0.5f).coerceIn(0f, 1f),
                    right = (memory.x + seed.regionWidth * 0.5f).coerceIn(0f, 1f),
                    bottom = (memory.y + seed.regionHeight * 0.5f).coerceIn(0f, 1f),
                    visible = false,
                    confidence = 0f
                )
                return@forEachIndexed
            }

            val previousX = memory.x
            val previousY = memory.y
            val alpha = (1f - config.smoothing.coerceIn(0f, 0.90f)).coerceIn(0.08f, 1f)
            memory.x += (output[offset + 1] - memory.x) * alpha
            memory.y += (output[offset + 2] - memory.y) * alpha
            memory.velocityX = memory.velocityX * 0.45f + (memory.x - previousX) * 0.55f
            memory.velocityY = memory.velocityY * 0.45f + (memory.y - previousY) * 0.55f
            memory.lostFrames = 0
            memory.confidence = output[offset + 7].coerceIn(0f, 1f)

            results += TrackResult(
                id = seed.id,
                centerX = memory.x,
                centerY = memory.y,
                left = output[offset + 3].coerceIn(0f, 1f),
                top = output[offset + 4].coerceIn(0f, 1f),
                right = output[offset + 5].coerceIn(0f, 1f),
                bottom = output[offset + 6].coerceIn(0f, 1f),
                visible = true,
                confidence = memory.confidence
            )
        }

        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000f
        updateAdaptiveStep(elapsedMs, baseStep)
        val nowNs = System.nanoTime()
        if (lastFrameNs != 0L) {
            val instantFps = (1_000_000_000f / (nowNs - lastFrameNs).coerceAtLeast(1L))
                .coerceIn(0f, 120f)
            smoothedFps = if (smoothedFps == 0f) instantFps
            else smoothedFps * 0.72f + instantFps * 0.28f
        }
        lastFrameNs = nowNs
        return AnalysisSnapshot(results, smoothedFps, elapsedMs)
    }

    private fun updateAdaptiveStep(processingMs: Float, baseStep: Int) {
        if (adaptiveCooldown > 0) {
            adaptiveCooldown--
            return
        }
        when {
            processingMs > 32f && adaptivePixelStep < 4 -> {
                adaptivePixelStep++
                adaptiveCooldown = 3
            }
            processingMs < 21f && adaptivePixelStep > baseStep -> {
                adaptivePixelStep--
                adaptiveCooldown = 10
            }
        }
    }

    private fun ensureScratch(count: Int) {
        if (mask.size >= count) return
        mask = ByteArray(count)
        visited = IntArray(count)
        queue = IntArray(count)
        errorMap = FloatArray(count)
    }

    private fun findPatchCandidate(
        frame: HsvFrame,
        seed: TrackSeed,
        previousX: Float,
        previousY: Float,
        config: TrackerConfig,
        roiOnly: Boolean
    ): Candidate? {
        val signature = seed.patchSignature ?: return null
        if (signature.size != PATCH_GRID * PATCH_GRID * PATCH_CHANNELS) return null

        val patchWidth = (seed.regionWidth * frame.width).roundToInt().coerceIn(2, frame.width)
        val patchHeight = (seed.regionHeight * frame.height).roundToInt().coerceIn(2, frame.height)
        val expectedLeft = (previousX * (frame.width - 1) - patchWidth * 0.5f)
            .roundToInt().coerceIn(0, frame.width - patchWidth)
        val expectedTop = (previousY * (frame.height - 1) - patchHeight * 0.5f)
            .roundToInt().coerceIn(0, frame.height - patchHeight)

        val radiusX = if (roiOnly) max(patchWidth / 2, (frame.width * config.searchRadius).toInt()) else frame.width
        val radiusY = if (roiOnly) max(patchHeight / 2, (frame.height * config.searchRadius).toInt()) else frame.height
        val minLeft = if (roiOnly) max(0, expectedLeft - radiusX) else 0
        val minTop = if (roiOnly) max(0, expectedTop - radiusY) else 0
        val maxLeft = if (roiOnly) min(frame.width - patchWidth, expectedLeft + radiusX)
            else frame.width - patchWidth
        val maxTop = if (roiOnly) min(frame.height - patchHeight, expectedTop + radiusY)
            else frame.height - patchHeight
        if (maxLeft < minLeft || maxTop < minTop) return null

        val smallestSide = min(patchWidth, patchHeight)
        val coarseStep = if (roiOnly) max(2, smallestSide / 8) else max(4, smallestSide / 4)
        var bestLeft = expectedLeft.coerceIn(minLeft, maxLeft)
        var bestTop = expectedTop.coerceIn(minTop, maxTop)
        var bestError = patchError(frame, signature, bestLeft, bestTop, patchWidth, patchHeight)

        var y = minTop
        while (y <= maxTop) {
            var x = minLeft
            while (x <= maxLeft) {
                val error = patchError(frame, signature, x, y, patchWidth, patchHeight)
                if (error < bestError) {
                    bestError = error
                    bestLeft = x
                    bestTop = y
                }
                x += coarseStep
            }
            y += coarseStep
        }

        val refineStep = max(1, coarseStep / 4)
        val refineLeft = max(minLeft, bestLeft - coarseStep)
        val refineRight = min(maxLeft, bestLeft + coarseStep)
        val refineTop = max(minTop, bestTop - coarseStep)
        val refineBottom = min(maxTop, bestTop + coarseStep)
        y = refineTop
        while (y <= refineBottom) {
            var x = refineLeft
            while (x <= refineRight) {
                val error = patchError(frame, signature, x, y, patchWidth, patchHeight)
                if (error < bestError) {
                    bestError = error
                    bestLeft = x
                    bestTop = y
                }
                x += refineStep
            }
            y += refineStep
        }

        val centerX = (bestLeft + patchWidth * 0.5f) / max(1, frame.width - 1)
        val centerY = (bestTop + patchHeight * 0.5f) / max(1, frame.height - 1)
        val dx = centerX - previousX
        val dy = centerY - previousY
        val distance = sqrt(dx * dx + dy * dy)
        if (distance > if (roiOnly) config.searchRadius * 2.2f else 0.80f) return null
        if (bestError > PATCH_ERROR_LIMIT) return null

        val confidence = (1f - bestError / PATCH_ERROR_LIMIT).coerceIn(0f, 1f)
        val score = bestError + distance * 0.012f
        return Candidate(
            centerX = centerX,
            centerY = centerY,
            left = bestLeft,
            top = bestTop,
            right = bestLeft + patchWidth - 1,
            bottom = bestTop + patchHeight - 1,
            confidence = confidence,
            score = score
        )
    }

    private fun patchError(
        frame: HsvFrame,
        signature: FloatArray,
        left: Int,
        top: Int,
        width: Int,
        height: Int
    ): Float {
        var totalError = 0f
        var signatureIndex = 0
        for (row in 0 until PATCH_GRID) {
            val y = (top + ((row + 0.5f) * height / PATCH_GRID).toInt())
                .coerceIn(0, frame.height - 1)
            for (column in 0 until PATCH_GRID) {
                val x = (left + ((column + 0.5f) * width / PATCH_GRID).toInt())
                    .coerceIn(0, frame.width - 1)
                val frameIndex = y * frame.width + x
                val red = frame.red[frameIndex].toInt() and 0xff
                val green = frame.green[frameIndex].toInt() and 0xff
                val blue = frame.blue[frameIndex].toInt() and 0xff
                val sum = max(1, red + green + blue).toFloat()
                val redChroma = red / sum
                val greenChroma = green / sum
                val blueChroma = blue / sum
                val brightness = sum / 765f

                val chromaError = (
                    abs(redChroma - signature[signatureIndex]) +
                    abs(greenChroma - signature[signatureIndex + 1]) +
                    abs(blueChroma - signature[signatureIndex + 2])
                ) * 0.5f
                val brightnessError = abs(brightness - signature[signatureIndex + 3])
                totalError += chromaError * 0.82f + brightnessError * 0.18f
                signatureIndex += PATCH_CHANNELS
            }
        }
        return totalError / (PATCH_GRID * PATCH_GRID)
    }

    private fun findCandidate(
        frame: HsvFrame,
        seed: TrackSeed,
        previousX: Float,
        previousY: Float,
        config: TrackerConfig,
        roiOnly: Boolean,
        maximumDistance: Float
    ): Candidate? {
        if (!frame.hasHsv) return null
        val radiusX = if (roiOnly) max(5, (frame.width * config.searchRadius).toInt()) else frame.width
        val radiusY = if (roiOnly) max(5, (frame.height * config.searchRadius).toInt()) else frame.height
        val centerGridX = (previousX * (frame.width - 1)).toInt()
        val centerGridY = (previousY * (frame.height - 1)).toInt()
        val left = if (roiOnly) max(0, centerGridX - radiusX) else 0
        val right = if (roiOnly) min(frame.width - 1, centerGridX + radiusX) else frame.width - 1
        val top = if (roiOnly) max(0, centerGridY - radiusY) else 0
        val bottom = if (roiOnly) min(frame.height - 1, centerGridY + radiusY) else frame.height - 1

        val total = frame.count
        for (y in top..bottom) {
            var index = y * frame.width + left
            for (x in left..right) {
                val error = colorMatchError(
                    targetHue = seed.hue,
                    targetSaturation = seed.saturation,
                    targetValue = seed.value,
                    sampleHue = (frame.hue[index].toInt() and 0xff) * (360f / 255f),
                    sampleSaturation = (frame.saturation[index].toInt() and 0xff) / 255f,
                    sampleValue = (frame.value[index].toInt() and 0xff) / 255f,
                    hueTolerance = config.hueTolerance,
                    saturationTolerance = config.saturationTolerance,
                    lightingToleranceEv = config.lightingToleranceEv
                )
                mask[index] = if (error <= 1f) 1 else 0
                if (error <= 1f) errorMap[index] = error
                index++
            }
        }

        visitStamp++
        if (visitStamp == Int.MAX_VALUE) {
            visited.fill(0)
            visitStamp = 1
        }

        var best: Candidate? = null
        val minimumPixels = max(config.minRegionPixels, (total * config.minRegionFraction).toInt())
        val maximumPixels = (total * 0.28f).toInt()

        for (startY in top..bottom) {
            var start = startY * frame.width + left
            for (startX in left..right) {
                if (mask[start].toInt() == 0 || visited[start] == visitStamp) {
                    start++
                    continue
                }

                var head = 0
                var tail = 0
                queue[tail++] = start
                visited[start] = visitStamp

                var sumX = 0L
                var sumY = 0L
                var errorSum = 0f
                var minX = frame.width
                var minY = frame.height
                var maxX = 0
                var maxY = 0

                while (head < tail) {
                    val current = queue[head++]
                    val x = current % frame.width
                    val y = current / frame.width
                    sumX += x
                    sumY += y
                    errorSum += errorMap[current]
                    minX = min(minX, x)
                    minY = min(minY, y)
                    maxX = max(maxX, x)
                    maxY = max(maxY, y)

                    if (x > left) tail = enqueue(current - 1, mask, visited, queue, tail)
                    if (x < right) tail = enqueue(current + 1, mask, visited, queue, tail)
                    if (y > top) tail = enqueue(current - frame.width, mask, visited, queue, tail)
                    if (y < bottom) tail = enqueue(current + frame.width, mask, visited, queue, tail)
                }

                if (tail >= minimumPixels && tail <= maximumPixels) {
                    val cx = sumX.toFloat() / tail / max(1, frame.width - 1)
                    val cy = sumY.toFloat() / tail / max(1, frame.height - 1)
                    val dx = cx - previousX
                    val dy = cy - previousY
                    val distance = sqrt(dx * dx + dy * dy)
                    val confidence = (1f - errorSum / tail).coerceIn(0f, 1f)
                    if (distance <= maximumDistance && confidence >= 0.52f) {
                        val score = sqrt(tail.toFloat()) * confidence * exp(-distance * 8f)
                        if (best == null || score > best.score) {
                            best = Candidate(
                                centerX = cx,
                                centerY = cy,
                                left = minX,
                                top = minY,
                                right = maxX,
                                bottom = maxY,
                                confidence = confidence,
                                score = score
                            )
                        }
                    }
                }
                start++
            }
        }
        return best
    }

    private fun enqueue(
        index: Int,
        pixels: ByteArray,
        marks: IntArray,
        workQueue: IntArray,
        tail: Int
    ): Int {
        if (pixels[index].toInt() != 0 && marks[index] != visitStamp) {
            marks[index] = visitStamp
            workQueue[tail] = index
            return tail + 1
        }
        return tail
    }

    private fun buildFrame(
        image: ImageProxy,
        mirrorX: Boolean,
        step: Int,
        includeHsv: Boolean
    ): HsvFrame? {
        if (image.format != android.graphics.ImageFormat.YUV_420_888) return null
        if (image.planes.size < 3) return null
        if (image.image == null) return null

        val sourceWidth = image.width
        val sourceHeight = image.height
        val rotation = image.imageInfo.rotationDegrees
        val displayWidth = if (rotation == 90 || rotation == 270) sourceHeight else sourceWidth
        val displayHeight = if (rotation == 90 || rotation == 270) sourceWidth else sourceHeight
        val pixelStep = step.coerceIn(1, 6)
        val gridWidth = max(1, ceil(displayWidth / pixelStep.toFloat()).toInt())
        val gridHeight = max(1, ceil(displayHeight / pixelStep.toFloat()).toInt())
        val count = gridWidth * gridHeight

        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]
        val yBuffer = yPlane.buffer
        val uBuffer = uPlane.buffer
        val vBuffer = vPlane.buffer
        val reusable = spareFrame
        val frame = if (reusable != null && reusable.red.size >= count) {
            reusable.width = gridWidth
            reusable.height = gridHeight
            reusable.hasHsv = includeHsv
            reusable
        } else {
            HsvFrame(
                gridWidth,
                gridHeight,
                ByteArray(count),
                ByteArray(count),
                ByteArray(count),
                ByteArray(count),
                ByteArray(count),
                ByteArray(count),
                includeHsv
            )
        }

        for (gy in 0 until gridHeight) {
            val displayY = min(displayHeight - 1, gy * pixelStep + pixelStep / 2)
            for (gx in 0 until gridWidth) {
                var displayX = min(displayWidth - 1, gx * pixelStep + pixelStep / 2)
                if (mirrorX) displayX = displayWidth - 1 - displayX

                val rawX: Int
                val rawY: Int
                when (rotation) {
                    90 -> {
                        rawX = displayY
                        rawY = sourceHeight - 1 - displayX
                    }
                    180 -> {
                        rawX = sourceWidth - 1 - displayX
                        rawY = sourceHeight - 1 - displayY
                    }
                    270 -> {
                        rawX = sourceWidth - 1 - displayY
                        rawY = displayX
                    }
                    else -> {
                        rawX = displayX
                        rawY = displayY
                    }
                }

                val safeX = rawX.coerceIn(0, sourceWidth - 1)
                val safeY = rawY.coerceIn(0, sourceHeight - 1)
                val yIndex = (safeY * yPlane.rowStride + safeX * yPlane.pixelStride)
                    .coerceIn(0, yBuffer.limit() - 1)
                val uvX = safeX / 2
                val uvY = safeY / 2
                val uIndex = (uvY * uPlane.rowStride + uvX * uPlane.pixelStride)
                    .coerceIn(0, uBuffer.limit() - 1)
                val vIndex = (uvY * vPlane.rowStride + uvX * vPlane.pixelStride)
                    .coerceIn(0, vBuffer.limit() - 1)

                val yy = (yBuffer.get(yIndex).toInt() and 0xff) - 16
                val uu = (uBuffer.get(uIndex).toInt() and 0xff) - 128
                val vv = (vBuffer.get(vIndex).toInt() and 0xff) - 128
                val luminance = max(0, yy)
                val red = ((298 * luminance + 409 * vv + 128) shr 8).coerceIn(0, 255)
                val green = ((298 * luminance - 100 * uu - 208 * vv + 128) shr 8).coerceIn(0, 255)
                val blue = ((298 * luminance + 516 * uu + 128) shr 8).coerceIn(0, 255)
                val index = gy * gridWidth + gx

                frame.red[index] = red.toByte()
                frame.green[index] = green.toByte()
                frame.blue[index] = blue.toByte()

                if (includeHsv) {
                    val maximum = max(red, max(green, blue))
                    val minimum = min(red, min(green, blue))
                    val delta = maximum - minimum
                    var hueDegrees = 0f
                    if (delta != 0) {
                        hueDegrees = when (maximum) {
                            red -> 60f * (((green - blue).toFloat() / delta) % 6f)
                            green -> 60f * ((blue - red).toFloat() / delta + 2f)
                            else -> 60f * ((red - green).toFloat() / delta + 4f)
                        }
                        if (hueDegrees < 0f) hueDegrees += 360f
                    }
                    val sat = if (maximum == 0) 0f else delta.toFloat() / maximum
                    frame.hue[index] = (hueDegrees * (255f / 360f)).toInt().coerceIn(0, 255).toByte()
                    frame.saturation[index] = (sat * 255f).toInt().coerceIn(0, 255).toByte()
                    frame.value[index] = maximum.toByte()
                }
            }
        }
        return frame
    }
}

/**
 * Returns a normalized color error. Values <= 1 pass the configured thresholds.
 * Brightness uses EV/stops, while hue and chroma keep the identity of the color stable.
 */
internal fun colorMatchError(
    targetHue: Float,
    targetSaturation: Float,
    targetValue: Float,
    sampleHue: Float,
    sampleSaturation: Float,
    sampleValue: Float,
    hueTolerance: Float,
    saturationTolerance: Float,
    lightingToleranceEv: Float
): Float {
    val hueDeltaRaw = abs(targetHue - sampleHue) % 360f
    val hueDelta = min(hueDeltaRaw, 360f - hueDeltaRaw)
    val hueLimit = hueTolerance.coerceAtLeast(1f)
    val saturationLimit = saturationTolerance.coerceAtLeast(0.025f)
    val lightLimit = lightingToleranceEv.coerceAtLeast(0.035f)

    val hueError = if (targetSaturation < 0.09f && sampleSaturation < 0.15f) {
        0f
    } else {
        hueDelta / hueLimit
    }
    val saturationError = abs(targetSaturation - sampleSaturation) / saturationLimit
    val targetBrightness = (targetValue.coerceIn(0f, 1f) + 0.025f)
    val sampleBrightness = (sampleValue.coerceIn(0f, 1f) + 0.025f)
    val lightErrorEv = abs(ln(sampleBrightness / targetBrightness) / ln(2f))
    val lightError = lightErrorEv / lightLimit

    if (hueError > 1f || saturationError > 1f || lightError > 1f || sampleValue < 0.035f) {
        return 2f + max(hueError, max(saturationError, lightError))
    }
    return sqrt(
        hueError * hueError * 0.52f +
            saturationError * saturationError * 0.28f +
            lightError * lightError * 0.20f
    )
}
