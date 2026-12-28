package id.mola.galery.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Gainmap
import android.graphics.ImageDecoder
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

fun savePhotoWithPreservedMetadata(
    context: Context,
    sourceUri: Uri?,
    bitmap: Bitmap,
    displayName: String,
    quality: Int,
    gainmapTransform: (Bitmap) -> Bitmap = { it }
): Uri {
    if (sourceUri != null) {
        attachSourceGainmap(context, sourceUri, bitmap, gainmapTransform)
    }
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
        put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
        if (Build.VERSION.SDK_INT >= 29) {
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/Mola Galery")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
    }
    val uri = context.contentResolver.insert(
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
    ) ?: throw IllegalStateException("Could not save photo")
    try {
        context.contentResolver.openOutputStream(uri)?.use { output ->
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output)) {
                throw IllegalStateException("Could not save photo")
            }
        } ?: throw IllegalStateException("Could not save photo")
        if (sourceUri != null) {
            runCatching { copyExifSegment(context, sourceUri, uri, bitmap) }
        }
    } catch (error: Throwable) {
        runCatching { context.contentResolver.delete(uri, null, null) }
        throw error
    }
    if (Build.VERSION.SDK_INT >= 29) {
        val finalValues = ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        context.contentResolver.update(uri, finalValues, null, null)
    }
    return uri
}

private fun attachSourceGainmap(
    context: Context,
    sourceUri: Uri,
    result: Bitmap,
    gainmapTransform: (Bitmap) -> Bitmap
) {
    if (Build.VERSION.SDK_INT < 34) return
    runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(sourceUri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return
        val orientation = runCatching {
            context.contentResolver.openInputStream(sourceUri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val swapped = orientation in 5..8
        val sourceWidth = if (swapped) bounds.outHeight else bounds.outWidth
        val sourceHeight = if (swapped) bounds.outWidth else bounds.outHeight
        val sourceAspect = sourceWidth.toFloat() / sourceHeight
        val resultAspect = result.width.toFloat() / result.height
        val targetWidth: Int
        val targetHeight: Int
        if (abs(sourceAspect - resultAspect) / resultAspect < 0.01f) {
            targetWidth = result.width
            targetHeight = result.height
        } else {
            val maxSide = max(result.width, result.height).coerceAtMost(4096)
            val scale = maxSide.toFloat() / max(sourceWidth, sourceHeight)
            targetWidth = (sourceWidth * scale).roundToInt().coerceAtLeast(1)
            targetHeight = (sourceHeight * scale).roundToInt().coerceAtLeast(1)
        }
        val decoded = ImageDecoder.decodeBitmap(
            ImageDecoder.createSource(context.contentResolver, sourceUri)
        ) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSize(targetWidth, targetHeight)
        }
        try {
            decoded.colorSpace?.let { colorSpace ->
                runCatching { result.setColorSpace(colorSpace) }
            }
            if (!decoded.hasGainmap()) return
            val sourceGainmap = decoded.gainmap ?: return
            var contents = gainmapTransform(sourceGainmap.gainmapContents)
            val contentsAspect = contents.width.toFloat() / contents.height
            if (abs(contentsAspect - resultAspect) / resultAspect >= 0.01f) {
                val scaled = Bitmap.createScaledBitmap(
                    contents,
                    max(1, result.width / 2),
                    max(1, result.height / 2),
                    true
                )
                if (scaled != contents && contents != sourceGainmap.gainmapContents &&
                    !contents.isRecycled
                ) {
                    contents.recycle()
                }
                contents = scaled
            }
            val gainmap = Gainmap(contents)
            val ratioMin = sourceGainmap.ratioMin
            val ratioMax = sourceGainmap.ratioMax
            val gamma = sourceGainmap.gamma
            val epsilonSdr = sourceGainmap.epsilonSdr
            val epsilonHdr = sourceGainmap.epsilonHdr
            if (ratioMin.size >= 3) gainmap.setRatioMin(ratioMin[0], ratioMin[1], ratioMin[2])
            if (ratioMax.size >= 3) gainmap.setRatioMax(ratioMax[0], ratioMax[1], ratioMax[2])
            if (gamma.size >= 3) gainmap.setGamma(gamma[0], gamma[1], gamma[2])
            if (epsilonSdr.size >= 3) {
                gainmap.setEpsilonSdr(epsilonSdr[0], epsilonSdr[1], epsilonSdr[2])
            }
            if (epsilonHdr.size >= 3) {
                gainmap.setEpsilonHdr(epsilonHdr[0], epsilonHdr[1], epsilonHdr[2])
            }
            gainmap.setDisplayRatioForFullHdr(sourceGainmap.displayRatioForFullHdr)
            gainmap.setMinDisplayRatioForHdrTransition(
                sourceGainmap.minDisplayRatioForHdrTransition
            )
            result.setGainmap(gainmap)
        } finally {
            if (!decoded.isRecycled) decoded.recycle()
        }
    }
}

private fun copyExifSegment(
    context: Context,
    sourceUri: Uri,
    outputUri: Uri,
    result: Bitmap
) {
    val sourceBytes = context.contentResolver.openInputStream(sourceUri)?.use {
        it.readBytes()
    } ?: return
    val segment = extractExifSegment(sourceBytes) ?: return
    patchExifSegment(segment, result.width, result.height)
    val outputBytes = context.contentResolver.openInputStream(outputUri)?.use {
        it.readBytes()
    } ?: return
    if (outputBytes.size < 4 || outputBytes[0] != 0xFF.toByte() ||
        outputBytes[1] != 0xD8.toByte()
    ) return
    var insertAt = 2
    if (outputBytes.size >= 6 && outputBytes[2] == 0xFF.toByte() &&
        outputBytes[3] == 0xE0.toByte()
    ) {
        val app0Length = readUnsignedShortBE(outputBytes, 4)
        if (app0Length >= 2 && 4 + app0Length <= outputBytes.size) {
            insertAt = 4 + app0Length
        }
    }
    val merged = ByteArrayOutputStream(outputBytes.size + segment.size)
    merged.write(outputBytes, 0, insertAt)
    merged.write(segment)
    merged.write(outputBytes, insertAt, outputBytes.size - insertAt)
    context.contentResolver.openOutputStream(outputUri, "wt")?.use { output ->
        output.write(merged.toByteArray())
    }
}

private fun extractExifSegment(bytes: ByteArray): ByteArray? {
    if (bytes.size < 4 || bytes[0] != 0xFF.toByte() || bytes[1] != 0xD8.toByte()) {
        return null
    }
    var offset = 2
    while (offset + 4 <= bytes.size) {
        if (bytes[offset] != 0xFF.toByte()) return null
        var markerOffset = offset + 1
        while (markerOffset < bytes.size && bytes[markerOffset] == 0xFF.toByte()) {
            markerOffset++
        }
        if (markerOffset >= bytes.size) return null
        val marker = bytes[markerOffset].toInt() and 0xFF
        offset = markerOffset + 1
        if (marker == 0xDA || marker == 0xD9) return null
        if (marker == 0x01 || marker in 0xD0..0xD8) continue
        if (offset + 2 > bytes.size) return null
        val length = readUnsignedShortBE(bytes, offset)
        if (length < 2 || offset + length > bytes.size) return null
        if (marker == 0xE1 && length >= 8 &&
            bytes.copyOfRange(offset + 2, offset + 8)
                .contentEquals("Exif\u0000\u0000".toByteArray(Charsets.US_ASCII))
        ) {
            return bytes.copyOfRange(offset - 2, offset + length)
        }
        offset += length
    }
    return null
}

private fun patchExifSegment(segment: ByteArray, width: Int, height: Int) {
    val tiff = 10
    if (segment.size < tiff + 8) return
    val littleEndian = when {
        segment[tiff] == 'I'.code.toByte() && segment[tiff + 1] == 'I'.code.toByte() -> true
        segment[tiff] == 'M'.code.toByte() && segment[tiff + 1] == 'M'.code.toByte() -> false
        else -> return
    }
    fun shortAt(offset: Int): Int {
        if (offset + 2 > segment.size) return 0
        val first = segment[offset].toInt() and 0xFF
        val second = segment[offset + 1].toInt() and 0xFF
        return if (littleEndian) first or (second shl 8) else (first shl 8) or second
    }
    fun intAt(offset: Int): Long {
        if (offset + 4 > segment.size) return 0
        var value = 0L
        if (littleEndian) {
            for (index in 3 downTo 0) {
                value = (value shl 8) or (segment[offset + index].toLong() and 0xFF)
            }
        } else {
            for (index in 0..3) {
                value = (value shl 8) or (segment[offset + index].toLong() and 0xFF)
            }
        }
        return value
    }
    fun writeShort(offset: Int, value: Int) {
        if (offset + 2 > segment.size) return
        if (littleEndian) {
            segment[offset] = (value and 0xFF).toByte()
            segment[offset + 1] = ((value shr 8) and 0xFF).toByte()
        } else {
            segment[offset] = ((value shr 8) and 0xFF).toByte()
            segment[offset + 1] = (value and 0xFF).toByte()
        }
    }
    fun writeInt(offset: Int, value: Int) {
        if (offset + 4 > segment.size) return
        for (index in 0..3) {
            val shift = if (littleEndian) index * 8 else (3 - index) * 8
            segment[offset + index] = ((value shr shift) and 0xFF).toByte()
        }
    }
    fun patchIfd(ifdOffset: Long, depth: Int) {
        if (depth > 3 || ifdOffset <= 0) return
        val start = tiff + ifdOffset.toInt()
        if (start + 2 > segment.size) return
        val count = shortAt(start)
        for (index in 0 until count) {
            val entry = start + 2 + index * 12
            if (entry + 12 > segment.size) return
            val tag = shortAt(entry)
            val type = shortAt(entry + 2)
            val valueOffset = entry + 8
            when (tag) {
                0x0100, 0xA002 -> if (type == 3) writeShort(valueOffset, width)
                else if (type == 4) writeInt(valueOffset, width)
                0x0101, 0xA003 -> if (type == 3) writeShort(valueOffset, height)
                else if (type == 4) writeInt(valueOffset, height)
                0x0112 -> if (type == 3) writeShort(valueOffset, 1)
                0x0201, 0x0202 -> writeInt(valueOffset, 0)
                0x8769, 0x8825, 0xA005 -> patchIfd(intAt(valueOffset), depth + 1)
            }
        }
        val nextOffset = start + 2 + count * 12
        if (nextOffset + 4 <= segment.size) {
            patchIfd(intAt(nextOffset), depth + 1)
        }
    }
    patchIfd(intAt(tiff + 4), 0)
}

private fun readUnsignedShortBE(bytes: ByteArray, offset: Int): Int =
    ((bytes[offset].toInt() and 0xFF) shl 8) or
        (bytes[offset + 1].toInt() and 0xFF)
