package dev.mako.vita.code.thread

import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.protocol.TurnRecap
import dev.mako.vita.protocol.TurnRecaps
import java.io.File
import java.security.MessageDigest
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

internal const val Day = 24 * 3_600_000L

/** Some days of work on one thing, as an agent and its user write it. */
internal fun days(ago: Long = 6 * Day) = Script(System.currentTimeMillis() - ago).apply {
    fun pause(ms: Long = 5 * 3_600_000L) = later(ms)
    turn("The chats list stutters when I scroll fast. Find out **why** and make it smooth. No new libraries."); ran("rg -n toRow home", "Find where rows are made"); edited("${Script.Folder}/home/ThreadList.kt", Script.Diff, 182, 40)
    say("## The list holds 120 Hz now\n\nA fast fling used to drop **14%** of its frames, and after the change it drops none, measured over 1,900 frames on the Pixel. " + "Rows are prepared off the main thread in `ThreadStore`, and each row keeps its own state. ".repeat(5)); done(); pause()
    turn("Does that hold for a chat with two thousand rows as well?"); ran("tools/measure.sh pixel", "Measure scrolling on the Pixel", 41_000); say("Yes. With 2,000 rows it drops 2 frames out of 1,900, both while the first picture loads."); done(); pause()
    turn(null); told("Subagent Menus and rows finished"); say("The agent for the menus is back. It moved all four menus to the shared surface, and two tests still fail on the corner of the last row. " + "I am looking into the reason for both. ".repeat(7)); done(); pause(3_600_000)
    turn("Fix those two tests"); ran("./gradlew :home:test", "Run the tests", 41_000, exit = 1, status = "failed"); done(status = "failed"); pause()
    turn("Try again, the disk was full"); ran("./gradlew :home:test", "Run the tests", 41_000); say("Both tests pass now. The corner was read before the row had its place, so I wait for the first layout. " + "Nothing else needed to change for that. ".repeat(8)); done(); pause()
    turn("Rename ThreadStore to ChatStore everywhere"); ran("rg -l ThreadStore", "Find the name"); done(status = "interrupted"); pause()
    turn("Leave the name as it is. Write the change log for this week instead, in the words of somebody who uses the app and not in ours, and keep it under ten lines."); say("Here it is, eight lines long:\n\n- Lists scroll without a stutter, however long they are.\n- Menus open from what you touched.\n- Two crashes on older phones are gone."); done(); pause()
    turn("Good. Commit all of it"); ran("git commit -am \"Smooth lists\"", "Commit"); say("Committed as `4f1c2e9` on `smooth-list`. Nothing is pushed."); done()
}

/** Writes summaries for the chat that is shown next, the way the app keeps them. */
internal fun ThreadStage.recaps(vararg all: Pair<String, String>) {
    val hash = MessageDigest.getInstance("SHA-256").digest("${ThreadKey("mac${scenes + 1}", "t").environmentId}|t".toByteArray()).take(16).joinToString("") { "%02x".format(it) }
    val folder = File(graph.context.filesDir, "turn-recaps").apply { mkdirs() }
    File(folder, "$hash.json").writeText(TurnRecaps.encode(all.associate { (run, words) -> run to TurnRecap(words) }))
}

/** Folded turns in every look, to be looked at. One class for each, since Compose draws only for the first test of a process. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class FoldedTurnsLook(private val name: String, private val dark: Boolean = true, private val font: Float = 1f, private val films: Boolean = false) {
    @Test fun pictures() {
        assumeTrue(System.getenv("VITA_PICTURES") != null)
        val stage = ThreadStage(dark, font)
        try {
            with(stage) {
                show(Script.shell(), days().state())
                turn(1_500); shot("$name-1-end"); println("$name: ${words()}")
                repeat(4) { scroll(-3_000f) }; shot("$name-2-up")
                val row = "Does that hold for a chat with two thousand rows as well?"
                tap(row, long = true); shot("$name-3-menu"); goBack()
                tap(row, wait = 0); if (films) film("$name-4-unfold", 48, each = 2); turn(700); shot("$name-5-open")
                tap(say(R.string.thread_turn_fold), long = true); shot("$name-6-open-menu"); goBack()
                tap(say(R.string.thread_turn_fold), wait = 0); if (films) film("$name-7-fold", 48, each = 2); turn(700); shot("$name-8-folded")
                if (films) { mirrored = true; turn(600); shot("$name-9-mirrored"); mirrored = false }
            }
        } finally { stage.end() }
    }
}

class FoldedTurnsDarkPictures : FoldedTurnsLook("dark", films = true)
class FoldedTurnsLightPictures : FoldedTurnsLook("light", dark = false)
class FoldedTurnsLargePictures : FoldedTurnsLook("large", font = 2f)

@Config(sdk = [35], qualifiers = "w320dp-h640dp-320dpi", application = android.app.Application::class)
class FoldedTurnsNarrowPictures : FoldedTurnsLook("narrow")
