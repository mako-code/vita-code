package dev.mako.vita.code.composer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.theme.Vita
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The dock in each of its shapes. */
internal class DockTest : WritingTest() {
    @Test
    fun `one card says what happens, and rests while somebody reads`() = with(stage) {
        val now = NowState()
        var opened = 0
        mac.config = json("""{"settings":{},"providers":[${StandInMac.provider("claude", "claudeAgent", "Claude", """"models":[{"slug":"opus","name":"Claude Opus 5.6","isCustom":false,"capabilities":{"optionDescriptors":[{"id":"effort","label":"Effort","type":"select","options":[{"id":"low","label":"Low"},{"id":"high","label":"High","isDefault":true}]}]}}]""")}]}""")
        mac.thread("t", """{"modelSelection":{"instanceId":"claude","model":"opus"},"providerInstanceId":"claude"}""", "{${StandInMac.Running}}")
        show { Box(Modifier.fillMaxSize().background(Vita.colors.ground), contentAlignment = Alignment.BottomCenter) { ChatDock(host.id, "t", host.thread("t"), now, onNow = { opened++ }) } }
        until("the field") { sees("Add something while it works") }; shot("1-works-without-line")
        // The conversation says it at its end, so the box does not say it again.
        turn(900); val before = place("Add something while it works")
        now.line = NowLine(NowLine.Kind.Working, "Editing ThreadList.kt"); turn(900); shot("2-works")
        assertFalse("said twice", sees("Editing ThreadList.kt")); assertEquals("and nothing moves", before, place("Add something while it works"))
        assertTrue("the model is named with the dock closed", words().any { "Claude Opus 5.6" in it })
        assertTrue("the chip is a button", words().any { it.startsWith("Model:") && canTap(it) }); assertFalse("what the agent may do is in the card of the model", words().any { it.startsWith("Permissions") })
        now.reading = true; turn(1_200); shot("3-slim-works"); assertTrue(sees("Editing ThreadList.kt"))
        now.line = null; turn(900); shot("4-slim")
        now.reading = false; turn(900)
        type("Now the same for the settings page"); turn(700); shot("5-text"); assertTrue("send and stop stand side by side", canTap("Stop"))
        type((1..30).joinToString(" ") { "The settings page should scroll as smoothly as the list does." }); turn(900); shot("6-long")
        draft().clear(); now.line = NowLine(NowLine.Kind.Waiting, "Waiting for your answer"); turn(900); shot("7-waits")
        // What the conversation does not show stays. A touch opens it, also one that is not quite still.
        now.line = NowLine(NowLine.Kind.Trouble, "Tower Mac can't be reached"); turn(900)
        tap("Tower Mac can't be reached"); assertEquals(1, opened)
        for ((x, y) in listOf(5f to 0f, 14f to 3f, -14f to -3f)) { val times = opened; finger("Tower Mac can't be reached", x, y); assertEquals("moved by $x, $y", times + 1, opened) }
        assertEquals("one thing for a screen reader", listOf("Tower Mac can't be reached"), spoken().filter { "Tower Mac" in it })
        keyboard(true); turn(600); shot("8-keyboard"); keyboard(false)
        now.line = NowLine(NowLine.Kind.Trouble, "Tower Mac can't be reached, and what it did since this morning is not here yet"); turn(900); shot("9-goes-on")
        val times = opened; finger("Tower Mac can't be reached", -120f, 4f); assertEquals("it was only read on", times, opened); shot("10-read-on")
        finger("Tower Mac can't be reached", -4f, 2f); assertEquals(times + 1, opened)
    }
}

/** The card that grows out of the model. */
internal class RunSettingsTest : WritingTest() {
    @Test
    fun `the model and its effort are one visit`() = with(stage) {
        fun levels(vararg all: String) = all.joinToString { """{"id":"$it","label":"${it.replaceFirstChar(Char::uppercase)}"${if (it == "high") ""","isDefault":true""" else ""}}""" }
        fun model(slug: String, name: String) = """{"slug":"$slug","name":"$name","isCustom":false,"capabilities":{"optionDescriptors":[{"id":"effort","label":"Effort","type":"select","options":[${levels("low", "medium", "high", "max")}]},{"id":"fastMode","label":"Fast mode","type":"boolean"}]}}"""
        val limits = """"usageLimits":{"windows":[{"id":"five_hour","label":"5 hours","usedPercent":34},{"id":"seven_day","label":"Week","usedPercent":61}]}"""
        val spent = """"usageLimits":{"windows":[{"id":"five_hour","label":"5 hours","usedPercent":91}]}"""
        mac.config = json("""{"settings":{"favorites":[{"provider":"claude","model":"opus"},{"provider":"claude","model":"haiku"},{"provider":"codex","model":"astra"}]},"providers":[${StandInMac.provider("claude", "claudeAgent", "Claude", """"models":[${model("opus", "Claude Opus 5.6")},${model("haiku", "Claude Haiku 5.5")}],$limits""")},${StandInMac.provider("codex", "codex", "Codex", """"models":[${model("astra", "GPT-6.3 Astra")}],$spent""")}]}""")
        mac.thread("t", """{"modelSelection":{"instanceId":"claude","model":"opus"},"providerInstanceId":"claude"}""", "{}")
        show { Box(Modifier.fillMaxSize().background(Vita.colors.ground), contentAlignment = Alignment.BottomCenter) { ChatDock(host.id, "t", host.thread("t"), remember { NowState() }) } }
        until("the chip") { words().any { "Claude Opus 5.6" in it } }; type("Now the same for the settings page"); turn(400)
        fun saved() = mac.asked("thread.model-selection.set").map { it["modelSelection"].toString() }
        tap("Model: Claude Opus 5.6", exact = false); until("the card") { sees("All models") }; turn(900); shot("1-card")
        assertFalse("the other level is not there", sees("Find a model"))
        tap("Claude Haiku 5.5", exact = false); until("it is saved") { saved().any { "haiku" in it } }; assertTrue("the card stays", sees("All models")); turn(400); shot("2-haiku")
        tap("Fast mode"); until("fast") { saved().any { "fastMode" in it && "true" in it } }
        tap("Plan first"); turn(300); assertEquals(true, draft().plan)
        keyboard(true); turn(600); shot("3-keyboard"); keyboard(false)
        tap("Close"); until("closed") { !sees("All models") }; shot("4-closed")
        tap("Model: Claude Haiku", exact = false); until("again") { sees("All models") }; tap("All models"); until("all of them") { sees("Find a model") }; turn(500); assertFalse("the first level is gone", spoken().any { "What the agent may do" in it })
    }
}

/** A choice in the model card is no reason to write. */
internal class QuietKeyboardTest : WritingTest() {
    @Test
    fun `another model leaves the keyboard closed`() = with(stage) {
        fun model(slug: String, name: String) = """{"slug":"$slug","name":"$name","isCustom":false}"""
        mac.config = json("""{"settings":{"favorites":[{"provider":"claude","model":"opus"},{"provider":"codex","model":"astra"}]},"providers":[${StandInMac.provider("claude", "claudeAgent", "Claude", """"models":[${model("opus", "Claude Opus 5.6")}],"skills":[{"name":"deploy","path":"/s","enabled":true}]""")},${StandInMac.provider("codex", "codex", "Codex", """"models":[${model("astra", "GPT-6.3 Astra")}]""")}]}""")
        mac.thread("t", """{"modelSelection":{"instanceId":"claude","model":"opus"},"providerInstanceId":"claude"}""", "{}")
        thread(host, "t"); until("the chip") { sees("Model: Claude Opus 5.6") }
        type("Some words"); closeKeyboard(); assertFalse(asksForKeyboard)
        tap("Model:", exact = false); until("the card") { sees("All models") }; turn(500)
        tap("GPT-6.3 Astra", exact = false); until("chosen") { sees("Model: GPT-6.3 Astra") }; turn(600)
        assertFalse("the keyboard stays away", asksForKeyboard); assertTrue("and the card stays", sees("All models"))
    }
}
