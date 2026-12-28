package dev.mako.vita.code.composer

import dev.mako.vita.code.data.DraftNote
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.resetCredits
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

@Config(qualifiers = "w640dp-h240dp-land-420dpi")
internal class ShortStatusLinesBugsTest : StandInTest() {
    @Test
    fun `status lines leave room for sending in split screen`() = with(stage) {
        draft().setText("A reply")
        draft().notice = (1..8).joinToString("\n") { "File $it failed" }
        draft().freshSession = true
        thread(host, "t")
        until("the composer") { sees("Keep it") && sees("Send") }
        turn(700)
        assertTrue("send is in sight", whole("Send"))
        readCard()
        assertTrue("the last status action is reachable", whole("Keep it"))
    }
}

@Config(qualifiers = "w320dp-h640dp-xhdpi")
internal class CompactComposerTest : StandInTest(look = "2") {
    private val key = "task:refused"
    private val prompt = "Move the payment form to the new API"

    private fun rejectedTask(fromLink: Boolean = false) = with(stage) {
        val task = graph.drafts.open(key)
        task.setText(prompt)
        task.notes = buildList {
            if (fromLink) add(DraftNote(DraftNote.Kind.PromptFromLink))
            add(DraftNote(DraftNote.Kind.WorktreeChanged))
        }
        show { NewThreadScreen(Route.NewThread(host.id, "p", draftId = key)) }
        until("the reason and the draft") { sees("Your text and files") && sees(prompt) }
        turn(800)
    }

    @Test
    fun `a long rejection scrolls without covering the draft or its controls`() = with(stage) {
        rejectedTask()
        shot("task-notices-refused")
        assertTrue("send stays in the window", whole("Send"))
        tap(prompt)
        keyboard(true)
        shot("task-notices-typing")
        readCard()
        shot("task-notices-read")
        val end = place("Your text and files")
        assertTrue("the end of the error is in sight", end.height > 0 && end.bottom >= lies("Your text and files").bottom - 1)
        val field = place(prompt)
        assertTrue("the draft starts after the error", field.height > 0 && field.top >= end.bottom)
        assertTrue("send stays above the keyboard", whole("Send") && place("Send").bottom <= tall * 0.62f + 1)
        assertEquals(prompt, writesIn())
        type("Try again")
        assertEquals("Try again", graph.drafts.open(key).string)
    }

    @Test
    @Config(qualifiers = "w640dp-h240dp-land-420dpi")
    fun `a refused task keeps the draft and send above a landscape keyboard`() = with(stage) {
        rejectedTask()
        tap(prompt)
        keyboard(true)
        shot("task-notices-land")
        assertTrue("send stays above the keyboard", whole("Send") && place("Send").bottom <= tall * 0.62f + 1)
        assertTrue("the draft is readable", place(prompt).height > 0)
        keyboard(false)
        readCard()
        assertTrue("the project picker is reachable", whole("Project: Shop"))
    }

    @Test
    fun `a failed start shows the reason first and keeps the link warning`() = with(stage) {
        rejectedTask(fromLink = true)
        val heading = place("Could not start")
        assertTrue("the reason is visible before scrolling", heading.height > 0 && place("The pull request").height > 0)
        assertTrue("the warning follows the refusal", lies("This prompt came").top > heading.bottom)
        tap("Dismiss", first = true)
        until("the reason is dismissed") { !sees("Could not start") }
        assertTrue("the link warning remains", place("This prompt came").height > 0)
        assertEquals(prompt, graph.drafts.open(key).string)
    }

    @Test
    @Config(qualifiers = "de-w320dp-h640dp-xhdpi")
    fun `a wide reset button goes below the credit instead of splitting words`() = with(stage) {
        val usage = """"usageLimits":{"windows":[{"id":"w","label":"Weekly","usedPercent":97}],"resetCredits":{"availableCount":2,"nextExpiresAt":"2030-04-01T00:00:00Z"}}"""
        val account = json(StandInMac.provider("codex", "codex", "Codex", usage))
        mac.config = JsonObject(mac.config + ("providers" to JsonArray(listOf(account))))
        until("the reset credit") { host.config.value?.providers?.any { it.instanceId == "codex" && it.limits?.resetCredits != null } == true }
        val config = host.config.value!!
        val credit = resetCredits(config.providers.single { it.instanceId == "codex" }.limits).single()
        val use = Language.resources.getString(R.string.composer_use)
        val provider = ModelCatalog.of(config, null, null).provider("codex")
        sheet { UsageSheet(host, provider) }
        until("the usage card") { sees(use) }
        turn(800)
        readCard()
        shot("task-notices-reset")
        val label = place(credit.summary)
        assertTrue("the credit has the full row", label.height > 0 && place(use).top > label.bottom)
        assertTrue("the button is fully visible", whole(use))
        tap(use)
        until("confirmation") { sees(Language.resources.getString(R.string.composer_use_it)) }
        assertTrue(mac.asked("provider.consumeResetCredit").isEmpty())
    }
}
