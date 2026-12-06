package com.efwiz.searsher.tracking

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.camera.core.ImageProxy
import com.efwiz.searsher.diagnostics.DiagnosticLog
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.ImageProcessingOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

data class HandPoint(val x: Float, val y: Float, val z: Float)

data class TrackedHand(
    val handedness: String,
    val confidence: Float,
    val landmarks: List<HandPoint>
)

data class HandFrame(
    val hands: List<TrackedHand>,
    val latencyMs: Float,
    val imageWidth: Int,
    val imageHeight: Int
)

/**
 * Single-thread-owned MediaPipe LIVE_STREAM engine.
 *
 * The camera frame is wrapped directly as an MPImage, without a Bitmap copy. Its ImageProxy
 * stays open until the asynchronous MediaPipe callback, while CameraX KEEP_ONLY_LATEST discards
 * intermediate frames. This avoids stale-frame queues and premature camera-buffer reuse.
 */
class HandTrackingEngine(
    context: Context,
    maxHands: Int,
    preferGpu: Boolean,
    private val onResult: (HandFrame) -> Unit,
    private val onError: (Throwable) -> Unit
) : AutoCloseable {

    private var landmarker: HandLandmarker? = null
    private val inferenceInFlight = AtomicBoolean(false)
    private val inFlightProxy = AtomicReference<ImageProxy?>(null)

    @Volatile
    private var lastRotationDegrees: Int = 0

    @Volatile
    private var lastTimestampMs: Long = 0L

    @Volatile
    var delegateName: String = "CPU"
        private set

    init {
        val delegates = if (preferGpu) {
            listOf(Delegate.GPU, Delegate.CPU)
        } else {
            listOf(Delegate.CPU)
        }

        var lastFailure: Throwable? = null
        for (delegate in delegates) {
            try {
                landmarker = createLandmarker(
                    context = context.applicationContext,
                    maxHands = maxHands.coerceIn(1, 2),
                    delegate = delegate
                )
                delegateName = if (delegate == Delegate.GPU) "GPU" else "CPU"
                DiagnosticLog.record("HAND_ENGINE_READY delegate=$delegateName maxHands=$maxHands")
                break
            } catch (error: Throwable) {
                lastFailure = error
                DiagnosticLog.recordError("hand_landmarker_init_$delegate", error)
            }
        }

        if (landmarker == null) {
            throw IllegalStateException(
                "Не удалось запустить MediaPipe Hand Landmarker ни на GPU, ни на CPU.",
                lastFailure
            )
        }
    }

    private fun createLandmarker(
        context: Context,
        maxHands: Int,
        delegate: Delegate
    ): HandLandmarker {
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath(MODEL_ASSET)
            .setDelegate(delegate)
            .build()

        val options = HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumHands(maxHands)
            .setMinHandDetectionConfidence(DEFAULT_CONFIDENCE)
            .setMinHandPresenceConfidence(DEFAULT_CONFIDENCE)
            .setMinTrackingConfidence(DEFAULT_CONFIDENCE)
            .setResultListener(this::handleResult)
            .setErrorListener(this::handleError)
            .build()

        return HandLandmarker.createFromOptions(context, options)
    }

    /**
     * Submit without copying pixels. The ImageProxy is released only after MediaPipe finishes
     * the asynchronous inference. Intermediate camera frames are intentionally skipped.
     */
    fun analyze(imageProxy: ImageProxy) {
        if (!inferenceInFlight.compareAndSet(false, true)) {
            imageProxy.close()
            return
        }

        inFlightProxy.set(imageProxy)
        try {
            lastRotationDegrees = imageProxy.imageInfo.rotationDegrees
            val mpImage = createTightlyPackedRgbaMpImage(imageProxy)
            // The MPImage now owns an independent Bitmap, so return the camera buffer
            // immediately instead of holding it during asynchronous inference.
            if (inFlightProxy.compareAndSet(imageProxy, null)) imageProxy.close()

            val imageOptions = ImageProcessingOptions.builder()
                .setRotationDegrees(lastRotationDegrees)
                .build()

            val timestamp = SystemClock.uptimeMillis().coerceAtLeast(lastTimestampMs + 1L)
            lastTimestampMs = timestamp

            val task = landmarker ?: throw IllegalStateException("Hand Landmarker is closed.")
            task.detectAsync(mpImage, imageOptions, timestamp)
        } catch (error: Throwable) {
            releaseInFlightFrame()
            onError(error)
        }
    }

    /**
     * CameraX RGBA planes may have padded rows. MediaPipe's Android image wrapper
     * requires a tightly packed RGBA_8888 image, so copy using the actual row and
     * pixel strides into an independent ARGB_8888 Bitmap.
     */
    private fun createTightlyPackedRgbaMpImage(imageProxy: ImageProxy): MPImage {
        val width = imageProxy.width
        val height = imageProxy.height
        val plane = imageProxy.planes.firstOrNull()
            ?: throw IllegalStateException("CameraX RGBA image has no pixel plane.")
        val source = plane.buffer.duplicate()
        val base = source.position()
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        if (pixelStride < 4) {
            throw IllegalStateException("Unexpected RGBA pixel stride: $pixelStride")
        }

        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val rowStart = base + y * rowStride
            for (x in 0 until width) {
                val offset = rowStart + x * pixelStride
                if (offset + 3 >= source.limit()) {
                    throw IllegalStateException(
                        "RGBA plane is shorter than its row/pixel strides require."
                    )
                }
                val red = source.get(offset).toInt() and 0xFF
                val green = source.get(offset + 1).toInt() and 0xFF
                val blue = source.get(offset + 2).toInt() and 0xFF
                val alpha = source.get(offset + 3).toInt() and 0xFF
                pixels[y * width + x] =
                    (alpha shl 24) or (red shl 16) or (green shl 8) or blue
            }
        }

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        return BitmapImageBuilder(bitmap).build()
    }

    private fun releaseInFlightFrame() {
        val proxy = inFlightProxy.getAndSet(null)
        runCatching { proxy?.close() }
        inferenceInFlight.set(false)
    }

    private fun handleResult(result: HandLandmarkerResult, inputImage: MPImage) {
        try {
            val rotated = lastRotationDegrees == 90 || lastRotationDegrees == 270
            val imageWidth = (if (rotated) inputImage.height else inputImage.width).coerceAtLeast(1)
            val imageHeight = (if (rotated) inputImage.width else inputImage.height).coerceAtLeast(1)

            val handednesses = result.handedness()
            val hands = result.landmarks().mapIndexed { index, points ->
                val category = handednesses.getOrNull(index)?.firstOrNull()
                TrackedHand(
                    handedness = category?.categoryName()?.takeIf { it.isNotBlank() } ?: "Hand",
                    confidence = category?.score() ?: 0f,
                    landmarks = points.map { point ->
                        HandPoint(point.x(), point.y(), point.z())
                    }
                )
            }

            val latency = (SystemClock.uptimeMillis() - result.timestampMs())
                .toFloat()
                .coerceAtLeast(0f)

            onResult(HandFrame(hands, latency, imageWidth, imageHeight))
        } catch (error: Throwable) {
            onError(error)
        } finally {
            releaseInFlightFrame()
        }
    }

    private fun handleError(error: RuntimeException) {
        releaseInFlightFrame()
        DiagnosticLog.recordError("hand_landmarker_runtime", error)
        onError(error)
    }

    override fun close() {
        releaseInFlightFrame()
        runCatching { landmarker?.close() }
        landmarker = null
        DiagnosticLog.record("HAND_ENGINE_CLOSED")
    }

    companion object {
        private const val MODEL_ASSET = "hand_landmarker.task"
        private const val DEFAULT_CONFIDENCE = 0.5f
    }
}
