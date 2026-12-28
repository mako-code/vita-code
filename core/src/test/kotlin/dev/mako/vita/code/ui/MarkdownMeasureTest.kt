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
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.MdOptions
import dev.mako.vita.protocol.folds
import dev.mako.vita.protocol.parseMarkdown
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer

/** Every block has to answer whatever a parent may ask: with limits, without any, and for its natural size. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MarkdownMeasureTest {
    private val inline = "Some **bold** *words*, `code`, a [link](https://example.org), ![a picture](https://example.org/a.png), \$x^2\$, ~~gone~~ and https://example.org/${"long".repeat(40)}"

    private val blocks = mapOf(
        "words" to inline,
        "nothing but a picture" to "![](https://example.org/a.png)",
        "video" to "![film](https://example.org/a.mp4)",
        "sound" to "![song](https://example.org/a.mp3)",
        "heading" to "# $inline",
        "small heading" to "###### small",
        "code" to "```kotlin\nval a = 1\n\n${"wide ".repeat(80)}\n```",
        "no code" to "```\n```",
        "long code" to "```\n${"line\n".repeat(200)}```",
        "diff" to "```diff\n- a\n+ b\n```",
        "diagram" to "```mermaid\ngraph TD; A-->B\n```",
        "formula" to "\$\$\n\\frac{a}{b}\n\$\$",
        "broken formula" to "\$\$\n\\frac{a\n\$\$",
        "table" to "| a | b |\n|:--|--:|\n| $inline | 2 |\n| ![](https://example.org/b.png) | `x\\|y` |\n| | |",
        "wide table" to "|${" head |".repeat(14)}\n|${"---|".repeat(14)}\n|${" some words in a cell |".repeat(14)}",
        "long table" to "| a |\n|---|\n${"| row |\n".repeat(120)}",
        "rule" to "---",
        "callout" to "> [!WARNING]\n> $inline",
        "section" to "<details open><summary>More</summary>\n\n$inline\n\n</details>",
        "note" to "Words[^1]\n\n[^1]: $inline",
        "right to left" to "مرحبا بالعالم `code` 123",
        "right to left table" to "| مرحبا | ب |\n|---|---|\n| ١ | ٢ |",
    )

    /** What a block can stand in. Each puts something in front of the first line and of all others. */
    private val around = listOf("- " to "  ", "- [x] " to "  ", "1. " to "   ", "12345. " to "       ", "> " to "> ", "> [!NOTE]\n> " to "> ", "[^1]: " to "    ")

    private fun String.inside(place: Pair<String, String>) = lines().mapIndexed { index, line -> (if (index == 0) place.first else place.second) + line }.joinToString("\n")

    private class Ask(val block: MdBlock, val limits: Constraints)

    private var asks by mutableStateOf(emptyList<Ask>())
    private val failures = LinkedHashMap<String, String>()
    private var source = ""
    private var inspected = 0
    private val sides = intArrayOf(0, 1, 40, 720, Constraints.Infinity)
    private val asked = HashSet<Ask>()
    private lateinit var controller: ActivityController<ComponentActivity>

    private object Nowhere : Navigator {
        override fun open(route: Route, origin: Rect?, originRadius: Float) = Unit
        override fun back() = Unit
        override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = Unit
        override fun toast(message: String, action: String?, onAction: () -> Unit) = Unit
    }

    @Before fun open() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val app = RuntimeEnvironment.getApplication()
        Language.start(app, Prefs(File(app.filesDir, "prefs.json"), CoroutineScope(Dispatchers.Unconfined)))
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        controller.get().setTestContent {
            CompositionLocalProvider(LocalNavigator provides Nowhere, LocalMenus provides remember { Menus() }, LocalDensity provides Density(2f, 1.3f)) {
                VitaTheme(true) { asks.forEach { ask -> key(ask) { Probe(ask) } } }
            }
        }
    }

    @After fun close() {
        controller.pause().stop().destroy()
        repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }
    }

    @Test fun `a streaming reply follows the same words around a narrower line break`() {
        val text = "These words arrive together مرحبا بالعالم and wrap."
        val density = Density(1f)
        val measure = TextMeasurer(createFontFamilyResolver(controller.get()), density, LayoutDirection.Ltr)
        fun layout(width: Int) = measure.measure(text, TextStyle(fontSize = 18.sp), constraints = Constraints(maxWidth = width))
        fun mask(arrival: Arrival, layout: TextLayoutResult): Bitmap {
            val image = ImageBitmap(600, 240)
            CanvasDrawScope().draw(density, LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(image), Size(600f, 240f)) {
                with(arrival) { veil(layout, Color.Red) }
            }
            return image.asAndroidBitmap()
        }
        val wide = layout(600)
        val narrow = layout(130)
        assertTrue(narrow.lineCount > wide.lineCount)
        val streaming = Arrival().apply { laidOut(text, live = true) }
        val first = mask(streaming, wide)
        assertTrue(first.sameAs(mask(streaming, wide)))
        streaming.laidOut(text, live = true)
        val wrapped = mask(streaming, narrow)
        assertTrue(!first.sameAs(wrapped))
        val fresh = Arrival().apply { laidOut(text, live = true) }
        assertTrue(wrapped.sameAs(mask(fresh, narrow)))
    }

    @Composable
    private fun Probe(ask: Ask) = Layout({ MarkdownBlock(ask.block) }) { measurables, _ ->
        fun attempt(what: String, act: () -> Int) {
            try {
                val size = act()
                if (size !in 0 until (1 shl 24)) throw AssertionError("$what of $size")
            } catch (error: Throwable) {
                val at = error.stackTrace.firstOrNull { "vita.code" in it.className && "Test" !in it.className }
                failures.putIfAbsent("${ask.block.javaClass.simpleName} in ${ask.block.place.containers.map { it.javaClass.simpleName }}, ${what.substringBefore(" for ").substringBefore(" in ")}: ${"$error".take(160)} at $at", "$what of ${source.take(200)}")
            }
        }
        // The parent hasn't passed its limits to the child yet. These twenty intrinsic
        // queries have the same inputs in all eight layouts. Exercise them once per
        // block, and still measure, place and draw it under every set of constraints.
        if (asked.add(ask) && ask.limits == limits.first() && measurables.isNotEmpty()) {
            inspected++
            for (inner in measurables) for (side in sides) {
                attempt("min width for $side") { inner.minIntrinsicWidth(side) }
                attempt("max width for $side") { inner.maxIntrinsicWidth(side) }
                attempt("min height for $side") { inner.minIntrinsicHeight(side) }
                attempt("max height for $side") { inner.maxIntrinsicHeight(side) }
            }
        }
        val placed = measurables.mapNotNull { inner ->
            var result: Placeable? = null
            attempt("size in ${ask.limits}") {
                val place = inner.measure(ask.limits)
                result = place
                maxOf(place.width, place.height)
            }
            result
        }
        layout(720, 1600) { placed.forEach { it.place(0, 0) } }
    }

    private val limits = listOf(
        Constraints(), Constraints(maxWidth = 720), Constraints(maxHeight = 400), Constraints(maxWidth = 60), Constraints(maxWidth = 0), Constraints(maxWidth = 720, maxHeight = 30),
        Constraints.fixedWidth(720), Constraints.fixed(300, 200),
    )

    private fun roots(view: View): List<RootForTest> =
        (if (view is RootForTest) listOf(view) else emptyList()) + if (view is ViewGroup) (0 until view.childCount).flatMap { roots(view.getChildAt(it)) } else emptyList()

    private val picture = Bitmap.createBitmap(400, 800, Bitmap.Config.ARGB_8888)

    private fun measure(text: String, options: MdOptions = MdOptions()) {
        source = text
        val parsed = parseMarkdown(text, options)
        parsed.flatMap { it.folds }.distinct().forEach { if (!MarkdownFolds.isOpen(it)) MarkdownFolds.toggle(it) }
        for (some in parsed.flatMap { block -> limits.map { Ask(block, it) } }.chunked(64)) {
            asks = some
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(32))
            val window = controller.get().window.decorView
            roots(window).forEach { it.measureAndLayoutForTest() }
            window.draw(Canvas(picture))
            assertEquals("all were asked: $text", some.toSet(), asked)
            asked.clear()
        }
    }

    private fun allAnswered(atLeast: Int) {
        assertEquals(failures.entries.joinToString("\n\n") { "${it.key}\n  in: ${it.value}" }, 0, failures.size)
        assertTrue("only $inspected blocks had intrinsic measurements", inspected >= atLeast)
    }

    @Test fun `every block by itself`() {
        blocks.values.forEach { measure(it) }
        allAnswered(20)
    }

    @Test fun `every block in lists, quotes, callouts and notes`() {
        for (place in around) blocks.values.forEach { measure(if (place.first.startsWith("[^")) "Words[^1]\n\n" + it.inside(place) else it.inside(place)) }
        allAnswered(100)
    }

    @Test fun `every block in places within places`() {
        for (outer in around.take(6)) for (inner in around.take(6)) for (name in listOf("words", "code", "table", "formula", "diagram", "rule", "section", "nothing but a picture", "right to left")) {
            measure(blocks.getValue(name).inside(inner).inside(outer))
        }
        measure("- ".repeat(30) + "deep")
        measure("> ".repeat(30) + "deep")
        allAnswered(270)
    }

    @Test fun `text that people typed`() {
        blocks.values.forEach { measure(it, MdOptions.Typed) }
        allAnswered(20)
    }

    /** The texts the original project tests its own Markdown with. They are not part of this repository. */
    @Test fun `the samples of the original`() {
        val reference = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "reference/t3code-upstream") }.firstOrNull { it.isDirectory }
        assumeTrue(reference != null)
        val written = File(reference, "docs").walk().filter { it.extension == "md" }.map { it.readText() }.toList()
        val literal = Regex("""`((?:[^`\\]|\\.)*)`|"((?:[^"\\\n]|\\.)*)"""")
        val tested = File(reference, "packages/shared/src").listFiles().orEmpty().filter { "arkdown" in it.name && it.name.endsWith(".test.ts") }.sorted()
            .flatMap { file -> literal.findAll(file.readText()).map { (it.groupValues[1] + it.groupValues[2]).replace("\\n", "\n").replace("\\`", "`").replace("\\\\", "\\") } }
            .filter { it.length > 3 }.distinct()
        println("${written.size} pages and ${tested.size} samples")
        assertTrue(written.isNotEmpty() && tested.size > 100)
        (written + tested).forEach { measure(it) }
        allAnswered(100)
    }
}
