package com.efwiz.searsher.tracking

import androidx.camera.core.ImageProxy
import java.nio.ByteBuffer

/** OpenGL ES 3.1 compute tracker with a native C++ CPU fallback. */
internal class NativeTracker {
    private val handle: Long = if (libraryLoaded) {
        runCatching { nativeCreate() }.getOrDefault(0L)
    } else 0L

    val available: Boolean get() = handle != 0L
    val gpuAvailable: Boolean get() = available && runCatching {
        nativeIsGpuAvailable(handle)
    }.getOrDefault(false)
    val gpuActive: Boolean get() = available && runCatching {
        nativeIsGpuActive(handle)
    }.getOrDefault(false)
    val backendInfo: String get() = if (!available) "Kotlin fallback" else
        runCatching { nativeGpuInfo(handle) }.getOrDefault("Native CPU")

    fun process(
        image: ImageProxy,
        mirrorX: Boolean,
        scale: Int,
        packedTargets: FloatArray,
        preferGpu: Boolean
    ): FloatArray? {
        if (!available || image.planes.size < 3) return null
        val y = image.planes[0]
        val u = image.planes[1]
        val v = image.planes[2]
        return runCatching {
            nativeProcess(
                handle, y.buffer, y.buffer.position(), u.buffer, u.buffer.position(),
                v.buffer, v.buffer.position(), image.width, image.height,
                y.rowStride, y.pixelStride, u.rowStride, u.pixelStride,
                v.rowStride, v.pixelStride, image.imageInfo.rotationDegrees,
                mirrorX, scale.coerceIn(1, 12), packedTargets, preferGpu
            )
        }.getOrNull()
    }

    fun sampleRegion(left: Float, top: Float, right: Float, bottom: Float): RegionSample? {
        if (!available) return null
        val values = runCatching {
            nativeSampleRegion(handle, left, top, right, bottom)
        }.getOrNull() ?: return null
        if (values.size != 147) return null
        val color = android.graphics.Color.rgb(
            values[0].toInt().coerceIn(0, 255),
            values[1].toInt().coerceIn(0, 255),
            values[2].toInt().coerceIn(0, 255)
        )
        return RegionSample(color, values.copyOfRange(3, values.size))
    }

    fun close() {
        if (handle != 0L) runCatching { nativeDestroy(handle) }
    }

    private external fun nativeCreate(): Long
    private external fun nativeDestroy(handle: Long)
    private external fun nativeGpuInfo(handle: Long): String
    private external fun nativeIsGpuAvailable(handle: Long): Boolean
    private external fun nativeIsGpuActive(handle: Long): Boolean
    private external fun nativeSampleRegion(
        handle: Long, left: Float, top: Float, right: Float, bottom: Float
    ): FloatArray
    private external fun nativeProcess(
        handle: Long,
        yBuffer: ByteBuffer, yOffset: Int,
        uBuffer: ByteBuffer, uOffset: Int,
        vBuffer: ByteBuffer, vOffset: Int,
        sourceWidth: Int, sourceHeight: Int,
        yRowStride: Int, yPixelStride: Int,
        uRowStride: Int, uPixelStride: Int,
        vRowStride: Int, vPixelStride: Int,
        rotation: Int, mirrorX: Boolean, scale: Int,
        packedTargets: FloatArray, preferGpu: Boolean
    ): FloatArray

    companion object {
        private val libraryLoaded = runCatching {
            System.loadLibrary("searsher_native")
        }.isSuccess
    }
}
