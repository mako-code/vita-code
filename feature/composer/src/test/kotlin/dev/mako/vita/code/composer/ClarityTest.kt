package dev.mako.vita.code.composer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.motion.LocalWaveVisibility
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val Dense = 2.625f

/** What a choice leads to is worked out from the choices, and never guessed. */
internal class ClarityRulesTest : StandInTest() {
    @Test
    fun `a folder is named as its computer writes it`() {
        assertEquals("/Users/sam/code/shop", wholePath("~/code/shop", "~/code/", "/Users/sam/code"))
        assertEquals("/Users/sam/code", wholePath("~/code/", "~/code/", "/Users/sam/code/"))
        assertEquals("C:\\code\\shop", wholePath("C:\\code\\shop", "C:\\code\\", "C:\\code\\"))
        assertEquals("not known yet", "~/code/shop", wholePath("~/code/shop", "~/code/", null))
    }

    @Test
    fun `a destination has the folder, the branch and the computer`() {
        val shop = ProjectShell("p", "Shop", workspaceRoot = "/Users/sam/shop", createdAt = 1)
        val place = TaskPlace("e", "p")
        fun leads(to: TaskPlace?, git: Boolean = true) = destinationOf(shop, to, git, "main", "main", "Studio")
        assertEquals("~/shop · main · Studio", leads(place))
        assertEquals("~/shop · payments · Studio", leads(place.copy(switchTo = "payments")))
        assertEquals("~/shop · new worktree from dev · Studio", leads(place.copy(newWorktree = true, branch = "dev")))
        assertEquals("~/other · Studio", leads(place.copy(worktreePath = "/Users/sam/other")))
        assertEquals("~/shop · Studio", leads(place, git = false))
        assertNull(leads(null))
    }

    @Test
    fun `the comparison finds what went and what came`() {
        fun words(from: String, to: String) = changedWords(from, to).let { (gone, new) -> gone.map(from::substring) to new.map(to::substring) }
        assertEquals(listOf("pls", "its broken") to listOf("Please", "today"), words("pls fix the login its broken", "Please fix the login today"))
        assertEquals(emptyList<String>() to emptyList<String>(), words("the same  words", "the same\nwords"))
        assertEquals(listOf("登") to listOf("退"), words("修复登录", "修复退录"))
        assertEquals(emptyList<String>() to listOf("all"), words("", "all"))
        val long = List(3_000) { "a$it" }.joinToString(" ")
        assertEquals("too long to compare word by word", 1, changedWords(long, long.replace('a', 'b')).first.size)
    }

    @Test
    fun `only options that differ are given back, and the effort stays`() {
        val options = """"capabilities":{"optionDescriptors":[{"id":"effort","label":"Effort","type":"select","options":[{"id":"low","label":"Low"},{"id":"high","label":"High","isDefault":true}]},{"id":"window","label":"Context","type":"select","options":[{"id":"200k","label":"200K","isDefault":true},{"id":"1m","label":"1M"}]},{"id":"fastMode","label":"Fast mode","type":"boolean"}]}"""
        val catalog = ModelCatalog.of(ServerConfig.of(json("""{"settings":{},"providers":[${StandInMac.provider("a", "claudeAgent", "Claude", """"models":[{"slug":"m","name":"M",$options}]""")}]}""")), null, null)
        var now = ModelSelection("a", "m")
        val usual = catalog.usualOptions(now, null)
        assertTrue(catalog.options(now).none { it.differs(usual[it.id]) })
        for ((id, value) in listOf("effort" to JsonPrimitive("low"), "window" to JsonPrimitive("1m"), "fastMode" to JsonPrimitive(true))) now = catalog.change(now, id, value)
        assertEquals(listOf("effort", "window", "fastMode"), catalog.options(now).filter { it.differs(usual[it.id]) }.map { it.id })
        val back = catalog.options(catalog.withUsual(now, listOf("window", "fastMode"), usual)).associateBy { it.id }
        assertEquals("200k", back.getValue("window").chosen?.id); assertFalse(back.getValue("fastMode").on); assertEquals("low", back.getValue("effort").chosen?.id)
    }

    @Test
    fun `models used last come first, and only those that can be used`() {
        val catalog = ModelCatalog.of(ServerConfig.of(json("""{"settings":{},"providers":[${StandInMac.provider("a", "codex", "Codex", """"models":[{"slug":"one","name":"One"},{"slug":"two","name":"Two"},{"slug":"three","name":"Three"},{"slug":"four","name":"Four"}]""")}]}""")), null, null)
        val models = catalog.providers.single().models
        assertEquals(listOf("three", "one"), recentOf(models, listOf("a:three", "b:gone", "a:one")).map { it.slug })
        assertEquals("three are enough", 3, recentOf(models, models.map { it.key }).size)
    }
}

/** The controls of the box keep their places and their distance. */
internal class ClarityDockTest : WritingTest() {
    @Test
    fun `the name of the model stays as it is with the first word`() = with(stage) {
        mac.thread("t", parts = "{${StandInMac.Running}}")
        show { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { Box(Modifier.width(340.dp)) { ChatDock(host.id, "t", host.thread("t"), NowState().apply { agents = DockAgents(3, 2) }) } } }
        until("the field") { sees("Add something while it works") }; turn(700)
        val before = place("Model:")
        type("Now the settings"); turn(700)
        assertEquals(before, place("Model:"))
        assertTrue("${place("Agents, ")} before ${place("Stop")}", place("Agents, ").right <= place("Stop").left)
    }

    @Test
    fun `at rest only the words give way, and the agents are gone before the button comes over them`() = with(stage) {
        var page by mutableFloatStateOf(1f)
        val now = NowState().apply { agents = DockAgents(140, 120); reading = true; line = NowLine(NowLine.Kind.Working, "Checking every one of the many panels of this long page one after the other") }
        mac.thread("t", parts = "{${StandInMac.Running}}")
        show { CompositionLocalProvider(LocalWaveVisibility provides { page }) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { ChatDock(host.id, "t", host.thread("t"), now) } } }
        until("the slim bar") { sees("Checking every one") && sees("Agents, ") }; turn(1_200); shot("clarity-slim")
        val agents = place("Agents, ")
        val button = listOf("Dictate", "Stop").firstNotNullOf { name -> if (canTap(name)) place(name) else null }
        assertTrue("$agents and $button", button.left - agents.right >= 8 * Dense - 1)
        assertTrue("a whole finger fits: $button", button.width >= 47 * Dense && button.height >= 47 * Dense)
        assertTrue(place("Checking every one").right <= agents.left + 1)
        page = 0.7f; turn(100); shot("clarity-slim-back")
        assertEquals(1f, besideKnob(1f)); assertEquals(0f, besideKnob(0.7f)); assertTrue(besideKnob(0.9f) in 0.5f..0.7f)
    }
}

internal class ClarityApprovalTest : StandInTest() {
    @Test
    fun `where it happens and how long the answer holds stand before the command`() = with(stage) {
        mac.thread("t", """{"latestRunId":"r1","worktreePath":"/Users/sam/code/shop-fix"}""", """{${StandInMac.Running},"runtimeRequests":[{"id":"q","kind":"command","status":"pending","createdAt":"${StandInMac.Then}","responseCapability":{"type":"live"}}],
            "visibleTurnItems":[{"visibility":"local","sourceThreadId":"t","sourceItemId":"i","item":{"id":"i","type":"approval_request","threadId":"t","runId":"r1","ordinal":2,"status":"in_progress","updatedAt":"${StandInMac.Then}","requestId":"q","requestKind":"command","prompt":"rm -rf build"}}]}""")
        thread(host, "t"); until("the request") { sees("rm -rf build") }; turn(900); shot("clarity-approval")
        val limits = place("On ${host.saved.label} in ~/code/shop-fix")
        assertTrue(sees("“Allow once” covers only this request."))
        assertTrue(place("Run this command?").bottom <= limits.top && limits.bottom <= place("rm -rf build").top)
        assertTrue(whole("Decline"))
    }
}

/** With the largest text on a small phone the two answers stand one below the other. */
internal class ClarityShortApprovalTest : StandInTest(look = "+w320dp-h480dp,2") {
    @Test
    fun `declining stays within reach under a long command`() = with(stage) {
        val command = (1..60).joinToString("\\n") { "echo step $it" }
        mac.thread("t", """{"latestRunId":"r1"}""", """{${StandInMac.Running},"runtimeRequests":[{"id":"q","kind":"command","status":"pending","createdAt":"${StandInMac.Then}","responseCapability":{"type":"live"}}],
            "visibleTurnItems":[{"visibility":"local","sourceThreadId":"t","sourceItemId":"i","item":{"id":"i","type":"approval_request","threadId":"t","runId":"r1","ordinal":2,"status":"in_progress","updatedAt":"${StandInMac.Then}","requestId":"q","requestKind":"command","prompt":"$command"}}]}""")
        thread(host, "t"); until("the request") { sees("echo step 1") }; turn(900); shot("clarity-approval-short")
        assertTrue("${place("Decline")}", whole("Decline")); assertFalse("the command was not read", canTap("Allow once"))
    }
}

internal class ClarityPolishTest : WritingTest() {
    @Test
    fun `both versions can be compared, and leaving changes nothing`() = with(stage) {
        val polish = "polish:${dev.mako.vita.code.data.Drafts.thread(host.id, "t")}"
        val mine = "pls fix the login its broken"
        thread(host, "t"); until("the box") { sees("Reply") || sees("Ask anything") }
        attach("note.txt"); type("$mine ${draft().string.trim()}".trim()); val whole = draft().string
        draft().text.edit { selection = TextRange(4, 7) }
        tap("Send", long = true); until("it works") { canTap("Cancel") }
        smart.finishes(polish, smart.asked.last().second.replace(mine, "Please fix the login today")); until("the new words") { "Please" in draft().string }; turn(900)
        val suggested = draft().string
        draft().text.edit { selection = TextRange(2) }

        tap("Show changes"); until("the comparison") { sees("What changed") && sees("Please fix the login today") }; turn(500); shot("clarity-changes")
        tap("Original"); until("the user's own") { sees(mine) }
        closeSheets(); turn(500)
        assertEquals(suggested, draft().string); assertEquals(TextRange(2), draft().text.selection); assertEquals(1, draft().liveFiles().size); assertTrue(canTap("Undo"))

        tap("Show changes"); until("again") { sees("What changed") }; turn(300); tap("Use original")
        until("their own words") { draft().string == whole }; turn(700)
        assertEquals("what was selected still is", TextRange(4, 7), draft().text.selection); assertEquals(1, draft().liveFiles().size)

        tap("Send", long = true); smart.finishes(polish, "Fix it."); until("other words") { "Fix it." in draft().string }; turn(900)
        tap("Show changes"); until("once more") { sees("What changed") }; turn(300)
        tap("Original"); until("both choices say which version they keep") { sees(mine) && canTap("Use original") && canTap("Use suggestion") }
        tap("Use suggestion"); turn(700)
        assertTrue("Fix it." in draft().string); assertFalse("it is decided", canTap("Undo") || sees("Show changes"))
    }
}

internal class ClaritySettingsTest : WritingTest() {
    @Test
    fun `a change says what it counts for, stays in place and can be taken back`() = with(stage) {
        mac.config = json("""{"settings":{},"providers":[${StandInMac.provider("claude", "claudeAgent", "Claude", """"models":[{"slug":"opus","name":"Claude Opus 5.6","isDefault":true}]""")}]}""")
        mac.thread("t", """{"modelSelection":{"instanceId":"claude","model":"opus"},"providerInstanceId":"claude","runtimeMode":"approval-required"}""", "{${StandInMac.Finished}}")
        thread(host, "t"); until("the chip") { sees("Model: Claude Opus 5.6") }; turn(400)
        fun card() { tap("Model: ", exact = false); until("the card") { sees("All models") }; turn(700) }
        card(); assertTrue(sees("Changes start with your next message.")); assertFalse(sees("Reset overrides"))
        assertTrue("whose account and which computer", sees("Claude · ${host.saved.label}"))
        val access = place("What the agent may do")
        val still = place("Plan first")
        assertTrue("permissions and planning share a row", access.right < still.left && still.center.y in access.top..access.bottom)
        tap("Plan first"); turn(300); assertEquals(true, draft().plan)
        assertTrue(states().any { "Changed from Off" in it } && canTap("Reset overrides"))
        assertEquals("it stays under the finger", still, place("Plan first"))
        tap("Close"); until("closed") { !sees("All models") }
        card()
        assertEquals("planning stays in place after reopening", still, place("Plan first"))
        assertEquals("permissions stay in place", access, place("What the agent may do"))
        shot("clarity-overrides")
        tap("Reset overrides"); turn(400); assertNull(draft().plan); assertNull(draft().runtimeMode); assertFalse(sees("Reset overrides") || states().any { "Changed from" in it })
    }
}

internal class ClaritySideChatTest : WritingTest() {
    @Test
    fun `after an answer in a side chat the way back has its name`() = with(stage) {
        fun side(parts: String) = mac.thread("side", """{"title":"Why","latestRunId":"r1","lineage":{"parentThreadId":"t","sideChat":true}}""", "{${StandInMac.Running}$parts}")
        mac.thread("t", """{"title":"Payments"}""", "{${StandInMac.Finished}}")
        side(""","runtimeRequests":[{"id":"q","kind":"command","status":"pending","createdAt":"${StandInMac.Then}","responseCapability":{"type":"live"}}],"visibleTurnItems":[{"visibility":"local","sourceThreadId":"side","sourceItemId":"i","item":{"id":"i","type":"approval_request","threadId":"side","runId":"r1","ordinal":2,"status":"in_progress","updatedAt":"${StandInMac.Then}","requestId":"q","requestKind":"command","prompt":"git status"}}]""")
        thread(host, "side"); until("the request") { sees("git status") }; assertFalse(sees("Side chat of"))
        until("it was read") { canTap("Decline") }; tap("Decline"); until("answered") { mac.asked("runtime-request.respond").single()["decision"].str() == "decline" }
        side(""); until("the way back") { sees("Side chat of Payments") }; turn(700); shot("clarity-return")
        tap("Return"); assertEquals("t", (opened.last() as Route.Thread).threadId); until("it goes") { !sees("Side chat of Payments") }
    }
}

internal class ClaritySourcesTest : StandInTest() {
    @Test
    fun `an account leads, and its row is there before the computer has answered`() = with(stage) {
        val answer = java.util.concurrent.CountDownLatch(1)
        mac.answers["server.discoverSourceControl"] = { answer.await(20, java.util.concurrent.TimeUnit.SECONDS); json("""{"sourceControlProviders":[{"kind":"github","label":"GitHub","status":"available","auth":{"status":"authenticated","account":{"_tag":"Some","value":"sam"},"host":{"_tag":"Some","value":"github.com"}}}]}""") }
        mac.answers["filesystem.browse"] = { json("""{"parentPath":"/Users/sam/code","entries":[{"name":"shop","fullPath":"/Users/sam/code/shop"}]}""") }
        show { AddProjectScreen(Route.AddProject(host.id), { _, _, _ -> RepositoryPage() }) }
        until("the ways") { sees("Browse repositories") && sees("Git address") }; turn(400)
        val first = place("Browse repositories").top; val below = place("Git address")
        assertFalse(canTap("Browse repositories"))
        answer.countDown(); until("the account") { canTap("Browse GitHub repositories") }; turn(400); shot("clarity-sources")
        assertEquals(first, place("Browse GitHub repositories").top, 1f); assertEquals(below, place("Git address"))
        assertTrue(sees("sam · Clones to ${host.saved.label}") && sees("Clone from a link to ${host.saved.label}"))
        assertTrue(place("Git address").top < place("Already on ").top)

        tap("Folder"); until("the folders") { sees("shop") }
        type("~/code/sh"); until("the whole path") { sees("On ${host.saved.label}: /Users/sam/code/sh") }; assertTrue(sees("shop")); shot("clarity-folder")
    }
}
