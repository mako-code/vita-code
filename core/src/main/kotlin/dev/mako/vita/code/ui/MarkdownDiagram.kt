package dev.mako.vita.code.ui

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.provider.MediaStore
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.mako.vita.code.core.R
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.fencedCode
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A Mermaid fence, drawn once it is complete. A tap opens the drawing for a closer look. */
@Composable
internal fun DiagramBlock(block: MdBlock.Diagram) {
    val colors = Vita.colors
    val context = LocalContext.current
    val density = LocalDensity.current.density
    var source by rememberSaveable { mutableStateOf(false) }
    var viewing by remember { mutableStateOf(false) }
    val drawing by produceState(if (block.closed) MermaidRenderer.kept(block.code, colors, density) else null, block, colors, density) {
        value = if (block.closed) MermaidRenderer.draw(context, block.code, colors, density) else null
    }
    val drawn = drawing as? Drawing.Done
    val problem = (drawing as? Drawing.Failed)?.message
    val menu = rememberCopyMenu("Mermaid", { block.code }, { fencedCode(block.code, "mermaid") })
    Column(Modifier.fillMaxWidth().background(colors.raised, RoundedCornerShape(16.dp))) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Mermaid", Vita.type.small, Modifier.weight(1f).holdFor(menu).padding(vertical = 12.dp), color = colors.muted, maxLines = 1)
            if (drawn != null) QuietButton(if (source) FlowIcon else FileIcons.Code, if (source) say(R.string.core_text_show_diagram) else say(R.string.core_text_show_code)) { source = !source }
            CopyButton(say(R.string.core_text_copy_code)) { block.code }
        }
        if (problem != null) Text(say(R.string.core_text_unable_to_draw_this_diagram, problem), Vita.type.small, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), color = colors.muted)
        if (drawn != null && !source) {
            Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp), contentAlignment = Alignment.Center) {
                Image(
                    drawn.image, null,
                    Modifier.widthIn(max = drawn.width.dp).fillMaxWidth().aspectRatio(drawn.width / drawn.height)
                        .semantics { contentDescription = say(R.string.core_text_diagram) }.press(label = say(R.string.core_text_view_full_screen)) { viewing = true },
                    contentScale = ContentScale.Fit, filterQuality = FilterQuality.Medium,
                )
            }
        } else {
            Box(Modifier.fillMaxWidth().holdFor(menu).horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
                Text(block.code, Vita.type.code)
            }
        }
    }
    if (viewing && drawn != null) DiagramViewer(block.code, drawn) { viewing = false }
}

private const val FlowIcon = Icons.Diagram
private const val SaveIcon = Icons.Save

/** Zooms a drawing with two fingers or a double tap. The picture is drawn again at a higher resolution for it. */
@Composable
private fun DiagramViewer(code: String, first: Drawing.Done, close: () -> Unit) {
    val colors = Vita.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current.density
    val navigator = LocalNavigator.current
    val sharp by produceState(first, code, colors) { (MermaidRenderer.draw(context, code, colors, density * 3) as? Drawing.Done)?.let { value = it } }
    Dialog(close, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val zoom = remember { Animatable(1f) }
        var pan by remember { mutableStateOf(Offset.Zero) }
        Box(
            Modifier.fillMaxSize().background(colors.ground)
                .pointerInput(Unit) {
                    detectTransformGestures { center, move, by, _ ->
                        val next = (zoom.value * by).coerceIn(1f, 8f)
                        val middle = Offset(size.width / 2f, size.height / 2f)
                        val held = (center - middle - pan) / zoom.value
                        val limit = Offset(size.width * (next - 1) / 2 + 1, size.height * (next - 1) / 2 + 1)
                        val moved = center - middle - held * next + move
                        pan = Offset(moved.x.coerceIn(-limit.x, limit.x), moved.y.coerceIn(-limit.y, limit.y))
                        scope.launch { zoom.snapTo(next) }
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = {
                        val target = if (zoom.value > 1.2f) 1f else 2.5f
                        if (target == 1f) pan = Offset.Zero
                        scope.launch { zoom.animateTo(target, Springs.spatial()) }
                    })
                },
        ) {
            Image(
                sharp.image, say(R.string.core_text_diagram),
                Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp).graphicsLayer {
                    scaleX = zoom.value
                    scaleY = zoom.value
                    translationX = pan.x
                    translationY = pan.y
                },
                contentScale = ContentScale.Fit, filterQuality = FilterQuality.High,
            )
            Row(Modifier.fillMaxWidth().safeDrawingPadding().padding(6.dp)) {
                IconButton(Icons.Close, say(R.string.core_text_close), fill = colors.raised, onClick = close)
                Box(Modifier.weight(1f))
                IconButton(SaveIcon, say(R.string.core_text_save_image), fill = colors.raised) {
                    scope.launch {
                        val saved = withContext(Dispatchers.IO) { runCatching { savePicture(context, sharp.bitmap, colors.ground) } }
                        navigator.toast(if (saved.isSuccess) say(R.string.core_text_saved_to_pictures) else say(R.string.core_text_the_image_couldnt_be_saved))
                        if (saved.isSuccess) close()
                    }
                }
            }
        }
    }
}

/** Puts the drawing into the phone's pictures, on the ground it was drawn for. */
private fun savePicture(context: Context, picture: Bitmap, ground: androidx.compose.ui.graphics.Color) {
    val pad = 48
    val page = Bitmap.createBitmap(picture.width + pad * 2, picture.height + pad * 2, Bitmap.Config.ARGB_8888)
    android.graphics.Canvas(page).apply {
        drawColor(android.graphics.Color.argb((ground.alpha * 255).toInt(), (ground.red * 255).toInt(), (ground.green * 255).toInt(), (ground.blue * 255).toInt()))
        drawBitmap(picture, pad.toFloat(), pad.toFloat(), null)
    }
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "Diagram ${System.currentTimeMillis()}.png")
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Vita Code")
    }
    val resolver = context.contentResolver
    val place = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: throw IOException("No place for the picture")
    try {
        val written = resolver.openOutputStream(place)?.use { page.compress(Bitmap.CompressFormat.PNG, 100, it) }
        if (written != true) throw IOException("The picture was not written")
    } catch (error: IOException) {
        resolver.delete(place, null, null)
        throw error
    }
}

/** What became of a diagram. Sizes are in dp. */
internal sealed interface Drawing {
    class Done(val bitmap: Bitmap, val width: Float, val height: Float) : Drawing {
        val image = bitmap.asImageBitmap()
    }

    class Failed(val message: String) : Drawing
}
