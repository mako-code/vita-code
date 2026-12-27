package dev.mako.vita.code.composer

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Ticking
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.OnPicture
import dev.mako.vita.code.ui.theme.Vita
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

private const val HoldMs = 400L

private fun stamp() = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())

/** A viewfinder and one button. A tap takes a picture, holding it films. */
@Composable
internal fun CameraScreen(video: Boolean, limit: Long?, onCapture: (File, String, String) -> Unit, onClose: () -> Unit) {
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val context = LocalContext.current
        var allowed by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
        var refused by remember { mutableStateOf(false) }
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it; refused = !it }
        LaunchedEffect(Unit) { if (!allowed) ask.launch(Manifest.permission.CAMERA) }
        // Back from Android's settings.
        LifecycleResumeEffect(Unit) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) allowed = true
            onPauseOrDispose { }
        }
        Box(Modifier.fillMaxSize().background(OnPicture.ground)) {
            when {
                allowed -> Viewfinder(video, limit, onCapture, onClose)
                refused -> CameraRefused(Modifier.align(Alignment.Center), { ask.launch(Manifest.permission.CAMERA) }, onClose)
            }
        }
    }
}

@Composable
internal fun CameraRefused(modifier: Modifier, retry: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    Column(modifier.statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.composer_vita_code_cant_use_the_camera), Vita.type.title.copy(textAlign = TextAlign.Center), color = OnPicture.ink)
        // After the first no Android asks once more. Only then its settings are the one way left.
        if (LocalActivity.current?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == true) {
            Button(stringResource(R.string.composer_try_again), onClick = retry)
        } else {
            Text(stringResource(R.string.composer_allow_it_in_androids_settings_to_take), Vita.type.body.copy(textAlign = TextAlign.Center), color = OnPicture.muted)
            Button(stringResource(R.string.composer_open_settings)) { openAppSettings(context) }
        }
        Button(stringResource(R.string.composer_close), tone = Tone.Quiet, onClick = onClose)
    }
}

@SuppressLint("MissingPermission")
@Composable
private fun Viewfinder(video: Boolean, limit: Long?, onCapture: (File, String, String) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val graph = LocalGraph.current
    val view = LocalView.current
    val owner = LocalLifecycleOwner.current
    val executor = remember { ContextCompat.getMainExecutor(context) }
    val finder = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    val photo = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build() }
    val film = remember {
        VideoCapture.withOutput(Recorder.Builder().setQualitySelector(QualitySelector.from(Quality.HD, FallbackStrategy.lowerQualityOrHigherThan(Quality.HD))).build())
    }
    var front by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var ready by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf<Recording?>(null) }
    var since by remember { mutableStateOf<Long?>(null) }
    var discard by remember { mutableStateOf(false) }
    val capture by rememberUpdatedState(onCapture)
    val microphone = rememberMicrophoneAccess { message, _, _ -> problem = message }

    LaunchedEffect(front) {
        ready = false
        try {
            val provider = withTimeout(15_000) { ProcessCameraProvider.awaitInstance(context) }
            val back = provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
            val selector = if (front || !back) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            val preview = Preview.Builder().build().also { it.surfaceProvider = finder.surfaceProvider }
            val group = UseCaseGroup.Builder().addUseCase(preview).addUseCase(photo).apply {
                if (video) addUseCase(film)
                // The picture shows what the viewfinder showed, not the wider frame behind it.
                finder.viewPort?.let(::setViewPort)
            }.build()
            provider.unbindAll()
            provider.bindToLifecycle(owner, selector, group)
            ready = true
        } catch (_: TimeoutCancellationException) {
            problem = Language.resources.getString(R.string.composer_the_camera_did_not_open)
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            problem = Language.resources.getString(R.string.composer_the_camera_did_not_open)
        }
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                discard = true
                recording?.stop()
                onClose()
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            discard = true
            recording?.stop()
            ProcessCameraProvider.getInstance(context).let { future -> future.addListener({ runCatching { future.get().unbindAll() } }, executor) }
        }
    }

    fun shoot() {
        if (!ready) return
        val copy = graph.drafts.files.create("jpg")
        Haptics.commit(view)
        photo.takePicture(
            ImageCapture.OutputFileOptions.Builder(copy).build(), executor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) = capture(copy, "photo-${stamp()}.jpg", "image/jpeg")
                override fun onError(error: ImageCaptureException) {
                    copy.delete()
                    problem = Language.resources.getString(R.string.composer_that_picture_was_not_saved_try_again)
                }
            },
        )
    }

    fun startFilm() {
        if (!video || !ready || recording != null) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            // Android's question interrupts the hold, so filming starts with the next one.
            microphone {}
            return
        }
        val copy = graph.drafts.files.create("mp4")
        val options = FileOutputOptions.Builder(copy).setFileSizeLimit((limit ?: (50L * 1024 * 1024)) * 95 / 100).build()
        discard = false
        recording = film.output.prepareRecording(context, options).withAudioEnabled().start(executor) { event ->
            when (event) {
                is VideoRecordEvent.Start -> {
                    since = System.currentTimeMillis()
                    Haptics.begin(view)
                }
                is VideoRecordEvent.Finalize -> {
                    Haptics.finish(view)
                    recording = null
                    since = null
                    val whole = !event.hasError() || event.error == VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED
                    if (whole && !discard) capture(copy, "video-${stamp()}.mp4", "video/mp4")
                    else {
                        copy.delete()
                        if (!discard) problem = Language.resources.getString(R.string.composer_that_video_was_not_saved_try_again)
                    }
                }
            }
        }
    }

    AndroidView({ finder }, Modifier.fillMaxSize())
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(), verticalArrangement = Arrangement.SpaceBetween) {
        Row(Modifier.fillMaxWidth().padding(6.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            IconButton(Icons.Close, stringResource(R.string.composer_close_camera), tint = OnPicture.ink, onClick = onClose)
            since?.let { Ticking(it, OnPicture.ink) }
            IconButton(ComposerIcons.Flip, stringResource(R.string.composer_switch_camera), tint = if (recording == null) OnPicture.ink else Color.Transparent) { if (recording == null) front = !front }
        }
        Column(Modifier.fillMaxWidth().padding(bottom = 28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            problem?.let { Text(it, Vita.type.label, color = OnPicture.ink) }
            Shutter(recording != null, video, { shoot() }, { startFilm() }) { recording?.stop() }
            if (video && recording == null && problem == null) Text(stringResource(R.string.composer_hold_to_film), Vita.type.small, color = OnPicture.muted)
        }
    }
}

/** A white disc that shrinks into a red square while it films. */
@Composable
private fun Shutter(filming: Boolean, video: Boolean, onTap: () -> Unit, onHold: () -> Unit, onRelease: () -> Unit) {
    val on by animateFloatAsState(if (filming) 1f else 0f, Springs.bouncy(), label = "shutter")
    val red = Color(0xFFFF453A)
    val tap by rememberUpdatedState(onTap)
    val hold by rememberUpdatedState(onHold)
    val release by rememberUpdatedState(onRelease)
    Spacer(
        Modifier.size(84.dp)
            .semantics {
                contentDescription = if (filming) Language.resources.getString(R.string.composer_stop_filming) else Language.resources.getString(R.string.composer_take_a_picture)
                onClick { if (filming) release() else tap(); true }
                if (video) customActions = listOf(CustomAccessibilityAction(if (filming) Language.resources.getString(R.string.composer_stop_recording_video) else Language.resources.getString(R.string.composer_record_video)) { if (filming) release() else hold(); true })
            }
            .pointerInput(video) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    var inside = true
                    val quick = withTimeoutOrNull(HoldMs) {
                        while (true) {
                            val event = awaitPointerEvent().changes.first { it.id == down.id }
                            // One that comes used was taken by Android for a gesture of its own.
                            inside = !event.isConsumed && event.position.x in 0f..size.width.toFloat() && event.position.y in 0f..size.height.toFloat()
                            if (!event.pressed || !inside) return@withTimeoutOrNull true
                        }
                        @Suppress("UNREACHABLE_CODE") true
                    }
                    if (quick != null) {
                        if (inside) tap()
                        return@awaitEachGesture
                    }
                    hold()
                    while (awaitPointerEvent().changes.any { it.pressed }) Unit
                    release()
                }
            }
            .drawBehind {
                drawCircle(OnPicture.ink, size.minDimension / 2 - 2.dp.toPx(), style = Stroke(4.dp.toPx()))
                val t = on.coerceIn(0f, 1.2f)
                val side = lerp(66.dp.toPx(), 34.dp.toPx(), t)
                drawRoundRect(
                    androidx.compose.ui.graphics.lerp(OnPicture.ink, red, t.coerceIn(0f, 1f)), Offset((size.width - side) / 2, (size.height - side) / 2), Size(side, side),
                    CornerRadius(lerp(side / 2, 9.dp.toPx(), t.coerceIn(0f, 1f))),
                )
            },
    )
}
