package id.mola.galery.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.view.Surface
import android.view.WindowManager
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.exifinterface.media.ExifInterface
import id.mola.galery.model.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.tan

data class PanoramaMetadata(
    val fullWidth: Int,
    val fullHeight: Int,
    val croppedWidth: Int,
    val croppedHeight: Int,
    val croppedLeft: Int,
    val croppedTop: Int,
    val poseHeadingDegrees: Float?
) {
    val horizontalCoverageDegrees: Float =
        360f * croppedWidth.toFloat() / fullWidth.toFloat()
    val verticalCoverageDegrees: Float =
        180f * croppedHeight.toFloat() / fullHeight.toFloat()
    val u0: Float = croppedLeft.toFloat() / fullWidth.toFloat()
    val u1: Float = (croppedLeft + croppedWidth).toFloat() / fullWidth.toFloat()
    val v0: Float = croppedTop.toFloat() / fullHeight.toFloat()
    val v1: Float = (croppedTop + croppedHeight).toFloat() / fullHeight.toFloat()
    val longitudeMinDegrees: Float = (u0 - 0.5f) * 360f
    val longitudeMaxDegrees: Float = (u1 - 0.5f) * 360f
    val latitudeMaxDegrees: Float = 90f - v0 * 180f
    val latitudeMinDegrees: Float = 90f - v1 * 180f
    val centerYawDegrees: Float =
        (longitudeMinDegrees + longitudeMaxDegrees) / 2f
    val centerPitchDegrees: Float =
        (latitudeMinDegrees + latitudeMaxDegrees) / 2f
    val wrapsHorizontally: Boolean = horizontalCoverageDegrees >= 359f
}

fun parsePanoramaMetadata(text: String, imageWidth: Int, imageHeight: Int): PanoramaMetadata? {
    if (!text.contains("GPano", ignoreCase = true) &&
        !text.contains("ProjectionType", ignoreCase = true)
    ) {
        return null
    }
    fun intField(name: String): Int? {
        val attribute = Regex(
            """$name\s*=\s*["'](-?\d+)["']""",
            RegexOption.IGNORE_CASE
        ).find(text)?.groupValues?.getOrNull(1)
        val element = Regex(
            """<$name[^>]*>\s*(-?\d+)\s*</$name>""",
            RegexOption.IGNORE_CASE
        ).find(text)?.groupValues?.getOrNull(1)
        return (attribute ?: element)?.toIntOrNull()
    }
    fun floatField(name: String): Float? {
        val attribute = Regex(
            """$name\s*=\s*["'](-?\d+(?:\.\d+)?)["']""",
            RegexOption.IGNORE_CASE
        ).find(text)?.groupValues?.getOrNull(1)
        val element = Regex(
            """<$name[^>]*>\s*(-?\d+(?:\.\d+)?)\s*</$name>""",
            RegexOption.IGNORE_CASE
        ).find(text)?.groupValues?.getOrNull(1)
        return (attribute ?: element)?.toFloatOrNull()
    }
    val projection = Regex(
        """ProjectionType\s*=\s*["']([^"']+)["']""",
        RegexOption.IGNORE_CASE
    ).find(text)?.groupValues?.getOrNull(1)
        ?: Regex(
            """<[^>]*ProjectionType[^>]*>\s*([^<]+?)\s*</""",
            RegexOption.IGNORE_CASE
        ).find(text)?.groupValues?.getOrNull(1)
    if (projection != null && !projection.contains("equirectangular", ignoreCase = true)) {
        return null
    }
    val fullWidth = intField("FullPanoWidthPixels") ?: return null
    val fullHeight = intField("FullPanoHeightPixels") ?: return null
    if (fullWidth <= 0 || fullHeight <= 0) return null
    val croppedWidth = (intField("CroppedAreaImageWidthPixels") ?: imageWidth)
        .coerceIn(1, fullWidth)
    val croppedHeight = (intField("CroppedAreaImageHeightPixels") ?: imageHeight)
        .coerceIn(1, fullHeight)
    val croppedLeft = (intField("CroppedAreaLeftPixels")
        ?: ((fullWidth - croppedWidth) / 2)).coerceIn(0, fullWidth - croppedWidth)
    val croppedTop = (intField("CroppedAreaTopPixels")
        ?: ((fullHeight - croppedHeight) / 2)).coerceIn(0, fullHeight - croppedHeight)
    val metadata = PanoramaMetadata(
        fullWidth = fullWidth,
        fullHeight = fullHeight,
        croppedWidth = croppedWidth,
        croppedHeight = croppedHeight,
        croppedLeft = croppedLeft,
        croppedTop = croppedTop,
        poseHeadingDegrees = floatField("PoseHeadingDegrees")
    )
    return metadata.takeIf { it.horizontalCoverageDegrees > 100f }
}

suspend fun loadPanoramaMetadata(context: Context, item: MediaItem): PanoramaMetadata? {
    if (item.video) return null
    return withContext(Dispatchers.IO) {
        runCatching {
            val bytes = context.contentResolver.openInputStream(item.uri)?.use { input ->
                val limit = 4 * 1024 * 1024
                val buffer = ByteArray(limit)
                var total = 0
                while (total < limit) {
                    val read = input.read(buffer, total, limit - total)
                    if (read < 0) break
                    total += read
                    if (total > 64 * 1024) {
                        val earlyText = String(buffer, 0, total, Charsets.ISO_8859_1)
                        if (earlyText.contains("FullPanoWidthPixels") &&
                            earlyText.contains("FullPanoHeightPixels")
                        ) {
                            break
                        }
                    }
                }
                buffer.copyOf(total)
            } ?: return@runCatching null
            val text = String(bytes, Charsets.ISO_8859_1)
            parsePanoramaMetadata(text, item.widthPx, item.heightPx)
        }.getOrNull()
    }
}

private class PanoramaViewState(metadata: PanoramaMetadata) {
    @Volatile var yawDegrees: Float = metadata.centerYawDegrees
    @Volatile var pitchDegrees: Float = metadata.centerPitchDegrees
    @Volatile var verticalFovDegrees: Float = 75f
    @Volatile var aspectRatio: Float = 1f
    @Volatile var dragging: Boolean = false

    fun clamp(metadata: PanoramaMetadata) {
        verticalFovDegrees = verticalFovDegrees.coerceIn(35f, 100f)
        val horizontalFov = Math.toDegrees(
            2.0 * atan(
                tan(Math.toRadians(verticalFovDegrees / 2.0)) * aspectRatio
            )
        ).toFloat()
        yawDegrees = if (metadata.wrapsHorizontally) {
            wrapDegrees(yawDegrees)
        } else if (metadata.horizontalCoverageDegrees <= horizontalFov) {
            metadata.centerYawDegrees
        } else {
            yawDegrees.coerceIn(
                metadata.longitudeMinDegrees + horizontalFov / 2f,
                metadata.longitudeMaxDegrees - horizontalFov / 2f
            )
        }
        pitchDegrees = if (metadata.verticalCoverageDegrees <= verticalFovDegrees) {
            metadata.centerPitchDegrees
        } else {
            pitchDegrees.coerceIn(
                metadata.latitudeMinDegrees + verticalFovDegrees / 2f,
                metadata.latitudeMaxDegrees - verticalFovDegrees / 2f
            )
        }
    }
}

private fun wrapDegrees(value: Float): Float {
    var result = value % 360f
    if (result > 180f) result -= 360f
    if (result < -180f) result += 360f
    return result
}

private fun shortestAngleDegrees(value: Float): Float = wrapDegrees(value)

@Composable
fun PanoramaViewer(
    item: MediaItem,
    metadata: PanoramaMetadata,
    active: Boolean,
    onTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val state = remember(item.uri, metadata) { PanoramaViewState(metadata) }
    var bitmap by remember(item.uri) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(item.uri) {
        val loaded = withContext(Dispatchers.IO) {
            loadPanoramaBitmap(context, item)
        }
        bitmap = loaded
    }
    DisposableEffect(item.uri) {
        onDispose {
            bitmap?.let { if (!it.isRecycled) it.recycle() }
        }
    }
    PanoramaSensorEffect(context, metadata, state, active)
    Box(modifier = modifier.fillMaxSize()) {
        AndroidView(
            factory = { viewContext ->
                PanoramaGlView(viewContext, metadata, state).apply {
                    renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
                }
            },
            update = { glView ->
                glView.setBitmap(bitmap)
                if (active) glView.onResume() else glView.onPause()
            },
            modifier = Modifier.fillMaxSize()
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(item.uri, metadata, active) {
                    if (!active) return@pointerInput
                    detectTransformGestures { _, pan, zoom, _ ->
                        state.dragging = true
                        val degreesPerPixel = state.verticalFovDegrees / size.height
                        state.yawDegrees -= pan.x * degreesPerPixel
                        state.pitchDegrees -= pan.y * degreesPerPixel
                        if (zoom != 1f) {
                            state.verticalFovDegrees =
                                (state.verticalFovDegrees / zoom).coerceIn(35f, 100f)
                        }
                        state.clamp(metadata)
                    }
                }
                .pointerInput(item.uri, active) {
                    if (!active) return@pointerInput
                    detectTapGestures(
                        onTap = { onTap() },
                        onPress = {
                            state.dragging = true
                            tryAwaitRelease()
                            state.dragging = false
                        }
                    )
                }
        )
    }
}

@Composable
private fun PanoramaSensorEffect(
    context: Context,
    metadata: PanoramaMetadata,
    state: PanoramaViewState,
    active: Boolean
) {
    DisposableEffect(context, metadata, state, active) {
        if (!active) {
            onDispose { }
        } else {
            val sensorManager =
                context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            val sensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
                ?: sensorManager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            var referenceAzimuth: Float? = null
            var referencePitch: Float? = null
            var baseYaw = state.yawDegrees
            var basePitch = state.pitchDegrees
            var smoothedYaw = state.yawDegrees
            var smoothedPitch = state.pitchDegrees
            val listener = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    val rotationMatrix = FloatArray(9)
                    SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                    val displayRotation = runCatching {
                        val windowManager = context.getSystemService(
                            Context.WINDOW_SERVICE
                        ) as WindowManager
                        @Suppress("DEPRECATION")
                        windowManager.defaultDisplay.rotation
                    }.getOrDefault(Surface.ROTATION_0)
                    val remapped = FloatArray(9)
                    val axes = when (displayRotation) {
                        Surface.ROTATION_90 ->
                            SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
                        Surface.ROTATION_180 ->
                            SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
                        Surface.ROTATION_270 ->
                            SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
                        else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
                    }
                    SensorManager.remapCoordinateSystem(
                        rotationMatrix,
                        axes.first,
                        axes.second,
                        remapped
                    )
                    val orientation = FloatArray(3)
                    SensorManager.getOrientation(remapped, orientation)
                    val azimuth = Math.toDegrees(orientation[0].toDouble()).toFloat()
                    val devicePitch = Math.toDegrees(orientation[1].toDouble()).toFloat()
                    if (state.dragging || referenceAzimuth == null) {
                        referenceAzimuth = azimuth
                        referencePitch = devicePitch
                        baseYaw = state.yawDegrees
                        basePitch = state.pitchDegrees
                        smoothedYaw = state.yawDegrees
                        smoothedPitch = state.pitchDegrees
                        return
                    }
                    val yawOffset = shortestAngleDegrees(
                        azimuth - (referenceAzimuth ?: azimuth)
                    )
                    val pitchOffset = devicePitch - (referencePitch ?: devicePitch)
                    val targetYaw = baseYaw + yawOffset
                    val targetPitch = basePitch - pitchOffset
                    smoothedYaw += shortestAngleDegrees(targetYaw - smoothedYaw) * 0.18f
                    smoothedPitch += (targetPitch - smoothedPitch) * 0.18f
                    state.yawDegrees = smoothedYaw
                    state.pitchDegrees = smoothedPitch
                    state.clamp(metadata)
                    smoothedYaw = state.yawDegrees
                    smoothedPitch = state.pitchDegrees
                }

                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            }
            if (sensorManager != null && sensor != null) {
                sensorManager.registerListener(
                    listener,
                    sensor,
                    SensorManager.SENSOR_DELAY_GAME
                )
            }
            onDispose {
                sensorManager?.unregisterListener(listener)
            }
        }
    }
}

private fun loadPanoramaBitmap(context: Context, item: MediaItem): Bitmap? {
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(item.uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sampleSize = 1
        while (max(bounds.outWidth, bounds.outHeight) / sampleSize > 8192 ||
            (bounds.outWidth / sampleSize).toLong() *
                (bounds.outHeight / sampleSize).toLong() > 20_000_000L
        ) {
            sampleSize *= 2
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = context.contentResolver.openInputStream(item.uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, options)
        } ?: return null
        val orientation = context.contentResolver.openInputStream(item.uri)?.use { input ->
            ExifInterface(input).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        } ?: ExifInterface.ORIENTATION_NORMAL
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return decoded
        }
        val rotated = Bitmap.createBitmap(
            decoded,
            0,
            0,
            decoded.width,
            decoded.height,
            matrix,
            true
        )
        if (rotated != decoded && !decoded.isRecycled) decoded.recycle()
        rotated
    }.getOrNull()
}

private class PanoramaGlView(
    context: Context,
    metadata: PanoramaMetadata,
    state: PanoramaViewState
) : GLSurfaceView(context) {
    private val renderer = PanoramaRenderer(metadata, state)

    init {
        setEGLContextClientVersion(2)
        setRenderer(renderer)
        preserveEGLContextOnPause = true
    }

    fun setBitmap(bitmap: Bitmap?) {
        renderer.bitmap = bitmap
    }

    override fun onDetachedFromWindow() {
        renderer.release()
        super.onDetachedFromWindow()
    }
}

private class PanoramaRenderer(
    private val metadata: PanoramaMetadata,
    private val state: PanoramaViewState
) : GLSurfaceView.Renderer {
    @Volatile var bitmap: Bitmap? = null
    private var uploadedBitmap: Bitmap? = null
    private var program = 0
    private var textureId = 0
    private var positionHandle = -1
    private var yawHandle = -1
    private var pitchHandle = -1
    private var fovHandle = -1
    private var aspectHandle = -1
    private var uvRectHandle = -1
    private var longitudeRangeHandle = -1
    private var latitudeRangeHandle = -1
    private var wrapHandle = -1
    private var textureHandle = -1
    private val positionBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(8 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
            position(0)
        }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        program = createProgram()
        positionHandle = GLES20.glGetAttribLocation(program, "aPosition")
        yawHandle = GLES20.glGetUniformLocation(program, "uYaw")
        pitchHandle = GLES20.glGetUniformLocation(program, "uPitch")
        fovHandle = GLES20.glGetUniformLocation(program, "uFov")
        aspectHandle = GLES20.glGetUniformLocation(program, "uAspect")
        uvRectHandle = GLES20.glGetUniformLocation(program, "uUvRect")
        longitudeRangeHandle = GLES20.glGetUniformLocation(program, "uLongitudeRange")
        latitudeRangeHandle = GLES20.glGetUniformLocation(program, "uLatitudeRange")
        wrapHandle = GLES20.glGetUniformLocation(program, "uWrap")
        textureHandle = GLES20.glGetUniformLocation(program, "uTexture")
        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        textureId = textures[0]
        uploadedBitmap = null
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        state.aspectRatio = if (height > 0) width.toFloat() / height.toFloat() else 1f
        state.clamp(metadata)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val currentBitmap = bitmap
        if (currentBitmap == null || currentBitmap.isRecycled || program == 0) return
        if (uploadedBitmap !== currentBitmap) {
            uploadTexture(currentBitmap)
            uploadedBitmap = currentBitmap
        }
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES20.glUniform1i(textureHandle, 0)
        GLES20.glUniform1f(yawHandle, Math.toRadians(state.yawDegrees.toDouble()).toFloat())
        GLES20.glUniform1f(
            pitchHandle,
            Math.toRadians(state.pitchDegrees.toDouble()).toFloat()
        )
        GLES20.glUniform1f(
            fovHandle,
            Math.toRadians(state.verticalFovDegrees.toDouble()).toFloat()
        )
        GLES20.glUniform1f(aspectHandle, state.aspectRatio)
        GLES20.glUniform4f(
            uvRectHandle,
            metadata.u0,
            metadata.v0,
            metadata.u1,
            metadata.v1
        )
        GLES20.glUniform2f(
            longitudeRangeHandle,
            Math.toRadians(metadata.longitudeMinDegrees.toDouble()).toFloat(),
            Math.toRadians(metadata.longitudeMaxDegrees.toDouble()).toFloat()
        )
        GLES20.glUniform2f(
            latitudeRangeHandle,
            Math.toRadians(metadata.latitudeMinDegrees.toDouble()).toFloat(),
            Math.toRadians(metadata.latitudeMaxDegrees.toDouble()).toFloat()
        )
        GLES20.glUniform1f(wrapHandle, if (metadata.wrapsHorizontally) 1f else 0f)
        GLES20.glEnableVertexAttribArray(positionHandle)
        GLES20.glVertexAttribPointer(positionHandle, 2, GLES20.GL_FLOAT, false, 0, positionBuffer)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(positionHandle)
    }

    private fun uploadTexture(source: Bitmap) {
        val maxTextureSize = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maxTextureSize, 0)
        val limit = maxTextureSize[0].takeIf { it > 0 } ?: 4096
        val scale = min(
            1f,
            min(limit.toFloat() / source.width, limit.toFloat() / source.height)
        )
        val uploadBitmap = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                source,
                max(1, (source.width * scale).roundToInt()),
                max(1, (source.height * scale).roundToInt()),
                true
            )
        } else {
            source
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES20.glTexParameteri(
            GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_MIN_FILTER,
            GLES20.GL_LINEAR
        )
        GLES20.glTexParameteri(
            GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_MAG_FILTER,
            GLES20.GL_LINEAR
        )
        GLES20.glTexParameteri(
            GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_WRAP_S,
            GLES20.GL_CLAMP_TO_EDGE
        )
        GLES20.glTexParameteri(
            GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_WRAP_T,
            GLES20.GL_CLAMP_TO_EDGE
        )
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, uploadBitmap, 0)
        if (uploadBitmap != source && !uploadBitmap.isRecycled) {
            uploadBitmap.recycle()
        }
    }

    private fun createProgram(): Int {
        val vertexShader = compileShader(
            GLES20.GL_VERTEX_SHADER,
            """
            attribute vec2 aPosition;
            varying vec2 vPosition;
            void main() {
                vPosition = aPosition;
                gl_Position = vec4(aPosition, 0.0, 1.0);
            }
            """.trimIndent()
        )
        val fragmentShader = compileShader(
            GLES20.GL_FRAGMENT_SHADER,
            """
            precision mediump float;
            varying vec2 vPosition;
            uniform sampler2D uTexture;
            uniform float uYaw;
            uniform float uPitch;
            uniform float uFov;
            uniform float uAspect;
            uniform vec4 uUvRect;
            uniform vec2 uLongitudeRange;
            uniform vec2 uLatitudeRange;
            uniform float uWrap;
            void main() {
                float tanHalfFov = tan(uFov * 0.5);
                vec3 ray = normalize(vec3(
                    vPosition.x * tanHalfFov * uAspect,
                    vPosition.y * tanHalfFov,
                    -1.0
                ));
                float cosPitch = cos(uPitch);
                float sinPitch = sin(uPitch);
                ray = vec3(
                    ray.x,
                    cosPitch * ray.y - sinPitch * ray.z,
                    sinPitch * ray.y + cosPitch * ray.z
                );
                float cosYaw = cos(uYaw);
                float sinYaw = sin(uYaw);
                ray = vec3(
                    cosYaw * ray.x - sinYaw * ray.z,
                    ray.y,
                    sinYaw * ray.x + cosYaw * ray.z
                );
                float longitude = atan(ray.x, -ray.z);
                float latitude = asin(clamp(ray.y, -1.0, 1.0));
                float u;
                if (uWrap > 0.5) {
                    u = fract(0.5 + longitude / 6.28318530718);
                } else {
                    if (longitude < uLongitudeRange.x || longitude > uLongitudeRange.y ||
                        latitude < uLatitudeRange.x || latitude > uLatitudeRange.y) {
                        gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0);
                        return;
                    }
                    float longitudeFraction =
                        (longitude - uLongitudeRange.x) /
                        (uLongitudeRange.y - uLongitudeRange.x);
                    u = mix(uUvRect.x, uUvRect.z, longitudeFraction);
                }
                float latitudeFraction =
                    (uLatitudeRange.y - latitude) /
                    (uLatitudeRange.y - uLatitudeRange.x);
                float v = mix(uUvRect.y, uUvRect.w, clamp(latitudeFraction, 0.0, 1.0));
                gl_FragColor = texture2D(uTexture, vec2(u, v));
            }
            """.trimIndent()
        )
        val created = GLES20.glCreateProgram()
        GLES20.glAttachShader(created, vertexShader)
        GLES20.glAttachShader(created, fragmentShader)
        GLES20.glLinkProgram(created)
        GLES20.glDeleteShader(vertexShader)
        GLES20.glDeleteShader(fragmentShader)
        return created
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        return shader
    }

    fun release() {
        queueRelease()
    }

    private fun queueRelease() {
        uploadedBitmap = null
    }
}
