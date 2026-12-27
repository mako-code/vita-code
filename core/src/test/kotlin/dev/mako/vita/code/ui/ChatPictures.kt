package dev.mako.vita.code.ui

import androidx.compose.runtime.remember
import dev.mako.vita.code.testing.setTestContent
import dev.mako.vita.code.ui.menu.Menus
import dev.mako.vita.code.ui.menu.LocalMenus
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.protocol.parseMarkdown
import dev.mako.vita.protocol.review.peekFiles
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Draws pictures, code and changes as the chat shows them into VITA_PICTURES, to look at them without a phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatPictures {
    private val folder = System.getenv("VITA_PICTURES")?.let(::File)

    private object Nowhere : Navigator {
        override fun open(route: Route, origin: Rect?, originRadius: Float) = Unit
        override fun back() = Unit
        override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = Unit
        override fun toast(message: String, action: String?, onAction: () -> Unit) = Unit
    }

    private val phone = 1080f / 2400
    private val desk = 16f / 9

    @Composable
    private fun Shots(shapes: List<Float?>, alignment: Alignment.Horizontal = Alignment.Start) = PictureStage(shapes, Modifier.padding(horizontal = 24.dp), alignment = alignment) { index, more, shape ->
        val from = listOf(Color(0xFF2E6F95), Color(0xFF3C8D7E), Color(0xFF7A6BB5), Color(0xFFB0705E))[index % 4]
        Box(Modifier.fillMaxSize().clip(shape).background(Brush.linearGradient(listOf(from, Color(0xFF20242C)))), Alignment.Center) { Text(if (more > 0) "+$more" else "${index + 1}", Vita.type.title, color = Color.White) }
    }

    private fun shoot(name: String, dark: Boolean, font: Float = 1f, content: @Composable () -> Unit) {
        val app = RuntimeEnvironment.getApplication()
        Language.start(app, Prefs(File(app.filesDir, "prefs.json"), CoroutineScope(Dispatchers.Unconfined)))
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        controller.get().setTestContent {
            controller.get().actionBar?.hide()
            VitaTheme(dark) {
                CompositionLocalProvider(LocalNavigator provides Nowhere, LocalMenus provides remember { Menus() }, LocalDensity provides Density(LocalDensity.current.density, font)) {
                    Box(Modifier.fillMaxSize().background(Vita.colors.ground).padding(top = 24.dp)) { Column(verticalArrangement = Arrangement.spacedBy(14.dp)) { content() } }
                }
            }
        }
        val root: View = controller.get().window.decorView
        repeat(60) {
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            if (it % 8 == 0) root.draw(Canvas(Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)))
            Thread.sleep(6)
        }
        val picture = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(picture))
        folder!!.mkdirs()
        File(folder, "chat-$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
        controller.pause().stop().destroy()
    }

    private val code = "```kotlin\n/** Rows, prepared away from the main thread. */\n@Composable\nfun ThreadList(store: ThreadStore) {\n    val rows by store.rows.collectAsState()\n    val limit = 300 // enough for anyone\n" + (1..40).joinToString("\n") { "    Row(\"$it\", rows[$it].title, Modifier.fillMaxWidth())" } + "\n}\n```"
    private val diff = "diff --git a/home/ThreadList.kt b/home/ThreadList.kt\n--- a/home/ThreadList.kt\n+++ b/home/ThreadList.kt\n@@ -1,6 +1,7 @@\n @Composable\n fun ThreadList(store: ThreadStore) {\n-    val rows = threads.map(::toRow) // on every message\n+    val rows by store.rows.collectAsState()\n+    val limit = 300\n     LazyColumn(state = list) {\n         items(rows, key = { it.id }) { Row(it) }\n     }\n"

    private fun all(tail: String, dark: Boolean, font: Float = 1f) {
        shoot("phones$tail", dark, font) { Shots(listOf(phone, phone)); Shots(listOf(phone, phone, phone), Alignment.End) }
        shoot("mixed$tail", dark, font) { Shots(listOf(desk, phone)); Shots(listOf(desk, desk, desk)); Shots(List(9) { if (it % 2 == 0) phone else 1f }) }
        shoot("one$tail", dark, font) { Shots(listOf(phone), Alignment.End); Shots(listOf(desk)) }
        shoot("code$tail", dark, font) { Column(Modifier.padding(horizontal = 24.dp)) { parseMarkdown(code + "\n\n```diff\n- val a = 1\n+ val a = 2\n  val b\n```").forEach { MarkdownBlock(it) } } }
        shoot("diff$tail", dark, font) { Column(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(16.dp)) { val file = peekFiles(diff, "x").single(); DiffCard(file); DiffGlance(file, Modifier.padding(start = 30.dp)); DiffCard(file.copy(lines = List(5) { file.lines }.flatten())) } }
    }

    @Test fun pictures() {
        assumeTrue(folder != null)
        all("", true)
        all("-light", false)
        all("-large", true, 2f)
        RuntimeEnvironment.setQualifiers("de-w320dp-h568dp-xhdpi")
        all("-small", true)
    }
}
