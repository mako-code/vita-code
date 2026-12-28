package dev.mako.vita.code.thread

import android.graphics.Bitmap
import android.provider.Settings
import androidx.compose.ui.geometry.Rect
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.code.ui.play.care.CarePrefs
import dev.mako.vita.code.ui.play.grow.key
import dev.mako.vita.code.ui.play.suits
import dev.mako.vita.protocol.play.Growth
import dev.mako.vita.protocol.play.Kept
import dev.mako.vita.protocol.play.Wear
import dev.mako.vita.protocol.play.Wears
import dev.mako.vita.protocol.play.experienceOf
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A pet beside a real conversation. Whatever stands last, not one point of any word may look different because of it. */
abstract class PlayRoom {
    internal val stage by lazy { ThreadStage() }

    /** Each picture then differs from the one before by the pet alone. */
    @Before fun still() { Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f) }

    @After fun close() = stage.end()

    private fun far(a: Int, b: Int): Boolean {
        if (a == b) return false
        return abs((a and 255) - (b and 255)) > 20 ||
            abs((a ushr 8 and 255) - (b ushr 8 and 255)) > 20 ||
            abs((a ushr 16 and 255) - (b ushr 16 and 255)) > 20
    }

    /** Where words of the conversation stand, above the message box. */
    protected fun words(names: List<String>) = stage.wordPlaces(names)

    /** Until nothing has moved for a second. */
    protected fun rests() {
        var before = emptyList<Rect>()
        var same = 0
        repeat(60) {
            stage.turn(250)
            val now = words(stage.words())
            same = if (now == before) same + 1 else 0
            before = now
            if (same == 4) return
        }
    }

    /** How many points changed by [pet], after making sure that none of them is on words. */
    protected fun changes(name: String, pet: Pet, prepare: () -> Unit = {}): Int {
        stage.graph.prefs[PlayPrefs.pet] = null
        rests()
        prepare()
        rests()
        // How long something goes on changes by itself.
        val names = stage.words().filter { words -> words.none(Char::isDigit) }
        val places = words(names)
        val without = stage.seen()
        stage.graph.prefs[PlayPrefs.pet] = pet
        stage.turn(2_600)
        val with = stage.seen()
        stage.shot("room-$name-${pet.title}")
        // A clock beside words takes some of their room when it gets another digit. They stay where they are.
        fun List<Rect>.begin() = map { it.topLeft to it.bottom }
        assertEquals("$name: it moves nothing", places.begin(), words(names).begin())
        return differs("$name: ${pet.title}", without, with, places)
    }

    /** How many points differ between the two, after making sure that none of them is on words. */
    protected fun differs(name: String, without: Bitmap, with: Bitmap, places: List<Rect>): Int {
        val width = with.width
        val height = with.height
        assertEquals(width, without.width)
        assertEquals(height, without.height)
        val before = IntArray(width * height)
        without.getPixels(before, 0, width, 0, 0, width, height)
        // Nearly every pixel is unchanged. Check the few that differ directly, without
        // allocating a list of channels for each pixel or boxing each changed index.
        val backgrounds = places.map { place ->
            before[place.top.toInt().coerceIn(0, height - 1) * width + place.left.toInt().coerceIn(0, width - 1)]
        }
        val on = IntArray(places.size)
        val row = IntArray(width)
        var changed = 0
        for (y in 0 until height) {
            with.getPixels(row, 0, width, 0, y, width, 1)
            for (x in row.indices) {
                val color = before[y * width + x]
                if (!far(color, row[x])) continue
                changed++
                for (i in places.indices) {
                    val place = places[i]
                    if (x >= place.left && x <= place.right && y >= place.top && y <= place.bottom &&
                        far(color, backgrounds[i])) on[i]++
                }
            }
        }
        for (i in places.indices) assertTrue("$name lies on words, ${on[i]} points at ${places[i]}", on[i] < 6)
        return changed
    }

}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayRoomTest : PlayRoom() {
    @Test
    fun `it never lies on words`() {
        val seen = LinkedHashMap<String, Int>()
        stage.bar = true
        for (pet in listOf(Pet.Kelp, Pet.Tod)) {
            fun look(name: String, script: Script.() -> Unit, prepare: () -> Unit = {}) {
                stage.show(Script.shell(), Script().apply(script).state())
                seen["$name ${pet.title}"] = changes(name, pet, prepare)
            }
            val long = (1..12).joinToString("\n\n") { "Every new message rebuilt the whole list, so a fast fling fought with the work behind it, and that is why it stuttered. $it" }
            val end = { stage.scroll(9_000f) }
            // The page is full, and the last words stand right above the box.
            look("line", { turn("Why does it stutter?"); say("$long\n\nI change it to round once.") }, end)
            look("full", { turn("Why does it stutter?"); say("$long\n\nBoth come from the same place, so I changed it to round once for the whole") }, end)
            look("done", { turn("Why does it stutter?"); say("$long\n\nIt is smooth now."); done() }, end)
            look("step", { turn("Why does it stutter?"); say(long); read("${Script.Folder}/home/List.kt", "running") }, end)
            // What the step does stands below it, so there is only the strip that is always free.
            look("peek", { turn("Why does it stutter?"); say(long); edited("${Script.Folder}/home/List.kt", Script.Diff, 1, 1, "running") }, end)
            if (pet == Pet.Kelp) look("empty", { turn("Round the tax once."); say("I change it to round once.") })
            look("above", { turn("Why does it stutter?"); say(long) }) { stage.scroll(-1_400f) }
        }
        println("points changed: $seen")
        for ((name, points) in seen) if (name.startsWith("above")) assertTrue("$name is out of the way, $points", points < 60) else if (!name.startsWith("peek")) assertTrue("$name can be seen, $points", points > 2_000)
    }
}

/** All of them in their last form, with one thing on at every place, on the smallest phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp-xhdpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayGrownTest : PlayRoom() {
    /** Every pet at level 50, dressed. */
    private fun raised() {
        val flow = stage.graph.growth.javaClass.getDeclaredField("_growth").apply { isAccessible = true }.get(stage.graph.growth)
        val wear = Wears.all.reversed().distinctBy { it.place }
        @Suppress("UNCHECKED_CAST")
        (flow as MutableStateFlow<Growth>).value = Growth(pets = Pet.entries.associate { pet -> pet.key to Kept(total = experienceOf(50), wear = Wear.Place.entries.mapNotNull { place -> Wears.all.firstOrNull { it.place == place && pet.suits(it.id) } ?: wear.find { it.place == place } }.map { it.id }) })
        stage.graph.prefs[CarePrefs.forms] = Pet.entries.associate { it.key to 3 }
        // No news and no walk, so that only the pet is new in a picture.
        stage.graph.prefs[CarePrefs.told] = Pet.entries.flatMap { listOf(it.key to 50, "${it.key}/stage" to 3) }.toMap()
    }

    private fun keyboard(shown: Boolean) {
        val type = WindowInsetsCompat.Type.ime()
        ViewCompat.dispatchApplyWindowInsets(stage.root, WindowInsetsCompat.Builder().setInsets(type, Insets.of(0, 0, 0, if (shown) (stage.root.height * 0.42f).toInt() else 0)).setVisible(type, shown).build())
    }

    @Test
    fun `however large it has grown, it lies on no word, on a small phone, with the keyboard and from right to left`() {
        stage.bar = true
        val long = (1..9).joinToString("\n\n") { "Every new message rebuilt the whole list, so a fast fling fought with the work behind it. $it" }
        val seen = LinkedHashMap<String, Int>()
        for (mirrored in listOf(false, true)) for (end in listOf("line", "done")) for (types in listOf(false, true)) {
            stage.mirrored = mirrored
            stage.graph.prefs[PlayPrefs.pet] = null
            stage.show(Script.shell(), Script().apply { turn("Why does it stutter?"); say("$long\n\nIt is smooth now."); if (end == "done") done() }.state())
            raised()
            keyboard(types)
            rests()
            stage.scroll(9_000f)
            rests()
            val name = listOf(end, if (types) "keys" else "", if (mirrored) "mirrored" else "").filter { it.isNotEmpty() }.joinToString("-")
            val places = words(stage.words().filter { words -> words.none(Char::isDigit) })
            val without = stage.seen()
            for (pet in Pet.entries) {
                // How they have grown is read on another thread when the first one comes. After that the main thread alone changes pets.
                val first = seen.isEmpty()
                stage.graph.prefs[PlayPrefs.pet] = pet
                stage.turn(700, others = first)
                // A clock beside words that gets another digit moves them to the side, but nothing moves them up or down.
                fun List<Rect>.lines() = map { it.top to it.bottom }
                assertEquals("$name: it moves nothing", places.lines(), words(stage.words().filter { words -> words.none(Char::isDigit) && words != pet.title }).lines())
                seen["$name ${pet.title}"] = differs("$name: ${pet.title}", without, stage.seen(), places)
                if (pet in listOf(Pet.Nook, Pet.Tod, Pet.Dunlin, Pet.Skerry, Pet.Wick)) stage.shot("small-$name-${pet.title}")
                stage.graph.prefs[PlayPrefs.pet] = null
                stage.turn(120, others = first)
            }
        }
        println("points changed: $seen")
        for ((name, points) in seen) assertTrue("$name can be seen, $points", points > 600)
    }
}
