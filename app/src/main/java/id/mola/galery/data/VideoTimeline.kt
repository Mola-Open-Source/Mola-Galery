package id.mola.galery.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.view.Surface
import androidx.exifinterface.media.ExifInterface
import id.mola.galery.ui.EditState
import id.mola.galery.ui.editColorMatrix
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class TimelineClip(
    val id: String = UUID.randomUUID().toString(),
    val uriString: String,
    val name: String,
    val video: Boolean,
    val sourceDurationMs: Long,
    val startMs: Long = 0L,
    val endMs: Long = sourceDurationMs,
    val speed: Float = 1f,
    val volume: Float = 1f,
    val muted: Boolean = false,
    val fadeInMs: Long = 0L,
    val fadeOutMs: Long = 0L,
    val transitionFadeMs: Long = 0L,
    val widthPx: Int = 0,
    val heightPx: Int = 0
) {
    val sourceLengthMs: Long get() = max(100L, endMs - startMs)
    val timelineDurationMs: Long
        get() = max(100L, (sourceLengthMs / speed.coerceIn(0.25f, 4f)).roundToLong())
}

data class TimelineText(
    val id: String = UUID.randomUUID().toString(),
    val text: String = "Text",
    val startMs: Long = 0L,
    val endMs: Long = 3000L,
    val x: Float = 0.5f,
    val y: Float = 0.82f,
    val size: Float = 42f,
    val colorArgb: Int = 0xFFFFFFFF.toInt(),
    val bold: Boolean = true,
    val background: Boolean = true
)

data class TimelineMusic(
    val uriString: String,
    val name: String,
    val durationMs: Long,
    val startOffsetMs: Long = 0L,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = durationMs,
    val volume: Float = 0.8f,
    val fadeInMs: Long = 0L,
    val fadeOutMs: Long = 0L
) {
    val timelineDurationMs: Long get() = max(0L, trimEndMs - trimStartMs)
}

data class VideoTimelineProject(
    val clips: List<TimelineClip>,
    val texts: List<TimelineText> = emptyList(),
    val music: TimelineMusic? = null,
    val canvasAspect: Float? = null,
    val canvasName: String = "Original",
    val canvasFill: Boolean = false,
    val blurBackground: Boolean = false
) {
    val durationMs: Long get() = clips.sumOf { it.timelineDurationMs }.coerceAtLeast(100L)
    fun clipStartMs(index: Int): Long =
        clips.take(index.coerceIn(0, clips.size)).sumOf { it.timelineDurationMs }
    fun locate(timeMs: Long): Pair<Int, Long> {
        var cursor = 0L
        clips.forEachIndexed { index, clip ->
            val next = cursor + clip.timelineDurationMs
            if (timeMs < next || index == clips.lastIndex) {
                return index to (timeMs - cursor).coerceIn(0L, clip.timelineDurationMs)
            }
            cursor = next
        }
        return 0 to 0L
    }
}

data class TimelineExportSettings(
    val resolution: Int = 0,
    val frameRate: Int = 0
)

object VideoTimelineStore {
    private const val PREFS = "mola_video_timeline_drafts"

    fun load(context: Context, sourceUri: Uri): VideoTimelineProject? {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(sourceUri.toString(), null) ?: return null
        return runCatching { decode(JSONObject(raw)) }.getOrNull()
            ?.takeIf { it.clips.isNotEmpty() }
    }

    fun save(context: Context, sourceUri: Uri, project: VideoTimelineProject) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(sourceUri.toString(), encode(project).toString()).apply()
    }

    fun clear(context: Context, sourceUri: Uri) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(sourceUri.toString()).apply()
    }

    private fun encode(project: VideoTimelineProject): JSONObject {
        val root = JSONObject()
        root.put("canvasName", project.canvasName)
        root.put("canvasAspect", project.canvasAspect?.toDouble() ?: JSONObject.NULL)
        root.put("canvasFill", project.canvasFill)
        root.put("blurBackground", project.blurBackground)
        root.put("clips", JSONArray().apply {
            project.clips.forEach { clip ->
                put(JSONObject().apply {
                    put("id", clip.id); put("uri", clip.uriString); put("name", clip.name)
                    put("video", clip.video); put("sourceDurationMs", clip.sourceDurationMs)
                    put("startMs", clip.startMs); put("endMs", clip.endMs)
                    put("speed", clip.speed.toDouble()); put("volume", clip.volume.toDouble())
                    put("muted", clip.muted); put("fadeInMs", clip.fadeInMs)
                    put("fadeOutMs", clip.fadeOutMs)
                    put("transitionFadeMs", clip.transitionFadeMs)
                    put("widthPx", clip.widthPx); put("heightPx", clip.heightPx)
                })
            }
        })
        root.put("texts", JSONArray().apply {
            project.texts.forEach { text ->
                put(JSONObject().apply {
                    put("id", text.id); put("text", text.text)
                    put("startMs", text.startMs); put("endMs", text.endMs)
                    put("x", text.x.toDouble()); put("y", text.y.toDouble())
                    put("size", text.size.toDouble()); put("colorArgb", text.colorArgb)
                    put("bold", text.bold); put("background", text.background)
                })
            }
        })
        project.music?.let { music ->
            root.put("music", JSONObject().apply {
                put("uri", music.uriString); put("name", music.name)
                put("durationMs", music.durationMs)
                put("startOffsetMs", music.startOffsetMs)
                put("trimStartMs", music.trimStartMs); put("trimEndMs", music.trimEndMs)
                put("volume", music.volume.toDouble())
                put("fadeInMs", music.fadeInMs); put("fadeOutMs", music.fadeOutMs)
            })
        }
        return root
    }

    private fun decode(root: JSONObject): VideoTimelineProject {
        val clips = mutableListOf<TimelineClip>()
        val clipArray = root.optJSONArray("clips") ?: JSONArray()
        for (index in 0 until clipArray.length()) {
            val item = clipArray.optJSONObject(index) ?: continue
            val duration = item.optLong("sourceDurationMs", 3000L).coerceAtLeast(100L)
            clips += TimelineClip(
                id = item.optString("id", UUID.randomUUID().toString()),
                uriString = item.optString("uri"),
                name = item.optString("name", "Clip"),
                video = item.optBoolean("video", true),
                sourceDurationMs = duration,
                startMs = item.optLong("startMs", 0L).coerceIn(0L, duration - 100L),
                endMs = item.optLong("endMs", duration).coerceIn(100L, duration),
                speed = item.optDouble("speed", 1.0).toFloat().coerceIn(0.25f, 4f),
                volume = item.optDouble("volume", 1.0).toFloat().coerceIn(0f, 2f),
                muted = item.optBoolean("muted", false),
                fadeInMs = item.optLong("fadeInMs", 0L).coerceAtLeast(0L),
                fadeOutMs = item.optLong("fadeOutMs", 0L).coerceAtLeast(0L),
                transitionFadeMs = item.optLong("transitionFadeMs", 0L).coerceAtLeast(0L),
                widthPx = item.optInt("widthPx", 0),
                heightPx = item.optInt("heightPx", 0)
            )
        }
        val texts = mutableListOf<TimelineText>()
        val textArray = root.optJSONArray("texts") ?: JSONArray()
        for (index in 0 until textArray.length()) {
            val item = textArray.optJSONObject(index) ?: continue
            texts += TimelineText(
                id = item.optString("id", UUID.randomUUID().toString()),
                text = item.optString("text", "Text"),
                startMs = item.optLong("startMs", 0L).coerceAtLeast(0L),
                endMs = item.optLong("endMs", 3000L).coerceAtLeast(100L),
                x = item.optDouble("x", 0.5).toFloat().coerceIn(0f, 1f),
                y = item.optDouble("y", 0.82).toFloat().coerceIn(0f, 1f),
                size = item.optDouble("size", 42.0).toFloat().coerceIn(18f, 96f),
                colorArgb = item.optInt("colorArgb", 0xFFFFFFFF.toInt()),
                bold = item.optBoolean("bold", true),
                background = item.optBoolean("background", true)
            )
        }
        val music = root.optJSONObject("music")?.let { item ->
            val duration = item.optLong("durationMs", 0L).coerceAtLeast(0L)
            TimelineMusic(
                uriString = item.optString("uri"),
                name = item.optString("name", "Music"),
                durationMs = duration,
                startOffsetMs = item.optLong("startOffsetMs", 0L).coerceAtLeast(0L),
                trimStartMs = item.optLong("trimStartMs", 0L).coerceIn(0L, duration),
                trimEndMs = item.optLong("trimEndMs", duration).coerceIn(0L, duration),
                volume = item.optDouble("volume", 0.8).toFloat().coerceIn(0f, 2f),
                fadeInMs = item.optLong("fadeInMs", 0L).coerceAtLeast(0L),
                fadeOutMs = item.optLong("fadeOutMs", 0L).coerceAtLeast(0L)
            )
        }?.takeIf { it.uriString.isNotBlank() && it.durationMs > 0L }
        return VideoTimelineProject(
            clips = clips.filter { it.uriString.isNotBlank() },
            texts = texts,
            music = music,
            canvasAspect = if (root.isNull("canvasAspect")) null else
                root.optDouble("canvasAspect", 0.0).toFloat().takeIf { it > 0f },
            canvasName = root.optString("canvasName", "Original"),
            canvasFill = root.optBoolean("canvasFill", false),
            blurBackground = root.optBoolean("blurBackground", false)
        )
    }
}

object VideoTimelineExport {
    private const val AUDIO_RATE = 44100
    private const val AUDIO_CHANNELS = 2

    suspend fun export(
        context: Context,
        project: VideoTimelineProject,
        editState: EditState,
        settings: TimelineExportSettings,
        onProgress: (Float) -> Unit
    ): File = withContext(Dispatchers.Default) {
        require(project.clips.isNotEmpty()) { "Timeline is empty" }
        val stamp = System.currentTimeMillis()
        val videoFile = File(context.cacheDir, "timeline_video_$stamp.mp4")
        val audioFile = File(context.cacheDir, "timeline_audio_$stamp.m4a")
        val output = File(context.cacheDir, "timeline_$stamp.mp4")
        try {
            val size = outputSize(context, project, editState, settings)
            val fps = outputFps(context, project, settings)
            renderVideo(context, project, editState, size.first, size.second, fps, videoFile) {
                onProgress(it * 0.78f)
            }
            currentCoroutineContext().ensureActive()
            val pcm = mixAudio(context, project) { onProgress(0.78f + it * 0.14f) }
            encodeAudio(pcm, audioFile)
            onProgress(0.95f)
            remux(videoFile, audioFile, output)
            onProgress(1f)
            output
        } catch (error: Throwable) {
            runCatching { output.delete() }
            throw error
        } finally {
            runCatching { videoFile.delete() }
            runCatching { audioFile.delete() }
        }
    }

    private fun outputSize(
        context: Context,
        project: VideoTimelineProject,
        editState: EditState,
        settings: TimelineExportSettings
    ): Pair<Int, Int> {
        val first = project.clips.first()
        var width = first.widthPx
        var height = first.heightPx
        if (width <= 0 || height <= 0) {
            val meta = mediaSize(context, Uri.parse(first.uriString), first.video)
            width = meta.first
            height = meta.second
        }
        if (width <= 0 || height <= 0) {
            width = 1080
            height = 1920
        }
        val sourceAspect = width.toFloat() / height.toFloat()
        val rotatedAspect = if (((editState.rotation % 180f) + 180f) % 180f == 90f) {
            1f / sourceAspect
        } else {
            sourceAspect
        }
        val aspect = project.canvasAspect ?: editState.cropAspect ?: rotatedAspect
        var outWidth: Int
        var outHeight: Int
        if (aspect >= 1f) {
            outWidth = max(width, (height * aspect).roundToInt())
            outHeight = (outWidth / aspect).roundToInt()
        } else {
            outHeight = max(height, (width / aspect).roundToInt())
            outWidth = (outHeight * aspect).roundToInt()
        }
        val shortCap = when (settings.resolution) {
            720 -> 720
            1080 -> 1080
            else -> 2160
        }
        val longCap = when (settings.resolution) {
            720 -> 1280
            1080 -> 1920
            else -> 3840
        }
        val scale = min(
            1f,
            min(
                shortCap.toFloat() / min(outWidth, outHeight).toFloat(),
                longCap.toFloat() / max(outWidth, outHeight).toFloat()
            )
        )
        outWidth = max(2, (outWidth * scale).roundToInt())
        outHeight = max(2, (outHeight * scale).roundToInt())
        return (outWidth - outWidth % 2) to (outHeight - outHeight % 2)
    }

    private fun outputFps(
        context: Context,
        project: VideoTimelineProject,
        settings: TimelineExportSettings
    ): Int {
        if (settings.frameRate == 30 || settings.frameRate == 60) return settings.frameRate
        val firstVideo = project.clips.firstOrNull { it.video } ?: return 30
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, Uri.parse(firstVideo.uriString))
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)
                ?.toFloatOrNull()?.roundToInt()?.coerceIn(12, 60) ?: 30
        } catch (error: Throwable) {
            30
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun mediaSize(context: Context, uri: Uri, video: Boolean): Pair<Int, Int> {
        if (video) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                var width = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH
                )?.toIntOrNull() ?: 0
                var height = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT
                )?.toIntOrNull() ?: 0
                val rotation = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION
                )?.toIntOrNull() ?: 0
                if (rotation % 180 != 0) {
                    val swap = width
                    width = height
                    height = swap
                }
                return width to height
            } catch (error: Throwable) {
                return 0 to 0
            } finally {
                runCatching { retriever.release() }
            }
        }
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeStream(input, null, options)
                options.outWidth to options.outHeight
            } ?: (0 to 0)
        }.getOrDefault(0 to 0)
    }

    private suspend fun renderVideo(
        context: Context,
        project: VideoTimelineProject,
        editState: EditState,
        width: Int,
        height: Int,
        fps: Int,
        output: File,
        onProgress: (Float) -> Unit
    ) {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
        val bitrate = (width.toLong() * height * fps * 0.12f).roundToInt()
            .coerceIn(2_000_000, 48_000_000)
        format.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
        format.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        format.setInteger(
            MediaFormat.KEY_COLOR_FORMAT,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
        )
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val inputSurface = encoder.createInputSurface()
        encoder.start()
        val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val stop = AtomicBoolean(false)
        val endAt = AtomicLongBox()
        val drainError = AtomicReference<Throwable?>(null)
        val drain = Thread({
            val info = MediaCodec.BufferInfo()
            var track = -1
            var started = false
            try {
                while (!stop.get()) {
                    val end = endAt.value
                    if (end > 0L && System.currentTimeMillis() - end > 6000L) break
                    val index = encoder.dequeueOutputBuffer(info, 10_000)
                    when {
                        index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            track = muxer.addTrack(encoder.outputFormat)
                            muxer.start()
                            started = true
                        }
                        index >= 0 -> {
                            val buffer = encoder.getOutputBuffer(index)
                            if (buffer != null && started && info.size > 0 &&
                                info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
                            ) {
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                muxer.writeSampleData(track, buffer, info)
                            }
                            val done = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            encoder.releaseOutputBuffer(index, false)
                            if (done) break
                        }
                    }
                }
            } catch (error: Throwable) {
                drainError.set(error)
            } finally {
                runCatching { muxer.stop() }
                runCatching { muxer.release() }
            }
        }, "mola-timeline-video-drain").apply { start() }
        val sources = project.clips.map { FrameSource(context, it, max(width, height)) }
        val renderer = BitmapSurfaceRenderer(inputSurface, width, height)
        var lastBitmap: Bitmap? = null
        try {
            val totalFrames = max(1, (project.durationMs * fps / 1000.0).roundToInt())
            var lastKey = ""
            for (frame in 0 until totalFrames) {
                currentCoroutineContext().ensureActive()
                val timeMs = frame * 1000L / fps
                val (clipIndex, clipTimeMs) = project.locate(timeMs)
                val clip = project.clips[clipIndex]
                val sourceMs = clip.startMs +
                    (clipTimeMs * clip.speed.coerceIn(0.25f, 4f)).roundToLong()
                val key = clip.id + ":" + (sourceMs / max(1L, 1000L / fps))
                val sourceBitmap = if (key == lastKey && lastBitmap != null) {
                    lastBitmap
                } else {
                    val loaded = sources[clipIndex].frameAt(sourceMs)
                    if (loaded != null) {
                        if (lastBitmap != null && lastBitmap !== loaded && !lastBitmap.isRecycled) {
                            lastBitmap.recycle()
                        }
                        lastBitmap = loaded
                        lastKey = key
                    }
                    loaded ?: lastBitmap
                } ?: throw IllegalStateException("Could not read clip ${clip.name}")
                val composed = composeFrame(
                    sourceBitmap, project, editState, width, height, timeMs, clip, clipTimeMs
                )
                try {
                    renderer.draw(composed, frame * 1_000_000_000L / fps)
                } finally {
                    if (!composed.isRecycled) composed.recycle()
                }
                if (frame % max(1, fps / 2) == 0 || frame == totalFrames - 1) {
                    onProgress((frame + 1).toFloat() / totalFrames.toFloat())
                }
            }
            encoder.signalEndOfInputStream()
            endAt.value = System.currentTimeMillis()
            drain.join(8000)
            drainError.get()?.let { throw it }
        } catch (error: Throwable) {
            stop.set(true)
            runCatching { output.delete() }
            throw error
        } finally {
            if (lastBitmap != null && !lastBitmap.isRecycled) lastBitmap.recycle()
            sources.forEach { it.release() }
            runCatching { renderer.release() }
            stop.set(true)
            runCatching { drain.join(2000) }
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
            runCatching { inputSurface.release() }
        }
    }

    private class AtomicLongBox {
        @Volatile var value: Long = 0L
    }

    private class FrameSource(
        private val context: Context,
        private val clip: TimelineClip,
        private val maxDimension: Int
    ) {
        private var retriever: MediaMetadataRetriever? = null
        private var photo: Bitmap? = null
        private var lastSourceMs = Long.MIN_VALUE
        private var lastFrame: Bitmap? = null

        fun frameAt(sourceMs: Long): Bitmap? {
            if (!clip.video) {
                if (photo == null) photo = decodePhoto()
                return photo?.let { Bitmap.createBitmap(it) }
            }
            if (lastFrame != null && abs(sourceMs - lastSourceMs) < 8L) {
                return Bitmap.createBitmap(lastFrame!!)
            }
            val active = retriever ?: MediaMetadataRetriever().also {
                it.setDataSource(context, Uri.parse(clip.uriString))
                retriever = it
            }
            val frame = active.getFrameAtTime(
                sourceMs.coerceIn(clip.startMs, max(clip.startMs, clip.endMs - 1L)) * 1000L,
                MediaMetadataRetriever.OPTION_CLOSEST
            ) ?: return lastFrame?.let { Bitmap.createBitmap(it) }
            val scaled = scaleDown(frame, maxDimension)
            if (scaled !== frame && !frame.isRecycled) frame.recycle()
            lastFrame?.let { if (!it.isRecycled) it.recycle() }
            lastFrame = scaled
            lastSourceMs = sourceMs
            return Bitmap.createBitmap(scaled)
        }

        private fun decodePhoto(): Bitmap? {
            val uri = Uri.parse(clip.uriString)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / sample > maxDimension * 2) {
                sample *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            var bitmap = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, options)
            } ?: return null
            val rotation = runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    when (ExifInterface(input).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
                    )) {
                        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                        else -> 0f
                    }
                } ?: 0f
            }.getOrDefault(0f)
            if (rotation != 0f) {
                val matrix = Matrix().apply { postRotate(rotation) }
                val rotated = Bitmap.createBitmap(
                    bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true
                )
                if (rotated !== bitmap && !bitmap.isRecycled) bitmap.recycle()
                bitmap = rotated
            }
            return scaleDown(bitmap, maxDimension)
        }

        private fun scaleDown(bitmap: Bitmap, limit: Int): Bitmap {
            val largest = max(bitmap.width, bitmap.height)
            if (largest <= limit) return bitmap
            val scale = limit.toFloat() / largest.toFloat()
            return Bitmap.createScaledBitmap(
                bitmap,
                max(2, (bitmap.width * scale).roundToInt()),
                max(2, (bitmap.height * scale).roundToInt()),
                true
            )
        }

        fun release() {
            runCatching { retriever?.release() }
            photo?.let { if (!it.isRecycled) it.recycle() }
            lastFrame?.let { if (!it.isRecycled) it.recycle() }
        }
    }

    private fun composeFrame(
        source: Bitmap,
        project: VideoTimelineProject,
        editState: EditState,
        width: Int,
        height: Int,
        timeMs: Long,
        clip: TimelineClip,
        clipTimeMs: Long
    ): Bitmap {
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        canvas.drawColor(android.graphics.Color.BLACK)
        val sourceAspect = source.width.toFloat() / max(1, source.height).toFloat()
        val canvasAspect = width.toFloat() / height.toFloat()
        if (project.blurBackground && !project.canvasFill) {
            val tinyWidth = max(8, width / 32)
            val tinyHeight = max(8, height / 32)
            val tiny = Bitmap.createScaledBitmap(source, tinyWidth, tinyHeight, true)
            val blurPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                alpha = 190
            }
            canvas.drawBitmap(tiny, null, Rect(0, 0, width, height), blurPaint)
            if (!tiny.isRecycled) tiny.recycle()
            canvas.drawColor(android.graphics.Color.argb(70, 0, 0, 0))
        }
        var drawWidth: Float
        var drawHeight: Float
        val fill = project.canvasFill || editState.cropAspect != null
        val quarterTurn = ((editState.rotation % 180f) + 180f) % 180f == 90f
        val visualAspect = if (quarterTurn) 1f / sourceAspect else sourceAspect
        var visualWidth: Float
        var visualHeight: Float
        if (fill) {
            if (visualAspect > canvasAspect) {
                visualHeight = height.toFloat()
                visualWidth = visualHeight * visualAspect
            } else {
                visualWidth = width.toFloat()
                visualHeight = visualWidth / visualAspect
            }
        } else {
            if (visualAspect > canvasAspect) {
                visualWidth = width.toFloat()
                visualHeight = visualWidth / visualAspect
            } else {
                visualHeight = height.toFloat()
                visualWidth = visualHeight * visualAspect
            }
        }
        drawWidth = if (quarterTurn) visualHeight else visualWidth
        drawHeight = if (quarterTurn) visualWidth else visualHeight
        val straightenScale = 1f + abs(editState.straighten) / 90f
        drawWidth *= straightenScale
        drawHeight *= straightenScale
        val left = (width - drawWidth) / 2f
        val top = (height - drawHeight) / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix(editColorMatrix(editState)))
        }
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.rotate(editState.rotation + editState.straighten)
        canvas.skew(
            kotlin.math.tan(Math.toRadians(editState.skewP.toDouble())).toFloat(),
            kotlin.math.tan(Math.toRadians(editState.skewV.toDouble())).toFloat()
        )
        if (editState.flip) canvas.scale(-1f, 1f)
        canvas.translate(-width / 2f, -height / 2f)
        canvas.drawBitmap(
            source,
            null,
            RectF(left, top, left + drawWidth, top + drawHeight),
            paint
        )
        canvas.restore()
        if (editState.bokeh > 0f || editState.sharpness != 0f) {
            val overlayPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                alpha = if (editState.bokeh > 0f) {
                    (editState.bokeh / 100f * 120f).roundToInt().coerceIn(0, 160)
                } else {
                    (abs(editState.sharpness) / 100f * 90f).roundToInt().coerceIn(0, 120)
                }
                colorFilter = ColorMatrixColorFilter(ColorMatrix(editColorMatrix(editState)))
            }
            val overlaySource = if (editState.bokeh > 0f) {
                Bitmap.createScaledBitmap(
                    source, max(8, source.width / 24), max(8, source.height / 24), true
                )
            } else {
                source
            }
            canvas.save()
            canvas.translate(width / 2f, height / 2f)
            canvas.rotate(editState.rotation + editState.straighten)
            canvas.skew(
                kotlin.math.tan(Math.toRadians(editState.skewP.toDouble())).toFloat(),
                kotlin.math.tan(Math.toRadians(editState.skewV.toDouble())).toFloat()
            )
            if (editState.flip) canvas.scale(-1f, 1f)
            canvas.translate(-width / 2f, -height / 2f)
            canvas.drawBitmap(
                overlaySource,
                null,
                RectF(left + 1f, top, left + drawWidth + 1f, top + drawHeight),
                overlayPaint
            )
            canvas.restore()
            if (overlaySource !== source && !overlaySource.isRecycled) overlaySource.recycle()
        }
        if (editState.vignette != 0f) {
            val amount = (editState.vignette / 100f).coerceIn(-1f, 1f)
            val edge = if (amount > 0f) {
                android.graphics.Color.argb((abs(amount) * 190f).roundToInt(), 0, 0, 0)
            } else {
                android.graphics.Color.argb((abs(amount) * 190f).roundToInt(), 255, 255, 255)
            }
            val vignettePaint = Paint().apply {
                shader = RadialGradient(
                    width / 2f, height / 2f, max(width, height) * 0.72f,
                    android.graphics.Color.TRANSPARENT, edge, Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), vignettePaint)
        }
        var fadeAlpha = 0f
        if (clip.fadeInMs > 0L && clipTimeMs < clip.fadeInMs) {
            fadeAlpha = max(fadeAlpha, 1f - clipTimeMs.toFloat() / clip.fadeInMs.toFloat())
        }
        val remaining = clip.timelineDurationMs - clipTimeMs
        if (clip.fadeOutMs > 0L && remaining < clip.fadeOutMs) {
            fadeAlpha = max(fadeAlpha, 1f - remaining.toFloat() / clip.fadeOutMs.toFloat())
        }
        if (clip.transitionFadeMs > 0L) {
            val half = max(1L, clip.transitionFadeMs / 2L)
            if (clipTimeMs < half) {
                fadeAlpha = max(fadeAlpha, 1f - clipTimeMs.toFloat() / half.toFloat())
            }
            if (remaining < half) {
                fadeAlpha = max(fadeAlpha, 1f - remaining.toFloat() / half.toFloat())
            }
        }
        if (fadeAlpha > 0f) {
            canvas.drawColor(
                android.graphics.Color.argb(
                    (fadeAlpha.coerceIn(0f, 1f) * 255f).roundToInt(), 0, 0, 0
                )
            )
        }
        project.texts.filter { timeMs in it.startMs until it.endMs }.forEach { overlay ->
            drawText(canvas, overlay, width, height)
        }
        return output
    }

    private fun drawText(canvas: Canvas, overlay: TimelineText, width: Int, height: Int) {
        val textSize = overlay.size / 1080f * height.toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = overlay.colorArgb
            this.textSize = textSize
            typeface = if (overlay.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            textAlign = Paint.Align.CENTER
            setShadowLayer(textSize * 0.08f, 0f, textSize * 0.04f, android.graphics.Color.BLACK)
        }
        val lines = overlay.text.lines().ifEmpty { listOf("") }
        val lineHeight = textSize * 1.18f
        val totalHeight = lineHeight * lines.size
        val centerX = overlay.x.coerceIn(0f, 1f) * width
        val centerY = overlay.y.coerceIn(0f, 1f) * height
        if (overlay.background) {
            val maxLineWidth = lines.maxOfOrNull { paint.measureText(it) } ?: 0f
            val paddingX = textSize * 0.45f
            val paddingY = textSize * 0.28f
            val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.argb(150, 0, 0, 0)
            }
            canvas.drawRoundRect(
                RectF(
                    centerX - maxLineWidth / 2f - paddingX,
                    centerY - totalHeight / 2f - paddingY,
                    centerX + maxLineWidth / 2f + paddingX,
                    centerY + totalHeight / 2f + paddingY
                ),
                textSize * 0.32f,
                textSize * 0.32f,
                backgroundPaint
            )
        }
        var baseline = centerY - totalHeight / 2f - paint.fontMetrics.ascent
        lines.forEach { line ->
            canvas.drawText(line, centerX, baseline, paint)
            baseline += lineHeight
        }
    }

    private class BitmapSurfaceRenderer(
        surface: Surface,
        private val width: Int,
        private val height: Int
    ) {
        private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        private val context: EGLContext
        private val eglSurface: EGLSurface
        private val program: Int
        private val textureId: Int
        private val positionBuffer: FloatBuffer
        private val texBuffer: FloatBuffer
        private var textureWidth = 0
        private var textureHeight = 0

        init {
            val version = IntArray(2)
            EGL14.eglInitialize(display, version, 0, version, 1)
            val attribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, 0x40, 0x3142, 1, EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, count, 0)
            val config = configs[0] ?: throw IllegalStateException("EGL config unavailable")
            context = EGL14.eglCreateContext(
                display, config, EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0
            )
            eglSurface = EGL14.eglCreateWindowSurface(
                display, config, surface, intArrayOf(EGL14.EGL_NONE), 0
            )
            EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)
            val vertex = compile(
                GLES20.GL_VERTEX_SHADER,
                "attribute vec4 aPosition; attribute vec2 aTexCoord;" +
                    "varying vec2 vTexCoord; void main(){" +
                    "vTexCoord=aTexCoord; gl_Position=aPosition;}"
            )
            val fragment = compile(
                GLES20.GL_FRAGMENT_SHADER,
                "precision highp float; varying vec2 vTexCoord;" +
                    "uniform sampler2D uTexture; void main(){" +
                    "gl_FragColor=texture2D(uTexture,vTexCoord);}"
            )
            program = GLES20.glCreateProgram()
            GLES20.glAttachShader(program, vertex)
            GLES20.glAttachShader(program, fragment)
            GLES20.glLinkProgram(program)
            val textures = IntArray(1)
            GLES20.glGenTextures(1, textures, 0)
            textureId = textures[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            positionBuffer = floatBuffer(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
            texBuffer = floatBuffer(floatArrayOf(0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f))
        }

        private fun floatBuffer(values: FloatArray): FloatBuffer {
            val buffer = ByteBuffer.allocateDirect(values.size * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer()
            buffer.put(values)
            buffer.position(0)
            return buffer
        }

        private fun compile(type: Int, source: String): Int {
            val shader = GLES20.glCreateShader(type)
            GLES20.glShaderSource(shader, source)
            GLES20.glCompileShader(shader)
            return shader
        }

        fun draw(bitmap: Bitmap, ptsNs: Long) {
            EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)
            GLES20.glViewport(0, 0, width, height)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glUseProgram(program)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
            if (textureWidth == bitmap.width && textureHeight == bitmap.height) {
                GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, bitmap)
            } else {
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
                textureWidth = bitmap.width
                textureHeight = bitmap.height
            }
            val positionHandle = GLES20.glGetAttribLocation(program, "aPosition")
            val texHandle = GLES20.glGetAttribLocation(program, "aTexCoord")
            GLES20.glEnableVertexAttribArray(positionHandle)
            GLES20.glVertexAttribPointer(positionHandle, 2, GLES20.GL_FLOAT, false, 0, positionBuffer)
            GLES20.glEnableVertexAttribArray(texHandle)
            GLES20.glVertexAttribPointer(texHandle, 2, GLES20.GL_FLOAT, false, 0, texBuffer)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uTexture"), 0)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(positionHandle)
            GLES20.glDisableVertexAttribArray(texHandle)
            android.opengl.EGLExt.eglPresentationTimeANDROID(display, eglSurface, ptsNs)
            EGL14.eglSwapBuffers(display, eglSurface)
        }

        fun release() {
            EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)
            GLES20.glDeleteTextures(1, intArrayOf(textureId), 0)
            GLES20.glDeleteProgram(program)
            EGL14.eglMakeCurrent(
                display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT
            )
            EGL14.eglDestroySurface(display, eglSurface)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglTerminate(display)
        }
    }

    private suspend fun mixAudio(
        context: Context,
        project: VideoTimelineProject,
        onProgress: (Float) -> Unit
    ): FloatArray {
        val totalSamples = (project.durationMs * AUDIO_RATE / 1000L).toInt()
            .coerceAtLeast(AUDIO_RATE / 10)
        val mix = FloatArray(totalSamples * AUDIO_CHANNELS)
        var cursorMs = 0L
        project.clips.forEachIndexed { index, clip ->
            currentCoroutineContext().ensureActive()
            if (clip.video && !clip.muted && clip.volume > 0f) {
                val decoded = decodeAudio(
                    context, Uri.parse(clip.uriString), clip.startMs, clip.endMs
                )
                if (decoded != null) {
                    addAudio(
                        mix, decoded, cursorMs, clip.speed, clip.volume,
                        clip.fadeInMs, clip.fadeOutMs, clip.timelineDurationMs
                    )
                }
            }
            cursorMs += clip.timelineDurationMs
            onProgress((index + 1).toFloat() / max(1, project.clips.size + 1).toFloat())
        }
        project.music?.let { music ->
            currentCoroutineContext().ensureActive()
            val decoded = decodeAudio(
                context, Uri.parse(music.uriString), music.trimStartMs, music.trimEndMs
            )
            if (decoded != null) {
                addAudio(
                    mix, decoded, music.startOffsetMs, 1f, music.volume,
                    music.fadeInMs, music.fadeOutMs, music.timelineDurationMs
                )
            }
        }
        for (index in mix.indices) {
            mix[index] = mix[index].coerceIn(-1f, 1f)
        }
        onProgress(1f)
        return mix
    }

    private class DecodedAudio(
        val samples: FloatArray,
        val sampleRate: Int,
        val channels: Int
    )

    private fun addAudio(
        mix: FloatArray,
        decoded: DecodedAudio,
        startOffsetMs: Long,
        speed: Float,
        volume: Float,
        fadeInMs: Long,
        fadeOutMs: Long,
        timelineDurationMs: Long
    ) {
        val startSample = (startOffsetMs * AUDIO_RATE / 1000L).toInt()
        val durationSamples = (timelineDurationMs * AUDIO_RATE / 1000L).toInt()
        val sourceFrames = decoded.samples.size / max(1, decoded.channels)
        for (frame in 0 until durationSamples) {
            val targetFrame = startSample + frame
            if (targetFrame < 0 || targetFrame >= mix.size / AUDIO_CHANNELS) continue
            val sourcePosition = frame.toDouble() / AUDIO_RATE.toDouble() *
                speed.toDouble() * decoded.sampleRate.toDouble()
            val sourceFrame = sourcePosition.toInt()
            if (sourceFrame >= sourceFrames) break
            val fraction = (sourcePosition - sourceFrame).toFloat()
            val elapsedMs = frame * 1000L / AUDIO_RATE
            var gain = volume.coerceIn(0f, 2f)
            if (fadeInMs > 0L && elapsedMs < fadeInMs) {
                gain *= elapsedMs.toFloat() / fadeInMs.toFloat()
            }
            val remainingMs = timelineDurationMs - elapsedMs
            if (fadeOutMs > 0L && remainingMs < fadeOutMs) {
                gain *= remainingMs.toFloat() / fadeOutMs.toFloat()
            }
            for (channel in 0 until AUDIO_CHANNELS) {
                val sourceChannel = min(channel, decoded.channels - 1)
                val first = decoded.samples[sourceFrame * decoded.channels + sourceChannel]
                val second = if (sourceFrame + 1 < sourceFrames) {
                    decoded.samples[(sourceFrame + 1) * decoded.channels + sourceChannel]
                } else {
                    first
                }
                mix[targetFrame * AUDIO_CHANNELS + channel] +=
                    (first + (second - first) * fraction) * gain
            }
        }
    }

    private suspend fun decodeAudio(
        context: Context,
        uri: Uri,
        startMs: Long,
        endMs: Long
    ): DecodedAudio? {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            var format: MediaFormat? = null
            for (index in 0 until extractor.trackCount) {
                val trackFormat = extractor.getTrackFormat(index)
                val mime = trackFormat.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    extractor.selectTrack(index)
                    format = trackFormat
                    break
                }
            }
            val sourceFormat = format ?: return null
            val mime = sourceFormat.getString(MediaFormat.KEY_MIME) ?: return null
            val sampleRate = if (sourceFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                sourceFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else {
                AUDIO_RATE
            }
            val channels = if (sourceFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                sourceFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 8)
            } else {
                2
            }
            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(sourceFormat, null, null, 0)
            decoder.start()
            if (startMs > 0L) {
                extractor.seekTo(startMs * 1000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }
            val estimatedSamples = ((endMs - startMs).coerceAtLeast(0L) *
                sampleRate.toLong() / 1000L * channels.toLong())
                .coerceIn(1024L, 64_000_000L).toInt()
            val output = PcmBuffer(estimatedSamples)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var pcmEncoding = android.media.AudioFormat.ENCODING_PCM_16BIT
            var outputChannels = channels
            var outputRate = sampleRate
            while (!outputDone) {
                currentCoroutineContext().ensureActive()
                if (!inputDone) {
                    val inputIndex = decoder.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        val buffer = decoder.getInputBuffer(inputIndex)
                        val sampleTime = extractor.sampleTime
                        if (buffer == null || sampleTime < 0L || sampleTime >= endMs * 1000L) {
                            decoder.queueInputBuffer(
                                inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            val size = extractor.readSampleData(buffer, 0)
                            if (size < 0) {
                                decoder.queueInputBuffer(
                                    inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                decoder.queueInputBuffer(inputIndex, 0, size, sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }
                val outputIndex = decoder.dequeueOutputBuffer(info, 10_000)
                when {
                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outputFormat = decoder.outputFormat
                        if (outputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            pcmEncoding = outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                        if (outputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            outputChannels = outputFormat.getInteger(
                                MediaFormat.KEY_CHANNEL_COUNT
                            ).coerceIn(1, 8)
                        }
                        if (outputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            outputRate = outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                    }
                    outputIndex >= 0 -> {
                        val buffer = decoder.getOutputBuffer(outputIndex)
                        val presentationMs = info.presentationTimeUs / 1000L
                        if (buffer != null && info.size > 0 && presentationMs < endMs &&
                            presentationMs >= startMs - 1000L
                        ) {
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            val skipFrames = if (presentationMs < startMs) {
                                ((startMs - presentationMs) * outputRate / 1000L).toInt()
                            } else {
                                0
                            }
                            appendPcm(buffer, pcmEncoding, outputChannels, skipFrames, output)
                        }
                        outputDone = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        decoder.releaseOutputBuffer(outputIndex, false)
                    }
                }
            }
            if (output.size == 0) return null
            return DecodedAudio(output.toFloatArray(), outputRate, outputChannels)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            return null
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { extractor.release() }
        }
    }

    private class PcmBuffer(capacity: Int) {
        private var values = FloatArray(max(1024, capacity))
        var size: Int = 0
            private set

        operator fun plusAssign(value: Float) {
            if (size >= values.size) values = values.copyOf(values.size * 2)
            values[size] = value
            size++
        }

        fun toFloatArray(): FloatArray = values.copyOf(size)
    }

    private fun appendPcm(
        buffer: ByteBuffer,
        encoding: Int,
        channels: Int,
        skipFrames: Int,
        output: PcmBuffer
    ) {
        buffer.order(ByteOrder.nativeOrder())
        val bytesPerSample = when (encoding) {
            android.media.AudioFormat.ENCODING_PCM_FLOAT -> 4
            android.media.AudioFormat.ENCODING_PCM_8BIT -> 1
            else -> 2
        }
        val skipBytes = min(buffer.remaining(), skipFrames * max(1, channels) * bytesPerSample)
        if (skipBytes > 0) buffer.position(buffer.position() + skipBytes)
        when (encoding) {
            android.media.AudioFormat.ENCODING_PCM_FLOAT -> {
                while (buffer.remaining() >= 4) output += buffer.float.coerceIn(-1f, 1f)
            }
            android.media.AudioFormat.ENCODING_PCM_8BIT -> {
                while (buffer.hasRemaining()) {
                    output += ((buffer.get().toInt() and 0xFF) - 128) / 128f
                }
            }
            else -> {
                while (buffer.remaining() >= 2) output += buffer.short / 32768f
            }
        }
    }

    private suspend fun encodeAudio(pcm: FloatArray, output: File) {
        val format = MediaFormat.createAudioFormat(
            MediaFormat.MIMETYPE_AUDIO_AAC, AUDIO_RATE, AUDIO_CHANNELS
        )
        format.setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
        format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        encoder.start()
        val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1
        var started = false
        var inputFrame = 0
        var inputDone = false
        var outputDone = false
        val info = MediaCodec.BufferInfo()
        try {
            while (!outputDone) {
                currentCoroutineContext().ensureActive()
                if (!inputDone) {
                    val inputIndex = encoder.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        val buffer = encoder.getInputBuffer(inputIndex)
                        if (buffer == null || inputFrame >= pcm.size / AUDIO_CHANNELS) {
                            encoder.queueInputBuffer(
                                inputIndex, 0, 0,
                                inputFrame * 1_000_000L / AUDIO_RATE,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            buffer.clear()
                            buffer.order(ByteOrder.nativeOrder())
                            val frames = min(1024, pcm.size / AUDIO_CHANNELS - inputFrame)
                            for (frame in 0 until frames) {
                                for (channel in 0 until AUDIO_CHANNELS) {
                                    val sample = pcm[(inputFrame + frame) * AUDIO_CHANNELS + channel]
                                    buffer.putShort(
                                        (sample.coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
                                    )
                                }
                            }
                            encoder.queueInputBuffer(
                                inputIndex, 0, frames * AUDIO_CHANNELS * 2,
                                inputFrame * 1_000_000L / AUDIO_RATE, 0
                            )
                            inputFrame += frames
                        }
                    }
                }
                val outputIndex = encoder.dequeueOutputBuffer(info, 10_000)
                when {
                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                        started = true
                    }
                    outputIndex >= 0 -> {
                        val buffer = encoder.getOutputBuffer(outputIndex)
                        if (buffer != null && started && info.size > 0 &&
                            info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
                        ) {
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            muxer.writeSampleData(track, buffer, info)
                        }
                        outputDone = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        encoder.releaseOutputBuffer(outputIndex, false)
                    }
                }
            }
        } finally {
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
            runCatching { muxer.stop() }
            runCatching { muxer.release() }
        }
    }

    private suspend fun remux(videoFile: File, audioFile: File, output: File) {
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            videoExtractor.setDataSource(videoFile.absolutePath)
            audioExtractor.setDataSource(audioFile.absolutePath)
            var videoSource = -1
            var audioSource = -1
            for (index in 0 until videoExtractor.trackCount) {
                val mime = videoExtractor.getTrackFormat(index)
                    .getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/")) {
                    videoSource = index
                    break
                }
            }
            for (index in 0 until audioExtractor.trackCount) {
                val mime = audioExtractor.getTrackFormat(index)
                    .getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioSource = index
                    break
                }
            }
            require(videoSource >= 0 && audioSource >= 0) { "Could not combine timeline export" }
            videoExtractor.selectTrack(videoSource)
            audioExtractor.selectTrack(audioSource)
            val videoTrack = muxer.addTrack(videoExtractor.getTrackFormat(videoSource))
            val audioTrack = muxer.addTrack(audioExtractor.getTrackFormat(audioSource))
            muxer.start()
            val videoMax = videoExtractor.getTrackFormat(videoSource).let { format ->
                if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
                } else {
                    0
                }
            }
            val audioMax = audioExtractor.getTrackFormat(audioSource).let { format ->
                if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
                } else {
                    0
                }
            }
            val bufferSize = max(1024 * 1024, max(videoMax, audioMax))
                .coerceAtMost(32 * 1024 * 1024)
            val buffer = ByteBuffer.allocateDirect(bufferSize)
            val info = MediaCodec.BufferInfo()
            var videoDone = false
            var audioDone = false
            while (!videoDone || !audioDone) {
                currentCoroutineContext().ensureActive()
                val videoTime = if (videoDone) Long.MAX_VALUE else videoExtractor.sampleTime
                val audioTime = if (audioDone) Long.MAX_VALUE else audioExtractor.sampleTime
                if (videoTime < 0L) videoDone = true
                if (audioTime < 0L) audioDone = true
                if (videoDone && audioDone) break
                val useVideo = !videoDone && (audioDone || videoTime <= audioTime)
                val extractor = if (useVideo) videoExtractor else audioExtractor
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) {
                    if (useVideo) videoDone = true else audioDone = true
                    continue
                }
                info.set(0, size, max(0L, extractor.sampleTime), extractor.sampleFlags)
                muxer.writeSampleData(if (useVideo) videoTrack else audioTrack, buffer, info)
                extractor.advance()
            }
        } finally {
            runCatching { muxer.stop() }
            runCatching { muxer.release() }
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor.release() }
        }
    }
}
