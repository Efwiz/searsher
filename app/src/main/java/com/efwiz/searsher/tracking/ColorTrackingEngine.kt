package com.efwiz.searsher.tracking

import android.graphics.Color as AndroidColor
import androidx.camera.core.ImageProxy
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import java.util.concurrent.atomic.AtomicReference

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
    val visible: Boolean
)

private data class RgbFrame(
    val width: Int,
    val height: Int,
    val pixels: IntArray
) {
    val count: Int get() = width * height
}

class ColorTrackingEngine {
    private val seeds = AtomicReference<List<TrackSeed>>(emptyList())
    @Volatile private var latestFrame: RgbFrame? = null
    private val previousCenters = HashMap<Long, Pair<Float, Float>>()

    fun setTargets(targets: List<TrackSeed>) {
        seeds.set(targets.toList())
    }

    fun sampleAt(normalizedX: Float, normalizedY: Float): Int? {
        val frame = latestFrame ?: return null
        val cx = (normalizedX.coerceIn(0f, 1f) * (frame.width - 1)).toInt()
        val cy = (normalizedY.coerceIn(0f, 1f) * (frame.height - 1)).toInt()
        val radius = 2
        var red = 0
        var green = 0
        var blue = 0
        var samples = 0

        for (y in max(0, cy - radius)..min(frame.height - 1, cy + radius)) {
            for (x in max(0, cx - radius)..min(frame.width - 1, cx + radius)) {
                val color = frame.pixels[y * frame.width + x]
                red += AndroidColor.red(color)
                green += AndroidColor.green(color)
                blue += AndroidColor.blue(color)
                samples++
            }
        }
        if (samples == 0) return null
        return AndroidColor.rgb(red / samples, green / samples, blue / samples)
    }

    fun analyze(image: ImageProxy, mirrorX: Boolean): List<TrackResult> {
        val frame = buildFrame(image, mirrorX) ?: return emptyList()
        latestFrame = frame

        val activeTargets = seeds.get()
        if (activeTargets.isEmpty()) {
            previousCenters.clear()
            return emptyList()
        }

        val activeIds = activeTargets.mapTo(HashSet()) { it.id }
        previousCenters.keys.retainAll(activeIds)

        return activeTargets.map { seed ->
            val previous = previousCenters[seed.id] ?: (seed.startX to seed.startY)
            val detected = locateColor(frame, seed, previous)
            if (detected.visible) {
                previousCenters[seed.id] = detected.centerX to detected.centerY
            }
            detected
        }
    }

    private fun buildFrame(image: ImageProxy, mirrorX: Boolean): RgbFrame? {
        val source = image.image ?: return null
        if (source.planes.size < 3) return null

        val rotation = image.imageInfo.rotationDegrees
        val sourceWidth = image.width
        val sourceHeight = image.height
        val displayWidth = if (rotation == 90 || rotation == 270) sourceHeight else sourceWidth
        val displayHeight = if (rotation == 90 || rotation == 270) sourceWidth else sourceHeight
        val step = 4
        val gridWidth = max(1, ceil(displayWidth / step.toFloat()).toInt())
        val gridHeight = max(1, ceil(displayHeight / step.toFloat()).toInt())

        val yPlane = source.planes[0]
        val uPlane = source.planes[1]
        val vPlane = source.planes[2]
        val yBuffer = yPlane.buffer
        val uBuffer = uPlane.buffer
        val vBuffer = vPlane.buffer
        val pixels = IntArray(gridWidth * gridHeight)

        for (gy in 0 until gridHeight) {
            val displayY = min(displayHeight - 1, gy * step + step / 2)
            for (gx in 0 until gridWidth) {
                var displayX = min(displayWidth - 1, gx * step + step / 2)
                if (mirrorX) displayX = displayWidth - 1 - displayX

                val raw = displayToRaw(
                    displayX, displayY,
                    sourceWidth, sourceHeight,
                    rotation
                )
                val rawX = raw.first.coerceIn(0, sourceWidth - 1)
                val rawY = raw.second.coerceIn(0, sourceHeight - 1)

                val yIndex = rawY * yPlane.rowStride + rawX * yPlane.pixelStride
                val uvX = rawX / 2
                val uvY = rawY / 2
                val uIndex = uvY * uPlane.rowStride + uvX * uPlane.pixelStride
                val vIndex = uvY * vPlane.rowStride + uvX * vPlane.pixelStride

                val yy = (yBuffer.get(yIndex).toInt() and 0xff).toFloat()
                val uu = (uBuffer.get(uIndex).toInt() and 0xff).toFloat() - 128f
                val vv = (vBuffer.get(vIndex).toInt() and 0xff).toFloat() - 128f
                val c = max(0f, yy - 16f)

                val red = (1.164f * c + 1.596f * vv).toInt().coerceIn(0, 255)
                val green = (1.164f * c - 0.392f * uu - 0.813f * vv).toInt().coerceIn(0, 255)
                val blue = (1.164f * c + 2.017f * uu).toInt().coerceIn(0, 255)

                pixels[gy * gridWidth + gx] = AndroidColor.rgb(red, green, blue)
            }
        }

        return RgbFrame(gridWidth, gridHeight, pixels)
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

    private fun locateColor(
        frame: RgbFrame,
        seed: TrackSeed,
        previous: Pair<Float, Float>
    ): TrackResult {
        val total = frame.count
        val mask = BooleanArray(total)
        val hsv = FloatArray(3)

        for (index in 0 until total) {
            AndroidColor.colorToHSV(frame.pixels[index], hsv)
            val hueDifference = hueDistance(hsv[0], seed.hue)
            val saturationDifference = abs(hsv[1] - seed.saturation)
            val valueDifference = abs(hsv[2] - seed.value)

            val hueMatches = seed.saturation < 0.16f || hueDifference <= 20f
            val saturationMatches = seed.saturation < 0.16f || saturationDifference <= 0.38f
            val valueMatches = valueDifference <= 0.42f
            mask[index] = hueMatches && saturationMatches && valueMatches
        }

        val visited = BooleanArray(total)
        val queue = IntArray(total)
        var bestScore = 0f
        var bestCount = 0
        var bestX = 0f
        var bestY = 0f
        var bestLeft = 0
        var bestTop = 0
        var bestRight = 0
        var bestBottom = 0
        val previousX = previous.first.coerceIn(0f, 1f)
        val previousY = previous.second.coerceIn(0f, 1f)

        for (start in 0 until total) {
            if (!mask[start] || visited[start]) continue

            var head = 0
            var tail = 0
            queue[tail++] = start
            visited[start] = true
            var sumX = 0L
            var sumY = 0L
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
                minX = min(minX, x)
                minY = min(minY, y)
                maxX = max(maxX, x)
                maxY = max(maxY, y)

                if (x > 0) addNeighbor(current - 1, mask, visited, queue, tail).also { tail = it }
                if (x + 1 < frame.width) addNeighbor(current + 1, mask, visited, queue, tail).also { tail = it }
                if (y > 0) addNeighbor(current - frame.width, mask, visited, queue, tail).also { tail = it }
                if (y + 1 < frame.height) addNeighbor(current + frame.width, mask, visited, queue, tail).also { tail = it }
            }

            val count = tail
            if (count < 3 || count > total * 0.22f) continue

            val centerX = (sumX.toFloat() / count / max(1, frame.width - 1)).coerceIn(0f, 1f)
            val centerY = (sumY.toFloat() / count / max(1, frame.height - 1)).coerceIn(0f, 1f)
            val dx = centerX - previousX
            val dy = centerY - previousY
            val distance = sqrt(dx * dx + dy * dy)
            if (distance > 0.48f) continue

            val score = count / (1f + distance * 10f)
            if (score > bestScore) {
                bestScore = score
                bestCount = count
                bestX = centerX
                bestY = centerY
                bestLeft = minX
                bestTop = minY
                bestRight = maxX
                bestBottom = maxY
            }
        }

        if (bestCount == 0) {
            return TrackResult(
                seed.id, previousX, previousY,
                previousX - 0.018f, previousY - 0.018f,
                previousX + 0.018f, previousY + 0.018f,
                false
            )
        }

        val smoothX = previousX * 0.58f + bestX * 0.42f
        val smoothY = previousY * 0.58f + bestY * 0.42f
        val padX = 0.012f
        val padY = 0.012f
        return TrackResult(
            id = seed.id,
            centerX = smoothX,
            centerY = smoothY,
            left = (bestLeft.toFloat() / frame.width - padX).coerceIn(0f, 1f),
            top = (bestTop.toFloat() / frame.height - padY).coerceIn(0f, 1f),
            right = ((bestRight + 1f) / frame.width + padX).coerceIn(0f, 1f),
            bottom = ((bestBottom + 1f) / frame.height + padY).coerceIn(0f, 1f),
            visible = true
        )
    }

    private fun addNeighbor(
        index: Int,
        mask: BooleanArray,
        visited: BooleanArray,
        queue: IntArray,
        tail: Int
    ): Int {
        if (mask[index] && !visited[index]) {
            visited[index] = true
            queue[tail] = index
            return tail + 1
        }
        return tail
    }

    private fun hueDistance(a: Float, b: Float): Float {
        val difference = abs(a - b) % 360f
        return min(difference, 360f - difference)
    }
}
