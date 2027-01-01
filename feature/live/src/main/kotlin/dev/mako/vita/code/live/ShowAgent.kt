package dev.mako.vita.code.live

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas as BitmapCanvas
import android.graphics.Paint
import android.graphics.Path as BitmapPath
import android.view.PixelCopy
import android.view.SurfaceView
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.DraftFile
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.ContextMaxRecords
import dev.mako.vita.protocol.PageError
import dev.mako.vita.protocol.PickedElement
import dev.mako.vita.protocol.annotationRecord
import dev.mako.vita.protocol.consoleRecord
import dev.mako.vita.protocol.str
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** What somebody saw and wants the agent to see. [pageUrl] is null for a device, which has no address. */
internal class Sight(val picture: Bitmap, val name: String, val pageUrl: String? = null, val element: PickedElement? = null, val errors: List<PageError> = emptyList(), /** Whoever came from the errors wants them in. */ val withErrors: Boolean = false)

/** A line somebody drew, in shares of the picture's width and height. */
internal typealias Drawn = List<Offset>

/** Offers what is on the screen for the next message. Nothing is sent: it goes into the draft of [threadId], or of a new task where there is no chat. */
internal fun Navigator.showAgent(graph: Graph, connection: EnvironmentConnection, threadId: String?, text: Resources, sight: Sight, onAttached: (() -> Unit)? = null) = sheet { close ->
    ShowSheet(sight, newTask = threadId == null) { words, drawn, errors ->
        close()
        graph.scope.launch(Dispatchers.Main) {
            try {
                val key = threadId?.let { Drafts.thread(connection.id, it) } ?: Drafts.task(UUID.randomUUID().toString())
                if (!graph.takeIn(key, sight, words, drawn, errors)) return@launch toast(text.getString(R.string.live_message_full))
                when {
                    threadId == null -> replace(Route.NewThread(connection.id, draftId = key))
                    onAttached != null -> onAttached()
                    else -> back()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                toast(text.getString(R.string.live_show_failed))
            }
        }
    }
}

/** Puts [sight] into the draft [key]. False when the message has no room for it, and then nothing of it stays. */
internal suspend fun Graph.takeIn(key: String, sight: Sight, words: String, drawn: List<Drawn>, errors: Boolean): Boolean {
    val copy = drafts.files.create("png")
    try {
        withContext(Dispatchers.IO) { copy.outputStream().use { if (!marked(sight.picture, sight.element, drawn).compress(Bitmap.CompressFormat.PNG, 100, it)) throw IOException() } }
    } catch (failure: Throwable) {
        copy.delete()
        throw failure
    }
    val draft = drafts.open(key)
    val told = errors && sight.pageUrl != null && sight.errors.isNotEmpty()
    // The picture, and what is said about its page. All of it fits, or none of it goes in.
    val parts = 1 + (if (sight.pageUrl != null) 1 else 0) + (if (told) 1 else 0)
    val file = DraftFile(name = "${sight.name}.png", mimeType = "image/png", sizeBytes = copy.length(), file = copy.name, image = true)
    if (draft.liveRecords().size + parts > ContextMaxRecords || draft.attach(listOf(file)) != 0) {
        copy.delete()
        return false
    }
    if (sight.pageUrl != null) {
        draft.mention(annotationRecord(UUID.randomUUID().toString(), sight.pageUrl, sight.element?.pageTitle, sight.element, drawn.size, file.record["contextId"].str()))
        if (told) draft.mention(consoleRecord(UUID.randomUUID().toString(), sight.pageUrl, sight.errors))
    }
    if (words.isNotBlank()) draft.insert(words.trim())
    draft.focusAsked++
    return true
}

/** The picture with what was pointed at and drawn, never larger than an agent looks at. */
internal fun marked(picture: Bitmap, element: PickedElement?, drawn: List<Drawn>): Bitmap {
    val scale = (LongEdge / max(picture.width, picture.height)).coerceAtMost(1f)
    val width = (picture.width * scale).roundToInt().coerceAtLeast(1)
    val height = (picture.height * scale).roundToInt().coerceAtLeast(1)
    val next = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = BitmapCanvas(next)
    canvas.drawBitmap(picture, null, android.graphics.Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
    val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Marker.toArgb()
        strokeWidth = width * PenShare
    }
    element?.rect?.let { canvas.drawRect(it.left * width, it.top * height, it.right * width, it.bottom * height, pen) }
    drawn.forEach { line ->
        val path = BitmapPath()
        line.forEachIndexed { index, at -> if (index == 0) path.moveTo(at.x * width, at.y * height) else path.lineTo(at.x * width, at.y * height) }
        canvas.drawPath(path, pen)
    }
    return next
}

@Composable
internal fun ShowSheet(sight: Sight, newTask: Boolean, onAdd: (words: String, drawn: List<Drawn>, errors: Boolean) -> Unit) {
    val drawn = remember { mutableStateListOf<Drawn>() }
    var line by remember { mutableStateOf<Drawn>(emptyList()) }
    var words by remember { mutableStateOf("") }
    var errors by remember { mutableStateOf(sight.withErrors) }
    val image = remember(sight) { sight.picture.asImageBitmap() }
    val about = stringResource(R.string.live_show_preview)
    SheetBody(stringResource(R.string.live_show_agent), scrolls = true) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(sight.element?.label ?: stringResource(R.string.live_show_draw), Vita.type.small, Modifier.weight(1f), color = Vita.colors.muted, maxLines = 2)
            if (drawn.isNotEmpty()) IconButton(Icons.Undo, stringResource(R.string.live_show_undo)) { drawn.removeAt(drawn.lastIndex) }
        }
        val most = (LocalConfiguration.current.screenHeightDp * 0.42f).dp
        BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = 16.dp), contentAlignment = Alignment.Center) {
            val share = image.width.toFloat() / image.height
            val wide = minOf(maxWidth, most * share)
            Canvas(
                Modifier.size(wide, wide / share).clip(Shapes.tile).background(Vita.colors.lifted).semantics { contentDescription = about }.pointerInput(sight) {
                    fun at(point: Offset) = Offset((point.x / size.width).coerceIn(0f, 1f), (point.y / size.height).coerceIn(0f, 1f))
                    awaitEachGesture {
                        // The sheet would take the finger for its own, so none of it is left to that.
                        val down = awaitFirstDown()
                        down.consume()
                        line = listOf(at(down.position))
                        while (true) {
                            val change = awaitPointerEvent().changes.find { it.id == down.id } ?: break
                            if (change.changedToUp()) {
                                change.consume()
                                break
                            }
                            change.consume()
                            if (change.position != change.previousPosition) line = line + at(change.position)
                        }
                        // A touch that does not move marks nothing.
                        if (line.size > 1) drawn += line
                        line = emptyList()
                    }
                },
            ) {
                drawImage(image, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
                val pen = Stroke(size.width * PenShare, cap = StrokeCap.Round, join = StrokeJoin.Round)
                sight.element?.rect?.let { drawRect(Marker, Offset(it.left * size.width, it.top * size.height), Size((it.right - it.left) * size.width, (it.bottom - it.top) * size.height), style = pen) }
                (drawn + listOf(line)).filter { it.size > 1 }.forEach { points ->
                    val path = Path()
                    points.forEachIndexed { index, point -> if (index == 0) path.moveTo(point.x * size.width, point.y * size.height) else path.lineTo(point.x * size.width, point.y * size.height) }
                    drawPath(path, Marker, style = pen)
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextBox(words, { words = it }, stringResource(R.string.live_show_change), Modifier.fillMaxWidth(), singleLine = false)
            if (sight.errors.isNotEmpty()) {
                ToggleRow(stringResource(R.string.live_errors_include), errors) { errors = it }
                if (errors) Column(Modifier.fillMaxWidth().background(Vita.colors.ground, Shapes.tile).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    sight.errors.takeLast(3).forEach { Text(it.message, Vita.type.code, color = Vita.colors.rose, maxLines = 3) }
                }
            }
            Box { Button(stringResource(if (newTask) R.string.live_show_new_task else R.string.live_attach_to_message), Modifier.fillMaxWidth()) { onAdd(words, drawn.toList(), errors) } }
        }
    }
}

/** What a web page shows right now, without the bar that lies over it. Null before it has a size. */
internal fun WebView.picture(maxEdge: Int = Int.MAX_VALUE): Bitmap? {
    if (width <= 0 || height <= 0) return null
    val ratio = minOf(1f, maxEdge.toFloat() / maxOf(width, height))
    val picture = Bitmap.createBitmap((width * ratio).toInt().coerceAtLeast(1), (height * ratio).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    val canvas = BitmapCanvas(picture)
    canvas.scale(ratio, ratio)
    canvas.drawColor(android.graphics.Color.WHITE)
    // What is drawn is the whole page, and only the part in sight is wanted.
    canvas.translate(-scrollX.toFloat(), -scrollY.toFloat())
    draw(canvas)
    return picture
}

/** What a video shows right now. It has a surface of its own, so only the system can copy it. */
internal suspend fun SurfaceView.picture(): Bitmap? {
    if (width <= 0 || height <= 0 || !holder.surface.isValid) return null
    val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    return suspendCancellableCoroutine { waiting ->
        try {
            PixelCopy.request(this, picture, { result -> if (waiting.isActive) waiting.resume(picture.takeIf { result == PixelCopy.SUCCESS }) }, Handler(Looper.getMainLooper()))
        } catch (_: IllegalArgumentException) {
            // The surface went between the check and the request.
            waiting.resume(null)
        }
    }
}

/** Stands out from any page, in every look of the app. */
private val Marker = androidx.compose.ui.graphics.Color(0xFFFF3B6B)
private const val PenShare = 0.009f
private const val LongEdge = 2_000f
