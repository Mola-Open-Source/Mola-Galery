package id.mola.galery.data

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class SmoothMotionResolution(val label: String, val maxShortSide: Int?) {
    LIGHT("Light", 480),
    BALANCED("Balanced", 720),
    SMART("Smart", 1080),
    ORIGINAL("Original", null)
}

fun smoothMotionProcessSize(
    width: Int,
    height: Int,
    resolution: SmoothMotionResolution
): Pair<Int, Int> {
    val safeWidth = max(2, width)
    val safeHeight = max(2, height)
    val maxShortSide = resolution.maxShortSide ?: return safeWidth to safeHeight
    val shortSide = min(safeWidth, safeHeight)
    if (shortSide <= maxShortSide) return safeWidth to safeHeight
    val scale = maxShortSide.toFloat() / shortSide.toFloat()
    val scaledWidth = max(2, (safeWidth * scale).roundToInt())
    val scaledHeight = max(2, (safeHeight * scale).roundToInt())
    return max(2, scaledWidth - scaledWidth % 2) to
        max(2, scaledHeight - scaledHeight % 2)
}

fun smoothMotionOutputFrameCount(durationMs: Long): Int {
    val frames = (durationMs.coerceAtLeast(1L) * 60L + 999L) / 1000L
    return frames.coerceIn(2L, Int.MAX_VALUE.toLong()).toInt()
}

class MotionInterpolator(
    private val context: Context,
    private val width: Int,
    private val height: Int
) {
    private val environment: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val paddedWidth = ((width + 63) / 64) * 64
    private val paddedHeight = ((height + 63) / 64) * 64
    private val planeSize = paddedWidth * paddedHeight
    private val pixels = IntArray(width * height)
    private val firstBuffer: FloatBuffer = directFloatBuffer(planeSize * 3)
    private val secondBuffer: FloatBuffer = directFloatBuffer(planeSize * 3)
    private val timestepBuffer: FloatBuffer = directFloatBuffer(1)
    private val outputBitmap: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val outputPixels = IntArray(width * height)
    private var session: OrtSession = createSession(forcePlainCpu = false)
    private var plainCpu = false

    fun interpolate(first: Bitmap, second: Bitmap, timestep: Float): Bitmap {
        require(first.width == width && first.height == height)
        require(second.width == width && second.height == height)
        fillBuffer(first, firstBuffer)
        fillBuffer(second, secondBuffer)
        timestepBuffer.clear()
        timestepBuffer.put(timestep.coerceIn(0f, 1f))
        timestepBuffer.rewind()
        return try {
            runOnce()
        } catch (error: Throwable) {
            if (plainCpu || error is OutOfMemoryError) throw error
            plainCpu = true
            runCatching { session.close() }
            session = createSession(forcePlainCpu = true)
            firstBuffer.rewind()
            secondBuffer.rewind()
            timestepBuffer.rewind()
            runOnce()
        }
    }

    private fun createSession(forcePlainCpu: Boolean): OrtSession {
        return createOrtSession(
            context,
            SmoothMotionModel,
            SmoothMotionModel.file(context, "smooth_motion.onnx").absolutePath,
            threads = 6,
            lowMemory = true,
            forcePlainCpu = forcePlainCpu
        )
    }

    private fun runOnce(): Bitmap {
        val shape = longArrayOf(1, 3, paddedHeight.toLong(), paddedWidth.toLong())
        val firstTensor = OnnxTensor.createTensor(environment, firstBuffer, shape)
        val secondTensor = OnnxTensor.createTensor(environment, secondBuffer, shape)
        val timestepTensor = OnnxTensor.createTensor(
            environment,
            timestepBuffer,
            longArrayOf(1, 1, 1, 1)
        )
        try {
            val result = session.run(
                mapOf(
                    "img0" to firstTensor,
                    "img1" to secondTensor,
                    "timestep" to timestepTensor
                )
            )
            try {
                val tensor = result[0] as? OnnxTensor
                    ?: throw OrtException("Smooth Motion model returned no frame")
                val values = tensor.floatBuffer
                if (values.remaining() < planeSize * 3) {
                    throw OrtException("Smooth Motion model returned an incomplete frame")
                }
                var outputIndex = 0
                for (y in 0 until height) {
                    val rowOffset = y * paddedWidth
                    for (x in 0 until width) {
                        val offset = rowOffset + x
                        val red = values.get(offset)
                        val green = values.get(planeSize + offset)
                        val blue = values.get(planeSize * 2 + offset)
                        if (!red.isFinite() || !green.isFinite() || !blue.isFinite()) {
                            throw OrtException("Smooth Motion model returned invalid pixels")
                        }
                        outputPixels[outputIndex++] = (0xFF shl 24) or
                            ((red * 255f).roundToInt().coerceIn(0, 255) shl 16) or
                            ((green * 255f).roundToInt().coerceIn(0, 255) shl 8) or
                            (blue * 255f).roundToInt().coerceIn(0, 255)
                    }
                }
                outputBitmap.setPixels(outputPixels, 0, width, 0, 0, width, height)
                return outputBitmap
            } finally {
                result.close()
            }
        } finally {
            firstTensor.close()
            secondTensor.close()
            timestepTensor.close()
            firstBuffer.rewind()
            secondBuffer.rewind()
            timestepBuffer.rewind()
        }
    }

    private fun fillBuffer(bitmap: Bitmap, buffer: FloatBuffer) {
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        buffer.clear()
        for (channel in 0 until 3) {
            val shift = when (channel) {
                0 -> 16
                1 -> 8
                else -> 0
            }
            for (y in 0 until paddedHeight) {
                val sourceY = reflectIndex(y, height)
                val rowOffset = sourceY * width
                for (x in 0 until paddedWidth) {
                    val sourceX = reflectIndex(x, width)
                    val pixel = pixels[rowOffset + sourceX]
                    buffer.put(((pixel shr shift) and 0xFF) / 255f)
                }
            }
        }
        buffer.rewind()
    }

    private fun reflectIndex(index: Int, size: Int): Int {
        if (size <= 1) return 0
        if (index < size) return index
        val period = (size - 1) * 2
        val folded = index % period
        return if (folded < size) folded else period - folded
    }

    private fun directFloatBuffer(size: Int): FloatBuffer {
        return ByteBuffer.allocateDirect(size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
    }

    fun close() {
        runCatching { session.close() }
        if (!outputBitmap.isRecycled) outputBitmap.recycle()
    }
}
