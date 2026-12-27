package dev.mako.vita.code

import android.view.KeyEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.ui.Route
import kotlin.random.Random
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Goes through the whole app at random, and looks after every step whether what must always hold still does, see [wrongs].
 * A failure prints its seed and the way there. `VITA_SEED` goes the same way again, `VITA_STEPS` goes further.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = Walk.Usual)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class Walk(usual: Long) {
    private val seed = System.getenv("VITA_SEED")?.toLong() ?: usual
    private val steps = System.getenv("VITA_STEPS")?.toInt() ?: 110

    @Test
    fun `wherever somebody goes, there is a way on and a way back`() = workday().use { mac ->
        with(Phone()) {
            join(mac)
            until("Home", 10_000) { sees("rm -rf build dist") }; turn(500)
            val chance = Random(seed)
            val hand = Hand(this)
            val way = ArrayList<String>()
            val found = LinkedHashMap<String, String>()
            var tried = ""
            // Advance every frame. During a rest only the background work needs real time.
            fun rest() = repeat(75) { frame(16, pause = it % 5 == 4) }
            fun plain(wrong: String) = wrong.replace(Regex("[0-9.]+"), "#")
            /** A menu says "Copied" for a moment before it folds away, which can take longer than a rest. What is wrong is still so a second later. */
            fun stay(): List<String> {
                val first = wrongs().ifEmpty { return emptyList() }.mapTo(HashSet(), ::plain)
                rest()
                return wrongs().filter { plain(it) in first }
            }
            fun step(): String {
                val stops = stops()
                fun pick(which: (androidx.compose.ui.semantics.SemanticsNode) -> Boolean) = stops.filter(which).randomOrNull(chance)
                val kind = chance.nextInt(100)
                return when {
                    kind < 40 -> pick { it.clicks && Never.none { no -> no in it.says() } }?.let { tried = "touch “${it.says().take(40)}”"; hand.tap(it.boundsInRoot.center); tried }
                    kind < 46 -> pick { it.config.getOrNull(SemanticsActions.OnLongClick) != null }?.let { hand.hold(it.boundsInRoot.center); "hold “${it.says().take(40)}”" }
                    kind < 58 -> { back(0); "Back" }
                    kind < 63 -> { val far = chance.nextFloat(); holdBack(far); if (chance.nextBoolean()) { cancelBack(); "Back held at $far and let go" } else { back(0); "Back held at $far and done" } }
                    kind < 69 -> listOf("done", "work", "ask", "allow").random(chance).let { follow("vitacode://threads/${mac.id}/$it"); "link to $it" }
                    kind < 75 -> Links.random(chance).let { follow("vitacode://$it"); "link to $it" }
                    kind < 80 -> { val x = activity.window.decorView.width / 2f; val y = activity.window.decorView.height / 2f; val by = (chance.nextFloat() - 0.5f) * y * 1.4f; hand.swipe(Offset(x, y), Offset(x, y + by), 6); "scroll by $by" }
                    kind < 84 -> pick { it.config.getOrNull(SemanticsActions.OnClick)?.label == word(dev.mako.vita.code.core.R.string.core_show_places) }?.let { val at = it.boundsInRoot.center; val by = if (chance.nextBoolean()) 260f else -260f; hand.swipe(at, at + Offset(by, 0f)); "swipe the capsule by $by" }
                    kind < 89 -> listOf(KeyEvent.KEYCODE_K, KeyEvent.KEYCODE_N, KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_COMMA, KeyEvent.KEYCODE_F, KeyEvent.KEYCODE_B, KeyEvent.KEYCODE_1).random(chance).let { ctrl(it); "Ctrl+${KeyEvent.keyCodeToString(it).removePrefix("KEYCODE_")}" }
                    kind < 94 -> Windows.random(chance).let { tried = "window $it"; fold(it); tried }
                    kind < 96 -> { leave(); come(); "away and back" }
                    kind < 97 -> { kill(); "killed and restored" }
                    else -> { mac.away = !mac.away; "the computer is ${if (mac.away) "gone" else "back"}" }
                } ?: "nothing to do"
            }
            repeat(steps) { at ->
                val what = try {
                    step().also { rest() }
                } catch (error: Throwable) {
                    throw AssertionError("Crashed at step $at, seed $seed, tried: $tried\n${way.takeLast(12).joinToString("\n")}\nBefore that:\n${found.values.joinToString("\n")}", error)
                }
                val space = workspace
                way += "$at  $what  → ${space.room} ${space.place} ${space.main.layers.map { it.screen }.map(::short)} side ${space.side.layers.map { it.screen }.map(::short)} over ${space.over.layers.map { it.screen }.map(::short)}${if (space.sheets.open) " sheet" else ""}"
                for (wrong in stay()) {
                    if (found.putIfAbsent(plain(wrong), "$wrong\n    ${way.takeLast(4).joinToString("\n    ")}") == null) shot("walk-$seed-$at")
                }
            }
            if (found.isNotEmpty()) fail("Seed $seed, ${found.size} things are wrong:\n${found.values.joinToString("\n")}")
            end()
        }
    }

    private fun short(route: Route) = route.toString().substringBefore(", title").take(60)

    internal companion object {
        const val Usual = "w411dp-h891dp-420dpi"

        /** What leads out of the app, changes the language under the walk, or needs the terminal's own library, which is only built for phones. */
        val Never = listOf("Language", "Sign in", "Remove", "Terminal")
        val Links = listOf("threads", "pull-requests", "issues", "settings", "settings/appearance", "settings/notifications", "settings/usage", "settings/projects", "new", "add-project", "home")
        val Windows = listOf(Usual, Usual, "w320dp-h568dp-xhdpi", "w448dp-h997dp-480dpi", "w673dp-h841dp-port-420dpi", "w1100dp-h800dp-land-mdpi", "w610dp-h960dp-port-mdpi", "w411dp-h420dp-420dpi")
    }
}

class WalkTest : Walk(8)

/** Other ways, side by side with the first. The last one begins on a tablet. */
class WalkOnTest : Walk(21)

@Config(sdk = [32], qualifiers = "w1100dp-h800dp-land-mdpi")
class WalkWideTest : Walk(34)
