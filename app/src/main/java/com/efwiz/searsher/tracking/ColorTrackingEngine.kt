package com.efwiz.searsher.tracking

import androidx.camera.core.ImageProxy
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class TrackSeed(
    val id: Long,
    val name: String,
    val colorArgb: Int,
    val hue: Float,
    val saturation: Float,
    val value: Float,
    val startX: Float,
    val startY: Float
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
    val blue: ByteArray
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
    val count: Int,
    val confidence: Float,
    val score: Float
)

private data class TrackMemory(
    var x: Float,
    var y: Float,
    var lostFrames: Int = 0,
    var confidence: Float = 1f
)

/**
 * Single-threaded analyzer. Scratch arrays are retained and reused across frames;
 * the only per-frame allocations are compact byte planes published to the pipette.
 */
class ColorTrackingEngine {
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

    fun setTargets(value: List<TrackSeed>) {
        targets.set(value.toList())
    }

    @Synchronized
    fun sampleAt(normalizedX: Float, normalizedY: Float): Int? {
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
    fun analyze(
        image: ImageProxy,
        mirrorX: Boolean,
        config: TrackerConfig
    ): AnalysisSnapshot {
        val startNs = System.nanoTime()
        val frame = buildFrame(image, mirrorX, config.pixelStep) ?: return AnalysisSnapshot(emptyList(), 0f, 0f)
        val previousFrame = latestFrame
        latestFrame = frame
        spareFrame = previousFrame
        ensureScratch(frame.count)

        val nowNs = System.nanoTime()
        if (lastFrameNs != 0L) {
            val instantFps = (1_000_000_000f / (nowNs - lastFrameNs).coerceAtLeast(1L)).coerceIn(0f, 120f)
            smoothedFps = if (smoothedFps == 0f) instantFps else smoothedFps * 0.78f + instantFps * 0.22f
        }
        lastFrameNs = nowNs

        val activeTargets = targets.get()
        val activeIds = activeTargets.mapTo(HashSet()) { it.id }
        memories.keys.retainAll(activeIds)

        val results = ArrayList<TrackResult>(activeTargets.size)
        for (seed in activeTargets) {
            val memory = memories.getOrPut(seed.id) {
                TrackMemory(seed.startX.coerceIn(0f, 1f), seed.startY.coerceIn(0f, 1f))
            }

            val local = findCandidate(
                frame = frame,
                seed = seed,
                previousX = memory.x,
                previousY = memory.y,
                config = config,
                roiOnly = true,
                maximumDistance = config.searchRadius * 1.65f
            )

            var candidate = local
            if (candidate == null && config.allowGlobalReacquire &&
                memory.lostFrames >= config.reacquireAfterFrames
            ) {
                candidate = findCandidate(
                    frame = frame,
                    seed = seed,
                    previousX = memory.x,
                    previousY = memory.y,
                    config = config,
                    roiOnly = false,
                    maximumDistance = 0.58f
                )
            }

            if (candidate == null) {
                memory.lostFrames++
                results += TrackResult(
                    id = seed.id,
                    centerX = memory.x,
                    centerY = memory.y,
                    left = (memory.x - 0.018f).coerceIn(0f, 1f),
                    top = (memory.y - 0.018f).coerceIn(0f, 1f),
                    right = (memory.x + 0.018f).coerceIn(0f, 1f),
                    bottom = (memory.y + 0.018f).coerceIn(0f, 1f),
                    visible = false,
                    confidence = 0f
                )
                continue
            }

            memory.lostFrames = 0
            memory.confidence = candidate.confidence
            val alpha = (1f - config.smoothing.coerceIn(0f, 0.90f)).coerceIn(0.08f, 1f)
            memory.x += (candidate.centerX - memory.x) * alpha
            memory.y += (candidate.centerY - memory.y) * alpha

            val pad = 1f / max(1, frame.width.coerceAtMost(frame.height))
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
        return AnalysisSnapshot(results, smoothedFps, elapsedMs)
    }

    private fun ensureScratch(count: Int) {
        if (mask.size >= count) return
        mask = ByteArray(count)
        visited = IntArray(count)
        queue = IntArray(count)
        errorMap = FloatArray(count)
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
        val radiusX = if (roiOnly) max(5, (frame.width * config.searchRadius).toInt()) else frame.width
        val radiusY = if (roiOnly) max(5, (frame.height * config.searchRadius).toInt()) else frame.height
        val centerGridX = (previousX * (frame.width - 1)).toInt()
        val centerGridY = (previousY * (frame.height - 1)).toInt()
        val left = if (roiOnly) max(0, centerGridX - radiusX) else 0
        val right = if (roiOnly) min(frame.width - 1, centerGridX + radiusX) else frame.width - 1
        val top = if (roiOnly) max(0, centerGridY - radiusY) else 0
        val bottom = if (roiOnly) min(frame.height - 1, centerGridY + radiusY) else frame.height - 1

        val total = frame.count
        mask.fill(0, 0, total)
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
                if (error <= 1f) {
                    mask[index] = 1
                    errorMap[index] = error
                }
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
                                count = tail,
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

    private fun buildFrame(image: ImageProxy, mirrorX: Boolean, step: Int): HsvFrame? {
        if (image.format != android.graphics.ImageFormat.YUV_420_888) return null
        if (image.planes.size < 3) return null
        val source = image.image ?: return null

        val sourceWidth = image.width
        val sourceHeight = image.height
        val rotation = image.imageInfo.rotationDegrees
        val displayWidth = if (rotation == 90 || rotation == 270) sourceHeight else sourceWidth
        val displayHeight = if (rotation == 90 || rotation == 270) sourceWidth else sourceHeight
        val pixelStep = step.coerceIn(2, 8)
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
        val frame = if (reusable != null && reusable.hue.size >= count) {
            reusable.width = gridWidth
            reusable.height = gridHeight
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
                ByteArray(count)
            )
        }
        val hue = frame.hue
        val saturation = frame.saturation
        val value = frame.value
        val redPlane = frame.red
        val greenPlane = frame.green
        val bluePlane = frame.blue

        for (gy in 0 until gridHeight) {
            val displayY = min(displayHeight - 1, gy * pixelStep + pixelStep / 2)
            for (gx in 0 until gridWidth) {
                var displayX = min(displayWidth - 1, gx * pixelStep + pixelStep / 2)
                if (mirrorX) displayX = displayWidth - 1 - displayX

                val raw = displayToRaw(displayX, displayY, sourceWidth, sourceHeight, rotation)
                val rawX = raw.first.coerceIn(0, sourceWidth - 1)
                val rawY = raw.second.coerceIn(0, sourceHeight - 1)

                val yIndex = (rawY * yPlane.rowStride + rawX * yPlane.pixelStride).coerceIn(0, yBuffer.limit() - 1)
                val uvX = rawX / 2
                val uvY = rawY / 2
                val uIndex = (uvY * uPlane.rowStride + uvX * uPlane.pixelStride).coerceIn(0, uBuffer.limit() - 1)
                val vIndex = (uvY * vPlane.rowStride + uvX * vPlane.pixelStride).coerceIn(0, vBuffer.limit() - 1)

                val yy = (yBuffer.get(yIndex).toInt() and 0xff) - 16
                val uu = (uBuffer.get(uIndex).toInt() and 0xff) - 128
                val vv = (vBuffer.get(vIndex).toInt() and 0xff) - 128
                val luminance = max(0, yy)

                val r = ((298 * luminance + 409 * vv + 128) shr 8).coerceIn(0, 255)
                val g = ((298 * luminance - 100 * uu - 208 * vv + 128) shr 8).coerceIn(0, 255)
                val b = ((298 * luminance + 516 * uu + 128) shr 8).coerceIn(0, 255)
                val index = gy * gridWidth + gx

                redPlane[index] = r.toByte()
                greenPlane[index] = g.toByte()
                bluePlane[index] = b.toByte()

                val maximum = max(r, max(g, b))
                val minimum = min(r, min(g, b))
                val delta = maximum - minimum
                var hueDegrees = 0f
                if (delta != 0) {
                    hueDegrees = when (maximum) {
                        r -> 60f * (((g - b).toFloat() / delta) % 6f)
                        g -> 60f * ((b - r).toFloat() / delta + 2f)
                        else -> 60f * ((r - g).toFloat() / delta + 4f)
                    }
                    if (hueDegrees < 0f) hueDegrees += 360f
                }
                val sat = if (maximum == 0) 0f else delta.toFloat() / maximum
                hue[index] = (hueDegrees * (255f / 360f)).toInt().coerceIn(0, 255).toByte()
                saturation[index] = (sat * 255f).toInt().coerceIn(0, 255).toByte()
                value[index] = maximum.toByte()
            }
        }

        return frame
    }

    private fun displayToRaw(
        x: Int,
        y: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        rotation: Int
    ): Pair<Int, Int> = when (rotation) {
        90 -> y to (sourceHeight - 1 - x)
        180 -> (sourceWidth - 1 - x) to (sourceHeight - 1 - y)
        270 -> (sourceWidth - 1 - y) to x
        else -> x to y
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
