package dev.mako.vita.code

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.AnnotatedString
import dev.mako.vita.code.data.Draft
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A computer whose own text model writes, so that a draft takes the whole way through the app. */
internal fun writer() = StandInMac("""{"threadSettlement":true,"freshContext":true}""").apply {
    config = json("""{"settings":{"textGenerationModelSelection":{"instanceId":"codex","model":"m"}},"providers":[${StandInMac.provider("codex", "codex", "Codex", """"models":[{"slug":"m","name":"GPT-6.3-Astra","isDefault":true}]""")}]}""")
}

/** Has the next message for [talk] written, as Home and the chat do, and waits until [says] stands in the field. */
internal fun Phone.drafts(mac: StandInMac, host: EnvironmentConnection, id: String, writes: String, says: String): Draft {
    val key = Drafts.thread(host.id, id)
    val draft = graph.drafts.open(key)
    draft.clear(); turn(700)
    mac.texts.writes = { writes }
    graph.smart.draftReply(key, ThreadKey(host.id, id))
    val task = graph.smart.task(key)
    try { until("the draft") { says in draft.string } } catch (error: AssertionError) { throw AssertionError("${mac.texts.asked.size} asked, says ${task.error}, wrote “${task.text}”, stands “${draft.string}”", error) }
    return draft
}

/** What a message leaves to the user, in the whole app. */
abstract class GapPictures(private val name: String, private val light: Boolean = false, private val font: Float = 1f, private val small: Boolean = false) {
    private val asked = "The export works now and all 212 tests pass. For the file itself I can write CSV or JSON: JSON keeps nested fields, CSV opens in Excel. Which one do you want?"

    @Test
    fun look() = writer().use { mac ->
        RuntimeEnvironment.setFontScale(font)
        val talk = Talk(mac, "t", "Export of the orders").apply { turn("Build an export for the orders", "I have looked at how orders are stored. Lines and addresses are nested, so a flat file needs a decision about them."); turn("Go on", asked); tell() }
        with(Phone()) {
            graph.prefs[AppearancePrefs.mode] = if (light) ThemeMode.Light else ThemeMode.Dark
            val host = join(mac); until("Home") { sees("Export of the orders") }; turn(600)
            follow("vitacode://threads/${host.id}/${talk.id}"); until("the conversation", 12_000) { sees("all 212 tests pass") }; turn(1_200)
            fun scene(at: String, writes: String, says: String) = drafts(mac, host, talk.id, writes, says).also { turn(1_800); shot("$name-$at") }

            val two = scene("1-two", "Go with [CSV | Which format should the export have? | JSON]. Make sure that nothing of the nested fields gets lost, add a test that exports a record with nested data, and show me the file it writes.", "Go with CSV")
            assertTrue("${two.gaps}", two.gaps.size == 1)
            back(); turn(700); shot("$name-1-two-closed")
            scene("2-three", "Handle nested fields like this: [flatten them into dotted column names | What should happen to nested fields? | keep them as one column with JSON in it | write a second file with one row for each line of an order]. Then add a test for it.", "Handle nested")
            scene("3-none", "Yes, but write the release notes first. Then send it to [which customer?] and tell me when it is out.", "which customer?")
            // One touch into the box brings the keyboard, and what is typed stands in the message at once.
            fun box() = stops().last { it.says().startsWith("Your answer") }.config
            box()[SemanticsActions.OnClick].action!!(); turn(100)
            keyboard(if (small) 520 else 900); turn(900); shot("$name-4-keyboard"); box()[SemanticsActions.SetText].action!!(AnnotatedString("Miller & Sons")); turn(900); shot("$name-4-keyboard-typed"); keyboard(0); turn(700)
            scene("5-two-gaps", "Go with [CSV | Which format? | JSON] and send the first export to [Which customer gets it? | Miller | Novak & Sons]. Show me the file before it goes out.", "Go with CSV")
            back(); turn(700); shot("$name-5-two-gaps-closed")
            end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GapDarkPictures : GapPictures("dark")

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GapLightPictures : GapPictures("light", light = true)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GapLargePictures : GapPictures("large", font = 2f)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp-320dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GapSmallPictures : GapPictures("small", light = true, small = true)
