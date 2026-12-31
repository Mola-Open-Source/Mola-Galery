package id.mola.galery.data

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import id.mola.galery.model.MediaItem
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

data class LivePhotoInfo(
    val videoOffset: Long,
    val videoLength: Long,
    val presentationTimestampUs: Long = -1L,
    val durationMs: Long = 0L
)

private data class LivePhotoMetadata(
    val motionPhotoValue: String? = null,
    val microVideoValue: String? = null,
    val microVideoOffset: Long? = null,
    val containerLength: Long? = null,
    val containerPadding: Long = 0L,
    val presentationTimestampUs: Long = -1L
) {
    val declared: Boolean
        get() = motionPhotoValue.isTruthyFlag() || microVideoValue.isTruthyFlag() ||
            containerLength != null

    val explicitlyDisabled: Boolean
        get() = motionPhotoValue.isFalseFlag() && !microVideoValue.isTruthyFlag() &&
            containerLength == null
}

private fun String?.isTruthyFlag(): Boolean {
    val value = this?.trim()?.lowercase()
    return value == "1" || value == "true"
}

private fun String?.isFalseFlag(): Boolean {
    val value = this?.trim()?.lowercase()
    return value == "0" || value == "false"
}

private data class DetectionResult(
    val info: LivePhotoInfo?,
    val cacheable: Boolean
)

private interface LivePhotoReader {
    val size: Long
    fun readAt(offset: Long, length: Int): ByteArray
}

private class ChannelLivePhotoReader(
    private val channel: FileChannel,
    override val size: Long
) : LivePhotoReader {
    override fun readAt(offset: Long, length: Int): ByteArray {
        if (offset < 0L || length <= 0 || offset >= size) return ByteArray(0)
        val actualLength = minOf(length.toLong(), size - offset).toInt()
        val buffer = ByteBuffer.allocate(actualLength)
        while (buffer.hasRemaining()) {
            val read = channel.read(buffer, offset + buffer.position())
            if (read <= 0) break
        }
        return buffer.array().copyOf(buffer.position())
    }
}

object LivePhotoSupport {
    private const val MAX_VIDEO_BYTES = 128L * 1024L * 1024L
    private const val MIN_VIDEO_BYTES = 10L * 1024L
    private const val MAX_CACHE_BYTES = 192L * 1024L * 1024L
    private const val MAX_PERSISTENT_BYTES = 4L * 1024L * 1024L
    private val negativeInfo = LivePhotoInfo(-1L, -1L)
    private val memoryCache = ConcurrentHashMap<String, LivePhotoInfo>()
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<LivePhotoInfo?>>()
    private val detectSemaphore = Semaphore(3)
    private val extractionMutex = Mutex()
    private val persistentLoadMutex = Mutex()
    private val persistentFileMutex = Mutex()
    private val pendingPersistent = LinkedHashMap<String, LivePhotoInfo>()
    private val flushScheduled = AtomicBoolean(false)
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var persistentLoaded = false

    fun cached(item: MediaItem): LivePhotoInfo? {
        if (item.video || item.uri.scheme == "mola-vault") return null
        return memoryCache[cacheKey(item)]?.takeIf { it.videoOffset >= 0L }
    }

    suspend fun detect(context: Context, item: MediaItem): LivePhotoInfo? {
        if (item.video || item.uri.scheme == "mola-vault" || !hasSupportedName(item.name)) {
            return null
        }
        val key = cacheKey(item)
        memoryCache[key]?.let { return it.takeIf { info -> info.videoOffset >= 0L } }
        ensurePersistentLoaded(context)
        memoryCache[key]?.let { return it.takeIf { info -> info.videoOffset >= 0L } }
        while (true) {
            val existing = inFlight[key]
            if (existing != null) {
                try {
                    return existing.await()
                } catch (error: CancellationException) {
                    if (!currentCoroutineContext().isActive) throw error
                    inFlight.remove(key, existing)
                    memoryCache[key]?.let {
                        return it.takeIf { info -> info.videoOffset >= 0L }
                    }
                    continue
                }
            }
            val deferred = CompletableDeferred<LivePhotoInfo?>()
            val raced = inFlight.putIfAbsent(key, deferred)
            if (raced != null) continue
            try {
                val result = detectSemaphore.withPermit {
                    withContext(NonCancellable + Dispatchers.IO) {
                        detectInternal(context.applicationContext, item)
                    }
                }
                if (result.cacheable) {
                    store(context, key, result.info)
                }
                deferred.complete(result.info)
                return result.info
            } catch (error: CancellationException) {
                deferred.completeExceptionally(error)
                throw error
            } catch (error: Exception) {
                deferred.complete(null)
                return null
            } finally {
                inFlight.remove(key, deferred)
            }
        }
    }

    suspend fun extractMotion(
        context: Context,
        item: MediaItem,
        info: LivePhotoInfo
    ): File? = withContext(Dispatchers.IO) {
        extractionMutex.withLock {
            withContext(NonCancellable) {
                extractMotionInternal(context.applicationContext, item, info)
            }
        }
    }

    fun deleteExtractedAsync(context: Context, item: MediaItem) {
        val applicationContext = context.applicationContext
        backgroundScope.launch {
            extractionMutex.withLock {
                val fileName = cacheKey(item) + ".mp4"
                File(applicationContext.cacheDir, "live_photos/" + fileName).delete()
                File(applicationContext.cacheDir, "live_photos_private/" + fileName).delete()
            }
        }
    }

    private fun hasSupportedName(name: String): Boolean {
        val extension = name.substringAfterLast('.', "").lowercase()
        return extension.isEmpty() || extension in setOf(
            "jpg", "jpeg", "jpe", "heic", "heif", "hif"
        )
    }

    private fun cacheKey(item: MediaItem): String {
        val raw = item.uriString + "|" + item.modifiedSeconds + "|" + item.sizeBytes
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
    }

    private suspend fun ensurePersistentLoaded(context: Context) {
        if (persistentLoaded) return
        persistentLoadMutex.withLock {
            if (persistentLoaded) return
            withContext(Dispatchers.IO) {
                runCatching {
                    val file = persistentFile(context)
                    if (file.isFile) {
                        file.readLines(Charsets.UTF_8).takeLast(20000).forEach { line ->
                            val parts = line.split('\t')
                            if (parts.size >= 4) {
                                val offset = parts[1].toLongOrNull()
                                val length = parts[2].toLongOrNull()
                                val timestamp = parts[3].toLongOrNull() ?: -1L
                                val duration = parts.getOrNull(4)?.toLongOrNull() ?: 0L
                                if (offset != null && length != null) {
                                    val info = if (offset >= 0L && length > 0L) {
                                        LivePhotoInfo(offset, length, timestamp, duration)
                                    } else {
                                        negativeInfo
                                    }
                                    memoryCache[parts[0]] = info
                                }
                            }
                        }
                    }
                }
            }
            persistentLoaded = true
        }
    }

    private fun persistentFile(context: Context): File {
        return File(context.filesDir, "live_photo_cache.tsv")
    }

    private fun store(context: Context, key: String, info: LivePhotoInfo?) {
        val stored = info ?: negativeInfo
        memoryCache[key] = stored
        synchronized(pendingPersistent) {
            pendingPersistent[key] = stored
        }
        trimMemoryCache()
        schedulePersistentFlush(context.applicationContext)
    }

    private fun trimMemoryCache() {
        if (memoryCache.size <= 24000) return
        val iterator = memoryCache.entries.iterator()
        while (memoryCache.size > 20000 && iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.value.videoOffset < 0L) iterator.remove()
        }
    }

    private fun schedulePersistentFlush(context: Context) {
        if (!flushScheduled.compareAndSet(false, true)) return
        backgroundScope.launch {
            delay(2000L)
            flushScheduled.set(false)
            flushPersistent(context)
        }
    }

    private suspend fun flushPersistent(context: Context) {
        persistentFileMutex.withLock {
            val batch = synchronized(pendingPersistent) {
                val copy = LinkedHashMap(pendingPersistent)
                pendingPersistent.clear()
                copy
            }
            if (batch.isEmpty()) return
            runCatching {
                val file = persistentFile(context)
                file.parentFile?.mkdirs()
                file.appendText(
                    batch.entries.joinToString("") { entry ->
                        entry.key + "\t" + entry.value.videoOffset + "\t" +
                            entry.value.videoLength + "\t" +
                            entry.value.presentationTimestampUs + "\t" +
                            entry.value.durationMs + "\n"
                    },
                    Charsets.UTF_8
                )
                if (file.length() > MAX_PERSISTENT_BYTES) {
                    val entries = memoryCache.entries.toList().takeLast(16000)
                    val temporary = File(file.parentFile, file.name + ".tmp")
                    temporary.writeText(
                        entries.joinToString("") { entry ->
                            entry.key + "\t" + entry.value.videoOffset + "\t" +
                                entry.value.videoLength + "\t" +
                                entry.value.presentationTimestampUs + "\t" +
                                entry.value.durationMs + "\n"
                        },
                        Charsets.UTF_8
                    )
                    if (!temporary.renameTo(file)) {
                        temporary.copyTo(file, overwrite = true)
                        temporary.delete()
                    }
                }
            }
        }
    }

    private fun detectInternal(context: Context, item: MediaItem): DetectionResult {
        val descriptor = runCatching {
            context.contentResolver.openFileDescriptor(item.uri, "r")
        }.getOrNull() ?: return DetectionResult(null, cacheable = false)
        return descriptor.use { opened ->
            runCatching {
                val channel = FileInputStream(opened.fileDescriptor).channel
                val size = opened.statSize.takeIf { it > 0L } ?: channel.size()
                if (size < 2048L) {
                    DetectionResult(null, cacheable = true)
                } else {
                    val reader = ChannelLivePhotoReader(channel, size)
                    DetectionResult(detectFromReader(reader), cacheable = true)
                }
            }.getOrElse {
                DetectionResult(null, cacheable = false)
            }
        }
    }

    private fun detectFromReader(reader: LivePhotoReader): LivePhotoInfo? {
        val head = reader.readAt(0L, 64)
        val isJpeg = head.size >= 2 &&
            head[0] == 0xff.toByte() && head[1] == 0xd8.toByte()
        val isHeif = isHeifHeader(head)
        if (!isJpeg && !isHeif) return null

        val jpegInfo = if (isJpeg) readJpegInfo(reader) else null
        val heifInfo = if (isHeif) readHeifInfo(reader) else null
        var metadataText = jpegInfo?.metadataText.orEmpty() + heifInfo?.metadataText.orEmpty()
        if (isHeif && metadataText.isEmpty()) {
            metadataText += readMetadataSearchText(reader)
        }
        val metadata = parseMetadata(metadataText)
        if (metadata.explicitlyDisabled) return null

        metadataCandidate(reader, metadata)?.let { return it }

        val appendedStart = when {
            jpegInfo != null -> jpegInfo.eoiEnd ?: findJpegEoiEnd(reader, jpegInfo.scanStart)
                ?: if (metadata.declared) 0L else null
            heifInfo?.appendedOffset != null -> heifInfo.appendedOffset
            heifInfo != null && heifInfo.stillEnd < reader.size -> heifInfo.stillEnd
            metadata.declared -> 0L
            else -> null
        } ?: return null
        if (reader.size - appendedStart < MIN_VIDEO_BYTES) return null
        return scanForMotionVideo(reader, appendedStart, metadata.presentationTimestampUs)
    }

    private fun metadataCandidate(
        reader: LivePhotoReader,
        metadata: LivePhotoMetadata
    ): LivePhotoInfo? {
        val candidates = LinkedHashMap<Long, Long>()
        metadata.containerLength?.takeIf { it in MIN_VIDEO_BYTES..MAX_VIDEO_BYTES }
            ?.let { length ->
                candidates[reader.size - length] = length
                if (metadata.containerPadding > 0L) {
                    candidates[reader.size - length - metadata.containerPadding] = length
                    candidates[reader.size - length + metadata.containerPadding] =
                        length - metadata.containerPadding
                }
            }
        metadata.microVideoOffset?.takeIf { it in MIN_VIDEO_BYTES..MAX_VIDEO_BYTES }
            ?.let { offset ->
                candidates[reader.size - offset] = offset
                candidates[offset] = reader.size - offset
            }
        for ((offset, length) in candidates) {
            if (offset <= 0L || length < MIN_VIDEO_BYTES || length > MAX_VIDEO_BYTES) continue
            validateMotionVideo(
                reader,
                offset,
                length,
                metadata.presentationTimestampUs,
                allowedTrailingBytes = 1024L * 1024L
            )?.let { return it }
        }
        return null
    }

    private fun extractMotionInternal(
        context: Context,
        item: MediaItem,
        info: LivePhotoInfo
    ): File? {
        if (info.videoOffset <= 0L || info.videoLength < MIN_VIDEO_BYTES ||
            info.videoLength > MAX_VIDEO_BYTES
        ) {
            return null
        }
        val directory = File(
            context.cacheDir,
            if (item.vaultId != null) "live_photos_private" else "live_photos"
        )
        if (!directory.exists() && !directory.mkdirs()) return null
        val target = File(directory, cacheKey(item) + ".mp4")
        if (target.isFile && target.length() == info.videoLength &&
            isValidExtractedMotion(target)
        ) {
            target.setLastModified(System.currentTimeMillis())
            pruneMotionCache(directory, target)
            return target
        }
        val descriptor = runCatching {
            context.contentResolver.openFileDescriptor(item.uri, "r")
        }.getOrNull() ?: return null
        val copied = descriptor.use { opened ->
            runCatching {
                val source = FileInputStream(opened.fileDescriptor).channel
                val sourceSize = opened.statSize.takeIf { it > 0L } ?: source.size()
                if (info.videoOffset + info.videoLength > sourceSize) return@runCatching false
                val temporary = File(directory, target.name + ".tmp")
                temporary.delete()
                FileOutputStream(temporary).use { output ->
                    val destination = output.channel
                    var transferred = 0L
                    while (transferred < info.videoLength) {
                        val count = source.transferTo(
                            info.videoOffset + transferred,
                            info.videoLength - transferred,
                            destination
                        )
                        if (count <= 0L) break
                        transferred += count
                    }
                    destination.force(false)
                    transferred == info.videoLength
                }.also { complete ->
                    if (!complete) temporary.delete()
                }
            }.getOrDefault(false)
        }
        if (!copied) return null
        val temporary = File(directory, target.name + ".tmp")
        if (!isValidExtractedMotion(temporary)) {
            temporary.delete()
            return null
        }
        target.delete()
        if (!temporary.renameTo(target)) {
            runCatching { temporary.copyTo(target, overwrite = true) }
                .onFailure {
                    temporary.delete()
                    return null
                }
            temporary.delete()
        }
        if (!isValidExtractedMotion(target)) {
            target.delete()
            return null
        }
        target.setLastModified(System.currentTimeMillis())
        pruneMotionCache(directory, target)
        return target
    }

    private fun isValidExtractedMotion(file: File): Boolean {
        if (!file.isFile || file.length() < MIN_VIDEO_BYTES) return false
        val boxValid = runCatching {
            RandomAccessFile(file, "r").use { randomAccess ->
                val reader = ChannelLivePhotoReader(randomAccess.channel, file.length())
                validateMotionVideo(reader, 0L, file.length(), -1L, 0L) != null
            }
        }.getOrDefault(false)
        if (!boxValid) return false
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            (0 until extractor.trackCount).any { index ->
                extractor.getTrackFormat(index)
                    .getString(MediaFormat.KEY_MIME)
                    ?.startsWith("video/") == true
            }
        } catch (error: Exception) {
            false
        } finally {
            runCatching { extractor.release() }
        }
    }

    private fun pruneMotionCache(directory: File, keep: File) {
        val now = System.currentTimeMillis()
        val files = directory.listFiles()?.filter { it.isFile }.orEmpty()
        if (directory.name == "live_photos_private") {
            files.filter {
                it.absolutePath != keep.absolutePath &&
                    now - it.lastModified() > 60L * 60L * 1000L
            }.forEach { it.delete() }
        }
        files.filter {
            it.name.endsWith(".tmp") && now - it.lastModified() > 24L * 60L * 60L * 1000L
        }.forEach { it.delete() }
        val videos = files.filter { it.name.endsWith(".mp4") }
            .sortedBy { it.lastModified() }
        var total = videos.sumOf { it.length() }
        for (file in videos) {
            if (total <= MAX_CACHE_BYTES) break
            if (file.absolutePath == keep.absolutePath) continue
            val length = file.length()
            if (file.delete()) total -= length
        }
    }
}

private data class JpegInfo(
    val metadataText: String,
    val scanStart: Long,
    val eoiEnd: Long?
)

private data class HeifInfo(
    val metadataText: String,
    val stillEnd: Long,
    val appendedOffset: Long?
)

private fun readJpegInfo(reader: LivePhotoReader): JpegInfo {
    val metadata = StringBuilder()
    var offset = 2L
    var scanStart = reader.size
    var eoiEnd: Long? = null
    while (offset + 4L <= reader.size) {
        val markerHead = reader.readAt(offset, 4)
        if (markerHead.size < 4 || markerHead[0] != 0xff.toByte()) break
        var markerIndex = offset + 1L
        var marker = reader.readAt(markerIndex, 1).firstOrNull()?.toInt()?.and(0xff) ?: break
        while (marker == 0xff && markerIndex + 1L < reader.size) {
            markerIndex++
            marker = reader.readAt(markerIndex, 1).firstOrNull()?.toInt()?.and(0xff) ?: break
        }
        if (marker == 0xd9) {
            eoiEnd = markerIndex + 1L
            scanStart = eoiEnd
            break
        }
        if (marker == 0x01 || marker in 0xd0..0xd7) {
            offset = markerIndex + 1L
            continue
        }
        val lengthBytes = reader.readAt(markerIndex + 1L, 2)
        if (lengthBytes.size < 2) break
        val segmentLength = unsignedShort(lengthBytes, 0)
        if (segmentLength < 2) break
        val segmentEnd = markerIndex + 1L + segmentLength
        if (segmentEnd > reader.size) break
        if (marker == 0xda) {
            scanStart = segmentEnd
            break
        }
        if (marker == 0xe1 && metadata.length < MAX_METADATA_BYTES) {
            val payloadStart = markerIndex + 3L
            val payloadLength = segmentLength - 2
            val signature = reader.readAt(payloadStart, minOf(payloadLength, 64))
                .toString(Charsets.ISO_8859_1)
            if (signature.startsWith("http://ns.adobe.com/xap/1.0/") ||
                signature.startsWith("http://ns.adobe.com/xmp/extension/")
            ) {
                val readLength = minOf(
                    payloadLength,
                    MAX_METADATA_BYTES - metadata.length
                )
                metadata.append(
                    reader.readAt(payloadStart, readLength)
                        .toString(Charsets.ISO_8859_1)
                )
            }
        }
        offset = segmentEnd
    }
    return JpegInfo(metadata.toString(), scanStart, eoiEnd)
}

private fun findJpegEoiEnd(reader: LivePhotoReader, scanStart: Long): Long? {
    if (scanStart >= reader.size) return null
    val marker = byteArrayOf(0xff.toByte(), 0xd9.toByte())
    val found = findSequence(reader, scanStart, reader.size, marker) ?: return null
    return found + 2L
}

private fun readHeifInfo(reader: LivePhotoReader): HeifInfo {
    val metadata = StringBuilder()
    var offset = 0L
    var appendedOffset: Long? = null
    while (offset + 8L <= reader.size) {
        val header = reader.readAt(offset, 16)
        if (header.size < 8) break
        val type = ascii(header, 4, 4)
        if (!isPrintableBoxType(type)) break
        var headerLength = 8L
        val boxSize = when (val size32 = unsignedInt(header, 0)) {
            1L -> {
                headerLength = 16L
                if (header.size < 16) break
                unsignedLong(header, 8)
            }
            0L -> reader.size - offset
            else -> size32
        }
        if (boxSize < headerLength || offset + boxSize > reader.size) break
        if (offset > 0L && type == "ftyp") {
            appendedOffset = offset
            break
        }
        if ((type == "meta" || type == "xml ") &&
            boxSize <= MAX_METADATA_BYTES && metadata.length < MAX_METADATA_BYTES
        ) {
            val payloadLength = minOf(
                (boxSize - headerLength).toInt(),
                MAX_METADATA_BYTES - metadata.length
            )
            metadata.append(
                reader.readAt(offset + headerLength, payloadLength)
                    .toString(Charsets.ISO_8859_1)
            )
        }
        offset += boxSize
    }
    return HeifInfo(metadata.toString(), offset, appendedOffset)
}

private fun readMetadataSearchText(reader: LivePhotoReader): String {
    val chunkLength = 512 * 1024
    val headLength = minOf(reader.size, chunkLength.toLong()).toInt()
    val head = reader.readAt(0L, headLength).toString(Charsets.ISO_8859_1)
    if (reader.size <= chunkLength) return head
    val tailStart = reader.size - chunkLength
    val tail = reader.readAt(tailStart, chunkLength).toString(Charsets.ISO_8859_1)
    return head + "\n" + tail
}

private fun parseMetadata(text: String): LivePhotoMetadata {
    fun attributeValue(name: String): String? {
        val pattern = Regex(
            "(?i)(?:[A-Za-z0-9_-]+:)?" + Regex.escape(name) +
                "\\s*=\\s*[\"']([^\"']+)[\"']"
        )
        return pattern.find(text)?.groupValues?.getOrNull(1)
    }

    fun elementValue(name: String): String? {
        val pattern = Regex(
            "(?is)<(?:[A-Za-z0-9_-]+:)?" + Regex.escape(name) +
                ">\\s*([^<]+?)\\s*</(?:[A-Za-z0-9_-]+:)?" +
                Regex.escape(name) + ">"
        )
        return pattern.find(text)?.groupValues?.getOrNull(1)
    }

    fun value(name: String): String? = attributeValue(name) ?: elementValue(name)

    var containerLength: Long? = null
    var containerPadding = 0L
    val semanticTags = Regex(
        "(?is)<[^>]*Semantic\\s*=\\s*[\"']MotionPhoto[\"'][^>]*>"
    ).findAll(text)
    for (tag in semanticTags) {
        val length = Regex("(?i)(?:[A-Za-z0-9_-]+:)?Length\\s*=\\s*[\"'](\\d+)[\"']")
            .find(tag.value)?.groupValues?.getOrNull(1)?.toLongOrNull()
        if (length != null) {
            containerLength = length
            containerPadding = Regex(
                "(?i)(?:[A-Za-z0-9_-]+:)?Padding\\s*=\\s*[\"'](\\d+)[\"']"
            ).find(tag.value)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
            break
        }
    }
    if (containerLength == null) {
        val items = Regex(
            "(?is)<rdf:li\\b[^>]*>.*?</rdf:li>"
        ).findAll(text)
        for (item in items) {
            val body = item.value
            val semantic = Regex(
                "(?is)(?:Semantic\\s*=\\s*[\"']MotionPhoto[\"']|" +
                    "<(?:[A-Za-z0-9_-]+:)?Semantic>\\s*MotionPhoto\\s*</)"
            ).containsMatchIn(body)
            if (!semantic) continue
            val length = Regex("(?i)(?:[A-Za-z0-9_-]+:)?Length\\s*=\\s*[\"'](\\d+)[\"']")
                .find(body)?.groupValues?.getOrNull(1)?.toLongOrNull()
                ?: Regex("(?is)<(?:[A-Za-z0-9_-]+:)?Length>\\s*(\\d+)\\s*</")
                    .find(body)?.groupValues?.getOrNull(1)?.toLongOrNull()
            if (length != null) {
                containerLength = length
                containerPadding = Regex(
                    "(?i)(?:[A-Za-z0-9_-]+:)?Padding\\s*=\\s*[\"'](\\d+)[\"']"
                ).find(body)?.groupValues?.getOrNull(1)?.toLongOrNull()
                    ?: Regex("(?is)<(?:[A-Za-z0-9_-]+:)?Padding>\\s*(\\d+)\\s*</")
                        .find(body)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                break
            }
        }
    }

    return LivePhotoMetadata(
        motionPhotoValue = value("MotionPhoto"),
        microVideoValue = value("MicroVideo"),
        microVideoOffset = value("MicroVideoOffset")?.toLongOrNull(),
        containerLength = containerLength,
        containerPadding = containerPadding,
        presentationTimestampUs = value("MotionPhotoPresentationTimestampUs")
            ?.toLongOrNull() ?: -1L
    )
}

private fun scanForMotionVideo(
    reader: LivePhotoReader,
    start: Long,
    presentationTimestampUs: Long
): LivePhotoInfo? {
    if (start < 0L || reader.size - start < MIN_VIDEO_BYTES) return null
    val needle = "ftyp".toByteArray(Charsets.US_ASCII)
    var searchFrom = start
    var lastCandidate = -1L
    while (searchFrom < reader.size) {
        val chunkEnd = minOf(reader.size, searchFrom + 256L * 1024L)
        val chunk = reader.readAt(searchFrom, (chunkEnd - searchFrom).toInt())
        if (chunk.isEmpty()) break
        var index = indexOf(chunk, needle, 0)
        while (index >= 0) {
            val candidate = searchFrom + index - 4L
            if (candidate >= start && candidate != lastCandidate) {
                lastCandidate = candidate
                val length = reader.size - candidate
                if (length in MIN_VIDEO_BYTES..MAX_VIDEO_BYTES) {
                    validateMotionVideo(
                        reader,
                        candidate,
                        length,
                        presentationTimestampUs,
                        allowedTrailingBytes = 1024L * 1024L
                    )?.let { return it }
                }
            }
            index = indexOf(chunk, needle, index + 4)
        }
        if (chunkEnd >= reader.size) break
        searchFrom = chunkEnd - 32L
    }
    return null
}

private fun validateMotionVideo(
    reader: LivePhotoReader,
    offset: Long,
    length: Long,
    presentationTimestampUs: Long,
    allowedTrailingBytes: Long
): LivePhotoInfo? {
    if (offset < 0L || length < MIN_VIDEO_BYTES || length > MAX_VIDEO_BYTES ||
        offset + length > reader.size
    ) {
        return null
    }
    val end = offset + length
    var position = offset
    var firstBox = true
    var hasMovie = false
    var hasMediaData = false
    var movieOffset = -1L
    var movieLength = 0L
    var consumedEnd = end
    while (position + 8L <= end) {
        val header = reader.readAt(position, 16)
        if (header.size < 8) return null
        val type = ascii(header, 4, 4)
        if (!isPrintableBoxType(type)) {
            if (hasMovie && hasMediaData && end - position <= allowedTrailingBytes) {
                consumedEnd = position
                break
            }
            return null
        }
        var headerLength = 8L
        val boxSize = when (val size32 = unsignedInt(header, 0)) {
            1L -> {
                headerLength = 16L
                if (header.size < 16) return null
                unsignedLong(header, 8)
            }
            0L -> end - position
            else -> size32
        }
        if (boxSize < headerLength || position + boxSize > end) {
            if (hasMovie && hasMediaData && end - position <= allowedTrailingBytes) {
                consumedEnd = position
                break
            }
            return null
        }
        if (firstBox) {
            if (type != "ftyp" || !hasVideoBrand(reader, position, boxSize)) return null
        }
        if (type == "moov") {
            hasMovie = true
            movieOffset = position
            movieLength = boxSize
        }
        if (type == "mdat") hasMediaData = true
        position += boxSize
        firstBox = false
        if (position == end) {
            consumedEnd = position
            break
        }
    }
    if (!hasMovie || !hasMediaData || movieOffset < 0L) return null
    if (end - consumedEnd > allowedTrailingBytes) return null
    val durationMs = motionDurationMs(reader, movieOffset, movieLength) ?: return null
    if (durationMs !in 100L..30000L) return null
    return LivePhotoInfo(
        videoOffset = offset,
        videoLength = consumedEnd - offset,
        presentationTimestampUs = presentationTimestampUs,
        durationMs = durationMs
    )
}

private fun hasVideoBrand(reader: LivePhotoReader, offset: Long, boxSize: Long): Boolean {
    val brands = setOf(
        "isom", "iso2", "iso3", "iso4", "iso5", "iso6", "mp41", "mp42",
        "avc1", "dash", "M4V ", "MSNV", "3gp4", "3gp5", "3gp6", "hev1", "hvc1"
    )
    val bytes = reader.readAt(offset, minOf(boxSize, 256L).toInt())
    if (bytes.size < 16) return false
    if (ascii(bytes, 8, 4) in brands) return true
    var index = 16
    while (index + 4 <= bytes.size) {
        if (ascii(bytes, index, 4) in brands) return true
        index += 4
    }
    return false
}

private fun isHeifHeader(head: ByteArray): Boolean {
    if (head.size < 16 || ascii(head, 4, 4) != "ftyp") return false
    val brands = setOf(
        "heic", "heix", "hevc", "hevx", "heim", "heis", "hevm", "hevs",
        "mif1", "mif2", "msf1", "heif"
    )
    if (ascii(head, 8, 4) in brands) return true
    var index = 16
    while (index + 4 <= head.size) {
        if (ascii(head, index, 4) in brands) return true
        index += 4
    }
    return false
}

private fun motionDurationMs(
    reader: LivePhotoReader,
    movieOffset: Long,
    movieLength: Long
): Long? {
    if (movieLength <= 0L || movieLength > 32L * 1024L * 1024L) return null
    val bytes = reader.readAt(movieOffset, minOf(movieLength, 8L * 1024L * 1024L).toInt())
    val needle = "mvhd".toByteArray(Charsets.US_ASCII)
    var index = indexOf(bytes, needle, 0)
    while (index >= 0) {
        val versionIndex = index + 4
        if (versionIndex < bytes.size) {
            val version = bytes[versionIndex].toInt() and 0xff
            val timescale: Long
            val duration: Long
            if (version == 1 && versionIndex + 28 <= bytes.size) {
                timescale = unsignedInt(bytes, versionIndex + 20)
                duration = unsignedLong(bytes, versionIndex + 24)
            } else if (version == 0 && versionIndex + 20 <= bytes.size) {
                timescale = unsignedInt(bytes, versionIndex + 12)
                duration = unsignedInt(bytes, versionIndex + 16)
            } else {
                timescale = 0L
                duration = 0L
            }
            if (timescale in 1L..1000000L && duration > 0L) {
                return duration * 1000L / timescale
            }
        }
        index = indexOf(bytes, needle, index + 4)
    }
    return null
}

private fun findSequence(
    reader: LivePhotoReader,
    start: Long,
    end: Long,
    needle: ByteArray
): Long? {
    var searchFrom = start
    while (searchFrom < end) {
        val chunkEnd = minOf(end, searchFrom + 256L * 1024L)
        val chunk = reader.readAt(searchFrom, (chunkEnd - searchFrom).toInt())
        if (chunk.isEmpty()) return null
        val index = indexOf(chunk, needle, 0)
        if (index >= 0) return searchFrom + index
        if (chunkEnd >= end) return null
        searchFrom = chunkEnd - (needle.size - 1L)
    }
    return null
}

private fun indexOf(bytes: ByteArray, needle: ByteArray, fromIndex: Int): Int {
    if (needle.isEmpty() || fromIndex > bytes.size - needle.size) return -1
    var index = maxOf(0, fromIndex)
    while (index <= bytes.size - needle.size) {
        var matched = true
        for (needleIndex in needle.indices) {
            if (bytes[index + needleIndex] != needle[needleIndex]) {
                matched = false
                break
            }
        }
        if (matched) return index
        index++
    }
    return -1
}

private fun ascii(bytes: ByteArray, offset: Int, length: Int): String {
    if (offset < 0 || offset + length > bytes.size) return ""
    return bytes.copyOfRange(offset, offset + length).toString(Charsets.US_ASCII)
}

private fun isPrintableBoxType(type: String): Boolean {
    return type.length == 4 && type.all { character ->
        character.code in 32..126
    }
}

private fun unsignedShort(bytes: ByteArray, offset: Int): Int {
    if (offset + 2 > bytes.size) return 0
    return ((bytes[offset].toInt() and 0xff) shl 8) or
        (bytes[offset + 1].toInt() and 0xff)
}

private fun unsignedInt(bytes: ByteArray, offset: Int): Long {
    if (offset + 4 > bytes.size) return 0L
    return ((bytes[offset].toLong() and 0xffL) shl 24) or
        ((bytes[offset + 1].toLong() and 0xffL) shl 16) or
        ((bytes[offset + 2].toLong() and 0xffL) shl 8) or
        (bytes[offset + 3].toLong() and 0xffL)
}

private fun unsignedLong(bytes: ByteArray, offset: Int): Long {
    if (offset + 8 > bytes.size) return 0L
    var value = 0L
    for (index in 0 until 8) {
        value = (value shl 8) or (bytes[offset + index].toLong() and 0xffL)
    }
    return value
}

private const val MAX_METADATA_BYTES = 2 * 1024 * 1024
private const val MIN_VIDEO_BYTES = 10L * 1024L
private const val MAX_VIDEO_BYTES = 128L * 1024L * 1024L
