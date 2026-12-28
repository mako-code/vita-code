package dev.mako.vita.code.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.motion.Passage
import dev.mako.vita.code.ui.motion.PlacePage
import dev.mako.vita.code.ui.motion.aside
import dev.mako.vita.code.ui.motion.placeHeadline
import dev.mako.vita.code.ui.theme.Vita
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.launch
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** From one place to the next: what can be seen, and that nothing ever jumps. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class, qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PassageTest {
    private lateinit var room: Showroom
    private lateinit var passage: Passage
    private var here by mutableIntStateOf(0)
    private var visited by mutableStateOf(setOf(0))
    private val lives = arrayOfNulls<Lifecycle>(5)
    private val composed = IntArray(5)
    private val lists = arrayOfNulls<LazyListState>(5)

    private fun start(still: Boolean = false) {
        room = Showroom(still) {
            val scope = rememberCoroutineScope()
            passage = remember { Passage(scope) }
            Stand(dark = true) {
                for (place in 0..4) if (place == here || place in visited || passage.has(place)) key(place) {
                    PlacePage(passage, place, Names[place], place == here) {
                        lives[place] = LocalLifecycleOwner.current.lifecycle
                        val list = rememberLazyListState().also { lists[place] = it }
                        SideEffect { composed[place]++ }
                        LazyColumn(Modifier.fillMaxSize(), state = list) {
                            item { Text("Headline of ${Names[place]}", Vita.type.headline, Modifier.padding(PaddingValues(24.dp, 112.dp, 24.dp, 16.dp)).placeHeadline()) }
                            items(40) { Box(Modifier.height(64.dp).padding(horizontal = 32.dp)) { Text("${Names[place]} row $it", Vita.type.row) } }
                        }
                    }
                }
            }
        }
        room.frames(6)
    }

    private fun go(place: Int) { here = place; visited = visited + place; passage.go(place) }

    /** How much of each page can be seen. */
    private fun shares() = (0..4).map { (1f - abs(passage.away(it)) * 2f).coerceIn(0f, 1f) }

    /** Lets it run, and looks at every frame. */
    private fun run(frames: Int, name: String? = null): List<List<Float>> = (0 until frames).map {
        room.frames()
        if (folder != null && name != null && it % 2 == 0 && it < 48) strip += room.picture()
        shares()
    }.also { if (name != null) sheet(name) }

    private val folder = System.getenv("VITA_PICTURES")?.let(::File)
    private val strip = ArrayList<Bitmap>()

    /** Every second frame side by side, when somebody wants to look. */
    private fun sheet(name: String) {
        val all = strip.toList().also { strip.clear() }
        val folder = this.folder ?: return
        val wide = all[0].width / 4 + 6
        val high = all[0].height / 4 + 6
        val whole = Bitmap.createBitmap(wide * 8, high * ((all.size + 7) / 8), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(whole)
        all.forEachIndexed { at, one -> canvas.drawBitmap(one, null, Rect(at % 8 * wide, at / 8 * high, at % 8 * wide + wide - 6, at / 8 * high + high - 6), Paint(Paint.FILTER_BITMAP_FLAG)) }
        folder.mkdirs()
        File(folder, "passage-$name.png").outputStream().use { whole.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun List<List<Float>>.calm(what: String) {
        forEachIndexed { at, now -> assertTrue("$what, frame $at: $now", now.count { it > 0f } <= 1) }
        for (place in 0..4) zipWithNext().forEachIndexed { at, (a, b) -> assertTrue("$what, frame $at: ${Names[place]} jumps from ${a[place]} to ${b[place]}", abs(a[place] - b[place]) < 0.2f) }
    }

    @After fun end() = room.end()

    @Test
    fun `retained tabs stop collecting and resume in place`() {
        start()
        val home = requireNotNull(lives[0])
        val active = home.currentState
        assertTrue(active.isAtLeast(Lifecycle.State.STARTED))
        go(2)
        run(70)
        assertEquals(Lifecycle.State.CREATED, home.currentState)
        assertEquals(active, lives[2]?.currentState)
        go(0)
        run(70)
        assertTrue(home === lives[0])
        assertEquals(active, home.currentState)
        assertEquals(Lifecycle.State.CREATED, lives[2]?.currentState)
    }

    @Test
    fun `only the two places are on the way, one after the other`() {
        start()
        go(3)
        val way = run(70, "far")
        way.calm("Home to Usage")
        assertEquals("nothing else comes by", listOf(0f, 0f, 0f), listOf(1, 2, 4).map { place -> way.maxOf { it[place] } })
        assertEquals(1f, way.last()[3], 0f)
        assertFalse(passage.moving)
        go(0)
        val back = run(70, "back")
        back.calm("Usage to Home")
        val still = back.indexOfFirst { it[0] > 0.98f }
        assertTrue("about a third of a second: ${still * 8.3f} ms", still * 8.3f in 220f..400f)
    }

    @Test
    fun `a page is built before it moves, and nothing is composed on the way`() {
        start()
        go(2)
        var built = -1
        for (frame in 0 until 70) {
            room.frames()
            if (composed[2] > 0 && built < 0) built = frame
            if (passage.away(0) != 0f) { assertTrue("built before anything moves", built in 0..frame); break }
        }
        run(70)
        go(0)
        room.frames(2)
        val before = composed.toList()
        var frames = 0
        while (passage.moving) { room.frames(); if (passage.moving) assertEquals("composed on the way", before, composed.toList()); frames++ }
        assertTrue("it was on its way: $frames", frames > 15)
    }

    @Test
    fun `a page is built under the finger, so it comes at once, and is gone if it was not meant`() {
        start()
        passage.expect(2); room.frames(10)
        assertTrue("it is there before anybody has chosen it", composed[2] > 0)
        assertEquals("and not seen", 0f, shares()[2], 0f)
        go(2); room.frames(3)
        assertTrue("it moves at once: ${passage.away(0)}", passage.away(0) != 0f)
        run(60); go(0); run(60)

        passage.expect(3); room.frames(10); assertTrue(composed[3] > 0 && passage.has(3))
        passage.expect(null); room.frames(3)
        assertFalse("nothing keeps it", passage.has(3))
        assertFalse(passage.moving)
    }

    @Test
    fun `it can be turned around and sent on at any moment`() {
        start()
        go(3); run(60); go(0); run(60)
        for (after in listOf(3, 8, 12, 16, 22)) {
            go(3)
            val out = run(after)
            go(0)
            (out + run(60, "turned-$after".takeIf { after == 12 })).calm("turned round after $after")
            assertEquals(1f, shares()[0], 0f)

            go(2)
            val first = run(after)
            go(4)
            (first + run(80)).calm("sent on after $after")
            assertEquals("the last word counts", 1f, shares()[4], 0f)
            go(0); run(80)
        }
    }

    @Test
    fun `a finger holds it, and lets it go either way`() {
        start()
        passage.hold()
        val held = (1..20).map { passage.pull(it / 20f * 0.34f, 1); room.frames(); shares() }
        held.calm("pulled")
        assertTrue("some of the way, and still there: ${held.last()}", held.last()[0] in 0.1f..0.6f)
        val back = held.takeLast(1) + run(0).also { passage.settle() } + run(50)
        back.calm("let back")
        assertEquals(1f, shares()[0], 0f)

        // Caught on its way it stays under the finger.
        go(1); val going = run(20)
        passage.hold(); passage.pull(0f, 0); room.frames()
        (going + listOf(shares())).calm("caught")
        passage.settle(); run(60)
        assertEquals(1f, shares()[1], 0f)
    }

    @Test
    fun `it keeps where one was, and tells a screen reader once`() {
        start()
        room.scope.launch { lists[0]!!.scrollToItem(12, 30) }
        room.frames(4)
        fun panes() = room.root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false).mapNotNull { it.config.getOrNull(SemanticsProperties.PaneTitle) }
        assertEquals(listOf("Home"), panes())
        go(1)
        val said = (0 until 60).map { room.frames(); panes() }
        assertEquals("the new place, and only that", listOf(listOf("Pulls")), said.distinct().filter { it.isNotEmpty() })
        go(0); run(60)
        assertEquals(12 to 30, lists[0]!!.firstVisibleItemIndex to lists[0]!!.firstVisibleItemScrollOffset)
    }

    @Test
    fun `where words run from right to left, so do the pages`() = with(Density(2f)) {
        room = Showroom { }
        assertEquals("the next one comes from the right", 100f, aside(0.5f, 600f, ltr = true), 0.1f)
        assertEquals("and there from the left", -100f, aside(0.5f, 600f, ltr = false), 0.1f)
    }

    @Test
    fun `without animations it is a plain change`() {
        start(still = true)
        go(1); run(12)
        go(0)
        val way = run(4)
        assertEquals("there at once: $way", 1f, way.last()[0], 0f)
        assertTrue("with nothing in between: $way", way.all { now -> now.all { it == 0f || it == 1f } })
    }

    private companion object {
        val Names = listOf("Home", "Pulls", "Issues", "Usage", "Settings")
    }
}
