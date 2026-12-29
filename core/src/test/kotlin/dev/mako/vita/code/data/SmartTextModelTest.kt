package dev.mako.vita.code.data

import android.app.Application
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Writing without a thread, on the computer's own text model. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SmartTextModelTest {
    /** Nobody looks at the app. */
    @Volatile private var away = false

    private class World(val mac: HelperComputer, val smart: SmartEngine, val prefs: Prefs, val host: EnvironmentConnection, val scope: kotlinx.coroutines.CoroutineScope) {
        val texts = mac.texts
        val work = ThreadKey("mac", "work")
        suspend fun until(what: String, ms: Long = 10_000, check: () -> Boolean) {
            val end = System.currentTimeMillis() + ms
            while (!check()) if (System.currentTimeMillis() > end) error("Never: $what. Asked: ${mac.calls.map { it.method }}, ${texts.asked.size} texts") else delay(10)
        }
        fun help(change: (WritingHelp) -> WritingHelp) { prefs[DevicePrefs.writingHelp] = change(prefs[DevicePrefs.writingHelp]) }

        /** What was made in T3: homes, helpers, all of it. */
        val threads: List<String> get() = mac.rows.values.filter { it.launch != null }.map { it.title }
    }

    private fun world(limits: SmartLimits = SmartLimits(lookMs = 300), config: (String) -> String = { it }, act: suspend World.() -> Unit) = HelperComputer(textModel = true).use { mac ->
        mac.thread("work", "Fix the crash", ask = "Fix the login crash", reply = "Fixed it in LoginValidator. Shall I commit?")
        mac.config = HelperComputer.json(config(mac.config.toString()))
        PhoneKeys.install()
        HelperPhone(mac).use { phone ->
            val context = RuntimeEnvironment.getApplication()
            val prefs = Prefs(File(context.filesDir, "prefs-${System.nanoTime()}.json"), phone.scope)
            Language.start(context, prefs)
            runBlocking(Dispatchers.Default) {
                phone.connect()
                val smart = SmartEngine(context, SmartComputers(MutableStateFlow(phone.connections)) { away }, prefs, phone.scope, limits, java.nio.file.Files.createTempDirectory("smart").toFile())
                World(mac, smart, prefs, phone.connections.single(), phone.scope).run { until("ready") { smart.ready.value }; act() }
            }
        }
    }

    @Test
    fun `polish, recaps, summaries and progress leave nothing in T3`(): Unit = world {
        texts.writes = { "Here's the polished message:\n\nCommit it." }
        val task = smart.polishReply("k", "yes commit", work)
        until("polished") { task.finished == 1 }
        assertEquals("Commit it.", task.text)
        texts.asked.single().let { asked ->
            assertTrue("the thread is what it works on", "Shall I commit?" in asked.material && asked.material.endsWith("yes commit\n</dictated_reply>"))
            assertTrue("and the rules stand apart", "You are a prompt editor" in asked.instructions && "Shall I commit?" !in asked.instructions)
        }

        texts.writes = { "Fixed the login crash. Asked whether to commit." }
        repeat(3) { smart.wantRecap(work) }
        until("recap") { smart.recap(work) != null }

        help { it.with(SmartFeature.Summary) { own -> own.copy(on = true) } }
        texts.writes = { "Fixed the login crash; tests pass." }
        assertEquals("Fixed the login crash; tests pass.", smart.summary("mac", "Fixed the crash.\n\nAll tests pass, and I pushed the branch."))

        mac.thread("busy", "Build the list", reply = null, ageMs = HelperComputer.UnderWayMs).turns.last().say("Reading the parser.")
        until("there") { "busy" in host.shell.value.threads }
        texts.writes = { "Short: Reading\nCurrently: Reading the parser" }
        val busy = ThreadKey("mac", "busy")
        val leave = smart.follow(busy)
        until("line", 20_000) { smart.progress(busy) == ProgressLine("Reading the parser", "Reading") }
        leave()

        assertEquals(4, texts.asked.size)
        assertEquals("no thread, and not even a home for one", emptyList<String>(), threads)
        assertEquals(emptyList<String>(), listOf("orchestration.launchThread", "thread.fork", "message.dispatch", "projects.ensureScratch").filter { mac.asked(it).isNotEmpty() })
    }

    @Test
    fun `a reply and a catch-up leave nothing in T3 either`(): Unit = world {
        texts.writes = { asked -> if ("Catch me up" in asked.material) "Now: The crash is fixed.\nNext: Commit | Commit this to main." else "Commit it." }
        val reply = smart.draftReply("a", work)
        val news = smart.catchUp("b", work)
        until("both") { reply.finished == 1 && news.finished == 1 }
        assertEquals("Commit it.", reply.text)
        assertEquals("its lines stay lines", "Now: The crash is fixed.\nNext: Commit | Commit this to main.", news.text)
        assertEquals(2, texts.asked.size)
        assertEquals("no chat, and not even a home for one", emptyList<String>(), threads)
    }

    @Test
    fun `a model picked by hand is asked by its agent, unless it is the same one`(): Unit = world {
        mac.agent = { it.answer("By the agent.") }
        help { it.copy(model = "claudeAgent/claude-opus-5-6") }
        val task = smart.polishTask("k", "fix it", "mac", null)
        until("by the agent") { task.finished == 1 }
        assertEquals("By the agent." to 0, task.text to texts.asked.size)
        assertEquals("claude-opus-5-6", mac.asked("message.dispatch").single()["modelSelection"].obj()!!["model"].str())
        assertEquals(HelpWay.SideChat, host.helpWay(SmartFeature.Polish, prefs[DevicePrefs.writingHelp]))
        // The quick ones do not follow the model for the rest.
        assertEquals(HelpWay.TextModel, host.helpWay(SmartFeature.Progress, prefs[DevicePrefs.writingHelp]))
        help { it.copy(model = "claudeAgent/claude-haiku-5-5") }
        smart.polishTask("k", "fix it", "mac", null)
        until("by itself") { task.finished == 2 }
        assertEquals(1, texts.asked.size)
        // One that this computer does not have is no choice for it.
        help { it.copy(model = "codex/gpt") }
        assertEquals(HelpWay.TextModel, host.helpWay(SmartFeature.Polish, prefs[DevicePrefs.writingHelp]))
        until("put away") { mac.leftBehind().isEmpty() }
    }

    @Test
    fun `old picker values are repaired on upgrade and colons in model names survive`() {
        val scope = kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined)
        val file = File(RuntimeEnvironment.getApplication().filesDir, "writing-help-upgrade.json")
        val old = HelperComputer.json(
            """{"writingHelp":{"model":"custom:vendor/name:free","effort":"high","features":{"polish":{"model":"codex:gpt-6-luna"},"summary":{"model":"custom/other:cloud","on":false}}}}""",
        )
        val restored = try { Prefs(file, scope, old)[DevicePrefs.writingHelp] } finally { scope.cancel() }
        assertEquals("custom/vendor/name:free", restored.model)
        assertEquals("codex/gpt-6-luna", restored.model(SmartFeature.Polish))
        assertEquals("custom/other:cloud", restored.model(SmartFeature.Summary))
        assertFalse(restored.chosen(SmartFeature.Summary))
        assertEquals(HelpEffort.Thorough, restored.effort)
    }

    @Test
    fun `a different Codex model selected for polish actually receives the request`(): Unit = world(config = ::withCodex) {
        mac.agent = { it.answer("The chosen model.") }
        help { it.with(SmartFeature.Polish) { own -> own.copy(model = "codex/gpt-6-luna") } }
        assertEquals(HelpWay.SideChat, host.helpWay(SmartFeature.Polish, prefs[DevicePrefs.writingHelp]))
        assertEquals(HelpWay.TextModel, host.helpWay(SmartFeature.Reply, prefs[DevicePrefs.writingHelp]))
        val task = smart.polishReply("k", "yes commit", work)
        until("polished") { task.finished == 1 }
        assertEquals("The chosen model." to 0, task.text to texts.asked.size)
        val model = mac.asked("message.dispatch").single()["modelSelection"].obj()!!
        assertEquals("codex", model["instanceId"].str())
        assertEquals("gpt-6-luna", model["model"].str())
        until("put away") { mac.leftBehind().isEmpty() }
    }

    @Test
    fun `a matching Codex cleanup model handles explicit picks and automatic writing without a thread`(): Unit =
        world(config = { withCodex(it).replace("\"settings\":{", "\"settings\":{\"speechPostProcessingModelSelection\":{\"instanceId\":\"codex\",\"model\":\"gpt-6-luna\"},") }) {
            assertEquals("codex/gpt-6-luna", host.textModel()?.key)
            help { it.copy(model = "codex/gpt-6-luna") }
            for (feature in SmartFeature.entries) assertEquals("$feature", HelpWay.TextModel, host.helpWay(feature, prefs[DevicePrefs.writingHelp]))
            texts.writes = { "Commit it." }
            val task = smart.polishReply("k", "yes commit", work)
            until("polished") { task.finished == 1 }
            assertEquals("Commit it." to emptyList<String>(), task.text to threads)
            assertEquals("by the text model", 1, texts.asked.size)
        }

    private fun withCodex(config: String) = config.replace("\"providers\":[", "\"providers\":[$Codex,")

    private val Codex = """{"instanceId":"codex","driver":"codex","displayName":"Codex","enabled":true,"installed":true,"auth":{"status":"authenticated"},"models":[{"slug":"gpt-6-luna","name":"GPT-6-Luna"}]}"""

    @Test
    fun `a text model this app must not use is not used`(): Unit = world(config = { it.replace(""""driver":"claudeAgent"""", """"driver":"claudeAgent"""").replace("\"textGenerationModelSelection\":{\"instanceId\":\"claudeAgent\"", "\"textGenerationModelSelection\":{\"instanceId\":\"cursor\"").replace("\"providers\":[", "\"providers\":[{\"instanceId\":\"cursor\",\"driver\":\"cursor\",\"enabled\":true,\"installed\":true,\"auth\":{\"status\":\"authenticated\"},\"models\":[{\"slug\":\"claude-haiku-5-5\",\"name\":\"X\"}]},") }) {
        assertNull(host.textModel())
        mac.agent = { it.answer("By the agent.") }
        val task = smart.polishTask("k", "fix it", "mac", null)
        until("by the agent") { task.finished == 1 }
        assertEquals(0, texts.asked.size)
        until("put away") { mac.leftBehind().isEmpty() }
    }

    @Test
    fun `cancelling ends the writer on the computer`(): Unit = world {
        val writing = CountDownLatch(1)
        texts.writes = { writing.countDown(); Thread.sleep(20_000); "Too late." }
        val task = smart.polishTask("k", "fix it", "mac", null)
        assertTrue(writing.await(10, TimeUnit.SECONDS))
        val from = System.currentTimeMillis()
        smart.cancel("k")
        assertFalse(task.running)
        until("it was ended") { texts.asked.single().ended }
        println("ended after ${System.currentTimeMillis() - from} ms")
        delay(300)
        assertEquals("nobody took its place", listOf(1, 0), listOf(texts.asked.size, threads.size))
        assertEquals(0 to null, task.finished to task.error)
    }

    @Test
    fun `the end of the app ends the writer too`() = HelperComputer(textModel = true).use { mac ->
        val writing = CountDownLatch(1)
        mac.texts.writes = { writing.countDown(); Thread.sleep(20_000); "Too late." }
        PhoneKeys.install()
        HelperPhone(mac).use { phone ->
            val context = RuntimeEnvironment.getApplication()
            val prefs = Prefs(File(context.filesDir, "prefs-${System.nanoTime()}.json"), phone.scope)
            Language.start(context, prefs)
            runBlocking(Dispatchers.Default) {
                phone.connect()
                SmartEngine(context, SmartComputers(MutableStateFlow(phone.connections)) { false }, prefs, phone.scope, SmartLimits(), java.nio.file.Files.createTempDirectory("smart").toFile()).polishTask("k", "fix it", "mac", null)
                assertTrue(writing.await(10, TimeUnit.SECONDS))
            }
        }
        val end = System.currentTimeMillis() + 5_000
        while (!mac.texts.asked.single().ended && System.currentTimeMillis() < end) Thread.sleep(10)
        assertTrue(mac.texts.asked.single().ended)
    }

    @Test
    fun `a refusal is told as it is, no agent takes its place, and the next try asks again`(): Unit = world {
        mac.agent = { it.answer("By the agent.") }
        texts.refusals += 500 to "Claude has reached its limit."
        val task = smart.polishTask("k", "fix it", "mac", null)
        until("over") { !task.running }
        assertEquals("Studio Mac couldn’t write this: Claude has reached its limit.", task.error)
        // Without a reason of its own it says what to look at.
        texts.refusals += 404 to null
        smart.polishTask("k", "fix it", "mac", null)
        until("over again") { !task.running }
        assertTrue(task.error, "Check that it is signed in there." in task.error!!)
        texts.writes = { "By itself." }
        smart.polishTask("k", "fix it", "mac", null)
        until("and then by itself") { task.finished == 1 }
        assertEquals("By itself." to 3, task.text to texts.asked.size)
        assertEquals(emptyList<String>(), threads)
    }

    @Test
    fun `what comes by itself is left out when the text model fails, and no agent takes its place`(): Unit = world(SmartLimits(lookMs = 300, restMs = 4_000)) {
        mac.agent = { it.answer("By the agent.") }
        help { it.copy(progressEvery = 1).with(SmartFeature.Summary) { own -> own.copy(on = true) } }
        val long = "Fixed the crash.\n\nAll tests pass, and I pushed the branch."
        texts.refusals += 500 to "Claude has reached its limit."
        assertNull(smart.summary("mac", long))
        assertEquals(1, texts.asked.size)
        // The next ones do not even ask, of any kind.
        assertNull(smart.summary("mac", long))
        smart.wantRecap(work)
        mac.thread("busy", "Build the list", reply = null, ageMs = HelperComputer.UnderWayMs).turns.last().say("Reading.")
        val state = host.thread("busy").stateIn(scope, SharingStarted.Eagerly, dev.mako.vita.protocol.ThreadState())
        val leave = smart.follow(ThreadKey("mac", "busy"), state = state)
        // The line is due from the first look on, so only the rest holds it back.
        delay(1_500)
        assertEquals("nothing was asked, and nothing made", 1 to emptyList<String>(), texts.asked.size to threads)
        // Later it is well again, and so are they.
        until("a line", 20_000) { smart.progress(ThreadKey("mac", "busy")) != null }
        leave()
        assertEquals("Fine.", smart.summary("mac", long))
        assertEquals(emptyList<String>(), threads)
    }

    @Test
    fun `a broken connection makes no agent write what nobody asked for`(): Unit = world {
        help { it.with(SmartFeature.Summary) { own -> own.copy(on = true) } }
        texts.refusals += 503 to null
        assertNull(smart.summary("mac", "Fixed the crash.\n\nAll tests pass."))
        delay(300)
        assertEquals(emptyList<String>(), threads)
        // What the user touches something for is written all the same, and shows that the text model is well.
        texts.writes = { "By itself." }
        val task = smart.polishTask("k", "fix it", "mac", null)
        until("polished") { task.finished == 1 }
        assertEquals("By itself." to 0, task.text to threads.size)
        assertEquals("By itself.", smart.summary("mac", "Fixed the crash.\n\nAll tests pass."))
    }

    @Test
    fun `an answer that says nothing is not the material`(): Unit = world {
        texts.writes = { "" }
        val task = smart.polishReply("k", "yes commit", work)
        until("over") { !task.running }
        assertEquals(Triple("", 0, "The agent had nothing to say. Try again."), Triple(task.text, task.finished, task.error))
        assertEquals(0, threads.size)
    }

    @Test
    fun `one that takes too long is given up, and ended`(): Unit = world(SmartLimits(textMs = 400)) {
        texts.writes = { Thread.sleep(20_000); "Too late." }
        val task = smart.polishTask("k", "fix it", "mac", null)
        until("over") { !task.running }
        assertTrue(task.error, "too long" in task.error!!)
        until("ended") { texts.asked.single().ended }
        assertEquals(0, threads.size)
    }

    @Test
    fun `two are written at a time, and what the user asked for does not wait for the app's own`(): Unit = world {
        val gate = CountDownLatch(1)
        texts.writes = { asked -> if ("You write the recap" in asked.instructions) gate.await(10, TimeUnit.SECONDS); "Fine." }
        repeat(4) { mac.thread("t$it", "Thread $it", ask = "Do $it", reply = "Did $it.") }
        until("there") { (0..3).all { host.shell.value.threads["t$it"]?.latestRunCompletedAt != null } }
        repeat(4) { smart.wantRecap(ThreadKey("mac", "t$it")) }
        until("one recap") { texts.asked.size == 1 }
        delay(300)
        assertEquals("the others wait", 1, texts.asked.size)
        val task = smart.polishTask("k", "fix it", "mac", null)
        until("at once") { task.finished == 1 }
        gate.countDown()
        until("the recaps after it") { (0..3).all { smart.recap(ThreadKey("mac", "t$it")) != null } }
        assertEquals(5 to 2, texts.asked.size to texts.most)
    }

    @Test
    fun `a text whose feature went off while it waited is neither sent nor counted`(): Unit = world {
        val gate = CountDownLatch(1)
        texts.writes = { gate.await(10, TimeUnit.SECONDS); "Fixed the login crash." }
        repeat(2) { mac.thread("t$it", "Thread $it", ask = "Do $it", reply = "Did $it.") }
        until("there") { (0..1).all { host.shell.value.threads["t$it"]?.latestRunCompletedAt != null } }
        repeat(2) { smart.wantRecap(ThreadKey("mac", "t$it")) }
        until("one recap") { texts.asked.size == 1 }
        delay(300)
        // Only this feature. The rest of the writing help stays on.
        help { it.with(SmartFeature.Recap) { own -> own.copy(on = false) } }
        gate.countDown()
        until("the first is counted") { prefs[DevicePrefs.helpUses].counts.values.sum() == 1 }
        delay(300)
        assertEquals(1, texts.asked.size)
        assertEquals(1, prefs[DevicePrefs.helpUses].counts.values.sum())
        val task = smart.polishTask("k", "fix it", "mac", null)
        until("others still write") { task.finished == 1 }
    }

    @Test
    fun `a step that repeats asks for no other line, and a new one does`(): Unit = world {
        help { it.copy(progressEvery = 1) }
        mac.thread("busy", "Build the list", reply = null, ageMs = HelperComputer.UnderWayMs)
        until("there") { "busy" in host.shell.value.threads }
        val start = host.thread("busy").first { it.live && it.activeRun != null }
        fun ran(vararg commands: String) = start.copy(items = start.items + commands.mapIndexed { at, command ->
            dev.mako.vita.protocol.TurnItem("c$at", "command_execution", "busy", start.activeRun!!.id, ordinal = 10_000L + at, status = "completed", updatedAt = 1, input = kotlinx.serialization.json.JsonPrimitive(command))
        })
        val screen = MutableStateFlow(ran("gh run view"))
        texts.writes = { asked -> if ("ran: npm test" in asked.material) "Currently: Testing the list" else "Currently: Waiting for the build" }
        val busy = ThreadKey("mac", "busy")
        val leave = smart.follow(busy, state = screen)
        try {
            until("a line") { smart.progress(busy) == ProgressLine("Waiting for the build") }
            screen.value = ran("gh run view", "gh run view", "gh run view")
            delay(3_500)
            assertEquals("the line says it already", 1, texts.asked.size)
            screen.value = ran("gh run view", "gh run view", "gh run view", "npm test")
            until("the next line") { smart.progress(busy) == ProgressLine("Testing the list") }
            assertEquals(2, texts.asked.size)
            assertTrue(texts.asked.last().material, "ran: gh run view (3 times)\nran: npm test" in texts.asked.last().material)
        } finally { leave() }
    }

    @Test
    fun `a summary and a line that say nothing are not shown`(): Unit = world {
        help { it.with(SmartFeature.Summary) { own -> own.copy(on = true) } }
        texts.writes = { asked -> if ("agent_reply" in asked.material) "Task completed successfully." else "Currently: Working on the task" }
        assertNull("the reply stays", smart.summary("mac", "Fixed the crash.\n\nAll tests pass, and I pushed the branch."))
        mac.thread("busy", "Build the list", reply = null, ageMs = HelperComputer.UnderWayMs).turns.last().say("Reading the parser.")
        until("there") { "busy" in host.shell.value.threads }
        val busy = ThreadKey("mac", "busy")
        val leave = smart.follow(busy)
        until("asked", 20_000) { texts.asked.size == 2 }
        delay(300)
        assertNull(smart.progress(busy))
        leave()
    }

    @Test
    fun `out of sight a line is written from a look, not from what the screen had read last`(): Unit = world {
        val row = mac.thread("busy", "Build the list", reply = null, ageMs = HelperComputer.UnderWayMs)
        until("there") { "busy" in host.shell.value.threads }
        // As the screen followed it. A look would be shared with the next one for two seconds.
        val screen = MutableStateFlow(host.thread("busy").first { it.live }.copy(live = false))
        row.turns.last().say("Reading the parser.")
        texts.writes = { "Short: Reading\nCurrently: Reading the parser" }
        away = true
        val busy = ThreadKey("mac", "busy")
        // A second window of the chat comes last. Whoever opens one wakes the slow pace, and by then the background listens, too.
        val leave = listOf(smart.follow(busy, state = screen), smart.follow(busy, background = true), smart.follow(busy, state = screen))
        until("line", 20_000) { smart.progress(busy) == ProgressLine("Reading the parser", "Reading") }
        leave.forEach { it() }
    }

    @Test
    fun `lines by an agent share one side chat, and none reads the ones before`(): Unit = world {
        help { it.copy(progressEvery = 1).with(SmartFeature.Progress) { own -> own.copy(model = "claudeAgent/claude-opus-5-6") } }
        val row = mac.thread("busy", "Build the list", reply = null, ageMs = HelperComputer.UnderWayMs)
        row.turns.last().say("Reading.")
        until("there") { "busy" in host.shell.value.threads }
        var line = 0
        mac.agent = { it.answer("Currently: ${listOf("Reading the parser", "Fixing numbers", "Measuring speed")[line++ % 3]}"); row.turns.last().say(" More $line.") }
        val state = host.thread("busy").stateIn(scope, SharingStarted.Eagerly, dev.mako.vita.protocol.ThreadState())
        val leave = smart.follow(ThreadKey("mac", "busy"), state = state)
        until("three lines", 20_000) { mac.asked("message.dispatch").size >= 3 }
        assertEquals(1, mac.helpers.size)
        assertEquals(listOf(null, true, true), mac.asked("message.dispatch").take(3).map { it["freshContext"].bool() })
        leave()
        until("put away") { mac.leftBehind().isEmpty() }
    }

    @Test
    fun aScreenWithAnotherChatsSnapshotCannotSupplyItsProgress(): Unit = world {
        val current = ThreadKey("mac", "icons")
        mac.thread("icons", "Icons", reply = null, ageMs = HelperComputer.UnderWayMs)
            .turns.last().say("Drawing a glyph.")
        mac.thread("files", "Files", reply = null, ageMs = HelperComputer.UnderWayMs)
            .turns.last().say("Moving a folder.")
        val icons = host.thread("icons").first { it.live && it.activeRun != null }
        val files = host.thread("files").first { it.live && it.activeRun != null }
        // A screen changes owners before its state catches up. Run IDs need not be unique across chats.
        val id = icons.activeRun!!.id
        val wrong = files.copy(
            runs = files.runs.map { it.copy(id = id) },
            items = files.items.map { it.copy(runId = id) },
        )
        val source = MutableStateFlow(wrong)
        texts.writes = { if ("Moving a folder" in it.material) "Currently: Moving a folder" else "Currently: Drawing a glyph" }
        val leave = smart.follow(current, state = source)
        try {
            until("first request") { texts.asked.isNotEmpty() }
            source.value = icons
            until("first line") { smart.progress(current, id) != null }
            assertEquals(ProgressLine("Drawing a glyph"), smart.progress(current, id))
            assertTrue(texts.asked.none { "Moving a folder" in it.material })
            assertTrue(smart.earlierProgress(current, id).isEmpty())
        } finally { leave() }
    }

    @Test
    fun aBusyWriterStillGivesEveryVisibleChatItsFirstLine() = world {
        help { it.copy(on = false) }
        val screens = (1..3).map { index ->
            val key = ThreadKey("mac", "busy$index")
            mac.thread(key.threadId, "Task $index", reply = null, ageMs = HelperComputer.UnderWayMs)
                .turns.last().say("Reading file $index.")
            key to MutableStateFlow(host.thread(key.threadId).first { it.live })
        }
        texts.writes = { asked ->
            val index = (1..3).single { "Reading file $it." in asked.material }
            "Currently: Checking file $index"
        }
        val leave = screens.map { (key, state) -> smart.follow(key, state = state) }
        try {
            help { it.copy(on = true, progressEvery = 60) }
            until("all three active chats have a line without another update", 12_000) {
                screens.all { (key, _) -> smart.progress(key) != null }
            }
            screens.forEachIndexed { index, (key, _) ->
                assertEquals(ProgressLine("Checking file ${index + 1}"), smart.progress(key))
            }
            assertEquals(3, texts.asked.size)
        } finally {
            leave.forEach { it() }
        }
    }
}
