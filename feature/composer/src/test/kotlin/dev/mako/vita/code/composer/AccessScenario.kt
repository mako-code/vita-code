package dev.mako.vita.code.composer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.mako.vita.code.PicturesOnRequest
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Feel
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** What the agent may do, in the card of the model. */
internal class AccessTest : WritingTest() {
    @Test
    fun `what the agent may do unfolds in the card and is chosen there`() = with(stage) {
        val felt = mutableListOf<Feel>()
        prepare(mac)
        // The organization ends at "auto", and Claude's own settings take "auto" away.
        mac.config = cardConfig(""","managedPolicy":{"organization":"Acme","limits":{"maxRuntimeMode":"auto"}}""")
        mac.answers["server.getProviderRuntimeModeLimits"] = { json("""{"limits":[{"mode":"auto","reason":"user-settings"}]}""") }
        dock(this)
        tap("Model: Claude Opus 5.6", exact = false); until("the card") { sees("All models") }; turn(900)
        val row = "What the agent may do"
        assertTrue("the row says what is chosen: ${states()}", "Ask before everything, folded" in states())
        assertFalse(sees("Decide by itself"))
        val before = place(row); val plan = place("Plan first")
        // It rises on one spring: every picture a little further, never a leap (two frames may pass between two looks) and never back.
        finger(row, 0f, 0f, wait = 0)
        val way = List(60) { place(row).top.also { turn(8) } } + place(row).top
        assertTrue("$way", way.zipWithNext().all { (a, b) -> b <= a + 0.5f && a - b < 0.35f * (before.top - way.last()) } && way.last() < before.top - 300)
        turn(600)
        val firstChoice = place("Ask before everything")
        assertTrue("the choices open below both buttons", maxOf(place(row).bottom, place("Plan first").bottom) < firstChoice.top)
        assertTrue("the last choice stays in reach", place("Full access").top > firstChoice.bottom && place("Full access").bottom <= pane().bottom)
        assertTrue("each with its line", sees("Changes files by itself. Asks before commands."))
        assertTrue("and why one can't be had", sees("Your Claude settings do not allow this.") && sees("The policy of Acme allows up to"))
        assertFalse(canTap("Full access")); assertFalse(canTap("Decide by itself")); assertFalse("no second sheet", sheets.open)
        Haptics.listener = { feel, _ -> felt += feel }
        tap("Edit files, ask for the rest"); turn(200)
        assertTrue("the bar is seen to arrive", sees("Changes files by itself.")); turn(1_500); Haptics.listener = null
        assertFalse("then it folds up", sees("Changes files by itself.")); assertTrue("the card stays", sees("All models"))
        assertTrue("${states()}", "Edit files, ask for the rest, Changed from Ask before everything, folded" in states())
        assertEquals("the adjacent control returns to its place", plan, place("Plan first")); shot("card-chosen")
        type("Go on"); tap("Close"); until("closed") { !sees("All models") }; tap("Send")
        until("sent") { mac.asked("thread.runtime-mode.set").isNotEmpty() || mac.asked("message.dispatch").isNotEmpty() }
        assertEquals("auto-accept-edits", mac.asked("thread.runtime-mode.set").last()["runtimeMode"].str())
    }
}

internal class AccessLargeTest : WritingTest(look = "2") {
    private val button = "What the agent may do"
    private val current = "Ask before everything"
    private val explanation = "Runs commands and changes files without asking."

    private fun openPermissions() = with(stage) {
        prepare(mac)
        dock(this)
        tap("Claude Opus 5.6", exact = false)
        until("the card") { sees("All models") }
        turn(800)
        if (!whole(button)) finger("All models", 0f, -205f, wait = 900)
        assertTrue("permissions are in reach", whole(button))
        finger(button, 0f, 0f, wait = 0)
    }

    @Test
    fun `the enlarged permissions list shows what full access allows`() = with(stage) {
        openPermissions()
        turn(900)
        assertTrue("the first level stays in reach", whole(current))
        assertEquals("the explanation fits without scrolling", lies(explanation).height, place(explanation).height, 1f)
        shot("access-large-expanded")
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun `a tall permissions list opens on the selected row without moving past it`() = with(stage) {
        openPermissions()
        val path = List(40) {
            turn(16)
            if (sees(current)) lies(current).top else null
        }.filterNotNull()
        assertTrue("the current permission is visible", whole(current))
        val edge = pane().top
        assertTrue("the choice never slides off the top: $path", path.isNotEmpty() && path.all { it >= edge })
        assertTrue("no second scroll to reveal it: $path", path.zipWithNext().all { (a, b) -> b <= a + 1f })
        shot("access-small-expanded")

        finger("Edit files, ask for the rest", 0f, -250f, wait = 900)
        assertEquals("one swipe reaches the last line", lies(explanation).height, place(explanation).height, 1f)
        finger("Decide by itself", 0f, 0f, wait = 1_300)
        assertTrue("the button returns after choosing", whole(button))
        finger(button, 0f, 0f, wait = 900)
        assertTrue("the new selection is visible on reopening", whole("Decide by itself"))
        shot("access-small-chosen")
    }
}

/** The answer that says what is not allowed comes at any moment, also in the frame in which the bar builds the card. Handed in, it was lost there every second time. */
internal class AccessLateTest : WritingTest() {
    @Test
    fun `whenever the reason comes, the card shows the newest one`() = with(stage) {
        prepare(mac)
        val wrong = ArrayList<String>()
        var late = 0L; var user = true
        mac.answers["server.getProviderRuntimeModeLimits"] = { Thread.sleep(late); json("""{"limits":[{"mode":"auto","reason":"${if (user) "user-settings" else "project-settings"}"}]}""") }
        dock(this)
        tap("Model: Claude Opus 5.6", exact = false); until("the card") { sees("All models") }; turn(600)
        tap("What the agent may do"); turn(500); tap("Close"); until("closed") { !sees("All models") }
        for (round in 0 until 24) {
            late = round % 12L; user = !user
            tap("Model: Claude Opus 5.6", exact = false); until("the card") { sees("All models") }; turn(250); tap("What the agent may do"); turn(350)
            val row = words().filter { "do not allow this" in it }
            if (row.none { ("Your Claude" in it) == user }) wrong += "$round/$late ms: $row"
            tap("Close"); until("closed") { !sees("All models") }; turn(100)
        }
        assertEquals("what it says is old or missing", emptyList<String>(), wrong)
    }
}

private fun cardConfig(more: String = "") = json(
    """{"settings":{"favorites":[{"provider":"claude","model":"opus"},{"provider":"codex","model":"astra"},{"provider":"claude","model":"haiku"}]}$more,"providers":[${StandInMac.provider("claude", "claudeAgent", "Claude", """"models":[${model("opus", "Claude Opus 5.6")},${model("haiku", "Claude Haiku 5.5")}],"usageLimits":{"windows":[{"id":"five_hour","label":"5 hours","usedPercent":44}]}""")},${StandInMac.provider("codex", "codex", "Codex", """"models":[${model("astra", "GPT-6.3 Astra")}],"usageLimits":{"windows":[{"id":"five_hour","label":"5 hours","usedPercent":29}]}""")}]}""",
)

private fun model(slug: String, name: String) =
    """{"slug":"$slug","name":"$name","isCustom":false,"capabilities":{"optionDescriptors":[{"id":"effort","label":"Reasoning","type":"select","options":[{"id":"low","label":"Low"},{"id":"medium","label":"Medium"},{"id":"high","label":"High","isDefault":true},{"id":"xhigh","label":"Extra High"},{"id":"max","label":"Max"}]},{"id":"fastMode","label":"Fast mode","type":"boolean"}]}}"""

private fun prepare(mac: StandInMac) {
    mac.config = cardConfig()
    mac.thread("t", """{"modelSelection":{"instanceId":"claude","model":"opus"},"providerInstanceId":"claude","runtimeMode":"approval-required"}""", "{}")
}

private fun StandInTest.dock(stage: Stage) = with(stage) {
    val host = graph.environments.connections.value!!.first()
    show { Box(Modifier.fillMaxSize().background(Vita.colors.ground), contentAlignment = Alignment.BottomCenter) { ChatDock(host.id, "t", host.thread("t"), remember { NowState() }) } }
    until("the chip") { words().any { "Claude Opus 5.6" in it } }; turn(400)
}

/** The card folded, on its way and unfolded, to look at when VITA_PICTURES names a folder. */
@RunWith(PicturesOnRequest::class)
internal abstract class AccessPictures(private val name: String, look: String) : WritingTest(look = look) {
    @Test
    fun pictures() = with(stage) {
        prepare(mac)
        dock(this)
        val row = dev.mako.vita.code.data.Language.resources.getString(R.string.composer_what_the_agent_may_do)
        tap("Claude Opus 5.6", exact = false); turn(1_400); shot("card-$name")
        finger(row, 0f, 0f, wait = 0)
        repeat(8) { shot("card-$name-way$it"); turn(32) }
        turn(1_200); shot("card-$name-open")
    }
}

internal class AccessDarkPictures : AccessPictures("dark", "")
internal class AccessLightPictures : AccessPictures("light", "light")
internal class AccessLargePictures : AccessPictures("large", "2")
internal class AccessSmallPictures : AccessPictures("small", "+w320dp-h640dp")
internal class AccessGermanPictures : AccessPictures("german", "+de,light")
internal class AccessJapanesePictures : AccessPictures("japanese", "+ja")
