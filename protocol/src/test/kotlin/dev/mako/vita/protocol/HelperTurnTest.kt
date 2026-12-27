package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun fields(json: String, more: Map<String, String>) =
    JsonObject(more.mapValues { JsonPrimitive(it.value) } + mapOf("ordinal" to JsonPrimitive(1)) + (WireJson.parseToJsonElement(json) as JsonObject))

/** An entry or a run with only what a test is about. */
internal fun helperItem(json: String) = WireJson.decodeFromJsonElement(TurnItem.serializer(), fields(json, mapOf("threadId" to "t", "status" to "completed", "updatedAt" to "2026-11-29T10:00:00Z")))
internal fun helperRun(json: String) = WireJson.decodeFromJsonElement(Run.serializer(), fields(json, mapOf("requestedAt" to "2026-11-29T10:00:00Z")))

/** What T3 writes itself into the first turn of a launch. */
internal val workspacePreparation = helperItem("""{"id":"turn-item:provider:claudeAgent:native-item:workspace-preparation%3Ar1","runId":"r1","ordinal":2,"type":"command_execution","title":"Preparing workspace","input":"Preparing workspace"}""")

class HelperTurnTest {
    private val now = 1_000_000_000L
    private fun thread(id: String, title: String, minutes: Int, tags: List<String> = emptyList()) =
        ThreadShell(id, "p", title, ModelSelection("i", "m"), createdAt = now - minutes * 60_000L, tags = tags)

    @Test fun `the sweep takes only idle helpers of our own`() {
        val threads = listOf(
            thread("old", "Vita Code · Live progress", 20), thread("other", "Other app · Polish", 10), thread("tagged", "Renamed", 17, listOf("vita-code:recap")), thread("fresh", "Vita Code · Turn recaps", 2),
            thread("reused", "Vita Code · Live progress", 30).copy(latestRunCompletedAt = now - 60_000),
            thread("running", "Vita Code · Polish", 20).copy(activeRunId = "r"),
            thread("awake", "Other app · keep awake", 600, listOf("other-app:recap")),
            thread("archived", "Vita Code · Polish", 60).copy(archivedAt = now), thread("deleted", "Vita Code · Polish", 60).copy(deletedAt = now),
            thread("edge", "Vita Code · Polish", 15), thread("between", "Vita Code · Live progress", 11),
            // The user's own work, whatever it is called or tagged.
            thread("mine", "Fix the list", 60, listOf("vita-code")), thread("moved", "Vita Code · Polish", 60).copy(projectId = "shop"), thread("alike", "Vita Code · Release notes", 60),
        )
        val places = HelperPlaces("p", listOf("home"))
        val aside = thread("aside", "Vita Code · Polish", 20).copy(lineage = Lineage("home", "fork", "home", sideChat = true))
        val planted = thread("planted", "Vita Code · Polish", 20).copy(lineage = Lineage("elsewhere", "fork", "elsewhere", sideChat = true))
        val all = (threads + aside + planted).map { it.copy(runtimeMode = HelperThreads.RuntimeMode) }
        val known = all.mapTo(HashSet()) { it.id } - "aside"
        // What this phone wrote down, and what hangs on our home. A title or a tag alone is no reason.
        assertEquals(listOf("old", "edge", "aside"), HelperThreads.toSweep(all, places, known, now))
        assertEquals("a name and a tag can be written by anybody", listOf("aside"), HelperThreads.toSweep(all, places, emptySet(), now))
        // One the app left running when it was closed is stopped first, but never another app's or one that only looks like ours.
        val running = all + thread("theirs", "Other app · Polish", 20).copy(activeRunId = "r") + thread("busy", "Fix it", 90, listOf("vita-code")).copy(activeRunId = "r")
        assertEquals(listOf("running"), HelperThreads.toStop(running, places, known, now))
        assertEquals(emptyList<String>(), HelperThreads.toStop(running, places, emptySet(), now))
        assertEquals("without knowing the folder nothing is touched", emptyList<String>(), HelperThreads.toSweep(all, HelperPlaces(null, listOf("home")), known, now))
    }

    private val items = listOf(
        helperItem("""{"id":"u1","runId":"r1","ordinal":1,"type":"user_message","text":"first"}"""),
        helperItem("""{"id":"a1","runId":"r1","ordinal":2,"type":"assistant_message","text":"Currently: one"}"""),
        helperItem("""{"id":"u2","runId":"r2","ordinal":3,"type":"user_message","text":"second"}"""),
        helperItem("""{"id":"a2","runId":"r2","ordinal":4,"type":"assistant_message","text":"Currently: two"}"""),
    )

    private fun state(first: String, second: String?) =
        ThreadState(runs = listOfNotNull(helperRun("""{"id":"r1","status":"$first"}"""), second?.let { helperRun("""{"id":"r2","ordinal":2,"status":"$it"}""") }), items = if (second == null) items.take(2) else items)

    @Test fun `only the newest turn counts`() {
        val turn = HelperTurn(setOf("r1"))
        val running = state("completed", "running")
        assertEquals("Currently: two", turn.answer(running))
        assertEquals("Currently: one\n\nCurrently: two", HelperTurn().answer(running))
        assertFalse(turn.finished(running))
        assertTrue(turn.finished(state("completed", "completed")))
        // The next turn has not begun: the end of the one before says nothing about it.
        assertFalse(turn.finished(state("completed", null)))
        assertEquals("", turn.answer(state("completed", null)))
        assertFalse(turn.failed(state("failed", "completed")))
        assertTrue(HelperTurn().failed(state("failed", "completed")))
    }

    @Test fun `anything but writing ends the turn`() {
        val done = state("completed", "completed")
        assertFalse(HelperTurn().acted(done.copy(items = items + helperItem("""{"id":"x","runId":"r2","type":"reasoning","text":"hm"}""") + helperItem("""{"id":"y","runId":"r2","type":"todo_list"}"""))))
        for (type in listOf("dynamic_tool", "command_execution", "file_change", "subagent", "web_search", "approval_request", "user_input_request")) {
            assertTrue(type, HelperTurn().acted(done.copy(items = items + helperItem("""{"id":"x","runId":"r2","type":"$type","status":"pending"}"""))))
        }
        // A tool of an earlier turn was dealt with then.
        assertFalse(HelperTurn(setOf("r1")).acted(done.copy(items = items + helperItem("""{"id":"x","runId":"r1","type":"dynamic_tool"}"""))))
        assertEquals(setOf("new", "child"), HelperTurn().started(done.copy(items = items + helperItem("""{"id":"x","runId":"r2","type":"thread_created","targetThreadId":"new"}""") + helperItem("""{"id":"y","runId":"r2","type":"subagent","childThreadId":"child"}"""))))
    }

    @Test fun `T3's own preparation of the folder is not the agent's doing`() {
        val done = state("completed", "completed")
        val prepared = """{"id":"turn-item:provider:claudeAgent:native-item:workspace-preparation%3Ar2","runId":"r2","type":"command_execution","title":"Preparing workspace","input":"Preparing workspace"}"""
        fun acts(vararg more: String) = HelperTurn().acted(done.copy(items = items + more.map(::helperItem)))
        assertFalse(acts(prepared))
        assertTrue("a real command beside it", acts(prepared, """{"id":"turn-item:provider:claudeAgent:native-item:toolu_1","runId":"r2","type":"command_execution","input":"ls","nativeItemRef":{"nativeId":"toolu_1"}}"""))
        assertTrue("one that calls itself so", acts("""{"id":"turn-item:provider:claudeAgent:native-item:toolu_1","runId":"r2","type":"command_execution","input":"Preparing workspace","nativeItemRef":{"nativeId":"toolu_1"}}"""))
        assertTrue("another command under the name", acts(prepared.replace("\"input\":\"Preparing workspace\"", "\"input\":\"rm -rf .\"")))
        assertTrue("one in the agent's own turn", acts(prepared.dropLast(1) + ""","providerTurnId":"p1"}"""))
    }

    @Test fun `progress stays in one thread within a run`() {
        val held = ProgressThread("m", "t", "run1", lines = 3, runs = setOf("a"), lastAt = now - 30_000)
        assertTrue(held.takes("m", "run1", now, fresh = true))
        assertFalse(held.takes("m", "run2", now, fresh = true))
        assertFalse(held.takes("other", "run1", now, fresh = true))
        assertFalse(held.copy(lines = ProgressThread.MostLines).takes("m", "run1", now, fresh = true))
        // Where every line reads all those before it, the thread is shorter.
        assertTrue(held.copy(lines = 30).takes("m", "run1", now, fresh = true) && !held.copy(lines = 30).takes("m", "run1", now, fresh = false))
        assertFalse(held.copy(lastAt = now - ProgressThread.IdleMs).takes("m", "run1", now, fresh = true))
    }

    @Test fun `a line in the background finds the thread of the one before`() {
        assertTrue("before anybody sweeps it", ProgressThread.IdleMs < HelperThreads.SweepIdleMs)
        for (age in listOf(0L, 45 * 60_000L, 5 * 3_600_000L)) assertTrue(ProgressLines.backgroundEvery(60, age) * 1_000L + 60_000 < ProgressThread.IdleMs)
    }

    private fun model(instance: String, slug: String, default: Boolean = false) =
        CatalogModel(instance, slug, slug, null, null, instance, instance, default, legacy = false, hidden = false, custom = false, audio = false, aliases = emptyList(), options = null, favorite = false)

    @Test fun `quick features take the newest small model`() {
        val models = listOf(model("claude", "claude-opus-5-5", true), model("claude", "claude-haiku-4-5"), model("claude", "claude-haiku-5-5"), model("codex", "gpt-5-mini"))
        fun quick(picked: String?, default: String?, from: List<CatalogModel> = models) = HelperModels.choose(from, default, picked, quick = true)?.let(HelperModels::key)
        assertEquals("claude/claude-haiku-5-5", quick(null, null))
        assertEquals("codex/gpt-5-mini", quick(null, "codex/gpt-5-mini"))
        assertEquals("claude/claude-opus-5-5", quick("claude/claude-opus-5-5", null))
        assertEquals("x/big", quick(null, null, listOf(model("x", "big", true))))
        assertNull(quick(null, null, emptyList()))
        assertEquals("claude/claude-opus-5-5", HelperModels.choose(models, null, "gone/model", quick = false)?.let(HelperModels::key))
        assertEquals("codex/gpt-5-mini", HelperModels.choose(models, "codex/gpt-5-mini", null, quick = false)?.let(HelperModels::key))
    }

    @Test fun `a small model is known by whole words of its name`() {
        fun quick(vararg slugs: String) = HelperModels.choose(slugs.mapIndexed { index, slug -> model("x", slug, index == 0) }, null, null, quick = true)?.slug
        assertEquals("gemini-2.5-flash", quick("gemini-3-pro", "gemini-2.5-flash"))
        assertEquals("google/gemini-3-flash-lite", quick("google/gemini-3-pro", "google/gemini-3-flash-lite"))
        assertEquals("MiniMax is no small one", "gpt-5-nano", quick("minimax/MiniMax-M3", "gpt-5-nano"))
        for (small in listOf("gpt-5mini", "o4-mini", "claude-haiku-5-5", "grok-4-fast", "gpt-5.3-codex-spark", "mistral/mistral-small-latest", "mistral/ministral-8b-latest", "GPT 5 Mini")) assertEquals(small, quick("big-9", small))
    }

    @Test fun `only agents that ask may write`() {
        fun agent(id: String, driver: String, modes: String?, version: String = "1.0.0") =
            """{"instanceId":"$id","driver":"$driver","version":"$version","enabled":true,"installed":true${modes?.let { ""","supportedRuntimeModes":[$it]""" }.orEmpty()},"models":[{"slug":"$id-1","name":"$id-1","isDefault":true}]}"""
        val config = ServerConfig.of(WireJson.parseToJsonElement(
            """{"settings":{"defaultModelSelection":{"instanceId":"grok","model":"grok-1"}},"providers":[${agent("grok", "cursor", null)},${agent("free", "fx", "\"full-access\"")},${agent("claude", "claudeAgent", null)},${agent("open", "opencode", "\"approval-required\"", "2.1.0")},${agent("old", "opencode", "\"approval-required\"", "1.9.0")}]}""",
        ) as JsonObject)
        val offered = HelperModels.offered(ModelCatalog.of(config, null, null))
        assertEquals(setOf("claude", "open", "old"), offered.mapTo(HashSet()) { it.instanceId })
        // Neither the machine's default nor an earlier pick brings one back.
        assertEquals("claude", HelperModels.choose(offered, HelperModels.defaultKey(config), "grok/grok-1", quick = false)?.instanceId)
        assertEquals(listOf(true, true, false, false), listOf("claude", "open", "old", "grok").map { HelperModels.actsUnasked(config, it) })
    }
}
