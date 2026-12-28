package dev.mako.vita.code.thread

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import dev.mako.vita.code.data.AssetUrl
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.PictureFiles
import dev.mako.vita.code.data.KnownPictures
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.data.ThreadPhase
import dev.mako.vita.code.data.ThreadRead
import dev.mako.vita.code.ui.PictureLook
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.MediaSize
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.SeenPicture
import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.seenPictures
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Draws what an agent could have photographed. */
internal object Shots {
    private val folder = File(System.getProperty("java.io.tmpdir"), "vita-shots").also { it.mkdirs() }

    private fun file(name: String, width: Int, height: Int, draw: Canvas.(Paint) -> Unit): File = File(folder, "$name-${width}x$height.png").also { file ->
        if (file.exists()) return@also
        val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(picture).draw(Paint(Paint.ANTI_ALIAS_FLAG))
        val unfinished = File.createTempFile("shot", null, folder)
        unfinished.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
        unfinished.renameTo(file)
    }

    /** A page of an app, with a list of [rows], in the colors of [hue]. */
    fun page(name: String, width: Int, height: Int, dark: Boolean, hue: Float, rows: Int = 9): File = file(name, width, height) { paint ->
        val ground = if (dark) Color.HSVToColor(floatArrayOf(hue, 0.12f, 0.1f)) else Color.HSVToColor(floatArrayOf(hue, 0.03f, 0.98f))
        val card = if (dark) Color.HSVToColor(floatArrayOf(hue, 0.14f, 0.19f)) else Color.WHITE
        val ink = if (dark) 0xFFECECEC.toInt() else 0xFF222222.toInt()
        val accent = Color.HSVToColor(floatArrayOf(hue, 0.6f, if (dark) 0.85f else 0.7f))
        drawColor(ground)
        val unit = minOf(width, 1080) / 100f
        fun box(x: Float, y: Float, w: Float, h: Float, color: Int, round: Float = 1.6f) { paint.color = color; drawRoundRect(RectF(x, y, x + w, y + h), unit * round, unit * round, paint) }
        box(unit * 6, unit * 12, unit * 42, unit * 6, ink)
        box(width - unit * 16, unit * 11, unit * 9, unit * 8, accent, 4f)
        val step = unit * 21
        repeat(rows) { row ->
            val y = unit * 28 + row * step
            box(unit * 4, y, width - unit * 8, step - unit * 3, card, 4f)
            box(unit * 8, y + unit * 4, unit * 10, unit * 10, Color.HSVToColor(floatArrayOf((hue + row * 24) % 360, 0.45f, if (dark) 0.7f else 0.85f)), 3f)
            box(unit * 22, y + unit * 5, width * (0.3f + 0.04f * (row * 7 % 5)), unit * 2.6f, ink)
            box(unit * 22, y + unit * 10, width * (0.42f + 0.03f * (row * 5 % 4)), unit * 2f, if (dark) 0xFF7A7A7A.toInt() else 0xFFA0A0A0.toInt())
        }
    }

    fun chart(name: String, hue: Float): File = file(name, 1200, 760) { paint ->
        drawColor(Color.WHITE)
        repeat(12) { at ->
            paint.color = Color.HSVToColor(floatArrayOf(hue, 0.45f, 0.75f))
            val tall = 120f + (at * 37 % 11) * 42f
            drawRoundRect(RectF(90f + at * 88f, 680f - tall, 150f + at * 88f, 680f), 10f, 10f, paint)
        }
    }
}

/**
 * The wall of pictures over a real conversation, and the viewer over the wall.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class GalleryScene {
    internal var made: ThreadStage? = null
    internal fun stage(dark: Boolean = true, font: Float = 1f) = ThreadStage(dark, font).also { made = it }

    /** A test that never ends would hold up every other build on this computer. */
    private val guard = Thread {
        try {
            Thread.sleep(50_000)
        } catch (_: InterruptedException) {
            return@Thread
        }
        val stacks = Thread.getAllStackTraces().filter { (thread, at) -> at.isNotEmpty() && ("Main" in thread.name || thread.name.startsWith("Default") || "SDK" in thread.name) }
            .entries.joinToString("\n\n") { (thread, at) -> "${thread.name} ${thread.state}\n" + at.take(70).joinToString("\n") }
        System.getenv("VITA_PICTURES")?.let { File(it, "hang.txt").writeText(stacks) }
        System.err.println("A scene of the gallery does not end:\n$stacks")
        Runtime.getRuntime().halt(7)
    }.apply { isDaemon = true }

    @Before fun watch() {
        guard.start()
        // Robolectric's decoder sets itself up with the first picture. Two threads that do so at once stop the whole machine for good.
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(Shots.chart("chart", 190f)))
    }

    @After fun close() {
        guard.interrupt()
        made?.end()
    }

    /** Lets the screen go on until [there], for a few seconds at most. */
    internal fun ThreadStage.until(there: (List<String>) -> Boolean) {
        val end = System.currentTimeMillis() + 6_000
        while (!there(words())) if (System.currentTimeMillis() > end) return assertTrue("never came: ${words()}", false) else turn(40)
    }

    internal val phone = MediaSize(1080, 2400)
    internal val wide = MediaSize(1600, 1000)

    internal fun ThreadStage.give(picture: SeenPicture, file: File, size: MediaSize?) = mint(picture.target(host.environmentId).asset!!, AssetUrl("file://${file.absolutePath}", Long.MAX_VALUE, "1", size))

    /** Gives every picture of [script] a file, and [missing] none that can be read. */
    internal fun ThreadStage.photographed(script: Script, threadId: String = "t", missing: Set<String> = emptySet()) {
        val state = script.state()
        val shell = host.connection.shell.value.threads[threadId]
        runBlocking { PictureShelf.of(graph).tell(ThreadRead(host.connection, threadId), shell, state.copy(rows = state.rows.map { it.copy(sourceThreadId = threadId, item = it.item.copy(threadId = threadId)) })) }
        PictureShelf.of(graph).known.value!!.getValue(ThreadKey(host.environmentId, threadId)).pictures.forEachIndexed { at, picture ->
            val size = picture.size ?: phone
            val file = when {
                picture.name in missing -> File("/nowhere/${picture.name}")
                "chart" in picture.name -> Shots.chart("chart", 190f)
                size.height > size.width * 4 -> Shots.page("long", size.width, size.height, false, 210f, 60)
                size.width > size.height -> Shots.page("web-${at % 3}", size.width, size.height, at % 2 == 0, 160f + 40 * (at % 3), 5)
                "step" in picture.name -> Shots.page("step", size.width, size.height, true, 265f)
                else -> Shots.page("app-${at % 4}", size.width, size.height, "dark" in picture.name || at % 3 != 1, 30f + 70 * (at % 4), 6 + at % 4)
            }
            give(picture, file, picture.size)
        }
    }

    internal fun checkout(began: Long = System.currentTimeMillis() - 1_500_000) = Script(began).apply {
        turn("The dialog for a new address is cut off on small phones. Fix it and show me before and after.")
        say("I open the page on a small phone first.")
        looked("/tmp/address-now.png", 1080, 2400)
        say("The last field lies under the button. I make the page scroll and run through all steps again.")
        repeat(10) { looked("/tmp/run/step-${it + 1}.png", 1080, 2400) }
        say("All ten steps pass.\n\n| Before | After |\n| --- | --- |\n| ![](/tmp/before.png) | ![](/tmp/after.png) |", sizes = mapOf("/tmp/before.png" to phone, "/tmp/after.png" to phone))
        done()
        later(300_000)
        turn("And on a large screen?")
        say("There it had room before, and it keeps its width now.\n\n![The page on a laptop](/tmp/laptop.png)", sizes = mapOf("/tmp/laptop.png" to wide))
        looked("/tmp/whole-page.png", 1080, 9000)
        looked("/tmp/orders-dark.png", 1080, 2400)
        done()
    }

    internal fun shells(): Shell {
        val now = System.currentTimeMillis()
        fun thread(id: String, title: String, project: String) = id to ThreadShell(id, project, title, ModelSelection("claude", "claude-opus-5-6"), createdAt = now - 90_000_000)
        return Shell(
            1, mapOf("p" to ProjectShell("p", "Pocket", workspaceRoot = "/work/pocket", createdAt = 1), "q" to ProjectShell("q", "Garden", workspaceRoot = "/work/garden", createdAt = 1)),
            mapOf(thread("t", "Address dialog on small phones", "p"), thread("u", "Weekly report as a chart", "q"), thread("v", "Dark theme for the shop", "p")), live = true,
        )
    }

    internal fun ThreadStage.shop() {
        // Anchor each group to a calendar day. A rolling 25-minute offset puts every picture
        // under Yesterday just after midnight and can even split a chat between days.
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone).atTime(12, 0).atZone(zone)
        // The reply and Gallery should see the same files on the first frame.
        val chat = checkout(today.toInstant().toEpochMilli())
        begin(shells(), chat.state(), ThreadPhase.Live)
        photographed(chat)
        turn(1_200)
        photographed(Script(today.minusHours(1).toInstant().toEpochMilli()).apply { turn("Draw the week"); say("Here it is.\n\n![Orders by day](/tmp/chart.png)", sizes = mapOf("/tmp/chart.png" to MediaSize(1200, 760))); done() }, "u")
        photographed(Script(today.minusDays(1).toInstant().toEpochMilli()).apply {
            turn("Make a dark theme")
            for (page in 1..14) { say("Page $page of the shop in the dark."); looked("/tmp/dark/${listOf("home", "cart", "list", "help", "login")[page % 5]}$page.png", 1080, if (page % 4 == 0) 1500 else 2400) }
            say("The shop is dark now.\n\n![The start page](/tmp/dark-start.png)", sizes = mapOf("/tmp/dark-start.png" to wide)); done()
        }, "v")
    }

    internal fun ThreadStage.chat() {
        over = { PicturesScreen(Route.Pictures(host.environmentId, "t", "Address dialog on small phones")) }
        until { all -> all.any { it.startsWith("laptop.png") } }
        turn(1_200)
    }
}

class GalleryTest : GalleryScene() {
    @Test
    fun `offline chat and its viewer use only this picture's copy until file access changes`() = with(stage()) {
        val demo = Script().apply {
            turn("Show both headers.")
            say("![First](/one/header.png)\n\n![Second](/two/header.png)")
            done()
        }.state()
        begin(shells(), demo, ThreadPhase.Live)
        link(Link.Off)
        val first = demo.seenPictures("t", null).first()
        val file = PictureFiles.copy(graph.context, ThreadKey(host.environmentId, "t"), first.id)
        Shots.page("offline", 420, 260, false, 120f).copyTo(file, overwrite = true)
        until { all -> "Image 1 of 2" in all && all.count { it == "Image unavailable" } == 1 }
        tap("Image 1 of 2")
        until { "Preview" in it }
        permissions(setOf(Scope.OrchestrationRead.wire))
        until { all -> "Preview" !in all && all.any { "can’t read files" in it } }
        goBack()
        until { all -> all.count { it == "Image unavailable" } == 2 }
    }

    @Test
    fun `a chat shows its pictures turn by turn with the words to them`() = with(stage()) {
        shop(); chat()
        val key = ThreadKey(host.environmentId, "t")
        val pictures = PictureShelf.of(graph).known.value!!.getValue(key).pictures
        // Scrolling can cancel off-screen loads. Check this chat's previews while each row is visible.
        fun checkPreviews(vararg names: String) {
            val files = names.associateWith { name ->
                PictureFiles.copy(graph.context, key, pictures.single { it.name == name }.id)
            }
            val saved = waitFor { files.values.all(PictureFiles::hasHeader) }
            assertTrue("Preview sizes in bytes: ${files.mapValues { it.value.length() }}", saved)
        }
        checkPreviews("laptop.png", "whole-page.png", "orders-dark.png")
        shot("chat")
        val words = words()
        assertTrue("$words", words.any { it.startsWith("The page on a laptop") })
        assertTrue("$words", "And on a large screen?" in words)
        scroll(1_500f)
        checkPreviews("before.png", "after.png")
        shot("chat-below")
        assertEquals("ten equal steps lie on one pile: ${words()}", 1, words().count { it.startsWith("10 pictures that look alike") })
        assertTrue("with the words said before them: ${words()}", words().any { it.startsWith("The last field lies under the button.") })
        val copies = PictureFiles.copies(graph.context, host.environmentId).walk().filter { it.extension == "webp" }
        copies.forEach { assertTrue("Preview size: ${it.length()}", it.length() in 12..400_000) }
    }

    @Test
    fun `a picture opens over the wall, says what belongs to it and leads to its place`() = with(stage()) {
        val early = "There is room on the laptop."
        val demo = Script().apply {
            turn("Show the dialog.")
            say("$early\n\n![The page on a laptop](/tmp/laptop.png)", sizes = mapOf("/tmp/laptop.png" to wide))
            ran("npm test")
            say("The dialog passed the tests.")
            done()
        }
        begin(shells(), demo.state(), ThreadPhase.Live)
        photographed(demo)
        until { all -> all.any { it.contains("The dialog passed the tests.") } }
        assertFalse("the picture starts inside a fold", words().any { early in it })
        chat()
        val laptop = words().first { it.startsWith("The page on a laptop") }
        tap(words().first { it.startsWith("laptop.png") }); shot("viewer")
        assertTrue("${words()}", sees("The page on a laptop"))
        assertTrue("${words()}", words().any { it.startsWith("Show in chat · ") })
        assertFalse("nothing earlier is of its size", "Compare" in words())
        tap(words().first { it.startsWith("Show in chat · ") }, wait = 1_800)
        assertTrue("the wall has gone", over == null)
        until { all -> all.any { early in it } }
        assertTrue("$laptop is on screen in the chat: ${words()}", words().any { "The page on a laptop" in it })
        assertTrue("the message is still here: $toasts", toasts.isEmpty())
        assertTrue("no second copy of the chat was opened", opened.none { it is Route.Thread })
    }

    @Test
    fun `before and after lie over each other`() = with(stage()) {
        shop(); chat(); scroll(900f)
        tap(words().first { it.startsWith("after.png") })
        tap("Compare"); shot("compare")
        assertTrue("${words()}", "Line between before and after" in words())
        goBack()
        assertTrue("back leads to the picture first: ${words()}", "Compare" in words() && "Line between before and after" !in words())
    }

    @Test
    fun `all chats stand by day, each with a few rows and the way to the rest`() = with(stage()) {
        shop()
        over = { PicturesScreen(Route.Pictures()) }
        until { "Today" in it }; turn(1_200); shot("all")
        // The chat beneath has some of the same words.
        fun wall() = words().let { it.drop(it.lastIndexOf("Gallery")) }
        assertTrue("${wall()}", wall().indexOf("Today") in 0 until wall().indexOf("Address dialog on small phones"))
        scroll(1_300f)
        assertTrue("${wall()}", "Weekly report as a chart" in wall())
        scroll(2_000f); turn(800); shot("all-below")
        assertTrue("${words()}", words().any { it == "All 15 pictures" })
        tap("All 15 pictures")
        assertEquals("v", (opened.last() as Route.Pictures).threadId)
    }

    @Test
    fun `nothing yet, and a file that is gone`() = with(stage()) {
        show(shells(), Script().apply { turn("Hello"); say("Hi."); done() }.state())
        over = { PicturesScreen(Route.Pictures(host.environmentId, "t", "")) }
        until { "No pictures yet" in it }; shot("none")
        over = { PicturesScreen(Route.Pictures("forgotten", "t", "")) }
        until { "Gallery" in it && "This phone can’t reach the computer this thread is on." in it }
        over = null; turn(200)
        val script = Script().apply { turn("Look"); say("I look at two."); looked("/tmp/one.png", 1080, 2400); looked("/tmp/two.png", 1080, 1500); done() }
        show(shells(), script.state()); photographed(script, missing = setOf("two.png"))
        over = { PicturesScreen(Route.Pictures(host.environmentId, "t", "")) }
        until { all -> all.any { it.startsWith("two.png") } }; turn(1_200); shot("missing")
    }

    @Test
    fun `a picture on a web host is not asked for before a tap, not by paging and not on Home either`() = with(stage()) {
        val script = Script().apply { turn("Look"); say("Two of them.\n\n![From the web](https://pictures.example.org/a.png)\n\n![From here](/tmp/here.png)", sizes = mapOf("/tmp/here.png" to phone)); done() }
        show(shells(), script.state())
        runBlocking { PictureShelf.of(graph).tell(host.session.source, host.shell, script.state()) }
        val known = PictureShelf.of(graph).known.value!!.getValue(ThreadKey(host.environmentId, "t")).pictures
        give(known.last(), Shots.page("here", 1080, 2400, true, 90f), phone)
        over = { PicturesScreen(Route.Pictures(host.environmentId, "t", "")) }
        until { all -> all.any { it.startsWith("here.png") } }; turn(1_000); shot("web")
        assertTrue("${words()}", words().any { "pictures.example.org" in it })
        tap(words().first { it.startsWith("here.png") })
        assertFalse("the viewer has only the one from the computer: ${words()}", words().any { it == "1 of 2" || it == "2 of 2" })
        assertTrue(host.held(known.first()) && !host.held(known.last()))
    }

    @Test
    fun `the card about now and the strip for Home`() = with(stage()) {
        shop()
        // Wait for this reply's image to decode. A negative sees() always waited the full 15 seconds.
        val chat = PictureShelf.of(graph).known.value!!.getValue(ThreadKey(host.environmentId, "t"))
        val ref = chat.pictures.single { it.name == "laptop.png" }.target(host.environmentId).asset!!
        val cache = checkNotNull(SingletonImageLoader.get(graph.context).memoryCache)
        val key = MemoryCache.Key(assetKey(ref, graph.assets.cached(ref)))
        until { cache[key] != null }
        assertFalse("The chat should have the same picture as the strip", "Image unavailable" in words())
        over = { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier) { CardPictures(host.environmentId, "t", androidx.compose.ui.Modifier) } }
        turn(1_500); shot("strip")
        over = null; turn(200)
        host.openNow(null); assertTrue("${words()}", sees("Now")); turn(1_200); shot("now")
        assertTrue("${words()}", words().any { it.startsWith("All ") && it.endsWith(" pictures") })
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-320dpi")
    fun `timestamps leave room for both gallery headings with large text`() = with(stage(dark = false, font = 2f)) {
        shop()
        val title = "Address dialog on small phones"
        over = { PicturesScreen(Route.Pictures()) }
        until { "Today" in it }
        turn(1_200)
        shot("all-320-light-200")
        val chatTitle = places(title).last()
        over = null
        turn(100)
        chat()
        shot("chat-320-light-200")
        val prompt = places("And on a large screen?").last()
        // Even with the project icon and margins, the title should get two thirds of the width.
        val minWidth = root.width * 2f / 3
        assertTrue("Chat title $chatTitle and prompt $prompt on ${root.width}px", minOf(chatTitle.width, prompt.width) >= minWidth)
        if (System.getenv("VITA_PICTURES") != null) {
            tap(words().first { it.startsWith("laptop.png") })
            shot("viewer-320-200")
        }
    }

    @Test
    @Config(qualifiers = "w1000dp-h700dp-land-240dpi")
    fun `a tablet`() {
        assumeTrue(System.getenv("VITA_PICTURES") != null)
        with(stage(dark = false)) { shop(); over = { PicturesScreen(Route.Pictures()) }; until { "Today" in it }; turn(1_200); shot("all-wide-light") }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GalleryRegionTest {
    @Test fun `a tall page only needs the part visible after zooming`() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val file = File(context.cacheDir, "long-page.png")
        val image = Bitmap.createBitmap(480, 4800, Bitmap.Config.ARGB_8888)
        try {
            image.eraseColor(Color.BLUE)
            file.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val room = IntSize(400, 800)
            val bounds = placeIn(room, IntSize(240, 2400))
            val center = seenOf(bounds, room, 8f, Offset.Zero)
            assertEquals(Rect(175f, 350f, 225f, 450f), center)
            val page = MediaTarget(file.name, "image/png", file = file)
            var visited = false
            WholePicture.use(context, page, null) { picture ->
                visited = true
                assertTrue(picture.read(bounds, center, 8f) != null)
                assertEquals(null, picture.read(bounds, Rect.Zero, 8f))
            }
            assertTrue("the local file can still be inspected at full resolution", visited)
            file.delete()
            WholePicture.use(context, page, null) { throw AssertionError("an absent file should leave the preview in place") }
        } finally {
            image.recycle()
            file.delete()
        }
    }

    @Test fun `a preview leaves room for adjacent pages on small heaps`() {
        val mib = 1024L * 1024
        assertEquals(1536, previewEdge(128 * mib))
        assertEquals(2048, previewEdge(256 * mib))
        assertEquals(2560, previewEdge(768 * mib))
    }
}

/** Where the wall puts what, without a screen. */
class WallLayoutTest {
    private val zone = ZoneId.of("UTC")
    private val room = WallRoom(1000, 10, 400)
    private val phone = MediaSize(1080, 2400)
    private fun at(day: Int, minute: Int) = LocalDate.of(2026, 5, day).atStartOfDay(zone).toEpochSecond() * 1_000 + minute * 60_000L
    private fun picture(id: String, at: Long, size: MediaSize? = MediaSize(1080, 2400), moment: String = id, shown: Boolean = false) =
        WallPicture(ThreadKey("mac", "t"), SeenPicture(dev.mako.vita.protocol.PictureSource.File("t", "/tmp/$id.png"), "$id.png", id, at, at, moment, "r", shown = shown, size = size, said = "About $moment"))

    @Test
    fun `a chat that worked on two days stands under both`() {
        val wall = WallLayout({ null }, zone).ofAll(mapOf(ThreadKey("mac", "t") to listOf(picture("a", at(3, 5)), picture("b", at(4, 5)))), room)
        assertEquals(listOf(4, 3), wall.items.filterIsInstance<WallItem.Day>().map { it.day.dayOfMonth })
        assertEquals(2, wall.items.filterIsInstance<WallItem.Chat>().size)
        assertEquals(wall.items.size, wall.items.map { it.key }.toSet().size)
    }

    @Test
    fun `a busy chat keeps to a few rows, and the viewer still goes through all of it`() {
        val many = (1..200).map { picture("p$it", at(3, it), moment = "m$it") }
        val wall = WallLayout({ null }, zone).ofAll(mapOf(ThreadKey("mac", "t") to many), room)
        assertEquals(3, wall.items.count { it is WallItem.Row })
        assertEquals(200, wall.items.filterIsInstance<WallItem.All>().single().count)
        assertEquals(200, wall.pictures.size)
        assertEquals("the newest leads", "p200", wall.items.filterIsInstance<WallItem.Row>().first().tiles.first().top.picture.entry)
    }

    @Test
    fun `a remembered panorama fits its row without resizing other chats or claiming an original size`() {
        val banner = picture("same", at(3, 5), size = null)
        val phone = banner.copy(thread = ThreadKey("other", "t"))
        val layout = WallLayout({ one ->
            if (one.thread == banner.thread) PictureLook(1960, 360, IntArray(24)) else PictureLook(450, 1000, IntArray(24))
        }, zone)
        fun row(one: WallPicture) = layout.ofChat(listOf(one), emptyMap(), room).items.filterIsInstance<WallItem.Row>().single()
        val wide = row(banner)
        assertEquals(room.width, wide.tiles.single().width)
        assertTrue("height of the banner: ${wide.height}", wide.height in 180..320)
        assertEquals("a cached thumbnail is only a hint for the wall", null, wide.tiles.single().top.picture.size)
        layout.seen(wide.tiles.single())
        assertEquals("a different computer can use the same picture id", 243, row(phone).tiles.single().width)
        val actual = MediaSize(1440, 900)
        val fromComputer = phone.copy(picture = phone.picture.copy(size = actual))
        assertEquals("known sizes take precedence over thumbnails", 864, row(fromComputer).tiles.single().width)
        assertEquals("a visible row does not jump", wide.height, row(banner.copy(picture = banner.picture.copy(size = actual))).height)
    }

    @Test
    fun `a child and its parent can reuse the same ids without losing a picture or retrying both`() {
        val chat = picture("same", at(3, 5))
        val child = chat.copy(thread = ThreadKey("mac", "child"))
        val layout = WallLayout({ null }, zone)
        val both = layout.ofChat(listOf(chat, child), emptyMap(), room)
        assertEquals(setOf(chat, child), both.pictures.toSet())
        assertEquals(both.items.size, both.items.map { it.key }.toSet().size)

        fun batch() = listOf(chat, child).flatMap {
            listOf(it.copy(lost = true), picture("different", at(3, 10), moment = "same").copy(thread = it.thread))
        }
        val visible = layout.ofChat(batch(), emptyMap(), room)
        visible.items.filterIsInstance<WallItem.Row>().forEach { layout.seen(it.tiles.single()) }
        layout.again(listOf(child))
        val after = layout.ofChat(batch(), emptyMap(), room)
        assertEquals(listOf(child.thread), after.pictures.filter { it.lost }.map { it.thread })
        assertEquals(chat.thread, after.items.filterIsInstance<WallItem.Lost>().single().pictures.single().thread)
    }

    @Test
    fun `what is on screen keeps its shape when its size is learned`() {
        val layout = WallLayout({ null }, zone)
        val before = listOf(picture("a", at(3, 1), size = null), picture("b", at(3, 2), size = null))
        fun rows(wall: Wall) = wall.items.filterIsInstance<WallItem.Row>().flatMap { it.tiles }.associate { it.top.id.substringBefore(' ') to it.width }
        val first = layout.ofChat(before, emptyMap(), room)
        layout.seen(first.items.filterIsInstance<WallItem.Row>().first().tiles.first())
        val after = rows(layout.ofChat(before.map { it.copy(picture = it.picture.copy(size = MediaSize(1080, 2400))) }, emptyMap(), room))
        assertEquals("b was seen", rows(first)["b"], after["b"])
        assertTrue("a was not reached yet", after.getValue("a") < rows(first).getValue("a"))
    }

    @Test
    fun `what is gone takes no tile, and one line says how many`() {
        val here = listOf(picture("a", at(3, 1)), picture("b", at(3, 2)).copy(lost = true), picture("c", at(3, 3)).copy(lost = true))
        val only = listOf(picture("d", at(4, 1)).copy(lost = true))
        val chat = WallLayout({ null }, zone).ofChat(here, emptyMap(), room)
        assertEquals(listOf("a"), chat.pictures.map { it.picture.entry })
        assertEquals(2, (chat.items.last() as WallItem.Lost).count)
        val nothing = WallLayout({ null }, zone).ofChat(only, emptyMap(), room)
        assertEquals("a turn with nothing left has only its line", listOf("Turn", "Lost"), nothing.items.map { it.javaClass.simpleName })
        val all = WallLayout({ null }, zone).ofAll(mapOf(ThreadKey("mac", "t") to here, ThreadKey("mac", "u") to only), room)
        assertEquals(listOf("t"), all.items.filterIsInstance<WallItem.Chat>().map { it.thread.threadId })
        assertEquals("no day for a chat with nothing left", listOf(3), all.items.filterIsInstance<WallItem.Day>().map { it.day.dayOfMonth })
        assertEquals(2, all.items.filterIsInstance<WallItem.Lost>().single().count)
        assertTrue(WallLayout({ null }, zone).ofAll(mapOf(ThreadKey("mac", "u") to only), room).items.isEmpty())
    }

    @Test
    fun `one that turns out to be gone stays while its neighbours are on screen, and goes elsewhere`() {
        val layout = WallLayout({ null }, zone)
        val before = listOf(picture("a", at(3, 1)), picture("b", at(3, 2)))
        val away = listOf(picture("c", at(1, 1)), picture("d", at(1, 2)))
        fun wall(gone: Set<String>, of: WallLayout = layout) = of.ofAll(mapOf(ThreadKey("mac", "t") to (before + away).map { it.copy(lost = it.picture.entry in gone) }), room)
        val first = wall(emptySet())
        layout.seen(first.items.filterIsInstance<WallItem.Row>().first().tiles.first())
        val after = wall(setOf("a", "c"))
        assertEquals("nothing moves where somebody looks", first.items.takeWhile { it !is WallItem.Row || it.last }.take(3).map { it.key }, after.items.take(3).map { it.key })
        assertEquals(listOf("a", "b", "d"), after.pictures.map { it.picture.entry }.sorted())
        val chat = WallLayout({ null }, zone)
        val shown = chat.ofChat(before, emptyMap(), room)
        chat.seen(shown.items.filterIsInstance<WallItem.Row>().first().tiles.first())
        fun places(wall: Wall) = wall.items.map { item -> item.key to (item as? WallItem.Row)?.let { row -> row.height to row.tiles.map { it.width } } }
        assertEquals("a chat's own wall as well", places(shown), places(chat.ofChat(before.map { it.copy(lost = it.picture.entry == "a") }, emptyMap(), room)))
        assertEquals("the next visit", listOf("b", "d"), wall(setOf("a", "c"), WallLayout({ null }, zone)).pictures.map { it.picture.entry }.sorted())
    }

    @Test
    fun `a picture that was saved as a guess although its size is known is shown again`() {
        fun saved(id: String, size: MediaSize?) = picture(id, at(3, 1), size).picture.copy(guess = true)
        assertEquals(listOf("a"), KnownPictures("t", pictures = listOf(saved("a", phone), saved("none", MediaSize(0, 0)), saved("open", null))).shown.map { it.entry })
    }

    @Test
    fun `it is asked for again after a day`() {
        val known = KnownPictures("t", lost = mapOf("a" to 1_000L))
        assertTrue(known.isLost("a", 1_000L + 23 * 60 * 60_000L))
        assertFalse(known.isLost("a", 1_000L + 24 * 60 * 60_000L))
        assertFalse(known.isLost("b", 1_000L))
    }

    @Test
    fun `opening a picture builds one page even with thousands in the same chat`() {
        val all = (1..5_000).map { picture("p$it", at(1, 0), moment = "m$it") }
        var made = 0
        val pages = WallPages(Wall(emptyList(), all), { error("no web hosts") }) { one, earlier ->
            made++
            one.picture.entry to earlier?.picture?.entry
        }
        assertEquals(5_000, pages.size)
        assertEquals(0, made)
        repeat(5) { assertEquals("p5000" to "p4999", pages[pages.position(all.last())]) }
        assertEquals(1, made)
        assertEquals("p1" to null, pages[0])
        assertEquals(2, made)
    }

    @Test
    fun `the viewer starts on the tapped computer and skips unapproved web hosts`() {
        val one = picture("same", at(1, 0))
        val two = one.copy(thread = ThreadKey("other", "t"))
        val web = one.copy(picture = one.picture.copy(source = dev.mako.vita.protocol.PictureSource.Web("https://example.test/x.png")))
        val pages = WallPages(Wall(emptyList(), listOf(one, web, two)), { false }) { at, _ -> at.thread }
        assertEquals(2, pages.size)
        assertEquals(two.thread, pages[pages.position(two)])
        assertEquals(-1, pages.position(web))
    }

    @Test
    fun `thousands are laid out in the blink of an eye`() {
        val all = (1..5_000).map { picture("p$it", at(1 + it % 28, it % 1_000), size = if (it % 3 == 0) MediaSize(1600, 900) else MediaSize(1080, 2400), moment = "m${it / 3}") }
        WallLayout({ null }, zone).ofChat(all.take(500), emptyMap(), room)
        val began = System.nanoTime()
        val wall = WallLayout({ null }, zone).ofChat(all, emptyMap(), room)
        val ms = (System.nanoTime() - began) / 1_000_000
        assertEquals(5_000, wall.pictures.size)
        assertTrue("$ms ms", ms < 1_500)
    }
}
