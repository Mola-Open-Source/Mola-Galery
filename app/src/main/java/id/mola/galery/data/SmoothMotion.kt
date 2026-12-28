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
    private val outputHdrBitmap: Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.RGBA_F16)
    private val hdrPixels = ShortArray(width * height * 4)
    private val outputPixels = IntArray(width * height)
    private var session: OrtSession = createSession(forcePlainCpu = false)
    private var plainCpu = false

    fun interpolate(first: Bitmap, second: Bitmap, timestep: Float): Bitmap {
        require(first.width == width && first.height == height)
        require(second.width == width && second.height == height)
        val hdr = first.config == Bitmap.Config.RGBA_F16 &&
            second.config == Bitmap.Config.RGBA_F16
        if (hdr) {
            fillHdrBuffer(first, firstBuffer)
            fillHdrBuffer(second, secondBuffer)
        } else {
            fillBuffer(first, firstBuffer)
            fillBuffer(second, secondBuffer)
        }
        timestepBuffer.clear()
        timestepBuffer.put(timestep.coerceIn(0f, 1f))
        timestepBuffer.rewind()
        return try {
            runOnce(hdr)
        } catch (error: Throwable) {
            if (plainCpu || error is OutOfMemoryError) throw error
            plainCpu = true
            runCatching { session.close() }
            session = createSession(forcePlainCpu = true)
            firstBuffer.rewind()
            secondBuffer.rewind()
            timestepBuffer.rewind()
            runOnce(hdr)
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

    private fun runOnce(hdr: Boolean): Bitmap {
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
                var hdrIndex = 0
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
                        if (hdr) {
                            hdrPixels[hdrIndex++] = floatToHalf(red.coerceIn(0f, 1f))
                            hdrPixels[hdrIndex++] = floatToHalf(green.coerceIn(0f, 1f))
                            hdrPixels[hdrIndex++] = floatToHalf(blue.coerceIn(0f, 1f))
                            hdrPixels[hdrIndex++] = floatToHalf(1f)
                        } else {
                            outputPixels[outputIndex++] = (0xFF shl 24) or
                                ((red * 255f).roundToInt().coerceIn(0, 255) shl 16) or
                                ((green * 255f).roundToInt().coerceIn(0, 255) shl 8) or
                                (blue * 255f).roundToInt().coerceIn(0, 255)
                        }
                    }
                }
                if (hdr) {
                    val buffer = ByteBuffer.allocateDirect(hdrPixels.size * 2)
                        .order(ByteOrder.nativeOrder())
                    buffer.asShortBuffer().put(hdrPixels)
                    buffer.rewind()
                    outputHdrBitmap.copyPixelsFromBuffer(buffer)
                    return outputHdrBitmap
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


    private fun fillHdrBuffer(bitmap: Bitmap, buffer: FloatBuffer) {
        val bytes = ByteBuffer.allocateDirect(width * height * 8)
            .order(ByteOrder.nativeOrder())
        bitmap.copyPixelsToBuffer(bytes)
        bytes.rewind()
        val shorts = bytes.asShortBuffer()
        buffer.clear()
        for (channel in 0 until 3) {
            for (y in 0 until paddedHeight) {
                val sourceY = reflectIndex(y, height)
                for (x in 0 until paddedWidth) {
                    val sourceX = reflectIndex(x, width)
                    val value = halfToFloat(
                        shorts.get((sourceY * width + sourceX) * 4 + channel)
                    )
                    buffer.put(value.coerceIn(0f, 1f))
                }
            }
        }
        buffer.rewind()
    }

    private fun halfToFloat(half: Short): Float {
        val bits = half.toInt() and 0xFFFF
        val sign = (bits shr 15) and 1
        val exponent = (bits shr 10) and 0x1F
        val fraction = bits and 0x3FF
        val value = when {
            exponent == 0 -> fraction / 1024f * 0.00006097555f
            exponent == 31 -> if (fraction == 0) Float.POSITIVE_INFINITY else Float.NaN
            else -> (1f + fraction / 1024f) *
                Math.pow(2.0, (exponent - 15).toDouble()).toFloat()
        }
        return if (sign == 1) -value else value
    }

    private fun floatToHalf(value: Float): Short {
        if (value <= 0f) return 0
        if (value >= 65504f) return 0x7BFF.toShort()
        val bits = value.toRawBits()
        val sign = (bits shr 16) and 0x8000
        var exponent = ((bits shr 23) and 0xFF) - 112
        var fraction = bits and 0x7FFFFF
        if (exponent <= 0) {
            if (exponent < -10) return sign.toShort()
            fraction = fraction or 0x800000
            val shift = 14 - exponent
            var halfFraction = fraction shr shift
            if ((fraction shr (shift - 1)) and 1 != 0 &&
                (halfFraction and 1 != 0 || (fraction and ((1 shl (shift - 1)) - 1)) != 0)
            ) {
                halfFraction++
            }
            return (sign or halfFraction).toShort()
        }
        if (exponent >= 31) return (sign or 0x7C00).toShort()
        if ((fraction and 0x1000) != 0 && (fraction and 0x1FFF) != 0x1000) {
            fraction += 0x2000
            if ((fraction and 0x800000) != 0) {
                fraction = 0
                exponent++
                if (exponent >= 31) return (sign or 0x7C00).toShort()
            }
        }
        return (sign or (exponent shl 10) or (fraction shr 13)).toShort()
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
        if (!outputHdrBitmap.isRecycled) outputHdrBitmap.recycle()
    }
}
