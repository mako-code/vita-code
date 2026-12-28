package dev.mako.vita.code.composer

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private val Claude = """{"settings":{},"providers":[${StandInMac.provider("claude", "claudeAgent", "Claude", """"models":[{"slug":"opus","name":"Claude Opus 5.6","isDefault":true,"isCustom":false,"capabilities":{"optionDescriptors":[{"id":"effort","label":"Effort","type":"select","options":[{"id":"low","label":"Low"},{"id":"high","label":"High","isDefault":true}]}]}}]""")}]}"""

/** A new thread, written in the bar. */
internal class NewThreadTest : WritingTest() {
    @Test
    fun `automatic selection respects the switch and explicit destinations`() = with(stage) {
        until("the project") { "p" in host.shell.value.projects }
        val saved = TaskPlace(host.id, "p")
        val task = draft()
        fun choose(route: Route.NewThread) = firstPlace(graph, route, task, listOf(host))
        graph.prefs[ComposerPrefs.lastPlace] = saved
        assertEquals(saved, choose(Route.NewThread()))
        graph.prefs[DevicePrefs.useLastProject] = false
        assertEquals(null, choose(Route.NewThread()))
        assertEquals(saved, choose(Route.NewThread(host.id, "p")))
        task.place = saved
        assertEquals(saved, choose(Route.NewThread()))
        assertEquals(null, choose(Route.NewThread("missing", "p")))
        assertEquals(null, choose(Route.NewThread(host.id, "missing")))
        assertEquals("/new", choose(Route.NewThread(host.id, "p", worktreePath = "/new"))?.worktreePath)
        graph.prefs[DevicePrefs.useLastProject] = true
        assertEquals(null, choose(Route.NewThread("missing")))
    }

    @Test
    fun `it says what it will use, and everything can be changed there`() = with(stage) {
        mac.config = json(Claude)
        mac.answers["orchestration.launchThread"] = { json("{}") }
        show { NewThreadScreen(Route.NewThread(host.id, "p")) }
        until("the rows", 8_000) { sees("Project: ") && sees("Start: Now") }
        until("the model", 8_000) { words().any { it.startsWith("Model: Claude Opus 5.6") } }
        turn(600); shot("new-1-empty")
        assertTrue("the field is ready to write", asksForKeyboard)
        assertTrue("it asks", words().any { it == "What should happen?" })
        type("Make the settings page scroll as smoothly as the list"); keyboard(true); turn(400); shot("new-2-keyboard")
        assertTrue("the rows stay over the keyboard", sees("Start: Now"))
        // The plus has all there is to begin with.
        tap("Add photos or files"); turn(400); shot("new-3-plus")
        for (one in listOf("Camera", "Photos", "Mention", "Commands", "Browse files")) assertTrue("“$one” in ${words()}", sees(one))
        tap("Browse files"); assertTrue(opened.last() is Route.Files); keyboard(false)
        tap("Start: Now"); until("the times", 8_000) { sees("When should it start?") }; shot("new-4-start"); closeSheets()
        tap("Project: ", exact = false); until("the projects", 8_000) { sees("Where should it happen?") }; closeSheets()
        type("Make the settings page scroll"); tap("Send")
        until("it starts", 8_000) { opened.lastOrNull() is Route.Thread }
        assertEquals("p", mac.asked("orchestration.launchThread").single()["projectId"].str())
        assertFalse(graph.drafts.open(Drafts.task()).string.contains("settings"))
    }
}

private val TwoModels = """{"settings":{"favorites":[{"provider":"claude","model":"opus"},{"provider":"claude","model":"haiku"}]},"providers":[${StandInMac.provider("claude", "claudeAgent", "Claude", """"models":[{"slug":"opus","name":"Claude Opus 5.6","isDefault":true,"isCustom":false},{"slug":"haiku","name":"Claude Haiku 5.5","isCustom":false}]""")}]}"""

/** The model card over an open keyboard. */
internal class ModelRoomTest : WritingTest() {
    @Test
    fun `the keyboard steps aside for the models and comes back after them`() = with(stage) {
        mac.config = json(TwoModels)
        show { NewThreadScreen(Route.NewThread(host.id, "p")) }
        until("the usual model", 8_000) { words().any { it.startsWith("Model: Claude Opus 5.6") } }
        type("Some words"); keyboard(true); assertTrue(asksForKeyboard)
        tap("Model: ", exact = false); until("the models", 8_000) { sees("All models") }; turn(300)
        assertFalse("it made room", asksForKeyboard); keyboard(false)
        tap("Model: ", exact = false); until("the card is gone", 8_000) { !sees("All models") }; turn(300)
        assertTrue("and is back", asksForKeyboard)
    }
}

/** A model somebody tries is nobody's usual one until a task was sent with it. */
internal abstract class ModelMemoryBase : WritingTest() {
    protected fun page(draft: String) = with(stage) { show { NewThreadScreen(Route.NewThread(host.id, "p", draftId = draft)) } }
    protected fun says(model: String) = with(stage) { until("the model $model", 8_000) { words().any { it.startsWith("Model: $model") } } }
    protected fun pick(model: String) = with(stage) { tap("Model: ", exact = false); until("the models", 8_000) { sees(model) }; tap(model, exact = false); says(model); turn(400) }
}

internal class ModelMemoryTest : ModelMemoryBase() {
    @Test
    fun `a model becomes the usual one with the task that is sent, and not before`() = with(stage) {
        mac.config = json(TwoModels); mac.answers["orchestration.launchThread"] = { json("{}") }
        page("one"); says("Claude Opus 5.6"); pick("Claude Haiku 5.5")
        page("two"); says("Claude Opus 5.6")
        page("one"); says("Claude Haiku 5.5")
        type("Tidy up"); tap("Send"); until("it is sent", 8_000) { mac.asked("orchestration.launchThread").size == 1 }
        page("three"); says("Claude Haiku 5.5")
    }
}

/** A model that is picked in a chat is meant for that chat. */
internal class ModelInChatTest : ModelMemoryBase() {
    @Test
    fun `a chat takes another model, and new tasks begin as before`() = with(stage) {
        mac.config = json(TwoModels); mac.thread("t", """{"modelSelection":{"instanceId":"claude","model":"opus"},"providerInstanceId":"claude"}""", "{${StandInMac.Finished}}")
        thread(host, "t"); says("Claude Opus 5.6"); pick("Claude Haiku 5.5")
        until("the chat has it", 8_000) { mac.asked("thread.model-selection.set").isNotEmpty() }
        type("Go on"); tap("Send"); until("it is sent", 8_000) { mac.asked("message.dispatch").size == 1 }
        assertEquals("haiku", mac.asked("message.dispatch").single()["modelSelection"].obj()!!["model"].str())
        page("one"); says("Claude Opus 5.6")
    }
}

internal class ModelEffortKeptTest : ModelMemoryBase() {
    @Test
    fun `an effort that was set is still there after a look at another model`() = with(stage) {
        mac.config = json(TwoModels.replace(""""name":"Claude Opus 5.6",""", """"name":"Claude Opus 5.6","capabilities":{"optionDescriptors":[{"id":"effort","label":"Effort","type":"select","options":[{"id":"low","label":"Low"},{"id":"high","label":"High","isDefault":true}]}]},"""))
        page("one"); says("Claude Opus 5.6"); val draft = graph.drafts.open(Drafts.task("one"))
        draft.model = dev.mako.vita.protocol.ModelSelection("claude", "opus", json("""{"list":[{"id":"effort","value":"low"}]}""")["list"]); turn(400)
        val set = draft.model
        tap("Model: ", exact = false); until("the models", 8_000) { sees("Claude Haiku 5.5") }
        tap("Claude Haiku 5.5", exact = false); until("the other", 8_000) { draft.model?.model == "haiku" }; turn(300)
        tap("Claude Opus 5.6", exact = false); until("back", 8_000) { draft.model?.model == "opus" }
        assertEquals(set, draft.model)
    }
}

/** The same with the largest text on a small phone, where the rows become one line. */
@org.robolectric.annotation.Config(sdk = [35], qualifiers = "w360dp-h640dp-xhdpi")
internal class NewThreadSmallTest : WritingTest() {
    @Test
    fun `with no room for rows the choices stand on one line`() = with(stage) {
        mac.config = json(Claude)
        show {
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, 2f)) { NewThreadScreen(Route.NewThread(host.id, "p")) }
        }
        until("the choices", 8_000) { sees("Project: ") && sees("Start: Now") }
        until("the draft has focus") { writesIn() == "" && asksForKeyboard }
        type("Make the settings page scroll as smoothly as the list does, and check it on the phone"); turn(500); shot("new-large"); keyboard(true); turn(500); shot("new-large-keyboard")
        assertTrue("they can be touched", canTap(words().first { it.startsWith("Project: ") }))
        assertEquals("each only once", 1, words().count { it.startsWith("Start: ") })
        closeKeyboard()
        keyboard(false)
        assertFalse("resizing does not ask for the keyboard again", asksForKeyboard)
    }
}

/** A request over the message box while somebody writes. */
internal class RequestFoldTest : WritingTest() {
    @Test
    fun `a folded approval leaves room to write and comes back on request`() = with(stage) {
        mac.thread("t", """{"status":"running","activityRunStatus":"running","pendingRuntimeRequest":{"id":"q","kind":"command","createdAt":"${StandInMac.Then}"}}""",
            """{"runs":[{"id":"r","ordinal":1,"status":"running","userMessageId":"u","requestedAt":"${StandInMac.Then}","startedAt":"${StandInMac.Then}"}],"runtimeRequests":[{"id":"q","kind":"command","status":"pending","createdAt":"${StandInMac.Then}","responseCapability":{"type":"live"}}],"visibleTurnItems":[{"visibility":"local","sourceThreadId":"t","sourceItemId":"i","item":{"id":"i","threadId":"t","runId":"r","ordinal":2,"status":"in_progress","updatedAt":"${StandInMac.Then}","requestId":"q","type":"approval_request","requestKind":"command","prompt":"rm -rf build dist"}}]}""")
        thread(host, "t")
        until("the request", 8_000) { sees("Allow once") && canTap("Allow once") }; turn(400); shot("fold-1-open")
        tap("Approval"); turn(400)
        type("No, keep the build folder and only empty the cache"); keyboard(true); turn(500); shot("fold-2-typing")
        assertFalse("its buttons step aside: ${words()}", sees("Allow once")); assertTrue(sees("Run this command?")); assertTrue(sees("keep the build folder"))
        keyboard(false); turn(500)
        assertFalse(sees("Allow once"))
        tap("Approval"); turn(500)
        assertTrue("and are back", canTap("Allow once"))
    }
}
