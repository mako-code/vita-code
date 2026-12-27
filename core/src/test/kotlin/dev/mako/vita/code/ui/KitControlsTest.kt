package dev.mako.vita.code.ui

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.kit.Mark
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.Ruler
import dev.mako.vita.code.ui.kit.Scale
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.kit.TimeDial
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.kit.firstQuarter
import dev.mako.vita.code.ui.kit.typedTime
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A finger and a screen reader on a page, in pixels at two to a dp. */
private class Hand(val room: Showroom) {
    private val view get() = room.root as View
    fun nodes(): List<SemanticsNode> = room.root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true)
    fun find(words: String) = nodes().last { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == words } || words in node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
    fun ruler() = nodes().first { it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) != null }

    fun drag(fromX: Float, fromY: Float, toX: Float, toY: Float = fromY, steps: Int = 20, rest: Int = 0) {
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, x: Float, y: Float) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0).let { view.dispatchTouchEvent(it); it.recycle(); room.frames() }
        send(MotionEvent.ACTION_DOWN, fromX, fromY)
        repeat(steps) { send(MotionEvent.ACTION_MOVE, fromX + (toX - fromX) * (it + 1) / steps, fromY + (toY - fromY) * (it + 1) / steps) }
        repeat(rest) { send(MotionEvent.ACTION_MOVE, toX, toY) }
        send(MotionEvent.ACTION_UP, toX, toY)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h500dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KitControlsTest {
    @Test
    fun `rows and segments are touched, slid and read`() {
        var chosen by mutableIntStateOf(0)
        var on by mutableStateOf(false)
        var rtl by mutableStateOf(false)
        val done = mutableListOf<String>()
        val room = Showroom {
            Stand(true) {
                CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    Column(Modifier.width(400.dp).verticalScroll(rememberScrollState())) {
                        Segments(listOf("System", "Light", "Dark"), chosen) { chosen = it; done += "$it" }
                        Rows {
                            ValueRow("Font", "Geist") { done += "font" }
                            ToggleRow("Haptics", on) { on = it }
                            ValueRow("Offline", "Never", enabled = false) { done += "no" }
                        }
                        repeat(12) { ValueRow("Row $it") { done += "row" } }
                    }
                }
            }
        }
        val hand = Hand(room)
        fun at(words: String) = hand.find(words).boundsInRoot.center
        fun tap(words: String) = at(words).let { hand.drag(it.x, it.y, it.x, steps = 0) }.also { room.millis(300) }

        tap("Dark"); assertEquals(listOf("2"), done); done.clear()
        assertEquals(true, hand.find("Dark").config[SemanticsProperties.Selected])
        assertEquals(Role.RadioButton, hand.find("Dark").config[SemanticsProperties.Role])
        hand.drag(at("Dark").x, at("Dark").y, at("System").x); room.millis(300)
        assertEquals("a slide chooses where it ends, once", listOf("0"), done); done.clear()
        hand.drag(at("System").x, at("System").y, at("System").x, at("System").y + 400f); room.millis(400)
        assertEquals("a finger that scrolls chooses nothing", emptyList<String>(), done)
        hand.drag(200f, 300f, 200f, 900f); room.millis(900)
        done.clear()

        rtl = true; room.frames(4)
        assertTrue(at("System").x > at("Dark").x)
        hand.drag(at("System").x, at("System").y, at("Dark").x); room.millis(300)
        assertEquals(listOf("2"), done); done.clear()
        rtl = false; room.frames(4)

        tap("Font"); assertEquals(listOf("font"), done); done.clear()
        assertEquals("Geist", hand.find("Font").config[SemanticsProperties.StateDescription])
        tap("Offline"); assertEquals(emptyList<String>(), done)
        assertEquals(Role.Switch, hand.find("Haptics").config[SemanticsProperties.Role])
        assertEquals("Off", hand.find("Haptics").config[SemanticsProperties.StateDescription])
        tap("Haptics"); assertTrue(on)
        assertEquals("On", hand.find("Haptics").config[SemanticsProperties.StateDescription])
        room.end()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h300dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KitRulerTest {
    @Test
    fun `a ruler is pulled, thrown and set, and rests on its marks`() {
        var index by mutableIntStateOf(20)
        var rtl by mutableStateOf(false)
        val told = mutableListOf<Int>()
        val scale = Scale(101, { it * 10 }, { if (it % 4 == 0) Mark.Whole else Mark.Quarter }) { if (it % 4 == 0) "$it" else null }
        val room = Showroom {
            Stand(true) {
                CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    Box(Modifier.width(400.dp)) { Ruler(scale, index, describe = { "$it points" }) { index = it; told += it } }
                }
            }
        }
        val hand = Hand(room)
        // A mark is 13 dp wide, which is 26 pixels.
        hand.drag(500f, 40f, 500f - 26f * 5.3f - 36f, rest = 12); room.millis(800)
        assertEquals("pulled left it goes on, and snaps to the nearest mark", 25, index)
        assertEquals("every mark once, in order", listOf(21, 22, 23, 24, 25), told.distinct())
        assertEquals("250 points", hand.ruler().config[SemanticsProperties.StateDescription])

        told.clear()
        hand.drag(600f, 40f, 300f, steps = 5); val released = index; room.millis(2_500)
        assertTrue("thrown it goes further, from $released to $index", index > released + 4)
        assertEquals("and only ahead", told.sorted(), told)

        hand.drag(100f, 40f, 780f, steps = 4); hand.drag(100f, 40f, 780f, steps = 4); hand.drag(100f, 40f, 780f, steps = 4); room.millis(2_500)
        assertEquals("it ends where the scale does", 0, index)

        index = 60; told.clear(); room.millis(900)
        assertEquals("a value chosen elsewhere is not told again", emptyList<Int>(), told)
        hand.drag(400f + 26f * 3, 40f, 400f + 26f * 3, steps = 0); room.millis(700)
        assertEquals("a touched mark comes to the needle", 63, index)

        hand.ruler().config[SemanticsActions.SetProgress].action!!(12f); room.millis(700)
        assertEquals("a screen reader sets it", 12, index)

        rtl = true; room.frames(4)
        hand.drag(200f, 40f, 200f + 26f * 4f + 36f, rest = 12); room.millis(800)
        assertEquals("right to left later lies to the left", 16, index)
        room.end()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h300dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KitTimeTest {
    @Test
    fun `a time dial knows both clocks and never offers what has passed`() {
        val zone = ZoneId.systemDefault()
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        android.provider.Settings.System.putString(app.contentResolver, android.provider.Settings.System.TIME_12_24, "12")
        val evening = Instant.ofEpochMilli(System.currentTimeMillis()).atZone(zone).toLocalDate().plusDays(1).atTime(20, 0).atZone(zone)
        var at by mutableLongStateOf(evening.toInstant().toEpochMilli())
        var round by mutableIntStateOf(0)
        val room = Showroom { Stand(true) { androidx.compose.runtime.key(round) { TimeDial(at) { at = it } } } }
        val hand = Hand(room)
        fun time() = Instant.ofEpochMilli(at).atZone(zone)
        fun figures() = hand.find("Type a time").config[SemanticsProperties.StateDescription].replace('\u202F', ' ')
        assertEquals("8:00 PM", figures())
        hand.find("PM").config[SemanticsActions.OnClick].action!!(); room.millis(300)
        assertEquals("AM and PM can be touched", LocalTime.of(8, 0), time().toLocalTime())
        hand.ruler().config[SemanticsActions.SetProgress].action!!(-50f); room.millis(900)
        assertTrue("the first mark is still ahead", at > System.currentTimeMillis())
        assertTrue("and at most a quarter of an hour away, not ${(at - System.currentTimeMillis()) / 60_000} minutes", at <= System.currentTimeMillis() + 16 * 60_000)

        // To the minute, by keyboard.
        at = evening.toInstant().toEpochMilli(); room.millis(300)
        hand.find("Type a time").config[SemanticsActions.OnClick].action!!(); room.millis(200)
        val field = room.root.semanticsOwner.getAllSemanticsNodes(false).first { SemanticsActions.SetText in it.config }
        field.config[SemanticsActions.SetText].action!!(AnnotatedString("837")); room.frames(3)
        room.root.semanticsOwner.getAllSemanticsNodes(false).first { SemanticsActions.OnImeAction in it.config }.config[SemanticsActions.OnImeAction].action!!(); room.millis(400)
        assertEquals("in the same half of the day", evening.withMinute(37).toInstant().toEpochMilli(), at)
        assertEquals("8:37 PM", figures())

        android.provider.Settings.System.putString(app.contentResolver, android.provider.Settings.System.TIME_12_24, "24")
        round++; room.millis(300)
        assertEquals("20:37", figures())
        assertFalse(hand.nodes().any { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "PM" } })

        // The ruler of days keeps the time.
        hand.nodes().first { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Choose a day" }.config[SemanticsActions.OnClick].action!!(); room.millis(200)
        hand.ruler().config[SemanticsActions.SetProgress].action!!(9f); room.millis(900)
        assertEquals(evening.toLocalDate().plusDays(8), time().toLocalDate())
        assertEquals(LocalTime.of(20, 37), time().toLocalTime())
        room.end()

        assertEquals(LocalTime.of(20, 30), typedTime("830", full = false, LocalTime.of(20, 0)))
        assertEquals(LocalTime.of(8, 30), typedTime("830", full = true, LocalTime.of(20, 0)))
        assertEquals(LocalTime.of(0, 15), typedTime("1215", full = false, LocalTime.of(3, 0)))
        assertEquals(LocalTime.of(20, 0), typedTime("20", full = false, LocalTime.of(3, 0)))
        assertNull(typedTime("2575", full = true, LocalTime.of(3, 0)))
        val nepal = ZoneId.of("Asia/Kathmandu")
        val noon = java.time.ZonedDateTime.of(2026, 3, 1, 12, 0, 30, 0, nepal).toInstant().toEpochMilli()
        assertEquals("quarters follow the clock on the wall", LocalTime.of(12, 15), Instant.ofEpochMilli(firstQuarter(noon, nepal)).atZone(nepal).toLocalTime())
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h600dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KitTypedTest {
    private val told = mutableListOf<Any>()

    /** Types [digits] into the figures called [name], ends that with [end], and gives everything that was told. */
    private fun Hand.types(name: String, digits: String, end: () -> Unit): List<Any> {
        fun inside(action: androidx.compose.ui.semantics.SemanticsPropertyKey<*>) = room.root.semanticsOwner.getAllSemanticsNodes(false).first { action in it.config }
        told.clear()
        nodes().first { name in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() && SemanticsActions.OnClick in it.config }.config[SemanticsActions.OnClick].action!!(); room.millis(200)
        inside(SemanticsActions.SetText).config[SemanticsActions.SetText].action!!(AnnotatedString(digits)); room.frames(3)
        end(); room.millis(400)
        return told.toList()
    }

    private fun Hand.done() = room.root.semanticsOwner.getAllSemanticsNodes(false).first { SemanticsActions.OnImeAction in it.config }.config[SemanticsActions.OnImeAction].action!!().let { }

    @Test
    fun `what is typed is told once, whether by the key or by leaving the field`() {
        lateinit var focus: androidx.compose.ui.focus.FocusManager
        val room = Showroom {
            focus = androidx.compose.ui.platform.LocalFocusManager.current
            Stand(true) {
                Column(Modifier.width(400.dp)) {
                    NumberDial("Size", wholeNumbers(1..90, 5), 13, "14", describe = { "$it" }, onType = { told += it }) { }
                    dev.mako.vita.code.ui.kit.ClockDial(LocalTime.of(20, 0)) { told += it }
                }
            }
        }
        val hand = Hand(room)
        assertEquals("by the key", listOf<Any>(16.0), hand.types("Size", "16") { hand.done() })
        assertEquals("and again", listOf<Any>(17.0), hand.types("Size", "17") { hand.done() })
        assertEquals("by leaving it", listOf<Any>(18.0), hand.types("Size", "18") { focus.clearFocus() })
        assertEquals("a time by the key", listOf<Any>(LocalTime.of(20, 37)), hand.types("Type a time", "2037") { hand.done() })
        assertEquals("a time by leaving it", listOf<Any>(LocalTime.of(21, 5)), hand.types("Type a time", "2105") { focus.clearFocus() })
        assertEquals("nothing typed", emptyList<Any>(), hand.types("Size", "") { hand.done() })
        room.end()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h600dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KitTypingTest {
    @Test
    fun `a time that was typed counts for the button that is touched next`() {
        val picked = mutableListOf<Long>()
        val room = Showroom { Stand(true) { dev.mako.vita.code.ui.thread.SnoozePanel(dev.mako.vita.protocol.SnoozeSetting.Default) { picked += it } } }
        val hand = Hand(room)
        hand.find("Type a time").config[SemanticsActions.OnClick].action!!(); room.millis(200)
        room.root.semanticsOwner.getAllSemanticsNodes(false).first { SemanticsActions.SetText in it.config }.config[SemanticsActions.SetText].action!!(AnnotatedString("837")); room.frames(3)
        hand.find("Snooze").config[SemanticsActions.OnClick].action!!(); room.millis(100)
        assertEquals(37, Instant.ofEpochMilli(picked.single()).atZone(ZoneId.systemDefault()).minute)
        room.end()
    }

    @Test
    fun `whoever typed no time goes on writing in the field beneath`() {
        val field = androidx.compose.ui.focus.FocusRequester()
        var writes = false
        val room = Showroom {
            Stand(true) {
                Column {
                    androidx.compose.foundation.text.BasicTextField("", { }, Modifier.focusRequester(field).onFocusChanged { writes = it.isFocused })
                    dev.mako.vita.code.ui.thread.SnoozePanel(dev.mako.vita.protocol.SnoozeSetting.Default) { }
                }
            }
        }
        field.requestFocus(); room.millis(100); assertTrue(writes)
        Hand(room).find("Snooze").config[SemanticsActions.OnClick].action!!(); room.millis(100)
        assertTrue(writes)
        room.end()
    }
}
