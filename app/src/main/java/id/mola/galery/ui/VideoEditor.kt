package id.mola.galery.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.video.videoFrameMillis
import id.mola.galery.data.SmoothMotionModel
import id.mola.galery.data.SmoothMotionResolution
import id.mola.galery.data.StabilizerModel
import id.mola.galery.data.TimelineClip
import id.mola.galery.data.TimelineExportSettings
import id.mola.galery.data.TimelineMusic
import id.mola.galery.data.TimelineText
import id.mola.galery.data.VideoEditOptions
import id.mola.galery.data.VideoStabilize
import id.mola.galery.data.VideoTimelineExport
import id.mola.galery.data.VideoTimelineProject
import id.mola.galery.data.VideoTimelineStore
import id.mola.galery.data.isMolaLighterStabilizerEnabled
import id.mola.galery.model.MediaItem
import id.mola.galery.ui.glass.LiquidSwitch
import id.mola.galery.ui.glass.LocalGlassBackdrop
import id.mola.galery.ui.glass.MolaGlass
import id.mola.galery.ui.glass.glassSource
import id.mola.galery.ui.glass.liquidGlass
import id.mola.galery.ui.glass.rememberGlassBackdrop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private data class VideoEditorSnapshot(
    val project: VideoTimelineProject,
    val editState: EditState,
    val selectedClipId: String?,
    val selectedTextId: String?
)

private val VideoAccent = Color(0xFF0A84FF)
private val VideoSecondary = Color(0xFF98989F)
private val VideoTertiary = Color(0xFF636366)

@Composable
private fun Modifier.videoGlass(
    shape: CornerBasedShape,
    tintAlpha: Float = 0.14f,
    tintColor: Color? = null,
    useLens: Boolean = true,
    pressEffect: Boolean = false
): Modifier = this
    .liquidGlass(
        shape = shape,
        tintAlpha = tintAlpha,
        blurDp = 1.6f,
        brightness = 0f,
        saturationBoost = 0.18f,
        tintColor = tintColor,
        useLens = useLens,
        showShadow = false,
        pressEffect = pressEffect
    )
    .border(MolaGlass.borderWidth, Color.White.copy(alpha = 0.18f), shape)

private enum class VideoTool(val label: String) {
    EDIT("Edit"),
    TEXT("Text"),
    AUDIO("Audio"),
    SPEED("Speed"),
    VOLUME("Volume"),
    ADJUST("Adjust"),
    FILTERS("Filters"),
    CROP("Crop"),
    CANVAS("Canvas"),
    AI("AI"),
    EXPORT("Export")
}

@Composable
fun VideoEditor(
    item: MediaItem,
    initialState: EditState,
    onCancel: () -> Unit,
    onDone: (EditState) -> Unit
) {
    ForceDarkEffect()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val initialProject = remember(item.uri) {
        VideoTimelineStore.load(context, item.uri)?.takeIf { draft ->
            draft.clips.isNotEmpty() && draft.clips.all { clip ->
                canOpenTimelineUri(context, clip.uriString)
            }
        }?.let { draft ->
            draft.copy(
                music = draft.music?.takeIf { canOpenTimelineUri(context, it.uriString) }
            )
        } ?: VideoTimelineProject(
            clips = listOf(
                TimelineClip(
                    uriString = item.uri.toString(),
                    name = item.name,
                    video = true,
                    sourceDurationMs = max(100L, item.durationMs),
                    endMs = max(100L, item.durationMs),
                    widthPx = item.widthPx,
                    heightPx = item.heightPx
                )
            )
        )
    }
    var project by remember(item.uri) { mutableStateOf(initialProject) }
    var editState by remember(item.uri) { mutableStateOf(initialState) }
    var selectedClipId by remember(item.uri) {
        mutableStateOf(initialProject.clips.firstOrNull()?.id)
    }
    var selectedTextId by remember(item.uri) { mutableStateOf<String?>(null) }
    var tool by remember(item.uri) { mutableStateOf<VideoTool?>(null) }
    var timelineMs by remember(item.uri) { mutableLongStateOf(0L) }
    var playing by remember(item.uri) { mutableStateOf(false) }
    var mutedPreview by remember(item.uri) { mutableStateOf(false) }
    var history by remember(item.uri) { mutableStateOf<List<VideoEditorSnapshot>>(emptyList()) }
    var future by remember(item.uri) { mutableStateOf<List<VideoEditorSnapshot>>(emptyList()) }
    var message by remember(item.uri) { mutableStateOf<String?>(null) }
    var progress by remember(item.uri) { mutableStateOf<Float?>(null) }
    var progressLabel by remember(item.uri) { mutableStateOf("Exporting") }
    var workJob by remember(item.uri) { mutableStateOf<Job?>(null) }
    var exportSettings by remember(item.uri) { mutableStateOf(TimelineExportSettings()) }
    var adjustTool by remember(item.uri) { mutableIntStateOf(0) }
    var cropAxis by remember(item.uri) { mutableIntStateOf(0) }
    var aiMode by remember(item.uri) { mutableIntStateOf(0) }
    var stabilizeStrength by remember(item.uri) { mutableFloatStateOf(60f) }
    var stabilizeQuality by remember(item.uri) { mutableFloatStateOf(50f) }
    var smoothResolution by remember(item.uri) {
        mutableStateOf(SmoothMotionResolution.BALANCED)
    }
    var includeStabilize by remember(item.uri) { mutableStateOf(false) }
    var stabilizerTier by remember(item.uri) {
        mutableStateOf(StabilizerModel.effectiveTier(context))
    }
    val lighterStabilizer = remember(item.uri) { isMolaLighterStabilizerEnabled(context) }
    var timelineScale by remember(item.uri) { mutableFloatStateOf(0.055f) }
    var replaceMode by remember(item.uri) { mutableStateOf(false) }

    val selectedIndex = project.clips.indexOfFirst { it.id == selectedClipId }
        .takeIf { it >= 0 } ?: 0
    val selectedClip = project.clips.getOrNull(selectedIndex)
    val currentLocation = project.locate(timelineMs.coerceIn(0L, project.durationMs))
    val currentClip = project.clips.getOrNull(currentLocation.first)
    val currentClipTimeMs = currentLocation.second
    val selectedText = project.texts.firstOrNull { it.id == selectedTextId }
    val latestProject by rememberUpdatedState(project)
    val latestTimelineMs by rememberUpdatedState(timelineMs)
    val latestCurrentClip by rememberUpdatedState(currentClip)
    val latestCurrentClipTimeMs by rememberUpdatedState(currentClipTimeMs)
    val latestSelectedClip by rememberUpdatedState(selectedClip)
    val latestSelectedIndex by rememberUpdatedState(selectedIndex)
    val latestReplaceMode by rememberUpdatedState(replaceMode)
    val latestPlaying by rememberUpdatedState(playing)
    val latestMutedPreview by rememberUpdatedState(mutedPreview)

    fun snapshot() = VideoEditorSnapshot(project, editState, selectedClipId, selectedTextId)

    fun pushHistory() {
        history = (history + snapshot()).takeLast(60)
        future = emptyList()
    }

    fun updateProject(next: VideoTimelineProject, record: Boolean = true) {
        if (record) pushHistory()
        project = next
        timelineMs = timelineMs.coerceIn(0L, next.durationMs)
        if (next.clips.none { it.id == selectedClipId }) {
            selectedClipId = next.clips.firstOrNull()?.id
        }
        if (next.texts.none { it.id == selectedTextId }) selectedTextId = null
    }

    fun updateClip(clipId: String, record: Boolean = true, transform: (TimelineClip) -> TimelineClip) {
        updateProject(
            project.copy(
                clips = project.clips.map { if (it.id == clipId) transform(it) else it }
            ),
            record
        )
    }

    fun updateSelected(record: Boolean = true, transform: (TimelineClip) -> TimelineClip) {
        val clip = selectedClip ?: return
        updateClip(clip.id, record, transform)
    }

    fun updateEdit(next: EditState, record: Boolean = true) {
        if (record) pushHistory()
        editState = next
    }

    fun undo() {
        val previous = history.lastOrNull() ?: return
        future = listOf(snapshot()) + future
        history = history.dropLast(1)
        project = previous.project
        editState = previous.editState
        selectedClipId = previous.selectedClipId
        selectedTextId = previous.selectedTextId
        timelineMs = timelineMs.coerceIn(0L, project.durationMs)
    }

    fun redo() {
        val next = future.firstOrNull() ?: return
        history = history + snapshot()
        future = future.drop(1)
        project = next.project
        editState = next.editState
        selectedClipId = next.selectedClipId
        selectedTextId = next.selectedTextId
        timelineMs = timelineMs.coerceIn(0L, project.durationMs)
    }

    LaunchedEffect(project) {
        delay(700)
        withContext(Dispatchers.IO) {
            VideoTimelineStore.save(context, item.uri, project)
        }
    }
    LaunchedEffect(message) {
        if (message != null) {
            delay(4000)
            message = null
        }
    }

    val videoPlayer = remember(item.uri) {
        androidx.media3.exoplayer.ExoPlayer.Builder(context).build().apply {
            repeatMode = androidx.media3.common.Player.REPEAT_MODE_OFF
            setWakeMode(androidx.media3.common.C.WAKE_MODE_LOCAL)
            setVideoScalingMode(androidx.media3.common.C.VIDEO_SCALING_MODE_SCALE_TO_FIT)
        }
    }
    val musicPlayer = remember(item.uri) {
        androidx.media3.exoplayer.ExoPlayer.Builder(context).build().apply {
            repeatMode = androidx.media3.common.Player.REPEAT_MODE_OFF
        }
    }
    DisposableEffect(videoPlayer, musicPlayer) {
        onDispose {
            runCatching { videoPlayer.release() }
            runCatching { musicPlayer.release() }
        }
    }

    LaunchedEffect(currentClip?.id, currentClip?.uriString) {
        val clip = currentClip ?: return@LaunchedEffect
        if (clip.video) {
            videoPlayer.setMediaItem(
                androidx.media3.common.MediaItem.fromUri(Uri.parse(clip.uriString))
            )
            videoPlayer.prepare()
            val sourceMs = clip.startMs +
                (latestCurrentClipTimeMs * clip.speed).roundToLong()
            videoPlayer.seekTo(sourceMs.coerceIn(clip.startMs, clip.endMs))
            videoPlayer.setPlaybackSpeed(clip.speed)
            videoPlayer.volume = if (latestMutedPreview || clip.muted) 0f else clip.volume.coerceIn(0f, 1f)
            if (latestPlaying) videoPlayer.play() else videoPlayer.pause()
        } else {
            videoPlayer.pause()
        }
    }
    LaunchedEffect(playing, currentClip?.id, currentClip?.speed, currentClip?.volume,
        currentClip?.muted, mutedPreview, project.music?.uriString) {
        val clip = currentClip
        if (clip != null && clip.video) {
            videoPlayer.setPlaybackSpeed(clip.speed)
            videoPlayer.volume = if (mutedPreview || clip.muted) 0f else clip.volume.coerceIn(0f, 1f)
            if (playing) videoPlayer.play() else videoPlayer.pause()
        } else {
            videoPlayer.pause()
        }
        if (playing && latestProject.music != null) musicPlayer.play() else musicPlayer.pause()
    }
    LaunchedEffect(project.music?.uriString) {
        val music = project.music
        if (music == null) {
            musicPlayer.stop()
            musicPlayer.clearMediaItems()
        } else {
            musicPlayer.setMediaItem(
                androidx.media3.common.MediaItem.fromUri(Uri.parse(music.uriString))
            )
            musicPlayer.prepare()
            val musicMs = music.trimStartMs + latestTimelineMs - music.startOffsetMs
            if (musicMs in music.trimStartMs..music.trimEndMs) {
                musicPlayer.seekTo(musicMs)
            }
            musicPlayer.volume = if (latestMutedPreview) 0f else music.volume.coerceIn(0f, 1f)
            if (latestPlaying && musicMs in music.trimStartMs..music.trimEndMs) {
                musicPlayer.play()
            }
        }
    }
    LaunchedEffect(project.music?.volume, mutedPreview) {
        musicPlayer.volume = if (mutedPreview) 0f else
            (project.music?.volume ?: 0f).coerceIn(0f, 1f)
    }
    LaunchedEffect(timelineMs, playing, currentClip?.id) {
        if (!playing) {
            val clip = currentClip ?: return@LaunchedEffect
            if (clip.video) {
                val sourceMs = clip.startMs + (currentClipTimeMs * clip.speed).roundToLong()
                if (abs(videoPlayer.currentPosition - sourceMs) > 120L) {
                    videoPlayer.seekTo(sourceMs.coerceIn(clip.startMs, clip.endMs))
                }
            }
            latestProject.music?.let { music ->
                val musicMs = music.trimStartMs + timelineMs - music.startOffsetMs
                if (musicMs in music.trimStartMs..music.trimEndMs &&
                    abs(musicPlayer.currentPosition - musicMs) > 200L
                ) {
                    musicPlayer.seekTo(musicMs)
                }
            }
        }
    }
    LaunchedEffect(playing, project.durationMs) {
        if (!playing) return@LaunchedEffect
        var last = System.currentTimeMillis()
        while (true) {
            delay(50)
            val now = System.currentTimeMillis()
            val elapsed = now - last
            last = now
            val activeProject = latestProject
            val next = latestTimelineMs + elapsed
            if (next >= activeProject.durationMs) {
                timelineMs = activeProject.durationMs
                playing = false
                break
            }
            timelineMs = next
            val location = activeProject.locate(next)
            val clip = activeProject.clips.getOrNull(location.first)
            if (clip != null && clip.video && clip.id == latestCurrentClip?.id) {
                val expected = clip.startMs + (location.second * clip.speed).roundToLong()
                if (abs(videoPlayer.currentPosition - expected) > 350L) {
                    videoPlayer.seekTo(expected.coerceIn(clip.startMs, clip.endMs))
                }
            }
            activeProject.music?.let { music ->
                val musicMs = music.trimStartMs + next - music.startOffsetMs
                if (musicMs < music.trimStartMs || musicMs > music.trimEndMs) {
                    musicPlayer.pause()
                } else {
                    if (!musicPlayer.isPlaying) {
                        musicPlayer.seekTo(musicMs)
                        musicPlayer.play()
                    } else if (abs(musicPlayer.currentPosition - musicMs) > 350L) {
                        musicPlayer.seekTo(musicMs)
                    }
                }
            }
        }
    }

    val addClipLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val clip = withContext(Dispatchers.IO) {
                copyPickedMedia(context, uri)?.let { copied ->
                    readTimelineClip(context, copied.first, copied.second)
                }
            }
            if (clip == null) {
                message = "Could not add that media."
                return@launch
            }
            pushHistory()
            if (latestReplaceMode && latestSelectedClip != null) {
                val old = latestSelectedClip!!
                project = latestProject.copy(
                    clips = latestProject.clips.map {
                        if (it.id == old.id) clip.copy(
                            id = old.id,
                            speed = old.speed,
                            volume = old.volume,
                            muted = old.muted,
                            fadeInMs = old.fadeInMs,
                            fadeOutMs = old.fadeOutMs,
                            transitionFadeMs = old.transitionFadeMs
                        ) else it
                    }
                )
                selectedClipId = old.id
                timelineMs = project.clipStartMs(latestSelectedIndex)
            } else {
                val insertAt = (latestSelectedIndex + 1).coerceIn(0, latestProject.clips.size)
                val nextClips = latestProject.clips.toMutableList().apply { add(insertAt, clip) }
                project = latestProject.copy(clips = nextClips)
                selectedClipId = clip.id
                timelineMs = project.clipStartMs(insertAt)
            }
            replaceMode = false
            playing = false
        }
    }
    val musicLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val music = withContext(Dispatchers.IO) {
                copyPickedMedia(context, uri)?.let { copied ->
                    readTimelineMusic(context, copied.first, copied.second)
                }
            }
            if (music == null) {
                message = "Could not add that audio."
            } else {
                updateProject(
                    latestProject.copy(
                        music = music.copy(startOffsetMs = latestTimelineMs)
                    )
                )
                tool = VideoTool.AUDIO
            }
        }
    }

    fun seekTimeline(timeMs: Long) {
        timelineMs = timeMs.coerceIn(0L, project.durationMs)
        val location = project.locate(timelineMs)
        project.clips.getOrNull(location.first)?.let { selectedClipId = it.id }
    }

    fun splitAtPlayhead() {
        val location = project.locate(timelineMs)
        val clip = project.clips.getOrNull(location.first) ?: return
        if (!clip.video) {
            message = "Photo clips cannot be split."
            return
        }
        val sourceMs = clip.startMs + (location.second * clip.speed).roundToLong()
        if (sourceMs - clip.startMs < 200L || clip.endMs - sourceMs < 200L) {
            message = "Move the playhead away from the clip edge to split."
            return
        }
        pushHistory()
        val first = clip.copy(endMs = sourceMs)
        val second = clip.copy(
            id = UUID.randomUUID().toString(),
            startMs = sourceMs,
            fadeInMs = 0L
        )
        val next = project.clips.toMutableList().apply {
            removeAt(location.first)
            add(location.first, second)
            add(location.first, first)
        }
        project = project.copy(clips = next)
        selectedClipId = second.id
    }

    fun applyAiToSelected() {
        val clip = selectedClip ?: return
        if (!clip.video) {
            message = "AI works on a video clip."
            return
        }
        if (aiMode == 1 && !SmoothMotionModel.isDownloaded(context)) {
            message = "Mola Smotion Feature model not downloaded yet."
            return
        }
        if ((aiMode == 0 || includeStabilize) && !lighterStabilizer &&
            !StabilizerModel.isDownloaded(context)
        ) {
            message = "Mola Stabilizer Feature model not downloaded yet."
            return
        }
        playing = false
        progress = 0f
        progressLabel = if (aiMode == 1) "Smoothing selected clip" else "Stabilizing selected clip"
        val options = VideoEditOptions(
            trimStartMs = clip.startMs,
            trimEndMs = clip.endMs,
            stabilize = aiMode == 0 || includeStabilize,
            stabilizeStrength = stabilizeStrength,
            stabilizeQuality = stabilizeQuality,
            smoothMotion = aiMode == 1,
            smoothMotionResolution = smoothResolution
        )
        workJob = scope.launch {
            try {
                val flow = MutableStateFlow(0f)
                val watcher = launch { flow.collect { progress = it } }
                val exported = try {
                    withContext(Dispatchers.Default) {
                        VideoStabilize.export(context, Uri.parse(clip.uriString), options) {
                            flow.value = it
                        }
                    }
                } finally {
                    watcher.cancel()
                }
                val duration = withContext(Dispatchers.IO) {
                    readMediaDuration(context, Uri.fromFile(exported), true)
                }.coerceAtLeast(100L)
                val aiSize = withContext(Dispatchers.IO) {
                    readMediaSize(context, Uri.fromFile(exported))
                }
                pushHistory()
                project = project.copy(
                    clips = project.clips.map {
                        if (it.id == clip.id) it.copy(
                            uriString = Uri.fromFile(exported).toString(),
                            name = clip.name + if (aiMode == 1) " Smotion" else " Stabilized",
                            sourceDurationMs = duration,
                            startMs = 0L,
                            endMs = duration,
                            widthPx = if (aiSize.first > 0) aiSize.first else it.widthPx,
                            heightPx = if (aiSize.second > 0) aiSize.second else it.heightPx
                        ) else it
                    }
                )
                message = "AI applied to selected clip."
            } catch (error: CancellationException) {
                message = "AI cancelled."
            } catch (error: Throwable) {
                message = "AI failed: ${error.message ?: "unknown error"}"
            } finally {
                progress = null
                workJob = null
            }
        }
    }

    fun exportProject() {
        if (progress != null) return
        playing = false
        progress = 0f
        progressLabel = "Exporting"
        val projectToExport = project
        val stateToExport = editState
        val settingsToExport = exportSettings
        workJob = scope.launch {
            try {
                val flow = MutableStateFlow(0f)
                val watcher = launch { flow.collect { progress = it } }
                val exported = try {
                    withContext(Dispatchers.Default) {
                        val single = projectToExport.clips.singleOrNull()
                        val simple = single != null && single.video &&
                            projectToExport.texts.isEmpty() &&
                            projectToExport.music == null &&
                            projectToExport.canvasAspect == null &&
                            !projectToExport.canvasFill && !projectToExport.blurBackground &&
                            single.speed == 1f && single.volume == 1f && !single.muted &&
                            single.fadeInMs == 0L && single.fadeOutMs == 0L &&
                            single.transitionFadeMs == 0L &&
                            settingsToExport.resolution == 0 && settingsToExport.frameRate == 0
                        if (simple && single != null) {
                            VideoStabilize.export(
                                context,
                                Uri.parse(single.uriString),
                                VideoEditOptions(
                                    trimStartMs = single.startMs,
                                    trimEndMs = single.endMs,
                                    colorMatrix = editColorMatrix(stateToExport),
                                    cropAspect = stateToExport.cropAspect,
                                    flip = stateToExport.flip,
                                    rotationDegrees = stateToExport.rotation,
                                    straightenDegrees = stateToExport.straighten,
                                    skewVertical = stateToExport.skewV,
                                    skewPerspective = stateToExport.skewP,
                                    sharpness = stateToExport.sharpness,
                                    vignette = stateToExport.vignette,
                                    bokeh = stateToExport.bokeh
                                )
                            ) { flow.value = it }
                        } else {
                            VideoTimelineExport.export(
                                context, projectToExport, stateToExport, settingsToExport
                            ) { flow.value = it }
                        }
                    }
                } finally {
                    watcher.cancel()
                }
                withContext(Dispatchers.IO) {
                    VideoStabilize.saveToGallery(context, exported)
                    VideoTimelineStore.clear(context, item.uri)
                }
                progress = null
                workJob = null
                onDone(stateToExport)
            } catch (error: CancellationException) {
                message = "Export cancelled."
                progress = null
                workJob = null
            } catch (error: Throwable) {
                message = "Export failed: ${error.message ?: "unknown error"}"
                progress = null
                workJob = null
            }
        }
    }

    val editorBackdrop = rememberGlassBackdrop()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0A0C))
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .glassSource(editorBackdrop)
        ) {
            AsyncImage(
                model = ImageRequest.Builder(context).data(item.uri).size(720).build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().blur(36.dp)
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF0A0A0C).copy(alpha = 0.86f))
            )
        }
        CompositionLocalProvider(LocalGlassBackdrop provides editorBackdrop) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        val compactHeight = maxHeight < 560.dp
        Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = if (compactHeight) 4.dp else 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            VideoEditorIconButton({ CloseIcon(Color.White, Modifier.size(19.dp)) }) {
                if (progress != null) workJob?.cancel() else onCancel()
            }
            Spacer(Modifier.width(8.dp))
            Row(
                modifier = Modifier
                    .videoGlass(RoundedCornerShape(50), tintAlpha = 0.12f, pressEffect = true)
                    .padding(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                VideoEditorIconButton(
                    {
                        UndoIcon(
                            if (history.isEmpty()) VideoTertiary else Color.White,
                            Modifier.size(19.dp)
                        )
                    },
                    size = 34.dp,
                    glass = false
                ) { if (history.isNotEmpty()) undo() }
                VideoEditorIconButton(
                    {
                        RedoIcon(
                            if (future.isEmpty()) VideoTertiary else Color.White,
                            Modifier.size(19.dp)
                        )
                    },
                    size = 34.dp,
                    glass = false
                ) { if (future.isNotEmpty()) redo() }
            }
            Box(
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                val currentMessage = message
                if (currentMessage != null) {
                    Text(
                        currentMessage,
                        color = Color.White,
                        fontSize = 12.sp,
                        lineHeight = 14.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .widthIn(max = 260.dp)
                            .videoGlass(RoundedCornerShape(50), tintAlpha = 0.18f)
                            .padding(horizontal = 11.dp, vertical = 6.dp)
                    )
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            "Video",
                            color = Color.White,
                            fontSize = 15.sp,
                            lineHeight = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                        Text(
                            "${project.clips.size} clip${if (project.clips.size == 1) "" else "s"}",
                            color = VideoSecondary,
                            fontSize = 11.sp,
                            lineHeight = 13.sp,
                            maxLines = 1
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .heightIn(min = 38.dp)
                    .videoGlass(
                        RoundedCornerShape(50),
                        tintAlpha = if (progress != null) 0.30f else 0.88f,
                        tintColor = if (progress != null) Color(0xFFFF453A) else Color.White,
                        pressEffect = true
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        if (progress != null) workJob?.cancel() else tool = VideoTool.EXPORT
                    }
                    .padding(horizontal = 17.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (progress != null) "Cancel" else "Export",
                    color = if (progress != null) Color.White else Color.Black,
                    fontSize = 14.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        }

        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth().weight(1f)
                .padding(horizontal = 16.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            val baseAspect = currentClip?.let { clip ->
                if (clip.widthPx > 0 && clip.heightPx > 0) {
                    clip.widthPx.toFloat() / clip.heightPx.toFloat()
                } else {
                    16f / 9f
                }
            } ?: 16f / 9f
            val rotatedAspect = if (((editState.rotation % 180f) + 180f) % 180f == 90f) {
                1f / baseAspect
            } else {
                baseAspect
            }
            val aspect = project.canvasAspect ?: editState.cropAspect ?: rotatedAspect
            var frameWidth = maxWidth
            var frameHeight = frameWidth / aspect
            if (frameHeight > maxHeight) {
                frameHeight = maxHeight
                frameWidth = frameHeight * aspect
            }
            val density = LocalDensity.current
            val frameWidthPx = with(density) { frameWidth.toPx() }
            val frameHeightPx = with(density) { frameHeight.toPx() }
            Box(
                modifier = Modifier
                    .size(frameWidth, frameHeight)
                    .shadow(18.dp, RoundedCornerShape(20.dp), clip = false)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xFF050506))
                    .border(
                        MolaGlass.borderWidth,
                        Color.White.copy(alpha = 0.16f),
                        RoundedCornerShape(20.dp)
                    )
                    .pointerInput(Unit) {
                        detectTapGestures { playing = !playing }
                    },
                contentAlignment = Alignment.Center
            ) {
                val clip = currentClip
                if (clip != null && project.blurBackground && !project.canvasFill) {
                    AsyncImage(
                        model = Uri.parse(clip.uriString),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().blur(28.dp)
                    )
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.28f)))
                }
                if (clip != null) {
                    val fadeAlpha = clipFadeAlpha(clip, currentClipTimeMs)
                    val clipAspect = if (clip.widthPx > 0 && clip.heightPx > 0) {
                        clip.widthPx.toFloat() / clip.heightPx.toFloat()
                    } else {
                        aspect
                    }
                    val quarterTurn = ((editState.rotation % 180f) + 180f) % 180f == 90f
                    val visualClipAspect = if (quarterTurn) 1f / clipAspect else clipAspect
                    val visualWidth = if (project.canvasFill || editState.cropAspect != null) {
                        frameWidth
                    } else if (visualClipAspect > aspect) {
                        frameWidth
                    } else {
                        frameHeight * visualClipAspect
                    }
                    val visualHeight = if (project.canvasFill || editState.cropAspect != null) {
                        frameHeight
                    } else if (visualClipAspect > aspect) {
                        frameWidth / visualClipAspect
                    } else {
                        frameHeight
                    }
                    val mediaWidth = if (quarterTurn) visualHeight else visualWidth
                    val mediaHeight = if (quarterTurn) visualWidth else visualHeight
                    val contentModifier = Modifier
                        .size(mediaWidth, mediaHeight)
                        .graphicsLayer {
                            alpha = 1f - fadeAlpha
                            scaleX = if (editState.flip) -1f else 1f
                            rotationZ = editState.rotation + editState.straighten
                            rotationX = editState.skewV
                            rotationY = editState.skewP
                            cameraDistance = 12f * density.density
                            if (Build.VERSION.SDK_INT >= 31) {
                                renderEffect = android.graphics.RenderEffect
                                    .createColorFilterEffect(
                                        android.graphics.ColorMatrixColorFilter(
                                            android.graphics.ColorMatrix(
                                                editColorMatrix(editState)
                                            )
                                        )
                                    ).asComposeRenderEffect()
                            }
                        }
                    if (clip.video) {
                        key(clip.id) {
                        AndroidView(
                            factory = { viewContext ->
                                android.view.TextureView(viewContext).also { textureView ->
                                    textureView.isOpaque = false
                                    videoPlayer.setVideoTextureView(textureView)
                                }
                            },
                            modifier = contentModifier.then(
                                if (editState.bokeh > 0f) {
                                    Modifier.blur((editState.bokeh / 100f * 8f).dp)
                                } else {
                                    Modifier
                                }
                            )
                        )
                        }
                    } else {
                        AsyncImage(
                            model = Uri.parse(clip.uriString),
                            contentDescription = clip.name,
                            contentScale = if (project.canvasFill || editState.cropAspect != null) {
                                ContentScale.Crop
                            } else {
                                ContentScale.Fit
                            },
                            modifier = contentModifier
                        )
                    }
                    if (editState.vignette != 0f) {
                        Canvas(Modifier.fillMaxSize()) {
                            drawRect(
                                brush = androidx.compose.ui.graphics.Brush.radialGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        if (editState.vignette > 0f) {
                                            Color.Black.copy(alpha = abs(editState.vignette) / 140f)
                                        } else {
                                            Color.White.copy(alpha = abs(editState.vignette) / 140f)
                                        }
                                    ),
                                    center = center,
                                    radius = max(size.width, size.height) * 0.72f
                                )
                            )
                        }
                    }
                }
                project.texts.filter { timelineMs in it.startMs until it.endMs }
                    .forEach { overlay ->
                        val selected = overlay.id == selectedTextId
                        Box(
                            modifier = Modifier
                                .offset {
                                    IntOffset(
                                        (overlay.x * frameWidthPx).roundToInt(),
                                        (overlay.y * frameHeightPx).roundToInt()
                                    )
                                }
                                .graphicsLayer {
                                    translationX = -size.width / 2f
                                    translationY = -size.height / 2f
                                }
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (overlay.background) Color.Black.copy(alpha = 0.45f)
                                    else Color.Transparent
                                )
                                .border(
                                    if (selected) 1.5.dp else 0.dp,
                                    if (selected) Color.White else Color.Transparent,
                                    RoundedCornerShape(10.dp)
                                )
                                .pointerInput(overlay.id, frameWidthPx, frameHeightPx) {
                                    detectDragGestures(
                                        onDragStart = {
                                            selectedTextId = overlay.id
                                            tool = VideoTool.TEXT
                                            pushHistory()
                                        }
                                    ) { change, drag ->
                                        change.consume()
                                        val current = project.texts.firstOrNull {
                                            it.id == overlay.id
                                        } ?: return@detectDragGestures
                                        val next = current.copy(
                                            x = (current.x + drag.x / max(1f, frameWidthPx))
                                                .coerceIn(0.03f, 0.97f),
                                            y = (current.y + drag.y / max(1f, frameHeightPx))
                                                .coerceIn(0.03f, 0.97f)
                                        )
                                        project = project.copy(
                                            texts = project.texts.map {
                                                if (it.id == overlay.id) next else it
                                            }
                                        )
                                    }
                                }
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    selectedTextId = overlay.id
                                    tool = VideoTool.TEXT
                                }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(
                                overlay.text,
                                color = Color(overlay.colorArgb),
                                fontSize = (overlay.size * frameHeight.value / 1080f).sp,
                                lineHeight = (overlay.size * frameHeight.value / 1080f * 1.18f).sp,
                                fontWeight = if (overlay.bold) FontWeight.Bold else FontWeight.Normal,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                if (progress == null && selectedTextId == null) {
                    selectedClip?.let { clip ->
                        Text(
                            clip.name,
                            color = Color.White,
                            fontSize = 11.sp,
                            lineHeight = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(12.dp)
                                .widthIn(max = 190.dp)
                                .videoGlass(RoundedCornerShape(50), tintAlpha = 0.20f)
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
                if (!playing && progress == null) {
                    Box(
                        modifier = Modifier
                            .size(58.dp)
                            .videoGlass(CircleShape, tintAlpha = 0.20f, pressEffect = true),
                        contentAlignment = Alignment.Center
                    ) {
                        PlayIcon(Color.White, Modifier.size(27.dp))
                    }
                }
                progress?.let { value ->
                    LiquidFillLoading(value, Modifier.fillMaxSize(), progressLabel)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = if (compactHeight) 2.dp else 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                Row(
                    modifier = Modifier
                        .videoGlass(RoundedCornerShape(50), tintAlpha = 0.14f)
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        formatTimelineTime(timelineMs),
                        color = Color.White,
                        fontSize = 12.5.sp,
                        lineHeight = 15.sp,
                        fontWeight = FontWeight.Medium,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                    Text(
                        " / " + formatTimelineTime(project.durationMs),
                        color = VideoSecondary,
                        fontSize = 12.5.sp,
                        lineHeight = 15.sp,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                }
            }
            VideoEditorIconButton(
                {
                    if (playing) PauseIcon(Color.White, Modifier.size(21.dp))
                    else PlayIcon(Color.White, Modifier.size(21.dp))
                },
                size = 46.dp
            ) {
                if (timelineMs >= project.durationMs) timelineMs = 0L
                playing = !playing
            }
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                VideoEditorIconButton(
                    { Text("-", color = Color.White, fontSize = 18.sp, lineHeight = 18.sp) },
                    size = 34.dp
                ) { timelineScale = (timelineScale / 1.35f).coerceIn(0.015f, 0.35f) }
                Spacer(Modifier.width(6.dp))
                VideoEditorIconButton(
                    { Text("+", color = Color.White, fontSize = 17.sp, lineHeight = 17.sp) },
                    size = 34.dp
                ) { timelineScale = (timelineScale * 1.35f).coerceIn(0.015f, 0.35f) }
                Spacer(Modifier.width(6.dp))
                VideoEditorIconButton(
                    { SpeakerIcon(Color.White, mutedPreview, Modifier.size(19.dp)) },
                    size = 34.dp
                ) { mutedPreview = !mutedPreview }
            }
        }

        TimelineView(
            project = project,
            timelineMs = timelineMs,
            selectedClipId = selectedClipId,
            selectedTextId = selectedTextId,
            scale = timelineScale,
            compact = compactHeight,
            onSeek = { seekTimeline(it) },
            onSelectClip = { clip ->
                selectedClipId = clip.id
                tool = VideoTool.EDIT
            },
            onSelectText = { text ->
                selectedTextId = text.id
                tool = VideoTool.TEXT
            },
            onTrimClip = { clip, startMs, endMs, record ->
                updateClip(clip.id, record) {
                    it.copy(startMs = startMs, endMs = endMs)
                }
            },
            onTrimStart = { pushHistory() }
        )

        if (tool != null) {
            VideoToolPanel(
                tool = tool!!,
                project = project,
                editState = editState,
                selectedClip = selectedClip,
                selectedIndex = selectedIndex,
                selectedText = selectedText,
                timelineMs = timelineMs,
                adjustTool = adjustTool,
                cropAxis = cropAxis,
                aiMode = aiMode,
                stabilizeStrength = stabilizeStrength,
                stabilizeQuality = stabilizeQuality,
                smoothResolution = smoothResolution,
                includeStabilize = includeStabilize,
                stabilizerTierLabel = stabilizerTier?.label,
                exportSettings = exportSettings,
                progress = progress,
                heightDp = if (compactHeight) 132 else 196,
                onClose = { tool = null },
                onProject = { next, record -> updateProject(next, record) },
                onClip = { transform -> updateSelected(true, transform) },
                onClipNoRecord = { transform -> updateSelected(false, transform) },
                onEdit = { next, record -> updateEdit(next, record) },
                onPushHistory = { pushHistory() },
                onAdjustTool = { adjustTool = it },
                onCropAxis = { cropAxis = it },
                onAiMode = { aiMode = it },
                onStrength = { stabilizeStrength = it },
                onQuality = { stabilizeQuality = it },
                onSmoothResolution = { smoothResolution = it },
                onIncludeStabilize = { includeStabilize = it },
                onTier = { label ->
                    StabilizerModel.downloadedTiers(context)
                        .firstOrNull { it.label == label }?.let { tier ->
                            StabilizerModel.setSelectedTier(context, tier)
                            stabilizerTier = tier
                        }
                },
                tierLabels = StabilizerModel.downloadedTiers(context).map { it.label },
                onExportSettings = { exportSettings = it },
                onSplit = { splitAtPlayhead() },
                onAddClip = {
                    replaceMode = false
                    addClipLauncher.launch(arrayOf("video/*", "image/*"))
                },
                onReplaceClip = {
                    replaceMode = true
                    addClipLauncher.launch(arrayOf("video/*", "image/*"))
                },
                onAddMusic = { musicLauncher.launch(arrayOf("audio/*")) },
                onSelectText = { selectedTextId = it },
                onApplyAi = { applyAiToSelected() },
                onExport = { exportProject() },
                onMessage = { message = it }
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 7.dp)
        ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .videoGlass(RoundedCornerShape(27.dp), tintAlpha = 0.14f, useLens = false)
                .clip(RoundedCornerShape(27.dp))
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            VideoToolButton("Edit", tool == VideoTool.EDIT, {
                TrimIcon(it, Modifier.size(22.dp))
            }) { tool = if (tool == VideoTool.EDIT) null else VideoTool.EDIT }
            VideoToolButton("Add Clip", false, {
                PlusIcon(it, Modifier.size(22.dp))
            }) {
                replaceMode = false
                addClipLauncher.launch(arrayOf("video/*", "image/*"))
            }
            VideoToolButton("Text", tool == VideoTool.TEXT, {
                TextIcon(it, Modifier.size(22.dp))
            }) { tool = if (tool == VideoTool.TEXT) null else VideoTool.TEXT }
            VideoToolButton("Audio", tool == VideoTool.AUDIO, {
                MusicIcon(it, Modifier.size(22.dp))
            }) { tool = if (tool == VideoTool.AUDIO) null else VideoTool.AUDIO }
            VideoToolButton("Speed", tool == VideoTool.SPEED, {
                SpeedIcon(it, Modifier.size(22.dp))
            }) { tool = if (tool == VideoTool.SPEED) null else VideoTool.SPEED }
            VideoToolButton("Volume", tool == VideoTool.VOLUME, {
                SpeakerIcon(it, false, Modifier.size(22.dp))
            }) { tool = if (tool == VideoTool.VOLUME) null else VideoTool.VOLUME }
            VideoToolButton("Adjust", tool == VideoTool.ADJUST, {
                SlidersIcon(it, Modifier.size(22.dp))
            }) { tool = if (tool == VideoTool.ADJUST) null else VideoTool.ADJUST }
            VideoToolButton("Filters", tool == VideoTool.FILTERS, {
                FilterCirclesIcon(it, Modifier.size(22.dp))
            }) { tool = if (tool == VideoTool.FILTERS) null else VideoTool.FILTERS }
            VideoToolButton("Crop", tool == VideoTool.CROP, {
                CropIcon(it, Modifier.size(22.dp))
            }) { tool = if (tool == VideoTool.CROP) null else VideoTool.CROP }
            VideoToolButton("Canvas", tool == VideoTool.CANVAS, {
                AspectIcon(it, Modifier.size(22.dp))
            }) { tool = if (tool == VideoTool.CANVAS) null else VideoTool.CANVAS }
            VideoToolButton("AI", tool == VideoTool.AI, {
                SparklesIcon(it, Modifier.size(22.dp))
            }) { tool = if (tool == VideoTool.AI) null else VideoTool.AI }
        }
        }
        }
    }
        }
    }
}

@Composable
private fun VideoEditorIconButton(
    icon: @Composable () -> Unit,
    size: androidx.compose.ui.unit.Dp = 38.dp,
    glass: Boolean = true,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(size)
            .then(
                if (glass) {
                    Modifier.videoGlass(CircleShape, tintAlpha = 0.14f, pressEffect = true)
                } else {
                    Modifier.clip(CircleShape)
                }
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) { icon() }
}

@Composable
private fun VideoToolButton(
    label: String,
    selected: Boolean,
    icon: @Composable (Color) -> Unit,
    onClick: () -> Unit
) {
    val color = if (selected) VideoAccent else Color(0xFFE5E5EA)
    Column(
        modifier = Modifier
            .width(62.dp)
            .then(
                if (selected) {
                    Modifier.videoGlass(
                        RoundedCornerShape(19.dp),
                        tintAlpha = 0.22f,
                        tintColor = VideoAccent,
                        pressEffect = true
                    )
                } else {
                    Modifier.clip(RoundedCornerShape(19.dp))
                }
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        icon(color)
        Spacer(Modifier.height(3.dp))
        Text(
            label,
            color = color,
            fontSize = 10.5.sp,
            lineHeight = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
private fun TimelineView(
    project: VideoTimelineProject,
    timelineMs: Long,
    selectedClipId: String?,
    selectedTextId: String?,
    scale: Float,
    compact: Boolean,
    onSeek: (Long) -> Unit,
    onSelectClip: (TimelineClip) -> Unit,
    onSelectText: (TimelineText) -> Unit,
    onTrimClip: (TimelineClip, Long, Long, Boolean) -> Unit,
    onTrimStart: () -> Unit
) {
    val scrollState = rememberScrollState()
    val density = LocalDensity.current
    val latestTimelineMs by rememberUpdatedState(timelineMs)
    val latestScale by rememberUpdatedState(scale)
    val latestOnSeek by rememberUpdatedState(onSeek)
    val clipHeight = if (compact) 44.dp else 56.dp
    var viewportWidthPx by remember { mutableIntStateOf(0) }
    val contentWidthDp = with(density) {
        (project.durationMs * scale + 96f).toDp()
    }
    LaunchedEffect(timelineMs, scale, viewportWidthPx) {
        if (viewportWidthPx > 0) {
            val playheadPx = 48f + timelineMs * scale
            val left = scrollState.value.toFloat()
            val right = left + viewportWidthPx
            if (playheadPx < left + 40f || playheadPx > right - 40f) {
                scrollState.animateScrollTo(
                    max(0, (playheadPx - viewportWidthPx / 2f).roundToInt())
                )
            }
        }
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 3.dp)
            .videoGlass(RoundedCornerShape(22.dp), tintAlpha = 0.12f, useLens = false)
            .clip(RoundedCornerShape(22.dp))
    ) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { viewportWidthPx = it.size.width }
            .horizontalScroll(scrollState)
            .padding(vertical = 8.dp)
    ) {
        Box(modifier = Modifier.width(contentWidthDp).height(if (compact) 14.dp else 16.dp)) {
            val tickMs = when {
                scale < 0.025f -> 10000L
                scale < 0.06f -> 5000L
                scale < 0.14f -> 2000L
                else -> 1000L
            }
            var tick = 0L
            while (tick <= project.durationMs) {
                val xDp = with(density) { (48f + tick * scale).toDp() }
                Box(
                    modifier = Modifier
                        .offset(x = xDp)
                        .width(1.dp)
                        .height(6.dp)
                        .background(Color.White.copy(alpha = 0.28f))
                )
                Text(
                    formatTimelineTime(tick),
                    color = VideoTertiary,
                    fontSize = 9.sp,
                    lineHeight = 11.sp,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    modifier = Modifier.offset(x = xDp + 3.dp, y = 6.dp)
                )
                tick += tickMs
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            latestOnSeek(((offset.x - 48f) / latestScale).roundToLong())
                        }
                    }
            )
        }
        Box(modifier = Modifier.width(contentWidthDp)) {
            Row(
                modifier = Modifier.padding(start = 16.dp)
            ) {
                project.clips.forEach { clip ->
                    val clipWidthDp = with(density) {
                        max(36f, clip.timelineDurationMs * scale).toDp()
                    }
                    val selected = clip.id == selectedClipId
                    Box(
                        modifier = Modifier
                            .width(clipWidthDp)
                            .height(clipHeight)
                            .shadow(
                                if (selected) 8.dp else 0.dp,
                                RoundedCornerShape(10.dp),
                                clip = false
                            )
                            .clip(RoundedCornerShape(10.dp))
                            .border(
                                if (selected) 2.dp else 0.5.dp,
                                if (selected) Color.White else Color.White.copy(alpha = 0.18f),
                                RoundedCornerShape(10.dp)
                            )
                            .background(Color(0xFF2C2C2E))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onSelectClip(clip) }
                    ) {
                        Row(Modifier.fillMaxSize()) {
                            val thumbCount = max(1, (clipWidthDp.value / 44f).roundToInt())
                            repeat(thumbCount) { thumbIndex ->
                                val thumbTimeMs = if (clip.video && thumbCount > 1) {
                                    clip.startMs + (clip.endMs - clip.startMs) *
                                        thumbIndex / (thumbCount - 1)
                                } else {
                                    clip.startMs
                                }
                                AsyncImage(
                                    model = if (clip.video) {
                                        ImageRequest.Builder(LocalContext.current)
                                            .data(Uri.parse(clip.uriString))
                                            .videoFrameMillis(thumbTimeMs)
                                            .build()
                                    } else {
                                        Uri.parse(clip.uriString)
                                    },
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.weight(1f).fillMaxHeight()
                                )
                            }
                        }
                        Box(
                            Modifier.fillMaxSize()
                                .background(Color.Black.copy(alpha = if (selected) 0.02f else 0.20f))
                        )
                        if (clipWidthDp > 92.dp) {
                            Text(
                                clip.name,
                                color = Color.White,
                                fontSize = 10.sp,
                                lineHeight = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(start = 20.dp, top = 5.dp, end = 20.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(Color.Black.copy(alpha = 0.38f))
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                        if (clipWidthDp > 64.dp) {
                            Text(
                                formatTimelineTime(clip.timelineDurationMs),
                                color = Color.White,
                                fontSize = 9.5.sp,
                                lineHeight = 11.sp,
                                fontWeight = FontWeight.Medium,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(bottom = 5.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(Color.Black.copy(alpha = 0.45f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        if (clip.speed != 1f && clipWidthDp > 76.dp) {
                            Text(
                                String.format(Locale.US, "%.2fx", clip.speed),
                                color = Color.White,
                                fontSize = 9.sp,
                                lineHeight = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 5.dp, end = 20.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(VideoAccent.copy(alpha = 0.82f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        if (selected) {
                            TrimHandle(
                                modifier = Modifier.align(Alignment.CenterStart),
                                start = true,
                                onDragStart = onTrimStart,
                                onDrag = { deltaPx ->
                                    val deltaSource = (deltaPx / scale * clip.speed).roundToLong()
                                    val nextStart = (clip.startMs + deltaSource)
                                        .coerceIn(0L, clip.endMs - 200L)
                                    onTrimClip(clip, nextStart, clip.endMs, false)
                                }
                            )
                            TrimHandle(
                                modifier = Modifier.align(Alignment.CenterEnd),
                                start = false,
                                onDragStart = onTrimStart,
                                onDrag = { deltaPx ->
                                    val deltaSource = (deltaPx / scale * clip.speed).roundToLong()
                                    val maxEnd = if (clip.video) clip.sourceDurationMs
                                    else max(clip.sourceDurationMs, clip.endMs + deltaSource)
                                    val nextEnd = (clip.endMs + deltaSource)
                                        .coerceIn(clip.startMs + 200L, maxEnd)
                                    onTrimClip(clip, clip.startMs, nextEnd, false)
                                }
                            )
                        }
                    }
                }
            }
            val playheadDp = with(density) { (48f + timelineMs * scale).toDp() }
            Box(
                modifier = Modifier
                    .offset(x = playheadDp - 1.dp)
                    .width(2.dp)
                    .height(clipHeight)
                    .shadow(4.dp, RoundedCornerShape(50), clip = false)
                    .background(Color.White)
            )
            Box(
                modifier = Modifier
                    .offset(x = playheadDp - 7.dp, y = (-5).dp)
                    .size(width = 16.dp, height = 18.dp)
                    .shadow(5.dp, RoundedCornerShape(6.dp), clip = false)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.White)
                    .pointerInput(Unit) {
                        detectDragGestures { change, drag ->
                            change.consume()
                            latestOnSeek(
                                latestTimelineMs + (drag.x / latestScale).roundToLong()
                            )
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier.width(2.dp).height(9.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xFF48484A))
                )
            }
        }
        if (project.texts.isNotEmpty()) {
            Box(
                modifier = Modifier.width(contentWidthDp).height(32.dp).padding(top = 6.dp)
            ) {
                project.texts.forEach { overlay ->
                    val leftDp = with(density) { (48f + overlay.startMs * scale).toDp() }
                    val widthDp = with(density) {
                        max(44f, (overlay.endMs - overlay.startMs) * scale).toDp()
                    }
                    Box(
                        modifier = Modifier
                            .offset(x = leftDp)
                            .width(widthDp)
                            .height(26.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF5E5CE6).copy(alpha = 0.92f))
                            .border(
                                if (overlay.id == selectedTextId) 1.5.dp else 0.5.dp,
                                if (overlay.id == selectedTextId) {
                                    Color.White
                                } else {
                                    Color.White.copy(alpha = 0.16f)
                                },
                                RoundedCornerShape(8.dp)
                            )
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onSelectText(overlay) }
                            .padding(horizontal = 7.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Text(
                            overlay.text,
                            color = Color.White,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
        project.music?.let { music ->
            Box(
                modifier = Modifier.width(contentWidthDp).height(36.dp).padding(top = 6.dp)
            ) {
                val leftDp = with(density) { (48f + music.startOffsetMs * scale).toDp() }
                val widthDp = with(density) {
                    max(60f, music.timelineDurationMs * scale).toDp()
                }
                Row(
                    modifier = Modifier
                        .offset(x = leftDp)
                        .width(widthDp)
                        .height(30.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF248A3D).copy(alpha = 0.92f))
                        .border(
                            0.5.dp,
                            Color.White.copy(alpha = 0.16f),
                            RoundedCornerShape(8.dp)
                        )
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MusicIcon(Color.White, Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        music.name,
                        color = Color.White,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .width(22.dp)
                .fillMaxHeight()
                .background(
                    Brush.horizontalGradient(
                        listOf(Color(0xFF0A0A0C).copy(alpha = 0.42f), Color.Transparent)
                    )
                )
        )
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .width(22.dp)
                .fillMaxHeight()
                .background(
                    Brush.horizontalGradient(
                        listOf(Color.Transparent, Color(0xFF0A0A0C).copy(alpha = 0.42f))
                    )
                )
        )
    }
}

@Composable
private fun TrimHandle(
    modifier: Modifier,
    start: Boolean,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit
) {
    val latestOnDragStart by rememberUpdatedState(onDragStart)
    val latestOnDrag by rememberUpdatedState(onDrag)
    val shape = if (start) {
        RoundedCornerShape(topStart = 10.dp, bottomStart = 10.dp)
    } else {
        RoundedCornerShape(topEnd = 10.dp, bottomEnd = 10.dp)
    }
    Box(
        modifier = modifier
            .width(18.dp)
            .fillMaxHeight()
            .clip(shape)
            .background(Color.White)
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { latestOnDragStart() }
                ) { change, drag ->
                    change.consume()
                    latestOnDrag(drag.x)
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            repeat(2) {
                Box(
                    Modifier.width(1.5.dp).height(20.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xFF636366))
                )
            }
        }
    }
}

private fun clipFadeAlpha(clip: TimelineClip, clipTimeMs: Long): Float {
    var alpha = 0f
    if (clip.fadeInMs > 0L && clipTimeMs < clip.fadeInMs) {
        alpha = max(alpha, 1f - clipTimeMs.toFloat() / clip.fadeInMs.toFloat())
    }
    val remaining = clip.timelineDurationMs - clipTimeMs
    if (clip.fadeOutMs > 0L && remaining < clip.fadeOutMs) {
        alpha = max(alpha, 1f - remaining.toFloat() / clip.fadeOutMs.toFloat())
    }
    if (clip.transitionFadeMs > 0L) {
        val half = max(1L, clip.transitionFadeMs / 2L)
        if (clipTimeMs < half) alpha = max(alpha, 1f - clipTimeMs.toFloat() / half.toFloat())
        if (remaining < half) alpha = max(alpha, 1f - remaining.toFloat() / half.toFloat())
    }
    return alpha.coerceIn(0f, 1f)
}

private fun formatTimelineTime(ms: Long): String {
    val safe = max(0L, ms)
    val minutes = safe / 60000L
    val seconds = (safe % 60000L) / 1000L
    val tenths = (safe % 1000L) / 100L
    return String.format(Locale.US, "%d:%02d.%d", minutes, seconds, tenths)
}

@Composable
private fun VideoToolPanel(
    tool: VideoTool,
    project: VideoTimelineProject,
    editState: EditState,
    selectedClip: TimelineClip?,
    selectedIndex: Int,
    selectedText: TimelineText?,
    timelineMs: Long,
    adjustTool: Int,
    cropAxis: Int,
    aiMode: Int,
    stabilizeStrength: Float,
    stabilizeQuality: Float,
    smoothResolution: SmoothMotionResolution,
    includeStabilize: Boolean,
    stabilizerTierLabel: String?,
    exportSettings: TimelineExportSettings,
    progress: Float?,
    heightDp: Int,
    onClose: () -> Unit,
    onProject: (VideoTimelineProject, Boolean) -> Unit,
    onClip: ((TimelineClip) -> TimelineClip) -> Unit,
    onClipNoRecord: ((TimelineClip) -> TimelineClip) -> Unit,
    onEdit: (EditState, Boolean) -> Unit,
    onPushHistory: () -> Unit,
    onAdjustTool: (Int) -> Unit,
    onCropAxis: (Int) -> Unit,
    onAiMode: (Int) -> Unit,
    onStrength: (Float) -> Unit,
    onQuality: (Float) -> Unit,
    onSmoothResolution: (SmoothMotionResolution) -> Unit,
    onIncludeStabilize: (Boolean) -> Unit,
    onTier: (String) -> Unit,
    tierLabels: List<String>,
    onExportSettings: (TimelineExportSettings) -> Unit,
    onSplit: () -> Unit,
    onAddClip: () -> Unit,
    onReplaceClip: () -> Unit,
    onAddMusic: () -> Unit,
    onSelectText: (String?) -> Unit,
    onApplyAi: () -> Unit,
    onExport: () -> Unit,
    onMessage: (String) -> Unit
) {
    var textHistoryFor by remember { mutableStateOf<String?>(null) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 5.dp)
    ) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(heightDp.dp)
            .videoGlass(RoundedCornerShape(26.dp), tintAlpha = 0.13f, useLens = false)
            .clip(RoundedCornerShape(26.dp))
            .padding(horizontal = 15.dp, vertical = 9.dp)
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .width(36.dp)
                .height(4.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.28f))
        )
        Spacer(Modifier.height(7.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    tool.label,
                    color = Color.White,
                    fontSize = 16.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
                Text(
                    selectedClip?.name ?: "No clip selected",
                    color = VideoSecondary,
                    fontSize = 11.sp,
                    lineHeight = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            VideoEditorIconButton(
                { CloseIcon(Color.White, Modifier.size(17.dp)) },
                size = 32.dp,
                onClick = onClose
            )
        }
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier.weight(1f).fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            when (tool) {
                VideoTool.EDIT -> {
                    Column {
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            PanelAction("Split", { SplitIcon(it, Modifier.size(21.dp)) }) { onSplit() }
                            PanelAction("Duplicate", { CopyIcon(it, Modifier.size(21.dp)) }) {
                                val clip = selectedClip ?: return@PanelAction
                                val copy = clip.copy(id = UUID.randomUUID().toString())
                                val next = project.clips.toMutableList().apply {
                                    add((selectedIndex + 1).coerceIn(0, size), copy)
                                }
                                onProject(project.copy(clips = next), true)
                            }
                            PanelAction("Delete", { TrashIcon(it, Modifier.size(21.dp)) }) {
                                if (project.clips.size <= 1) {
                                    onMessage("Timeline needs at least one clip.")
                                } else {
                                    val next = project.clips.filterIndexed { index, _ ->
                                        index != selectedIndex
                                    }
                                    onProject(project.copy(clips = next), true)
                                }
                            }
                            PanelAction("Move Left", { BackIcon(it, Modifier.size(21.dp)) }) {
                                if (selectedIndex > 0) {
                                    val next = project.clips.toMutableList()
                                    val clip = next.removeAt(selectedIndex)
                                    next.add(selectedIndex - 1, clip)
                                    onProject(project.copy(clips = next), true)
                                }
                            }
                            PanelAction("Move Right", { ChevronIcon(it, Modifier.size(21.dp)) }) {
                                if (selectedIndex < project.clips.lastIndex) {
                                    val next = project.clips.toMutableList()
                                    val clip = next.removeAt(selectedIndex)
                                    next.add(selectedIndex + 1, clip)
                                    onProject(project.copy(clips = next), true)
                                }
                            }
                            PanelAction("Replace", { StackIcon(it, Modifier.size(21.dp)) }) {
                                onReplaceClip()
                            }
                            PanelAction("Add Clip", { PlusIcon(it, Modifier.size(21.dp)) }) {
                                onAddClip()
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        ) {
                            Text("Fade", color = VideoSecondary, fontSize = 13.sp)
                            listOf(0L, 300L, 600L, 1000L).forEach { fade ->
                                ChoiceChip(
                                    if (fade == 0L) "None" else "${fade}ms",
                                    selectedClip?.transitionFadeMs == fade
                                ) {
                                    onClip { it.copy(transitionFadeMs = fade) }
                                }
                            }
                        }
                        if (selectedClip != null && !selectedClip.video) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.horizontalScroll(rememberScrollState())
                            ) {
                                Text("Photo duration", color = VideoSecondary, fontSize = 13.sp)
                                Spacer(Modifier.width(10.dp))
                                listOf(2000L, 3000L, 5000L, 8000L).forEach { duration ->
                                    ChoiceChip(
                                        "${duration / 1000}s",
                                        selectedClip.timelineDurationMs == duration
                                    ) {
                                        onClip {
                                            it.copy(
                                                sourceDurationMs = duration,
                                                startMs = 0L,
                                                endMs = duration
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(6.dp))
                                }
                            }
                        }
                    }
                }
                VideoTool.TEXT -> {
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            PanelAction("Add Text", { PlusIcon(it, Modifier.size(21.dp)) }) {
                                val start = min(timelineMs, max(0L, project.durationMs - 100L))
                                val overlay = TimelineText(
                                    startMs = start,
                                    endMs = min(project.durationMs, start + 3000L)
                                )
                                onProject(project.copy(texts = project.texts + overlay), true)
                                onSelectText(overlay.id)
                            }
                            if (selectedText != null) {
                                PanelAction("Delete", { TrashIcon(it, Modifier.size(21.dp)) }) {
                                    onProject(
                                        project.copy(
                                            texts = project.texts.filter { it.id != selectedText.id }
                                        ),
                                        true
                                    )
                                    onSelectText(null)
                                }
                            }
                        }
                        if (selectedText == null) {
                            Text(
                                "Add text, then drag it on the preview.",
                                color = VideoSecondary,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(top = 12.dp)
                            )
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                        .videoGlass(RoundedCornerShape(14.dp), tintAlpha = 0.12f)
                                        .clip(RoundedCornerShape(14.dp))
                                        .padding(horizontal = 12.dp),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    BasicTextField(
                                        value = selectedText.text,
                                        onValueChange = { value ->
                                            if (textHistoryFor != selectedText.id) {
                                                onPushHistory()
                                                textHistoryFor = selectedText.id
                                            }
                                            onProject(
                                                project.copy(
                                                    texts = project.texts.map {
                                                        if (it.id == selectedText.id) {
                                                            it.copy(text = value.take(120))
                                                        } else it
                                                    }
                                                ),
                                                false
                                            )
                                        },
                                        textStyle = androidx.compose.ui.text.TextStyle(
                                            color = Color.White,
                                            fontSize = 15.sp
                                        ),
                                        cursorBrush = SolidColor(Color.White),
                                        singleLine = false,
                                        modifier = Modifier.fillMaxWidth()
                                            .onFocusChanged {
                                                if (!it.isFocused) textHistoryFor = null
                                            }
                                    )
                                }
                                ChoiceChip("Bold", selectedText.bold) {
                                    onProject(
                                        project.copy(
                                            texts = project.texts.map {
                                                if (it.id == selectedText.id) {
                                                    it.copy(bold = !it.bold)
                                                } else it
                                            }
                                        ),
                                        true
                                    )
                                }
                                ChoiceChip("Background", selectedText.background) {
                                    onProject(
                                        project.copy(
                                            texts = project.texts.map {
                                                if (it.id == selectedText.id) {
                                                    it.copy(background = !it.background)
                                                } else it
                                            }
                                        ),
                                        true
                                    )
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                modifier = Modifier.padding(top = 8.dp)
                                    .horizontalScroll(rememberScrollState())
                            ) {
                                Text("Size", color = VideoSecondary, fontSize = 13.sp)
                                listOf(28f, 42f, 60f, 84f).forEach { size ->
                                    ChoiceChip(size.roundToInt().toString(), selectedText.size == size) {
                                        onProject(
                                            project.copy(
                                                texts = project.texts.map {
                                                    if (it.id == selectedText.id) {
                                                        it.copy(size = size)
                                                    } else it
                                                }
                                            ),
                                            true
                                        )
                                    }
                                }
                                Spacer(Modifier.width(4.dp))
                                listOf(
                                    0xFFFFFFFF.toInt(), 0xFFFFD60A.toInt(),
                                    0xFF0A84FF.toInt(), 0xFFFF453A.toInt(),
                                    0xFF30D158.toInt(), 0xFF000000.toInt()
                                ).forEach { color ->
                                    Box(
                                        modifier = Modifier
                                            .size(26.dp)
                                            .clip(CircleShape)
                                            .background(Color(color))
                                            .border(
                                                if (selectedText.colorArgb == color) 2.dp else 1.dp,
                                                Color.White.copy(alpha = 0.7f),
                                                CircleShape
                                            )
                                            .clickable(
                                                interactionSource = remember {
                                                    MutableInteractionSource()
                                                },
                                                indication = null
                                            ) {
                                                onProject(
                                                    project.copy(
                                                        texts = project.texts.map {
                                                            if (it.id == selectedText.id) {
                                                                it.copy(colorArgb = color)
                                                            } else it
                                                        }
                                                    ),
                                                    true
                                                )
                                            }
                                    )
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                modifier = Modifier.padding(top = 7.dp)
                                    .horizontalScroll(rememberScrollState())
                            ) {
                                Text("Show", color = VideoSecondary, fontSize = 13.sp)
                                listOf(2000L, 3000L, 5000L, 10000L).forEach { duration ->
                                    ChoiceChip(
                                        "${duration / 1000}s",
                                        selectedText.endMs - selectedText.startMs == duration
                                    ) {
                                        onProject(
                                            project.copy(
                                                texts = project.texts.map {
                                                    if (it.id == selectedText.id) {
                                                        it.copy(
                                                            endMs = min(
                                                                project.durationMs,
                                                                it.startMs + duration
                                                            )
                                                        )
                                                    } else it
                                                }
                                            ),
                                            true
                                        )
                                    }
                                }
                                ChoiceChip("Start Here", false) {
                                    val duration = selectedText.endMs - selectedText.startMs
                                    onProject(
                                        project.copy(
                                            texts = project.texts.map {
                                                if (it.id == selectedText.id) {
                                                    it.copy(
                                                        startMs = timelineMs,
                                                        endMs = min(
                                                            project.durationMs,
                                                            timelineMs + duration
                                                        )
                                                    )
                                                } else it
                                            }
                                        ),
                                        true
                                    )
                                }
                            }
                        }
                    }
                }
                VideoTool.AUDIO -> {
                    val music = project.music
                    Column {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PanelAction(
                                if (music == null) "Add Music" else "Replace Music",
                                { MusicIcon(it, Modifier.size(21.dp)) }
                            ) { onAddMusic() }
                            if (music != null) {
                                PanelAction("Delete", { TrashIcon(it, Modifier.size(21.dp)) }) {
                                    onProject(project.copy(music = null), true)
                                }
                            }
                        }
                        if (music == null) {
                            Text(
                                "Music starts at the playhead and mixes with clip sound.",
                                color = VideoSecondary,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(top = 12.dp)
                            )
                        } else {
                            Text(
                                music.name,
                                color = Color.White,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                modifier = Modifier.horizontalScroll(rememberScrollState())
                            ) {
                                Text("Start", color = VideoSecondary, fontSize = 13.sp)
                                ChoiceChip("At Playhead", false) {
                                    onProject(
                                        project.copy(
                                            music = music.copy(startOffsetMs = timelineMs)
                                        ),
                                        true
                                    )
                                }
                                ChoiceChip("At Beginning", music.startOffsetMs == 0L) {
                                    onProject(
                                        project.copy(music = music.copy(startOffsetMs = 0L)),
                                        true
                                    )
                                }
                                Text("Volume", color = VideoSecondary, fontSize = 13.sp)
                                listOf(0.25f, 0.5f, 0.8f, 1f, 1.5f).forEach { volume ->
                                    ChoiceChip(
                                        "${(volume * 100).roundToInt()}%",
                                        abs(music.volume - volume) < 0.01f
                                    ) {
                                        onProject(
                                            project.copy(music = music.copy(volume = volume)),
                                            true
                                        )
                                    }
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                modifier = Modifier.padding(top = 7.dp)
                                    .horizontalScroll(rememberScrollState())
                            ) {
                                Text("Fade in", color = VideoSecondary, fontSize = 13.sp)
                                listOf(0L, 500L, 1000L, 2000L).forEach { fade ->
                                    ChoiceChip(
                                        if (fade == 0L) "None" else "${fade / 1000f}s",
                                        music.fadeInMs == fade
                                    ) {
                                        onProject(
                                            project.copy(music = music.copy(fadeInMs = fade)),
                                            true
                                        )
                                    }
                                }
                                Text("Fade out", color = VideoSecondary, fontSize = 13.sp)
                                listOf(0L, 500L, 1000L, 2000L).forEach { fade ->
                                    ChoiceChip(
                                        if (fade == 0L) "None" else "${fade / 1000f}s",
                                        music.fadeOutMs == fade
                                    ) {
                                        onProject(
                                            project.copy(music = music.copy(fadeOutMs = fade)),
                                            true
                                        )
                                    }
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                modifier = Modifier.padding(top = 7.dp)
                                    .horizontalScroll(rememberScrollState())
                            ) {
                                Text("Length", color = VideoSecondary, fontSize = 13.sp)
                                ChoiceChip("Full", music.trimEndMs == music.durationMs) {
                                    onProject(
                                        project.copy(
                                            music = music.copy(
                                                trimStartMs = 0L,
                                                trimEndMs = music.durationMs
                                            )
                                        ),
                                        true
                                    )
                                }
                                listOf(15000L, 30000L, 60000L).forEach { length ->
                                    ChoiceChip(
                                        "${length / 1000}s",
                                        music.timelineDurationMs == length
                                    ) {
                                        onProject(
                                            project.copy(
                                                music = music.copy(
                                                    trimStartMs = 0L,
                                                    trimEndMs = min(music.durationMs, length)
                                                )
                                            ),
                                            true
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                VideoTool.SPEED -> {
                    Column {
                        Text(
                            "Selected clip speed: " +
                                String.format(Locale.US, "%.2fx", selectedClip?.speed ?: 1f),
                            color = Color.White,
                            fontSize = 14.sp
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(top = 10.dp)
                                .horizontalScroll(rememberScrollState())
                        ) {
                            listOf(0.25f, 0.5f, 0.75f, 1f, 1.5f, 2f, 3f, 4f).forEach { speed ->
                                ChoiceChip(
                                    String.format(Locale.US, "%.2fx", speed),
                                    abs((selectedClip?.speed ?: 1f) - speed) < 0.01f
                                ) {
                                    onClip { it.copy(speed = speed) }
                                }
                            }
                        }
                        Text(
                            "Export changes clip duration. Audio pitch follows speed.",
                            color = VideoSecondary,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 10.dp)
                        )
                    }
                }
                VideoTool.VOLUME -> {
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        ) {
                            Text("Clip volume", color = VideoSecondary, fontSize = 13.sp)
                            listOf(0f, 0.25f, 0.5f, 1f, 1.5f, 2f).forEach { volume ->
                                ChoiceChip(
                                    "${(volume * 100).roundToInt()}%",
                                    abs((selectedClip?.volume ?: 1f) - volume) < 0.01f
                                ) {
                                    onClip { it.copy(volume = volume, muted = volume == 0f) }
                                }
                            }
                            ChoiceChip("Mute", selectedClip?.muted == true) {
                                onClip { it.copy(muted = !it.muted) }
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            modifier = Modifier.padding(top = 10.dp)
                                .horizontalScroll(rememberScrollState())
                        ) {
                            Text("Fade in", color = VideoSecondary, fontSize = 13.sp)
                            listOf(0L, 300L, 600L, 1000L).forEach { fade ->
                                ChoiceChip(
                                    if (fade == 0L) "None" else "${fade}ms",
                                    selectedClip?.fadeInMs == fade
                                ) { onClip { it.copy(fadeInMs = fade) } }
                            }
                            Text("Fade out", color = VideoSecondary, fontSize = 13.sp)
                            listOf(0L, 300L, 600L, 1000L).forEach { fade ->
                                ChoiceChip(
                                    if (fade == 0L) "None" else "${fade}ms",
                                    selectedClip?.fadeOutMs == fade
                                ) { onClip { it.copy(fadeOutMs = fade) } }
                            }
                        }
                    }
                }
                VideoTool.ADJUST -> {
                    val names = listOf(
                        "Brightness", "Contrast", "Saturation", "Exposure", "Highlights",
                        "Shadows", "Warmth", "Tint", "Sharpness", "Vignette", "Bokeh"
                    )
                    val values = listOf(
                        editState.brightness, editState.contrast, editState.saturation,
                        editState.exposure, editState.highlights, editState.shadows,
                        editState.warmth, editState.tint, editState.sharpness,
                        editState.vignette, editState.bokeh
                    )
                    Column {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            itemsIndexed(names) { index, name ->
                                ChoiceChip(name, adjustTool == index) { onAdjustTool(index) }
                            }
                        }
                        Ruler(
                            value = values[adjustTool],
                            onDragStart = onPushHistory,
                            suffix = "",
                            heightDp = 58
                        ) { value ->
                            val clamped = if (adjustTool == 10) {
                                value.coerceIn(0f, 100f)
                            } else {
                                value.coerceIn(-100f, 100f)
                            }
                            val next = when (adjustTool) {
                                0 -> editState.copy(brightness = clamped)
                                1 -> editState.copy(contrast = clamped)
                                2 -> editState.copy(saturation = clamped)
                                3 -> editState.copy(exposure = clamped)
                                4 -> editState.copy(highlights = clamped)
                                5 -> editState.copy(shadows = clamped)
                                6 -> editState.copy(warmth = clamped)
                                7 -> editState.copy(tint = clamped)
                                8 -> editState.copy(sharpness = clamped)
                                9 -> editState.copy(vignette = clamped)
                                else -> editState.copy(bokeh = clamped)
                            }
                            onEdit(next, false)
                        }
                    }
                }
                VideoTool.FILTERS -> {
                    Column {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            itemsIndexed(presets) { index, preset ->
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .width(64.dp)
                                        .clickable(
                                            interactionSource = remember {
                                                MutableInteractionSource()
                                            },
                                            indication = null
                                        ) {
                                            onEdit(editState.copy(preset = index), true)
                                        }
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(58.dp)
                                            .shadow(
                                                if (editState.preset == index) 7.dp else 0.dp,
                                                RoundedCornerShape(14.dp),
                                                clip = false
                                            )
                                            .clip(RoundedCornerShape(14.dp))
                                            .border(
                                                if (editState.preset == index) 2.dp else 0.5.dp,
                                                if (editState.preset == index) {
                                                    Color.White
                                                } else {
                                                    Color.White.copy(alpha = 0.18f)
                                                },
                                                RoundedCornerShape(14.dp)
                                            )
                                    ) {
                                        if (selectedClip != null) {
                                            AsyncImage(
                                                model = Uri.parse(selectedClip.uriString),
                                                contentDescription = preset.name,
                                                contentScale = ContentScale.Crop,
                                                colorFilter = ColorFilter.colorMatrix(
                                                    ColorMatrix(
                                                        editColorMatrix(editState, index)
                                                    )
                                                ),
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        }
                                    }
                                    Text(
                                        preset.name,
                                        color = if (editState.preset == index) {
                                            Color.White
                                        } else {
                                            VideoSecondary
                                        },
                                        fontSize = 10.5.sp,
                                        lineHeight = 12.sp,
                                        fontWeight = if (editState.preset == index) {
                                            FontWeight.SemiBold
                                        } else {
                                            FontWeight.Medium
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 4.dp)
                                    )
                                }
                            }
                        }
                        Ruler(
                            value = editState.presetIntensity,
                            onDragStart = onPushHistory,
                            suffix = "%",
                            heightDp = 42
                        ) { value ->
                            onEdit(
                                editState.copy(
                                    presetIntensity = value.coerceIn(0f, 100f)
                                ),
                                false
                            )
                        }
                    }
                }
                VideoTool.CROP -> {
                    Column {
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ratios.forEach { (name, aspect) ->
                                ChoiceChip(name, editState.ratioName == name) {
                                    onEdit(
                                        editState.copy(
                                            ratioName = name,
                                            cropAspect = aspect
                                        ),
                                        true
                                    )
                                }
                            }
                            ChoiceChip("Flip", editState.flip) {
                                onEdit(editState.copy(flip = !editState.flip), true)
                            }
                            ChoiceChip("Rotate", false) {
                                onEdit(
                                    editState.copy(
                                        rotation = (editState.rotation + 90f) % 360f
                                    ),
                                    true
                                )
                            }
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            modifier = Modifier.padding(top = 8.dp)
                        ) {
                            listOf("Straighten", "Vertical", "Perspective").forEachIndexed {
                                index, name ->
                                ChoiceChip(name, cropAxis == index) { onCropAxis(index) }
                            }
                        }
                        val value = when (cropAxis) {
                            0 -> editState.straighten
                            1 -> editState.skewV
                            else -> editState.skewP
                        }
                        Ruler(
                            value = value,
                            onDragStart = onPushHistory,
                            heightDp = 48
                        ) { next ->
                            val clamped = if (cropAxis == 0) {
                                next.coerceIn(-45f, 45f)
                            } else {
                                next.coerceIn(-20f, 20f)
                            }
                            onEdit(
                                when (cropAxis) {
                                    0 -> editState.copy(straighten = clamped)
                                    1 -> editState.copy(skewV = clamped)
                                    else -> editState.copy(skewP = clamped)
                                },
                                false
                            )
                        }
                    }
                }
                VideoTool.CANVAS -> {
                    Column {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        ) {
                            listOf(
                                "Original" to null,
                                "9:16" to 9f / 16f,
                                "16:9" to 16f / 9f,
                                "1:1" to 1f,
                                "4:5" to 4f / 5f
                            ).forEach { (name, aspect) ->
                                ChoiceChip(name, project.canvasName == name) {
                                    onProject(
                                        project.copy(canvasName = name, canvasAspect = aspect),
                                        true
                                    )
                                }
                            }
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(top = 12.dp)
                                .horizontalScroll(rememberScrollState())
                        ) {
                            Text("Frame", color = VideoSecondary, fontSize = 13.sp)
                            ChoiceChip("Fit", !project.canvasFill) {
                                onProject(project.copy(canvasFill = false), true)
                            }
                            ChoiceChip("Fill", project.canvasFill) {
                                onProject(project.copy(canvasFill = true), true)
                            }
                            Text("Background", color = VideoSecondary, fontSize = 13.sp)
                            ChoiceChip("Black", !project.blurBackground) {
                                onProject(project.copy(blurBackground = false), true)
                            }
                            ChoiceChip("Blur", project.blurBackground) {
                                onProject(
                                    project.copy(blurBackground = true, canvasFill = false),
                                    true
                                )
                            }
                        }
                    }
                }
                VideoTool.AI -> {
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ChoiceChip("Stabilize", aiMode == 0) { onAiMode(0) }
                            ChoiceChip("Smotion", aiMode == 1) { onAiMode(1) }
                            Text(
                                "Applies to selected clip",
                                color = VideoSecondary,
                                fontSize = 12.sp
                            )
                            Spacer(Modifier.weight(1f))
                            Box(
                                modifier = Modifier
                                    .heightIn(min = 36.dp)
                                    .videoGlass(
                                        RoundedCornerShape(50),
                                        tintAlpha = 0.34f,
                                        tintColor = VideoAccent,
                                        pressEffect = true
                                    )
                                    .clickable(
                                        interactionSource = remember {
                                            MutableInteractionSource()
                                        },
                                        indication = null,
                                        enabled = progress == null
                                    ) { onApplyAi() }
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    if (aiMode == 1) "Smooth" else "Stabilize",
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        if (aiMode == 0) {
                            if (tierLabels.isNotEmpty()) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                                    modifier = Modifier.padding(top = 8.dp)
                                        .horizontalScroll(rememberScrollState())
                                ) {
                                    Text("Model", color = VideoSecondary, fontSize = 13.sp)
                                    tierLabels.forEach { label ->
                                        ChoiceChip(label, stabilizerTierLabel == label) {
                                            onTier(label)
                                        }
                                    }
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Strength", color = VideoSecondary, fontSize = 12.sp)
                                Box(Modifier.weight(1f)) {
                                    Ruler(
                                        value = stabilizeStrength,
                                        onDragStart = {},
                                        suffix = "%",
                                        heightDp = 38
                                    ) { onStrength(it.coerceIn(0f, 100f)) }
                                }
                                Text("Quality", color = VideoSecondary, fontSize = 12.sp)
                                Box(Modifier.weight(1f)) {
                                    Ruler(
                                        value = stabilizeQuality,
                                        onDragStart = {},
                                        suffix = "%",
                                        heightDp = 38
                                    ) { onQuality(it.coerceIn(0f, 100f)) }
                                }
                            }
                        } else {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(top = 10.dp)
                                    .horizontalScroll(rememberScrollState())
                            ) {
                                SmoothMotionResolution.entries.forEach { resolution ->
                                    ChoiceChip(
                                        resolution.label,
                                        smoothResolution == resolution
                                    ) { onSmoothResolution(resolution) }
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(top = 10.dp)
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "Include Stabilize",
                                        color = Color.White,
                                        fontSize = 13.5.sp,
                                        lineHeight = 16.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        "Steady the same clip while smoothing.",
                                        color = VideoSecondary,
                                        fontSize = 11.5.sp,
                                        lineHeight = 14.sp
                                    )
                                }
                                LiquidSwitch(
                                    checked = includeStabilize,
                                    onCheckedChange = onIncludeStabilize
                                )
                            }
                        }
                    }
                }
                VideoTool.EXPORT -> {
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("Resolution", color = VideoSecondary, fontSize = 13.sp)
                            listOf(0 to "Original", 1080 to "1080p", 720 to "720p")
                                .forEach { (value, label) ->
                                    ChoiceChip(label, exportSettings.resolution == value) {
                                        onExportSettings(
                                            exportSettings.copy(resolution = value)
                                        )
                                    }
                                }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(top = 10.dp)
                        ) {
                            Text("Frame rate", color = VideoSecondary, fontSize = 13.sp)
                            listOf(0 to "Original", 30 to "30", 60 to "60")
                                .forEach { (value, label) ->
                                    ChoiceChip(label, exportSettings.frameRate == value) {
                                        onExportSettings(
                                            exportSettings.copy(frameRate = value)
                                        )
                                    }
                                }
                            Spacer(Modifier.weight(1f))
                            Box(
                                modifier = Modifier
                                    .heightIn(min = 38.dp)
                                    .videoGlass(
                                        RoundedCornerShape(50),
                                        tintAlpha = 0.88f,
                                        tintColor = Color.White,
                                        pressEffect = true
                                    )
                                    .clickable(
                                        interactionSource = remember {
                                            MutableInteractionSource()
                                        },
                                        indication = null,
                                        enabled = progress == null
                                    ) { onExport() }
                                    .padding(horizontal = 20.dp, vertical = 9.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "Export",
                                    color = Color.Black,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        Text(
                            "Timeline compositing exports SDR. A single clip with only trim, " +
                                "adjust, filters, or crop keeps the existing HDR path.",
                            color = VideoSecondary,
                            fontSize = 12.sp,
                            lineHeight = 15.sp,
                            modifier = Modifier.padding(top = 10.dp)
                        )
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun PanelAction(
    label: String,
    icon: @Composable (Color) -> Unit,
    onClick: () -> Unit
) {
    val destructive = label == "Delete"
    val color = if (destructive) Color(0xFFFF6961) else Color.White
    Column(
        modifier = Modifier
            .width(66.dp)
            .heightIn(min = 58.dp)
            .videoGlass(
                RoundedCornerShape(17.dp),
                tintAlpha = if (destructive) 0.20f else 0.11f,
                tintColor = if (destructive) Color(0xFFFF453A) else null,
                pressEffect = true
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        icon(color)
        Spacer(Modifier.height(4.dp))
        Text(
            label,
            color = color,
            fontSize = 10.5.sp,
            lineHeight = 12.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .heightIn(min = 34.dp)
            .then(
                if (selected) {
                    Modifier.videoGlass(
                        RoundedCornerShape(50),
                        tintAlpha = 0.30f,
                        tintColor = VideoAccent,
                        pressEffect = true
                    )
                } else {
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.07f))
                        .border(
                            MolaGlass.borderWidth,
                            Color.White.copy(alpha = 0.12f),
                            RoundedCornerShape(50)
                        )
                }
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (selected) Color.White else Color(0xFFE5E5EA),
            fontSize = 12.5.sp,
            lineHeight = 15.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

private suspend fun copyPickedMedia(
    context: Context,
    uri: Uri
): Pair<Uri, String>? = withContext(Dispatchers.IO) {
    runCatching {
        var name = "Picked media"
        context.contentResolver.query(
            uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) name = cursor.getString(index) ?: name
            }
        }
        val mime = context.contentResolver.getType(uri) ?: ""
        val extension = when {
            name.contains('.') -> name.substringAfterLast('.').take(8)
            mime.startsWith("video/") -> "mp4"
            mime.startsWith("image/") -> "jpg"
            mime.startsWith("audio/") -> "m4a"
            else -> "bin"
        }
        val directory = File(context.cacheDir, "video_editor_media").apply { mkdirs() }
        val file = File(directory, "${System.currentTimeMillis()}_${UUID.randomUUID()}.$extension")
        context.contentResolver.openInputStream(uri)?.use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        } ?: return@runCatching null
        Uri.fromFile(file) to name
    }.getOrNull()
}

private fun readTimelineClip(context: Context, uri: Uri, name: String): TimelineClip? {
    val mime = context.contentResolver.getType(uri) ?: ""
    val lowerName = name.lowercase(Locale.US)
    val video = mime.startsWith("video/") ||
        lowerName.endsWith(".mp4") || lowerName.endsWith(".mov") ||
        lowerName.endsWith(".mkv") || lowerName.endsWith(".webm")
    if (video) {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val duration = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_DURATION
            )?.toLongOrNull()?.coerceAtLeast(100L) ?: return null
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
            TimelineClip(
                uriString = uri.toString(),
                name = name,
                video = true,
                sourceDurationMs = duration,
                endMs = duration,
                widthPx = width,
                heightPx = height
            )
        } catch (error: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching {
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
    }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    return TimelineClip(
        uriString = uri.toString(),
        name = name,
        video = false,
        sourceDurationMs = 3000L,
        endMs = 3000L,
        widthPx = bounds.outWidth,
        heightPx = bounds.outHeight
    )
}

private fun readTimelineMusic(context: Context, uri: Uri, name: String): TimelineMusic? {
    val duration = readMediaDuration(context, uri, false)
    if (duration <= 0L) return null
    return TimelineMusic(
        uriString = uri.toString(),
        name = name,
        durationMs = duration,
        trimEndMs = duration
    )
}

private fun canOpenTimelineUri(context: Context, uriString: String): Boolean {
    val uri = Uri.parse(uriString)
    return runCatching {
        if (uri.scheme == "file") {
            val path = uri.path ?: return@runCatching false
            File(path).isFile
        } else {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        }
    }.getOrDefault(false)
}

private fun readMediaSize(context: Context, uri: Uri): Pair<Int, Int> {
    val retriever = MediaMetadataRetriever()
    return try {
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
        width to height
    } catch (error: Throwable) {
        0 to 0
    } finally {
        runCatching { retriever.release() }
    }
}

private fun readMediaDuration(context: Context, uri: Uri, video: Boolean): Long {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toLongOrNull() ?: 0L
    } catch (error: Throwable) {
        0L
    } finally {
        runCatching { retriever.release() }
    }
}
