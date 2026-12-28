package dev.mako.vita.code

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.compose.ui.geometry.Offset
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.pref
import dev.mako.vita.code.first.film.FilmPrefs
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.opening.Opening
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import dev.mako.vita.code.ui.theme.Tint
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WavePrefs
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.WaveSettings
import java.time.Instant
import kotlin.math.abs
import kotlin.math.hypot
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private fun Drawable.drawn(size: Int): Bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { setBounds(0, 0, size, size); draw(Canvas(it)) }

/** What a launcher, the status bar and the splash screen get, as Android draws it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MarkIconTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    @Test fun `no mask of a launcher cuts the mark`() {
        val icon = context.getDrawable(R.mipmap.ic_launcher) as AdaptiveIconDrawable
        val size = 1_080
        for ((name, layer) in listOf("colored" to icon.foreground, "themed" to icon.monochrome!!)) {
            val picture = layer.drawn(size)
            var far = 0.0
            for (y in 0 until size step 2) for (x in 0 until size step 2) if (Color.alpha(picture.getPixel(x, y)) > 8) far = maxOf(far, hypot(x - size / 2.0, y - size / 2.0))
            // Android promises a circle of 66 on an icon of 108, whatever the mask.
            assertTrue("$name reaches ${far / 10} from the middle", far / 10 in 20.0..33.0)
        }
    }

    @Test fun `the small sign keeps its gap on a plain screen`() {
        val sign = context.getDrawable(R.drawable.ic_notice)!!.drawn(24)
        // Through the upper half, where both threads stand side by side: light, dark, light, and dark before the stream.
        val row = (0 until 24).map { Color.alpha(sign.getPixel(it, 7)) }
        val runs = row.map { if (it > 170) 2 else if (it < 70) 0 else 1 }.filter { it != 1 }.fold(listOf<Int>()) { all, now -> if (all.lastOrNull() == now) all else all + now }
        assertEquals("$row", listOf(0, 2, 0, 2, 0, 2), runs.dropLastWhile { it == 0 })
    }

    @Test fun `the splash screen shows the mark on both grounds`() {
        for ((theme, ground) in listOf(R.style.Theme_Vita_Light to Color.WHITE, R.style.Theme_Vita_Dark to 0xFF181818.toInt())) {
            val look = context.resources.newTheme().apply { applyStyle(theme, true) }
            val all = look.obtainStyledAttributes(intArrayOf(android.R.attr.windowSplashScreenBackground, android.R.attr.windowSplashScreenAnimatedIcon))
            assertEquals(ground, all.getColor(0, 0))
            val picture = all.getDrawable(1)!!.drawn(216)
            val seen = (0 until 216 * 216).map { picture.getPixel(it % 216, it / 216) }.filter { Color.alpha(it) == 255 }
            assertTrue(seen.size > 1_000)
            fun light(color: Int) = Color.luminance(color) + 0.05f
            // The dark end of its first thread is the faintest part.
            assertTrue("it stands out", seen.minOf { maxOf(light(it), light(ground)) / minOf(light(it), light(ground)) } > 3f)
            all.recycle()
        }
    }
}

/** How the app opens. Each has a process of its own, since Compose draws once per process. */
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class OpeningStand {
    protected fun atHome(link: String? = null, mode: ThemeMode = ThemeMode.Dark, set: (VitaApp) -> Unit = {}, talk: (StandInMac) -> Unit = {}, test: Phone.() -> Unit) = workday().use { mac ->
        talk(mac)
        (RuntimeEnvironment.getApplication() as VitaApp).let { it.graph.prefs[AppearancePrefs.mode] = mode; set(it) }
        with(Phone()) {
            join(mac); until("Home") { sees("rm -rf build dist") }
            opened(link?.replace("MAC", mac.id))
            // A clock above and a line for the thumb below.
            keyboard(0)
            test()
            end()
        }
    }

    /** What Android lays over the window: the ground of the theme and the mark in the middle, where its documentation puts it. */
    protected fun Phone.cover(dark: Boolean = graph.prefs[AppearancePrefs.mode] == ThemeMode.Dark): View = FrameLayout(activity).apply {
        setBackgroundColor(if (dark) 0xFF181818.toInt() else Color.WHITE)
        val icon = (288 * resources.displayMetrics.density).toInt()
        addView(ImageView(activity).apply { tag = MainActivity.Mark; setImageDrawable(activity.getDrawable(if (dark) R.drawable.ic_mark else R.drawable.ic_mark_ink)) }, FrameLayout.LayoutParams(icon, icon, Gravity.CENTER))
        (activity.window.decorView as ViewGroup).addView(this, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    /** Android hands it over, as it does once the app has drawn. */
    protected fun Phone.handOver(cover: View, gone: () -> Unit = {}) {
        frame(16)
        activity.splash!!.over(cover) { (cover.parent as ViewGroup).removeView(cover); gone() }
    }

    /** How many places of the window have the light green of the mark, in the box where it stands. */
    protected fun Phone.mark(): Int {
        val seen = seen()
        val dp = seen.width / 411f
        var all = 0
        for (y in (seen.height / 2 - 60 * dp).toInt() until (seen.height / 2 + 60 * dp).toInt() step 3) for (x in (seen.width / 2 - 70 * dp).toInt() until (seen.width / 2 + 70 * dp).toInt() step 3)
            seen.getPixel(x, y).let { if (Color.green(it) - Color.red(it) > 90 && Color.green(it) > 160) all++ }
        seen.recycle()
        return all
    }
}

/** The mark of the splash screen and the first picture of the opening are the same, wherever and in whatever look the app opens. */
abstract class OpeningBegins(private val mode: ThemeMode, private val set: (VitaApp) -> Unit = {}) : OpeningStand() {
    @Test fun `it begins as the picture that Android shows`() = atHome(mode = mode, set = set) {
        val cover = cover()
        until("Home beneath it") { sees("rm -rf build dist") }
        val opening = activity.opening!!
        opening.clocked = false
        handOver(cover)
        // Words can be seen a few pictures before the page says that it stands, and the mark waits for that.
        until("it is on its way") { opening.runs || opening.past }
        assertTrue("it is on its way", opening.runs)
        repeat(3) { frame(4) }
        val splash = seen()
        opening.put(Opening.Stands); frame(4)
        assertEquals("nothing of the splash screen is left", null, cover.parent)
        val first = seen()
        var off = 0
        var ink = 0
        val ground = splash.getPixel(4, splash.height / 2)
        for (y in 0 until splash.height) for (x in 0 until splash.width) {
            val p = splash.getPixel(x, y); val q = first.getPixel(x, y)
            val apart = maxOf(abs(Color.red(p) - Color.red(q)), abs(Color.green(p) - Color.green(q)), abs(Color.blue(p) - Color.blue(q)))
            if (p != ground) ink++
            if (apart > 24) off++
        }
        println("~~ ${splash.width} x ${splash.height}: $off of $ink pixels of the mark differ by more than 24 of 255")
        // Only at the edges, which the two smooth in their own way.
        assertTrue("$off of $ink pixels are not the same", ink > 1_000 && off < ink * 0.02)
    }
}

@RunWith(RobolectricTestRunner::class) class OpeningBeginsDark : OpeningBegins(ThemeMode.Dark)
@RunWith(RobolectricTestRunner::class) @Config(sdk = [33], qualifiers = "w360dp-h640dp-xhdpi") class OpeningBeginsLight : OpeningBegins(ThemeMode.Light)
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-mdpi") class OpeningBeginsWide : OpeningBegins(ThemeMode.Dark, { it.graph.prefs[AppearancePrefs.darkTint] = Tint.Dusk; it.graph.prefs[WavePrefs.waves] = WaveSettings(WaveChoice(WaveSet.Nebula, height = 20, ribbon = 20)) })
@RunWith(RobolectricTestRunner::class) @Config(sdk = [35], qualifiers = "w448dp-h997dp-480dpi") class OpeningBeginsTall : OpeningBegins(ThemeMode.Light, { it.graph.prefs[AppearancePrefs.lightTint] = Tint.Moss })

/** It ends as the wave of the page, at the same moment of its way, and that comes with no change that anybody could see. */
abstract class OpeningEnds(private val mode: ThemeMode) : OpeningStand() {
    @Test fun `it ends as the wave of Home`() = atHome(mode = mode) {
        val cover = cover()
        until("Home beneath it") { sees("rm -rf build dist") }; turn(400)
        handOver(cover)
        val opening = activity.opening!!
        opening.clocked = false
        val high = (activity.window.decorView.height * 0.11f).toInt()
        // How much there is of what is not the ground above the headline, where the wave of Home lies.
        fun light(): Double { val now = seen(); var sum = 0L; for (y in 0 until high step 2) for (x in 0 until now.width step 2) now.getPixel(x, y).let { sum += if (mode == ThemeMode.Dark) Color.green(it) - 24 else 255 - Color.red(it) }; now.recycle(); return sum / (high * activity.window.decorView.width / 4.0) }
        val told = ArrayList<Double>()
        // From when it lies there until after the page has taken it over, with a wave that hardly moves meanwhile.
        for (n in 0..60) { opening.put(Opening.Stands + 0.6f + n * 0.0031f); frame(1); told += light() }
        assertFalse(opening.runs)
        println("~~ $mode: light of the wave %.2f to %.2f, at most %.2f more or less from one picture to the next".format(told.min(), told.max(), told.zipWithNext { a, b -> abs(a - b) }.max()))
        assertTrue("there is a wave all the time: $told", told.min() > told.last() * 0.88 && told.max() < told.last() * 1.12)
        assertTrue("no picture is suddenly brighter or darker: $told", told.zipWithNext { a, b -> abs(a - b) }.max() < told.last() * 0.04)
    }
}

@RunWith(RobolectricTestRunner::class) class OpeningEndsDark : OpeningEnds(ThemeMode.Dark)
@RunWith(RobolectricTestRunner::class) class OpeningEndsLight : OpeningEnds(ThemeMode.Light)

@RunWith(RobolectricTestRunner::class)
class OpeningTouchTest : OpeningStand() {
    @Test fun `Home can be used from the first picture on, and nobody has to see it to its end`() = atHome {
        val cover = cover()
        until("Home beneath it") { sees("rm -rf build dist") }; turn(300)
        handOver(cover)
        repeat(4) { frame(16) }
        val opening = activity.opening!!
        assertTrue("it has only begun: ${opening.at}", opening.runs && opening.at < 0.2f)
        assertTrue("all of Home can be heard: ${spoken()}", hears("Clean up the build folder"))
        // The second request first unfolds in place. Tap the expanded request to open its chat.
        val row = stops().first { "Clean up the build folder" in it.says() }.boundsInRoot.center
        val now = SystemClock.uptimeMillis()
        for (what in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) { MotionEvent.obtain(now, SystemClock.uptimeMillis(), what, row.x, row.y, 0).let { activity.dispatchTouchEvent(it); it.recycle() }; frame(16) }
        assertTrue("the chat opens: ${workspace.front}", workspace.front is Route.Thread)
        assertTrue("while it is still on its way: ${opening.at}", opening.runs)
        repeat(14) { frame(16) }
        assertFalse("and it does not go on over the chat", opening.runs)
    }
}

/** Whoever opens the app wants to read. From when on that is possible is written here, so that it does not grow again. */
@RunWith(RobolectricTestRunner::class)
class OpeningReadTest : OpeningStand() {
    @Test fun `the words of Home can soon be read, and none before the wave has gone by`() = atHome {
        val cover = cover()
        until("Home beneath it") { sees("rm -rf build dist") }; turn(400)
        handOver(cover)
        val opening = activity.opening!!
        opening.clocked = false
        until("it begins", 6_000) { opening.runs }
        val words = listOf("Clean up the build folder", "rm -rf build dist && npm run build", "Move payments to the new API", "One agent working\n2 threads need you").associateWith { places(it).first() }
        /** How bright the brightest points of some words are, which is their own ink as soon as nothing covers them. */
        fun strength(picture: Bitmap): Map<String, Float> = words.mapValues { (_, at) ->
            (at.top.toInt() until at.bottom.toInt() step 2).flatMap { y -> (at.left.toInt() until at.right.toInt() step 2).map { x -> Color.luminance(picture.getPixel(x, y)) } }.sortedDescending().take(40).average().toFloat()
        }
        val steps = (0..150).map { it / 120f }
        val seen = steps.map { opening.put(it); frame(1); seen().let { picture -> strength(picture).also { picture.recycle() } } }
        assertFalse(opening.runs)
        val whole = seen.last()
        val since = words.keys.associateWith { word -> steps[seen.indexOfLast { it.getValue(word) < whole.getValue(word) * 0.94f } + 1] }
        println("~~ at full strength since the mark was handed over, in seconds: ${since.values.map { "%.3f".format(it) }}")
        since.forEach { (word, at) -> assertTrue("$word at $at", at <= if (word.startsWith("One")) 0.67f else 0.46f) }
        // From below: what lies lower is never later than what lies above it.
        val order = listOf("Move payments to the new API", "rm -rf build dist && npm run build", "Clean up the build folder", "One agent working\n2 threads need you").map(since::getValue)
        assertEquals("$since", order.sorted(), order)
    }
}

/** Android calls the app displayed once it has drawn at all. Whatever takes long comes after that, behind the mark. */
@RunWith(RobolectricTestRunner::class)
class OpeningFirstPictureTest : OpeningStand() {
    @Test fun `the first picture holds nothing of the page, and the next one does`() = workday().use { mac ->
        with(Phone()) {
            join(mac); until("Home") { sees("rm -rf build dist") }; turn(600)
            // Everything is at hand, as after the quickest start there can be.
            opened()
            var pictures = 0
            assertEquals("nothing yet", emptyList<String>(), words())
            while (words().isEmpty()) { frame(16); pictures++; assertTrue("soon after: $pictures", pictures < 5) }
            // A screen that is made anew has no mark to wait behind, and shows its page at once.
            assertTrue("two pictures at most: $pictures", pictures <= 2)
            end()
        }
    }
}

/** A hand hurries it, and that is all: what is there never gets less, and the page goes along with the hand at once. */
@RunWith(RobolectricTestRunner::class)
class OpeningHurryTest : OpeningStand() {
    @Test fun `after a touch the wave hurries to its place and does not fade`() = atHome {
        val cover = cover()
        until("Home beneath it") { sees("rm -rf build dist") }; turn(300)
        handOver(cover)
        val opening = activity.opening!!
        until("it begins", 6_000) { opening.runs }
        repeat(24) { frame(16) }
        assertTrue("${opening.at}", opening.runs && opening.at in 0.3f..0.45f)
        /** The light of the wave, wherever it is. Nothing else on this page has that much color. */
        fun light(): Int { val now = seen(); var all = 0; for (y in 0 until now.height step 4) for (x in 0 until now.width step 4) now.getPixel(x, y).let { all += (Color.green(it) - Color.red(it) - 24).coerceAtLeast(0) }; now.recycle(); return all }
        val told = arrayListOf(light())
        val row = places("Clean up the build folder").first().top
        val hand = Hand(this)
        hand.down(Offset(520f, 1_500f))
        var y = 1_500f
        repeat(10) { y -= 14f; hand.move(Offset(520f, y)); told += light() }
        assertTrue("the page goes along: $row, ${places("Clean up the build folder").first().top}", row - places("Clean up the build folder").first().top > 70f)
        repeat(22) { frame(16); told += light() }
        println("~~ light after the touch: $told")
        assertFalse("soon there: ${opening.at}", opening.runs)
        val least = minOf(told.first(), told.last()) * 0.7
        assertTrue("it never fades: $told", told.all { it > least })
        assertTrue("no picture is suddenly darker: $told", told.zipWithNext().all { (a, b) -> b > a * 0.88 })
        hand.up(Offset(520f, y))
    }
}

@RunWith(RobolectricTestRunner::class)
class OpeningLinkTest : OpeningStand() {
    @Test fun `whoever comes for a thread gets the thread, and the mark with it`() = atHome("vitacode://threads/MAC/pay") {
        val cover = cover()
        turn(300)
        until("the thread") { workspace.front is Route.Thread }
        handOver(cover)
        val opening = activity.opening!!
        // It stands until the chat has its content.
        until("it begins", 6_000) { opening.runs }
        repeat(90) { frame(16) }
        assertFalse("it comes to its end", opening.runs)
        assertTrue(workspace.front is Route.Thread)
    }
}

@RunWith(RobolectricTestRunner::class)
class OpeningOnceTest : OpeningStand() {
    @Test fun `only a cold start has it, and it stops when the phone is turned`() = atHome {
        val cover = cover()
        until("Home again") { sees("rm -rf build dist") }
        handOver(cover)
        repeat(4) { frame(16) }
        val opening = activity.opening!!
        assertTrue(opening.runs)
        fold("w891dp-h411dp-land-420dpi"); frame(16); frame(16)
        assertFalse("all of it lies somewhere else now", opening.runs)
        fold("w411dp-h891dp-420dpi")
        graph.prefs[AppearancePrefs.mode] = ThemeMode.Light; turn(200)
        leave(); come()
        assertFalse(opening.runs)
        recreate()
        assertNull("its process was still there", activity.opening)
        MainActivity.shown = false
        kill()
        assertNull("Android has only fetched it back", activity.opening)
    }
}

/** Whoever was in a chat is in it again, without the mark: it belongs to a real start alone. */
@RunWith(RobolectricTestRunner::class)
class OpeningBackTest : OpeningStand() {
    @Test fun `a screen that comes back into a chat has no opening`() = atHome("vitacode://threads/MAC/pay") {
        assertTrue("a real start has it", activity.opening != null)
        turn(300); until("the chat") { workspace.front is Route.Thread }; turn(400)
        // Android ended the app while it was away.
        MainActivity.shown = false
        kill(); turn(400)
        assertTrue("in the chat again: ${workspace.front}", workspace.front is Route.Thread)
        assertNull(activity.opening); assertNull(activity.splash)
        // The app asks for a new screen, as after a page has failed.
        remakes = true
        activity.recreate(); turn(1_200)
        assertEquals("the screen is a new one", 1, remade)
        assertTrue("in the chat again: ${workspace.front}", workspace.front is Route.Thread)
        assertNull(activity.opening); assertNull(activity.splash)
    }
}

/** What was asked is kept for the first picture of Home, and only for as long as it is still asked. */
@RunWith(RobolectricTestRunner::class)
class OpeningAskedTest : OpeningStand() {
    @Test fun `a question that was answered elsewhere does not come back`() = workday().use { mac ->
        with(Phone()) {
            shadowOf(RuntimeEnvironment.getApplication().getSystemService(PowerManager::class.java)).setIsPowerSaveMode(true)
            val host = join(mac); keyboard(0)
            until("what is asked") { sees("rm -rf build dist") }
            until("it is kept") { graph.asked.of(host.id, "allow") != null }
            // Kept is the question, and among the drafts there is nothing before somebody answers.
            assertEquals(emptyList<String>(), graph.drafts.open("question:${host.id}/allow/allow-q/none").chosen)
            val card = graph.asked.of(host.id, "allow")!!
            graph.asked.keep(host.id, "allow", card.copy(request = JsonObject(card.request!! + ("id" to JsonPrimitive("another")))))
            mac.away = true; until("the computer is away") { graph.environments.connections.value!!.first().link.value != Link.Online }
            forgotten(); opened(); keyboard(0)
            until("the threads") { sees("Clean up the build folder") }; turn(200)
            assertFalse("the list names another request by now", sees("rm -rf build dist"))
            end()
        }
    }

    @Test @Config(sdk = [33]) fun `it goes with its thread`() = workday().use { mac ->
        with(Phone()) {
            val host = join(mac)
            until("it is kept") { graph.asked.of(host.id, "allow") != null }
            mac.remove("allow")
            until("the card is gone") { !sees("Clean up the build folder") }
            until("nothing of it is kept", 6_000) { graph.asked.of(host.id, "allow") == null }
            end()
        }
    }
}

/** As if the process had ended: nothing is known of Home but what is saved, and its computer answers only when it is back. */
internal fun Phone.forgotten() {
    (graph.javaClass.getDeclaredField("kept").apply { isAccessible = true }.get(graph) as MutableMap<*, *>).clear()
    tiles().clear()
    graph.assets.clear()
    coil3.SingletonImageLoader.get(app).memoryCache?.clear()
}

/** The pictures of projects that are at hand. */
private fun Phone.tiles() = graph.tiles.javaClass.getDeclaredField("held").apply { isAccessible = true }.get(graph.tiles) as MutableMap<*, *>

private fun codex(used: Int, hours: Int) = json("""{"settings":{},"providers":[${StandInMac.provider("codex", "codex", "Codex",
    """"usageLimits":{"checkedAt":"${Instant.now()}","windows":[{"id":"five_hour","kind":"session","label":"Session","usedPercent":$used,"resetsAt":"${Instant.now().plusSeconds(hours * 3_600L)}","windowDurationMins":300}]}""")}]}""")

/** While the mark is on its way the page beneath it holds still, or the turning would lose pictures. */
@RunWith(RobolectricTestRunner::class)
class OpeningCalmTest : OpeningStand() {
    private fun Phone.begun(mac: StandInMac): Opening {
        mac.away = true; until("the computer is away") { graph.environments.connections.value!!.first().link.value != Link.Online }
        forgotten(); opened(); keyboard(0)
        val cover = cover()
        val opening = activity.opening!!
        opening.clocked = false
        handOver(cover)
        until("it begins", 6_000) { opening.runs }
        return opening
    }

    @Test fun `it waits for the threads, and what a computer says meanwhile comes once it is over`() = workday().use { mac ->
        with(Phone()) {
            join(mac); until("Home") { sees("rm -rf build dist") }
            val opening = begun(mac)
            assertTrue("the threads are there before it moves: ${words()}", opening.at == 0f && sees("Clean up the build folder") && sees("Write tests for refunds"))
            val before = words()
            mac.away = false
            mac.thread("new", """{"title":"Something entirely new","projectId":"p","status":"running","activeRunId":"r","activityRunStatus":"running"}""")
            // It is told, and nothing of the page changes.
            until("the computer has answered", 8_000) { graph.environments.connections.value!!.first().let { it.link.value == Link.Online && "new" in it.shell.value.threads } }
            repeat(20) { opening.put(0.1f + it * 0.03f); frame(16) }
            assertTrue(opening.runs)
            assertEquals(before, words())
            opening.put(Opening.Takes)
            until("what is new, right after it", 1_500) { sees("Something entirely new") }
            end()
        }
    }

    @Test @Config(sdk = [33]) fun `a hand and a way back come first`() = workday().use { mac ->
        with(Phone()) {
            join(mac); until("Home") { sees("rm -rf build dist") }
            var opening = begun(mac)
            opening.put(0.2f); frame(16)
            mac.away = false
            mac.thread("new", """{"title":"Something entirely new","projectId":"p","status":"running","activeRunId":"r","activityRunStatus":"running"}""")
            until("the computer has answered", 8_000) { graph.environments.connections.value!!.first().let { it.link.value == Link.Online && "new" in it.shell.value.threads } }
            assertFalse(sees("Something entirely new"))
            opening.clocked = true
            Hand(this).tap(Offset(20f, 900f))
            assertTrue("it goes on, only quicker", opening.runs)
            repeat(30) { frame(16) }
            assertFalse("and is soon there: ${opening.at}", opening.runs)
            until("then the page catches up", 2_500) { sees("Something entirely new") }

            MainActivity.shown = false
            opened("vitacode://threads/${mac.id}/pay")
            val cover = cover()
            turn(300); until("the chat") { workspace.front is Route.Thread }
            opening = activity.opening!!
            opening.clocked = false
            handOver(cover); until("it begins", 6_000) { opening.runs }
            opening.put(0.3f); frame(16)
            back(600)
            assertFalse(opening.runs)
            assertNull("back is the page's own", workspace.front)
            assertFalse(activity.isFinishing)
            end()
        }
    }
}

/** What was known of a limit the last time is there with the first picture and pushes nothing down later. */
@RunWith(RobolectricTestRunner::class)
class OpeningLimitTest : OpeningStand() {
    private fun Phone.top() = places("Clean up the build folder").first().top

    @Test fun `a limit that still holds is told at once`() = workday().use { mac ->
        mac.config = codex(used = 100, hours = 3)
        // Who works is known only once a computer has answered, and gives the headline another line then.
        mac.remove("work")
        with(Phone()) {
            join(mac); until("the limit") { sees("of its limit") }; turn(700)
            val line = words().first { "of its limit" in it }
            val stood = top()
            mac.away = true; until("the computer is away") { graph.environments.connections.value!!.first().link.value != Link.Online }
            forgotten(); opened(); keyboard(0)
            until("the threads") { sees("Clean up the build folder") }
            assertTrue("the line comes with them: ${words()}", line in words())
            // Nothing moves from then on, neither while it connects nor when it has.
            repeat(20) { frame(16); assertEquals(stood, top(), 1f) }
            mac.away = false
            until("the computer has answered", 10_000) { graph.environments.connections.value!!.first().link.value == Link.Online }
            turn(1_200)
            assertTrue(line in words())
            assertEquals(stood, top(), 1f)
            // It says that the limit has begun anew.
            mac.config = codex(used = 3, hours = 5)
            until("the line is gone", 6_000) { !sees("of its limit") }
            end()
        }
    }

    @Test @Config(sdk = [33]) fun `one whose time has passed is not`() = workday().use { mac ->
        mac.config = codex(used = 100, hours = 3)
        with(Phone()) {
            join(mac); until("the limit") { sees("of its limit") }; turn(400)
            mac.away = true; until("the computer is away") { graph.environments.connections.value!!.first().link.value != Link.Online }
            // Saved an hour before it began anew, and read an hour after.
            val prefs = graph.prefs
            val saved = prefs.only(pref("tightLimit", null as JsonElement?)).toString()
            assertTrue(saved, "resetsAt" in saved)
            prefs[pref<JsonElement?>("tightLimit", null)] = json(saved)["tightLimit"]!!.let { JsonObject((it as JsonObject) + ("resetsAt" to JsonPrimitive(System.currentTimeMillis() - 3_600_000))) }
            forgotten(); opened(); keyboard(0)
            until("the threads") { sees("Clean up the build folder") }; turn(400)
            assertFalse(sees("of its limit"))
            end()
        }
    }

    @Test @Config(sdk = [35]) fun `it goes with its computer`() = workday().use { mac ->
        mac.config = codex(used = 100, hours = 3)
        with(Phone()) {
            join(mac); until("the limit") { sees("of its limit") }
            fun kept() = graph.prefs.only(pref("tightLimit", null as JsonElement?)).toString()
            assertTrue(kept(), "Codex" in kept())
            runBlocking { graph.environments.remove(mac.id) }
            until("it is forgotten") { "Codex" !in kept() }
            end()
        }
    }
}

/** The first picture of Home is the right one, so nothing on it changes when its computer says the same again. */
@RunWith(RobolectricTestRunner::class)
class OpeningSameTest : OpeningStand() {
    /** All words on the page with where they stand. Running clocks and what lies below the page do not count. */
    private fun Phone.page() = words().distinct().filterNot { it.length < 3 || Regex("^\\d+[smh]( \\d+s)?$").matches(it) }.associateWith { word -> places(word).map { it.top } }

    @Test fun `what is known from the last time stands from the first picture on`() = workday().use { mac ->
        mac.config = codex(used = 100, hours = 3)
        with(Phone()) {
            shadowOf(RuntimeEnvironment.getApplication().getSystemService(PowerManager::class.java)).setIsPowerSaveMode(true)
            join(mac); keyboard(0); until("Home") { sees("rm -rf build dist") && sees("Move payments to the new API") && sees("of its limit") }; turn(2_500)
            // This phone gets its clock at the top only later in this test than on a real one, so all of it may stand higher or lower.
            fun Map<String, List<Float>>.apart() = values.flatten().min().let { top -> mapValues { (_, at) -> at.map { it - top } } }
            val stood = page().apart()
            mac.away = true; until("the computer is away") { graph.environments.connections.value!!.first().link.value != Link.Online }
            forgotten(); opened(); keyboard(0)
            until("the threads") { sees("Clean up the build folder") }
            // The mark stands for two more pictures, and the bar comes with the first of them.
            repeat(2) { frame(16) }
            var before = page()
            val now = before.apart()
            // What stands at the lower edge can be just out of sight.
            val both = stood.filter { (word, at) -> word.length > 2 && at.isNotEmpty() && now[word]?.size == at.size }
            assertTrue("$both", both.keys.containsAll(listOf("Codex has used 100% of its limit", "rm -rf build dist && npm run build", "Move payments to the new API", "Write tests for refunds")))
            assertEquals("as it was seen last", both, now.filterKeys { it in both })
            val seen = ArrayList<String>()
            // On a machine this busy the time may be over in which nothing is said of the connection.
            val began = System.currentTimeMillis()
            fun look(what: String) { val now = page(); if (now != before && System.currentTimeMillis() - began < 4_000) seen += "$what: gone ${before.filter { now[it.key] != it.value }}, new ${now.filter { before[it.key] != it.value }}"; before = now }
            repeat(20) { frame(16); look("connecting $it") }
            mac.away = false; graph.environments.wakeAll()
            until("the computer has answered", 10_000) { look("away"); graph.environments.connections.value!!.first().link.value == Link.Online }
            repeat(150) { frame(16); look("answered $it"); if (it % 10 == 0) Thread.sleep(20) }
            assertEquals("nothing has changed", emptyList<String>(), seen)
            end()
        }
    }

    @Test @Config(sdk = [33]) fun `every tile has its icon and its colors at once`() = StandInMac().use { mac ->
        fun ago(minutes: Long) = Instant.now().minusSeconds(minutes * 60).toString()
        mac.projects = listOf("p" to "shop", "s" to "scratch").map { (id, name) -> """{"id":"$id","title":"$name","workspaceRoot":"/Users/sam/$name","createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}"}""" }
        mac.config = json("""{"settings":{},"providers":[],"scratchWorkspaceRoot":"/Users/sam/scratch"}""")
        for ((id, project) in listOf("a" to "p", "b" to "s")) mac.thread(id, """{"title":"Thread $id","projectId":"$project","status":"completed","latestRunCompletedAt":"${ago(9)}","updatedAt":"${ago(9)}","latestVisibleMessage":{"id":"$id-m","role":"assistant","text":"All of it is done.","updatedAt":"${ago(9)}"}}""")
        val icon = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).also { Canvas(it).drawCircle(48f, 48f, 40f, android.graphics.Paint().apply { color = 0xFF101010.toInt() }) }
        val bytes = java.io.ByteArrayOutputStream().also { icon.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        mac.answers["assets.createUrl"] = { asked -> json("""{"relativeUrl":"/api/assets/key/${if ("shop" in asked.toString()) "icon.png" else "project-favicon-missing"}","expiresAt":${System.currentTimeMillis() + 3_000_000},"fileRevision":"one"}""") }
        mac.pages["/api/assets/key/icon.png"] = { mockwebserver3.MockResponse.Builder().code(200).setHeader("Content-Type", "image/png").body(okio.Buffer().write(bytes)).build() }
        android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes)))
        with(Phone()) {
            graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
            shadowOf(RuntimeEnvironment.getApplication().getSystemService(PowerManager::class.java)).setIsPowerSaveMode(true)
            join(mac); keyboard(0); until("Home") { sees("Thread a") && sees("Thread b") }; turn(2_500)
            // Sample the 36 dp tile and the 12 dp gap before the title. The card's
            // curved edge reflects the moving header and can change on reconnect.
            val names = listOf("Thread a", "Thread b")
            fun icons(): Map<String, IntArray> {
                val dp = activity.resources.displayMetrics.density
                val side = (48 * dp).toInt()
                val image = seen()
                return try {
                    names.associateWith { name ->
                        val title = places(name).first()
                        IntArray(side * side).also { pixels ->
                            image.getPixels(pixels, 0, side, title.left.toInt() - side, title.top.toInt() - (4 * dp).toInt(), side, side)
                        }
                    }
                } finally {
                    image.recycle()
                }
            }
            until("the icon") { "one" in graph.prefs.only(pref("tileGrounds", null as JsonElement?)).toString() }
            turn(600)
            val stood = icons()
            assertTrue("the icon lies on a light ground", stood.getValue("Thread a").count { Color.luminance(it) > 0.6f } > 360)
            assertTrue("the scratch tile shows the wave", stood.getValue("Thread b").any { Color.luminance(it) > 0.1f })
            mac.away = true; until("the computer is away") { graph.environments.connections.value!!.first().link.value != Link.Online }
            forgotten()
            val began = System.currentTimeMillis()
            opened(); keyboard(0)
            until("the threads") { sees("Thread a") }
            val cover = cover(); handOver(cover)
            fun look(what: String, always: Boolean = false) {
                if (!always && System.currentTimeMillis() - began > 4_000) return
                val now = icons()
                for ((name, before) in stood) {
                    val after = now.getValue(name)
                    val changed = before.indices.count { i ->
                        val a = before[i]
                        val b = after[i]
                        maxOf(abs(Color.red(a) - Color.red(b)), abs(Color.green(a) - Color.green(b)), abs(Color.blue(a) - Color.blue(b))) > 12
                    }
                    assertTrue("$name, $what: $changed of ${before.size} points differ", changed < before.size / 100)
                }
            }
            until("the page is seen", 3_000) { cover.parent == null }
            repeat(10) { frame(16); look("connecting $it") }
            mac.away = false; graph.environments.wakeAll()
            until("the computer has answered", 10_000) { look("away"); graph.environments.connections.value!!.first().link.value == Link.Online }
            repeat(60) { frame(16); look("answered $it"); if (it % 10 == 0) Thread.sleep(20) }
            look("in the end", always = true)
            end()
        }
    }
}

/** Where nothing unfolds the mark fades as it did. */
@RunWith(RobolectricTestRunner::class)
class OpeningFadeTest : OpeningStand() {
    @Test fun `a phone that saves power only lets the mark fade`() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsPowerSaveMode(true)
        atHome {
            assertNull(activity.opening)
            until("Home beneath it") { sees("rm -rf build dist") }
            val cover = cover()
            frame(16)
            val stood = mark()
            assertTrue("the mark is there: $stood", stood > 400)
            var gone = false
            handOver(cover) { gone = true }
            var took = 0
            var empty = 0
            var before = 1f
            val icon = cover.findViewWithTag<View>(MainActivity.Mark)
            while (!gone) {
                frame(16); took += 16
                assertTrue("it only fades: $before, ${cover.alpha}", cover.alpha <= before && cover.translationY == 0f && cover.scaleX == 1f)
                // Never a mark over words.
                assertTrue("the mark goes first: ${icon.alpha}, ${cover.alpha}", icon.alpha == 0f || cover.alpha == 1f)
                if (icon.alpha == 0f && cover.alpha == 1f) empty++
                before = cover.alpha
                assertTrue("it comes to an end", took < 600)
            }
            assertTrue("the empty splash stood for $empty frames", empty <= 1)
            assertTrue("$took ms", took in 200..400)
        }
    }
}

/** The wave of a list ends beside an open chat, and the mark would go on over that. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w1280dp-h800dp-land-mdpi")
class OpeningBesideTest : OpeningStand() {
    @Test fun `with a chat beside the list the mark only fades`() = atHome("vitacode://threads/MAC/pay") {
        val cover = cover()
        turn(300)
        until("the thread") { workspace.front is Route.Thread }; turn(500)
        handOver(cover)
        until("the mark is gone", 3_000) { assertFalse(activity.opening!!.runs); cover.parent == null }
    }
}

@RunWith(RobolectricTestRunner::class)
class OpeningFilmTest : OpeningStand() {
    @Test fun `on the very first start the mark becomes the line that the film writes with`() = with(Phone(fresh = true, film = true)) {
        graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
        graph.prefs[FilmPrefs.seen] = false
        opened(); keyboard(0)
        val cover = cover()
        turn(200)
        handOver(cover)
        val opening = activity.opening!!
        until("it begins", 6_000) { opening.runs }
        /** Everything that is not the ground: how much there is, and the box it is in. */
        fun ink(): Pair<Int, android.graphics.Rect> {
            val now = seen(); val box = android.graphics.Rect(); var many = 0
            for (y in 0 until now.height step 2) for (x in 0 until now.width step 2) if (Color.luminance(now.getPixel(x, y)) > 0.05f) { many++; if (box.isEmpty) box.set(x, y, x + 2, y + 2) else box.union(x, y, x + 2, y + 2) }
            now.recycle()
            return many to box
        }
        val mark = ink()
        val told = ArrayList<Pair<Int, android.graphics.Rect>>()
        repeat(70) { frame(16); told += ink() }
        assertFalse("it is over: ${opening.at}", opening.runs)
        assertTrue("the film goes on: ${graph.prefs[FilmPrefs.seen]}", graph.prefs[FilmPrefs.seen])
        assertTrue("something is there in every picture: ${told.map { it.first }}", told.all { it.first > 40 })
        assertTrue("what is there only gets less until the film writes", told.zipWithNext().take(40).all { (a, b) -> b.first <= a.first * 1.12 + 60 } && told[44].first < mark.first / 6)
        // The line stands upright, near the middle, and does not move where the film takes it over.
        val line = told[50].second
        assertTrue("$line", line.height() > line.width() * 3)
        for (n in 48..54) assertEquals("picture $n: ${told[n].second}, $line", 0, maxOf(abs(told[n].second.left - line.left), abs(told[n].second.top - line.top), abs(told[n].second.bottom - line.bottom)) / 5)
        end()
    }
}

@RunWith(RobolectricTestRunner::class)
class OpeningWaitTest : OpeningStand() {
    @Test fun `nobody waits for the mark when the page does not come`() = with(Phone()) {
        val cover = cover()
        var gone = false
        SplashLeaves().over(cover) { gone = true }
        turn(200)
        assertEquals(1f, cover.alpha)
        turn(SplashLeaves.Patience + SplashLeaves.Takes + 200)
        assertTrue(gone)
        end()
    }
}

@RunWith(RobolectricTestRunner::class)
class OpeningStillTest : OpeningStand() {
    @Test fun `with animations off nothing unfolds and nothing fades`() {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        atHome {
            assertNull(activity.opening)
            val cover = cover()
            until("Home again") { sees("rm -rf build dist") }
            var gone = false
            handOver(cover) { gone = true }
            val icon = cover.findViewWithTag<View>(MainActivity.Mark)
            var pictures = 0
            while (!gone) { frame(16); pictures++; assertTrue("the mark goes first", icon.alpha == 0f || cover.alpha == 1f); assertTrue("at once: $pictures", pictures < 45) }
        }
    }
}

/** Opens the app again as Android opens it after its process has ended: with the computers it knows, from its icon or with a [link]. */
internal fun Phone.opened(link: String? = null) {
    val screen = Phone::class.java.getDeclaredField("controller").apply { isAccessible = true }
    (screen.get(this) as ActivityController<*>).pause().stop().destroy()
    MainActivity.shown = false
    screen.set(this, Robolectric.buildActivity(MainActivity::class.java, link?.let(::view) ?: Intent(Intent.ACTION_MAIN)).setup())
}

internal fun Phone.seen(): Bitmap = activity.window.decorView.let { root -> Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) } }
