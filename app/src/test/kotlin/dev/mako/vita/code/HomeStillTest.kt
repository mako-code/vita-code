package dev.mako.vita.code

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.testing.Moves
import dev.mako.vita.code.testing.Office
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Looks at every thread on the screen, frame by frame. */
internal class Eye(private val phone: Phone) {
    private val density = phone.activity.resources.displayMetrics.density
    val seen = Moves(800f)
    val now get() = seen.now
    val places get() = seen.places

    private fun roots(view: View): List<RootForTest> = (if (view is RootForTest) listOf(view) else emptyList()) + if (view is ViewGroup) (0 until view.childCount).flatMap { roots(view.getChildAt(it)) } else emptyList()

    /** Names on the rows, and not where the headline tells them. */
    fun look(): Map<String, Float> = buildMap {
        for (root in roots(phone.activity.window.decorView)) for (node in root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)) {
            if (!node.layoutInfo.isPlaced || node.config.getOrNull(SemanticsProperties.EditableText) != null) continue
            val said = with(node.config) { getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
            val name = said.firstNotNullOfOrNull { Known.find(it)?.value } ?: continue
            putIfAbsent(name, node.positionInRoot.y / density)
        }
    }

    fun frame() {
        val start = System.nanoTime()
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        roots(phone.activity.window.decorView).forEach { it.measureAndLayoutForTest() }
        seen.see(look())
        Thread.sleep((16 - (System.nanoTime() - start) / 1_000_000).coerceAtLeast(0))
    }

    fun watch(ms: Long, each: () -> Unit = {}) {
        val end = System.currentTimeMillis() + ms
        var pictures = 0L
        while (System.currentTimeMillis() < end || pictures * 16 < ms) { each(); frame(); pictures++ }
    }

    fun order() = places.entries.sortedBy { it.value }.map { it.key }

    private companion object { val Known = Regex("^Task \\d\\d") }
}

/** The same in the whole app, bar and all. How they behave in detail is tested in feature/home. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeStillTest {
    @Test
    fun `thirty agents on two computers move nothing under a hand`() = Office(7).use { office ->
        with(Phone()) {
            office.macs.forEach { join(it) }
            until("the agents") { sees("Task 00") }
            for (place in listOf("Home")) {
                elapsed(1_500)
                val eye = Eye(this)
                val hand = Hand(this)
                hand.down(Offset(500f, 1_300f))
                eye.watch(250)
                val before = eye.seen.all.size
                var next = 0L
                eye.watch(2_000) { if (eye.now > next) { office.next(); next = eye.now + 200 } }
                hand.cancel(Offset(500f, 1_300f))
                eye.watch(700)
                eye.seen.tell(place, before)
                assertEquals("nothing moves on $place", emptyList<String>(), eye.seen.since(before))
            }
            end()
        }
    }
}
