package dev.mako.vita.code.composer

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.NoSmart
import dev.mako.vita.code.data.Smart
import dev.mako.vita.code.data.SmartTask
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.ui.ForgeParts
import dev.mako.vita.code.ui.LocalForgeParts
import dev.mako.vita.code.ui.LocalLifted
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.StartKind
import dev.mako.vita.code.ui.StartPoint
import dev.mako.vita.protocol.StepPosition
import dev.mako.vita.protocol.formatReference
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.play.How
import dev.mako.vita.protocol.str
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Writes what the test tells it to, when the test tells it to. */
internal class PlayedSmart : Smart by NoSmart {
    override val ready = MutableStateFlow(true)
    private val tasks = HashMap<String, SmartTask>()
    val asked = ArrayList<Pair<String, String>>()

    /** Whether the last text was wanted in English. */
    var style = dev.mako.vita.protocol.PolishStyle.Better
    var english = false

    override fun task(key: String) = tasks.getOrPut(key) { SmartTask(key) }

    @Suppress("UNCHECKED_CAST")
    private fun <T> SmartTask.put(field: String, value: T) = (SmartTask::class.java.getDeclaredField("$field\$delegate").apply { isAccessible = true }.get(this) as MutableState<T>).let { it.value = value }

    private var told by androidx.compose.runtime.mutableStateOf<dev.mako.vita.code.data.ProgressLine?>(null)
    /** The summary of the turn that runs, as Live progress writes it. */
    fun tells(now: String?, short: String? = null, position: StepPosition? = null) {
        told = now?.let { dev.mako.vita.code.data.ProgressLine(it, short, position) }
    }
    override fun progress(thread: ThreadKey, runId: String?) = told

    private fun begin(key: String, what: String) = task(key).also { asked += key to what; it.put("error", null as String?); it.put("running", true) }
    fun writes(key: String, text: String) = task(key).put("text", text)

    /** What stood in brackets in all that the next text is written from. */
    fun knows(vararg brackets: String) { known = brackets.toSet() }
    private var known: Set<String> = emptySet()
    fun finishes(key: String, text: String) = task(key).let { SmartTask::class.java.getDeclaredField("known").apply { isAccessible = true }.set(it, known); it.put("text", text); it.put("running", false); it.put("finished", it.finished + 1) }
    fun fails(key: String, why: String) = task(key).let { it.put("running", false); it.put("error", why) }

    override fun cancel(key: String) { asked += key to "cancel"; task(key).put("running", false) }
    override fun polishTask(key: String, raw: String, environmentId: String?, projectId: String?, english: Boolean, style: dev.mako.vita.protocol.PolishStyle) = begin(key, raw).also { this.english = english; this.style = style }
    override fun polishReply(key: String, raw: String, thread: ThreadKey, english: Boolean, style: dev.mako.vita.protocol.PolishStyle) = begin(key, raw).also { this.english = english; this.style = style }
    override fun draftReply(key: String, thread: ThreadKey) = begin(key, "draft")
    override fun catchUp(key: String, thread: ThreadKey) = begin(key, "catch up")
}

/** One writing session for one scenario. Drafts and help requests never escape into another test. */
internal abstract class WritingTest(
    make: () -> StandInMac = ::StandInMac,
    look: String? = null,
    protected val smart: PlayedSmart = PlayedSmart(),
) : StandInTest(smart, make, look)

internal class VoicePolishTest : WritingTest({
    StandInMac("""{"voiceTranscription":true}""")
}) {
    @Test fun `only a successful transcript offers the draft to polish`() = with(stage) {
        undrawn()
        val recorded = microphone()
        val text = "keep my cart if payment fails"
        fun answer(body: String) = mockwebserver3.MockResponse.Builder().body(body).build()
        mac.pages["/api/voice/status"] = { answer("""{"supported":true,"state":"ready"}""") }
        mac.pages["/api/voice/transcribe"] = { answer("""{"text":"$text"}""") }
        wait { graph.voice.choose(dev.mako.vita.code.data.VoiceDestination(host.id)) }
        graph.prefs[ComposerPrefs.voicePolish] = true
        thread(host, "t")
        until("microphone") { canTap("Dictate") }
        tap("Dictate")
        until("enough said") { sees("Recording") && recorded.get() >= SampleRate * 2 }
        tap("Discard recording")
        until("microphone again") { canTap("Dictate") }
        assertTrue(smart.asked.isEmpty())
        val start = recorded.get()
        tap("Dictate")
        until("another recording") { sees("Recording") && recorded.get() - start >= SampleRate * 2 }
        tap("Finish recording")
        until("polishing the transcript") { smart.asked.any { it.second == text } }
        assertEquals(1, smart.asked.size)
        assertTrue(mac.asked("message.dispatch").isEmpty())
    }
}

/** Polish and Draft a reply in a conversation. */
internal class HelpTest : WritingTest() {
    @Test fun `choosing a style rewrites the draft and keeps sending manual`() = with(stage) {
        thread(host, "t")
        until("the box") { sees("Reply") || sees("Ask anything") }
        type("pls fix login its broken since yesterday")
        tap("Add photos or files")
        until("rewrite choices") { sees("Polish style") }
        tap("Polish style")
        until("styles") { sees("Keep it simple") }
        tap("Keep it simple")
        until("the helper") { smart.asked.isNotEmpty() }
        assertEquals(dev.mako.vita.protocol.PolishStyle.Simple, smart.style)
        assertTrue(mac.asked("message.dispatch").isEmpty())
        tap("Cancel")
    }

    @Test
    fun `polishes, goes back, drafts and cancels`() = with(stage) {
        val reply = Drafts.thread(host.id, "t")
        val polish = "polish:$reply"
        thread(host, "t"); until("the box") { sees("Reply") || sees("Ask anything") }

        // The words are rewritten around the file, which stays whole.
        attach("note.txt"); val file = draft().files.single()
        val chip = formatReference("file", file.record["contextId"].str()!!, "note.txt")
        type("pls look at $chip and fix login its broken")
        tap("Send", long = true); until("it works") { canTap("Cancel") }
        assertEquals("pls look at ⟦1: note.txt⟧ and fix login its broken", smart.asked.last().second)
        assertFalse("nothing can be sent by accident meanwhile", canTap("Send")); turn(500); shot("polishing")
        val mine = draft().string
        smart.finishes(polish, "Please fix the broken login. Look at ⟦1: note.txt⟧ first.")
        until("the new words") { "Please fix" in draft().string }; turn(60); shot("turning"); turn(900); shot("polished")
        assertEquals("Please fix the broken login. Look at $chip first.", draft().string)
        assertTrue(mac.asked("message.dispatch").isEmpty()); assertTrue(canTap("Send"))
        assertEquals(1, draft().liveFiles().size)

        // Undo gives every character back.
        tap("Undo"); until("back") { draft().string == mine }; turn(700); assertFalse(sees("Undo"))

        // Typing ends the offer to go back, and one tap sends.
        tap("Polish"); smart.finishes(polish, "Fix the login."); until("the new words") { "Fix the login." in draft().string }
        assertTrue("a chip the answer lost is still there", chip in draft().string); turn(900); assertTrue(canTap("Undo"))
        type("Fix the login. Today."); assertFalse(sees("Undo"))
        tap("Send"); until("sent") { mac.asked("message.dispatch").size == 1 }
        assertEquals("Fix the login. Today.", mac.asked("message.dispatch").single()["text"].str())

        // Once the thread shows the message, nothing waits here any more.
        fun arrived() = mac.thread("t", parts = "{${StandInMac.Finished}}".replace("\"messages\":[", mac.asked("message.dispatch").joinToString("", "\"messages\":[") { """{"id":"${it["messageId"].str()}","role":"user","text":"x","createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}"},""" }))
        arrived(); turn(500)

        // A failure leaves the words, and says why.
        type("make it faster"); tap("Send", long = true); smart.fails(polish, "Codex has reached its limit.")
        until("why") { sees("Codex has reached its limit.") }; assertEquals("make it faster", draft().string); tap("Dismiss"); assertFalse(sees("Codex has reached its limit."))
        tap("Send", long = true); until("it works") { canTap("Cancel") }; tap("Cancel"); turn(300)
        assertEquals("make it faster", draft().string); assertEquals("cancel", smart.asked.last().second); assertTrue(canTap("Send"))

        // A failure that was put away does not come back with the next thing that is asked for, nor does one stay for a message that went.
        tap("Send", long = true); smart.fails(polish, "Codex has reached its limit."); until("why") { sees("Codex has reached its limit.") }; tap("Dismiss")
        type(""); tap("Help with writing"); tap("Draft a reply"); turn(300); assertFalse("an old failure", sees("Codex has reached its limit.")); tap("Cancel"); turn(500)
        type("make it faster"); tap("Send", long = true); smart.fails(polish, "Codex has reached its limit."); until("why") { sees("Codex has reached its limit.") }
        tap("Send"); until("sent as it was") { mac.asked("message.dispatch").size == 2 }; turn(500); assertFalse("it went without help", sees("Codex has reached its limit.")); arrived(); turn(500)

        // A drafted reply forms in the empty field, and what it leaves open is asked on the card.
        type(""); until("the offer") { canTap("Help with writing") }; tap("Help with writing"); shot("offer"); tap("Draft a reply")
        smart.writes(reply, "Yes, go ahead"); turn(400); assertTrue("it forms once it is whole", draft().string.isEmpty() && canTap("Cancel"))
        smart.finishes(reply, "Yes, go ahead and deploy to [staging or production?] tonight.")
        until("whole") { draft().string.endsWith("tonight.") }
        assertEquals("Yes, go ahead and deploy to staging or production? tonight.", draft().string)
        until("it asks") { sees("Your answer") }; turn(400); shot("drafted"); pressBack()
        // One that does not fit is written once more, in its place.
        val drafts = smart.asked.count { it.second == "draft" }
        tap("Write again"); until("another one") { smart.asked.count { it.second == "draft" } == drafts + 1 }; assertTrue(draft().string.isEmpty())
        smart.finishes(reply, "Not yet, please."); until("the other") { draft().string == "Not yet, please." }; turn(700)
        tap("Undo"); until("empty again") { draft().string.isEmpty() }

        // One that Home began shows as if it was asked for here, and a failed one leaves nothing behind.
        mac.thread("u", parts = "{${StandInMac.Finished}}")
        val other = Drafts.thread(host.id, "u")
        smart.draftReply(other, ThreadKey(host.id, "u")); smart.writes(other, "Half"); thread(host, "u")
        until("it is taken up") { canTap("Cancel") }
        smart.fails(other, "The agent did something else instead of writing."); until("it says so") { sees("The agent did something else instead of writing.") }; assertTrue(draft("u").string.isEmpty())
        thread(host, "t"); smart.draftReply(other, ThreadKey(host.id, "u")); smart.finishes(other, "Ready before you came"); thread(host, "u")
        until("it waits there") { draft("u").string == "Ready before you came" }

        // What the user wrote is never written over.
        draft().setText("My own words"); smart.draftReply(reply, ThreadKey(host.id, "t")); thread(host, "t"); smart.finishes(reply, "Not wanted"); turn(500)
        assertEquals("My own words", draft().string)

        // An answer that comes just as the chat is left is there afterwards, and so is the way back.
        type("make it short"); tap("Send", long = true); until("it works") { canTap("Cancel") }; turn(500)
        smart.finishes(polish, "Make it short.")
        // Four pictures and no more. A longer turn goes by the clock on the wall, and a quick computer draws the whole change in it.
        repeat(4) { turn(1) }; assertEquals("the old words still go", "make it short", draft().string)
        show { }; turn(500)
        assertEquals("Make it short.", draft().string); assertTrue("it counts as polished", How.Polished in draft().ways)
        thread(host, "t"); until("the way back") { canTap("Undo") }; tap("Undo"); until("back") { draft().string == "make it short" }
    }
}

/** The card another screen shows for what a thread asks. */
internal class RequestAnswerTest : WritingTest() {
    private fun approval(id: String, prompt: String) = """{"id":"i-$id","type":"approval_request","threadId":"t","runId":"r1","ordinal":2,"status":"in_progress","updatedAt":"${StandInMac.Then}","requestId":"$id","requestKind":"command","prompt":${kotlinx.serialization.json.JsonPrimitive(prompt)}}"""
    private fun waits(vararg all: Pair<String, String>) = """{${StandInMac.Running},"runtimeRequests":[${all.joinToString(",") { """{"id":"${it.first}","kind":"command","status":"pending","createdAt":"${StandInMac.Then}","responseCapability":{"type":"live"}}""" }}],
        "visibleTurnItems":[${all.joinToString(",") { """{"visibility":"local","sourceThreadId":"t","sourceItemId":"i-${it.first}","item":${approval(it.first, it.second)}}""" }}]}"""

    @Test
    fun `answers on a page that scrolls, and hides nothing`() = with(stage) {
        val long = (1..80).joinToString("\n") { "echo step $it" }
        mac.thread("t", parts = waits("a" to long, "b" to "git push"))
        show { androidx.compose.foundation.lazy.LazyColumn { item { RequestAnswer(host.id, "t") {} } } }
        until("the request") { sees("Allow once") }; turn(500); shot("asked")
        assertFalse("the card says already what kind it is", sees("Run this command?"))

        // The copy above a menu says the same without anything to touch, and asks its computer for nothing.
        show { CompositionLocalProvider(LocalLifted provides true) { RequestAnswer(host.id, "t") {} } }
        assertTrue(sees("echo step 1")); shot("lifted"); for (gone in listOf("Allow once", "Decline", "Show all")) assertFalse(gone, sees(gone))
        val handoff = """{"id":"h1","type":"handoff_request","threadId":"v","runId":"r1","ordinal":2,"status":"in_progress","updatedAt":"${StandInMac.Then}","handoffStatus":"pending","reason":"The other one has the simulator"}"""
        mac.thread("v", parts = """{${StandInMac.Running},"visibleTurnItems":[{"visibility":"local","sourceThreadId":"v","sourceItemId":"h1","item":$handoff}]}""")
        show { RequestAnswer(host.id, "v") {} }; until("the move") { sees("The other one has the simulator") }; until("its choices") { mac.asked("threadHandoff.options").size == 1 }
        show { CompositionLocalProvider(LocalLifted provides true) { RequestAnswer(host.id, "v") {} } }; turn(300)
        assertTrue(sees("The other one has the simulator")); assertFalse(sees("Stay here")); assertEquals(1, mac.asked("threadHandoff.options").size)
        mac.thread("w", parts = """{${StandInMac.Running},"runtimeRequests":[{"id":"q","kind":"user_input","status":"pending","createdAt":"${StandInMac.Then}","responseCapability":{"type":"live"}}],
            "visibleTurnItems":[{"visibility":"local","sourceThreadId":"w","sourceItemId":"iq","item":{"id":"iq","type":"user_input_request","threadId":"w","runId":"r1","ordinal":2,"status":"in_progress","updatedAt":"${StandInMac.Then}","requestId":"q","questions":[
            {"id":"q1","header":"Design","question":"Which design?","options":[{"label":"Plain"}]},{"id":"q2","header":"Notes","question":"Anything else?","options":[]}]}}]}""")
        show { RequestAnswer(host.id, "w") {} }; until("the question") { sees("Which design?") }; tap("Plain"); until("the second") { sees("Anything else?") }; turn(700)
        show { CompositionLocalProvider(LocalLifted provides true) { RequestAnswer(host.id, "w") {} } }
        assertTrue("the question that is on screen", sees("Anything else?")); assertFalse(sees("Which design?") || sees("Send answer") || sees("Back"))
        show { CompositionLocalProvider(LocalLifted provides true) { RequestAnswer(host.id, "never-seen") {} } }; turn(300); assertTrue("nothing yet, and no placeholder", words().isEmpty())

        show { androidx.compose.foundation.lazy.LazyColumn { item { RequestAnswer(host.id, "t") {} } } }; until("the request") { sees("Show all") }
        turn(500)
        assertFalse("a preview is not enough", canTap("Allow once"))
        tap("Show all"); turn(400); assertFalse(sees("Show all"))
        assertFalse("only the top is visible", canTap("Allow once"))
        readCard()
        until("the whole request has been seen") { canTap("Allow once") }
        shot("whole")

        // The answer stays on its button until the next request takes the place.
        tap("Allow once"); until("answered") { mac.asked("runtime-request.respond").size == 1 }; until("it says so") { sees("Allowed") }; assertFalse(canTap("Decline"))
        mac.thread("t", parts = waits("b" to "git push")); until("the next") { sees("git push") && !sees("echo step 1") }
        // One that follows another has to stand there for a moment, so that a tap meant for the first cannot answer it.
        val came = android.os.SystemClock.uptimeMillis(); until("it has stood there") { android.os.SystemClock.uptimeMillis() - came > 610 }
        tap("Decline"); until("answered") { mac.asked("runtime-request.respond").size == 2 }
        mac.thread("t", parts = "{${StandInMac.Running}}"); turn(700); assertTrue("it stays until the card goes", sees("git push") && sees("Declined"))
        assertEquals(listOf("accept", "decline"), mac.asked("runtime-request.respond").map { it["decision"].str() })
    }
}

/** The page of a new task. */
internal class NewTaskPageTest : WritingTest({
    StandInMac("""{"attachmentUploads":true,"fileAttachments":{"maxUploadBytes":50000000},"oneTimeSchedules":true,"scheduledTaskThreadModes":true}""").apply {
        fun project(id: String, title: String, more: String = "") = """{"id":"$id","title":"$title","workspaceRoot":"/Users/sam/Projects/$title","createdAt":"$Then","updatedAt":"$Then"$more}"""
        projects = listOf(
            project("p", "demo-shop", ""","repositoryIdentity":{"canonicalKey":"github.com/sam/shop","owner":"sam","name":"shop"},"projectIcon":{"kind":"emoji","emoji":"🛒"}"""),
            project("q", "website", ""","projectIcon":{"kind":"emoji","emoji":"🌿"}"""), project("r", "payments-api"), project("s", "design-system", ""","projectIcon":{"kind":"emoji","emoji":"🎨"}"""), project("x", "scratch"),
        )
        config = json("""{"scratchWorkspaceRoot":"/Users/sam/Projects/scratch","settings":{},"providers":[
            {"instanceId":"codex","driver":"codex","displayName":"Codex","enabled":true,"installed":true,"auth":{"status":"authenticated"},"models":[{"slug":"m","name":"GPT-5.6 Codex","isDefault":true,"capabilities":{"optionDescriptors":[{"id":"effort","type":"select","label":"Effort","options":[{"id":"high","label":"High","isDefault":true},{"id":"low","label":"Low"}]}]}}],
             "slashCommands":[{"name":"review"}],"skills":[{"name":"deploy","path":"/s","enabled":true}],"usageLimits":{"windows":[{"id":"w","label":"Weekly","usedPercent":62,"resetsAt":"2030-03-05T13:00:00Z"}]}},
            {"instanceId":"claude","driver":"claudeAgent","displayName":"Claude","enabled":true,"installed":true,"auth":{"status":"authenticated"},"models":[{"slug":"o","name":"Opus"}]}]}""")
        answers["subscribeVcsStatus"] = { json("""{"_tag":"snapshot","local":{"isRepo":true,"refName":"main","isDefaultRef":true}}""") }
        answers["vcs.listRefs"] = { json("""{"isRepo":true,"isAtRepositoryRoot":true,"totalCount":2,"refs":[{"name":"main","current":true,"isDefault":true},{"name":"fix-login","worktreePath":"/Users/sam/wt/fix-login"}]}""") }
        answers["workspace.listFolders"] = { json("""{"folders":[{"name":"shop-docs","path":"/Users/sam/Projects/shop-docs","state":"plain"}]}""") }
        answers["filesystem.browse"] = { json("""{"parentPath":"/Users/sam/Projects","entries":[{"name":"notes","fullPath":"/Users/sam/Projects/notes"}]}""") }
        answers["scheduledTasks.upsert"] = { json("""{"id":"s1"}""") }
        answers["projects.ensureScratch"] = { json("""{"projectId":"x"}""") }
    }
}) {
    private val task get() = stage.graph.drafts.open(stage.graph.drafts.nextTask())

    @Test
    fun `everything has a value and one touch changes it`() = with(stage) {
        for ((at, id) in listOf("q", "p", "r", "s").withIndex()) mac.thread("t$id", """{"projectId":"$id","latestUserMessageAt":"2026-12-1${8 - at}T09:00:00.000Z"}""")
        val key = "task:page"
        val draft = graph.drafts.open(key)
        show { NewThreadScreen(Route.NewThread(host.id, "p", draftId = key)) }
        until("the box") { sees("Project: demo-shop") && sees("GPT-5.6 Codex") }; turn(900); shot("page")
        println("page ${words()}")
        val german = stage.looks.any { it.startsWith("language=") }
        if (german) { draft.setText("Bitte die Anmeldung reparieren, sie ist seit gestern kaputt"); turn(500); shot("written"); keyboard(true); shot("typing"); return@with }
        for (words in listOf("Branch: The project folder, on main", "Start: Now")) assertTrue(words, sees(words))
        fun more(what: String) { tap("Add photos or files"); until("what the plus has") { sees(what) }; tap(what) }
        tap("Add photos or files"); turn(400)
        for (words in listOf("Camera", "Photos", "Skill", "Commands", "Mention", "Earlier prompt", "Browse files", "Git")) assertTrue(words, canTap(words))
        tap("Close"); tap("Project:", exact = false); until("the projects") { sees("website") }; turn(500); shot("projects")
        val order = words().filter { it in setOf("website", "demo-shop", "payments-api", "design-system") }.distinct()
        assertEquals("the newest work first", listOf("website", "demo-shop", "payments-api", "design-system"), order.sortedBy { words().lastIndexOf(it) }); closeSheets()

        // Written, with the keyboard up: field, choices and Send stay.
        type("pls fix login its broken since yesterday"); keyboard(true); shot("typing")
        assertTrue(canTap("Send")); assertTrue(canTap("Start: Now"))
        keyboard(false)

        // Polish in place.
        tap("Send", long = true); until("it works") { smart.asked.isNotEmpty() }; turn(700); shot("polishing")
        smart.finishes("polish:$key", "The login has been broken since yesterday. Find the cause and fix it."); until("new words") { "Find the cause" in draft.string }
        turn(200); shot("turning"); turn(900); shot("polished"); tap("Undo"); until("back") { draft.string == "pls fix login its broken since yesterday" }; turn(800)

        // The row takes the task to another project, and back.
        tap("Project:", exact = false); tap("payments-api"); until("there") { draft.place?.projectId == "r" }; tap("Project:", exact = false); tap("demo-shop"); until("back") { draft.place?.projectId == "p" }

        // Folders: a worktree, one the project knows, and any other.
        tap("Branch:", exact = false); until("the folders") { sees("shop-docs") && sees("fix-login") }; turn(600); shot("folders")
        tap("shop-docs", first = true); until("chosen") { draft.place?.worktreePath == "/Users/sam/Projects/shop-docs" }; turn(600); assertTrue(words().any { "Folder: shop-docs" in it })
        tap("Folder:", exact = false); tap("Another folder on Studio Mac"); until("folders") { sees("notes") }; type("/Users/sam/Projects/notes/"); tap("Use this folder")
        until("chosen") { draft.place?.worktreePath == "/Users/sam/Projects/notes" }; closeSheets()
        tap("Folder:", exact = false); tap("New worktree"); until("chosen") { draft.place?.newWorktree == true }; closeSheets(); until("said") { sees("Branch: New worktree from main") }

        tap("Model:", exact = false); until("the card") { sees("All models") }; tap("Plan first"); assertEquals(true, draft.plan); tap("Close"); turn(500)
        type(""); more("Commands"); assertEquals("/", draft.string); type("")

        // Later: the computer starts it by itself.
        draft.setText("Update the packages"); turn(300); tap("What should happen?"); keyboard(true); until("the field has the keyboard") { asksForKeyboard }
        tap("Start:", exact = false); until("the times") { sees("When should it start?") }; turn(600); shot("later")
        assertFalse("it goes with the sheet", asksForKeyboard); keyboard(false)
        tap("Choose a time"); until("the dial") { sees("Done") }; turn(900); shot("dial"); assertFalse("and stays away", asksForKeyboard); tap("Done")
        until("chosen") { draft.later != null }; val first = draft.later!!; until("the sheet is gone") { !sees("When should it start?") }; turn(300)
        assertTrue("the field has it back", asksForKeyboard)
        // Once more: the dial opens at what was chosen.
        tap("Start:", exact = false); tap("Choose a time"); until("the dial") { sees("Done") }; turn(900); tap("Done"); until("the same") { !sees("When should it start?") }
        assertEquals(first, draft.later)
        tap("Start:", exact = false); until("the times") { sees("Tomorrow") }
        tap("Tomorrow"); until("it says when") { words().any { it.startsWith("Start: ") && it != "Start: Now" } }; turn(500); shot("planned")
        tap("Plan for", exact = false); until("asked") { mac.asked("scheduledTasks.upsert").isNotEmpty() }
        val asked = mac.asked("scheduledTasks.upsert").single()
        println("planned $asked")
        assertEquals("once", asked["schedule"].obj()!!["type"].str()); assertEquals("Update the packages", asked["prompt"].str())
        assertEquals(json("""{"type":"worktree","baseRef":"main","startFromOrigin":false}"""), asked["workspaceStrategy"]); assertEquals("plan", asked["interactionMode"].str())
        until("it leaves") { backs > 0 }; assertTrue(toasts.any { it.startsWith("Planned on Studio Mac") })
        assertTrue(mac.asked("orchestration.launchThread").isEmpty())

        // The words are there to be used again.
        val next = graph.drafts.open("task:again")
        show { NewThreadScreen(Route.NewThread(host.id, "p", draftId = "task:again")) }; until("the box") { sees("Project: ") }
        more("Earlier prompt"); until("the words") { sees("Update the packages") }; tap("Update the packages"); until("used") { next.string == "Update the packages" }
        // A pull request of another project takes the task there, into that request's own worktree.
        val begun = graph.drafts.open("task:pull")
        val record = json("""{"version":1,"kind":"review-comment","contextId":"pr-218","label":"#218","sectionId":"pull","pullRequest":{"number":218,"state":"open"}}""")
        val forge = object : ForgeParts {
            @Composable override fun canStart(kind: StartKind, environmentId: String?, projectId: String?) = kind == StartKind.PullRequest
            @Composable override fun StartSheet(kind: StartKind, environmentId: String?, projectId: String?, onPick: (StartPoint) -> Unit, close: () -> Unit) =
                PickRow("Move checkout to the new API", "#218", false) { onPick(StartPoint(kind, host.id, "r", "#218", "Move checkout", "https://github.com/sam/pay/pull/218", record, "https://github.com/sam/pay/pull/218")); close() }
        }
        show { CompositionLocalProvider(LocalForgeParts provides forge) { NewThreadScreen(Route.NewThread(host.id, "p", draftId = "task:pull")) } }
        until("the box") { sees("Project: ") }; tap("Add photos or files"); until("what the plus has") { sees("Pull request") }; assertFalse(words().contains("Issue"))
        tap("Pull request"); tap("Move checkout to the new API"); until("moved") { begun.place?.projectId == "r" }
        assertEquals("https://github.com/sam/pay/pull/218", begun.place?.pullRequest); assertEquals(listOf(record), begun.liveRecords())
        until("said") { words().any { "Worktree of pull request #218" in it } }; turn(500); shot("from-pull")
        type("Without it"); until("its folder goes with the chip") { sees("Branch: The project folder") }; assertEquals(null, begun.place?.pullRequest)
        // A folder chosen since is the user's own, and stays.
        type(""); more("Pull request"); tap("Move checkout to the new API"); until("again") { begun.place?.pullRequest != null }
        tap("Branch:", exact = false); tap("New worktree"); until("chosen") { begun.place?.newWorktree == true }; closeSheets()
        type("Without it"); turn(500); assertEquals(true, begun.place?.newWorktree)

        show { NewThreadScreen(Route.NewThread(host.id, "p", draftId = "task:again")) }; until("the box") { sees("Project: ") }
        // Without a project there is no folder to choose.
        tap("Project:", exact = false); until("the projects") { sees("No project") && sees("website") }; assertTrue("it is the first choice", place("No project").top < place("website").top); tap("No project"); until("moved") { next.place?.projectId == "x" }; turn(500); assertFalse(words().any { it.startsWith("Folder:") || it.startsWith("Branch:") }); shot("no-project")
    }

    private companion object { const val Then = StandInMac.Then }
}

/** Pictures of projects, and a page that asks for nothing by itself. */
internal class ProjectIconsTest : WritingTest() {
    @Test
    fun `pictures take the place of signs, and no sheet opens unasked`() = with(stage) {
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24"><rect width="24" height="24" fill="#e03050"/></svg>"""
        mac.pages["/icons/clover.svg"] = { mockwebserver3.MockResponse.Builder().code(200).setHeader("Content-Type", "image/svg+xml").body(svg).build() }
        // Black on nothing, which could not be seen on graphite.
        val logo = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24"><circle cx="12" cy="12" r="9" fill="#101010"/></svg>"""
        mac.pages["/icons/night.svg"] = { mockwebserver3.MockResponse.Builder().code(200).setHeader("Content-Type", "image/svg+xml").body(logo).build() }
        mac.answers["assets.createUrl"] = { asked ->
            val folder = asked["resource"].obj()!!["cwd"].str().orEmpty()
            val name = if ("clover" in folder) "clover.svg" else if ("nightly" in folder) "night.svg" else if ("broken" in folder) "gone.png" else "project-favicon-missing"
            json("""{"relativeUrl":"/icons/$name","expiresAt":${System.currentTimeMillis() + 600_000}}""")
        }
        fun project(id: String, title: String, more: String = "") = """{"id":"$id","title":"$title","workspaceRoot":"/Users/sam/${title.lowercase()}","createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}"$more}"""
        for ((index, row) in listOf(project("c", "Clover", ""","faviconPath":"public/clover.svg""""), project("d", "Plain"), project("e", "Broken"), project("f", "Nightly")).withIndex())
            mac.push("orchestration.subscribeShell", json("""{"kind":"project.updated","sequence":${1000 + index},"project":$row}"""))
        until("projects") { host.shell.value.projects.size == 5 }

        val draft = graph.drafts.open("task:icons")
        show { NewThreadScreen(Route.NewThread(host.id, null, draftId = "task:icons")) }
        until("the box") { sees("Project: ") }; turn(600)
        assertFalse("nothing opened by itself", sees("Where should it happen?")); assertTrue(sees("Choose a project"))
        tap("Project:", exact = false); until("the list") { sees("Clover") }
        until("the picture") { shows(0xE03050) }; until("a light ground for a dark one") { shows(0xE6E8EC) }; turn(1_800); shot("icons")
        assertTrue("signs are not read out", words().none { it.length == 1 })
        closeSheets()
        val asked = mac.asked("assets.createUrl").groupingBy { it["resource"].obj()!!["cwd"].str() }.eachCount()
        assertEquals("only the failed transfer renews its URL", 2, asked["/Users/sam/broken"])
        assertTrue("other icons are asked for once: $asked", asked.filterKeys { it != "/Users/sam/broken" }.values.all { it == 1 })

        type("Do something"); tap("Send"); until("only sending asks") { sees("Where should it happen?") }; turn(900); shot("choose")
        tap("Clover"); until("chosen") { draft.place?.projectId == "c" }; turn(500)
        mac.push("orchestration.subscribeShell", json("""{"kind":"project.removed","sequence":2000,"projectId":"c"}"""))
        until("it says so") { sees("That project is gone. Choose another one.") }; assertFalse(sees("Where should it happen?")); assertEquals("Do something", draft.string)
        tap("Project:", exact = false); tap("Plain"); until("chosen") { draft.place?.projectId == "d" }; assertFalse(sees("That project is gone."))
    }
}

/** A project on two computers, one of which has no agent that can start. */
internal class OtherComputerTest : WritingTest({ StandInMac(label = "Laptop").apply { projects = listOf(Shared); config = json("""{"settings":{},"providers":[${StandInMac.provider("codex", "codex", "Codex").replace("\"authenticated\"", "\"unauthenticated\"")}]}""") } }) {
    @Test
    fun `a new thread opens where an agent can start`() = with(stage) {
        val ready = StandInMac.provider("codex", "codex", "Codex", """"status":"ready"""")
        StandInMac(id = "stand-in-2", label = "Office").use { office ->
            office.projects = listOf(Shared); office.config = json("""{"settings":{},"providers":[$ready]}""")
            connect(office)
            fun at(draft: String) = graph.drafts.open(draft).place?.environmentId
            show { NewThreadScreen(Route.NewThread(host.id, "p", draftId = "task:a")) }
            until("it moves") { at("task:a") == "stand-in-2" }; until("the row says so") { words().any { "Computer: Office" in it } }
            // Picked by hand, the first computer stays.
            tap("Computer:", exact = false); tap("Laptop"); until("back") { at("task:a") == host.id }; turn(700); assertEquals(host.id, at("task:a"))
            // Work that goes on in a folder of that computer stays there too.
            show { NewThreadScreen(Route.NewThread(host.id, "p", worktreePath = "/Users/sam/wt/x", draftId = "task:b")) }; turn(900); assertEquals(host.id, at("task:b"))
        }
    }

    private companion object { const val Shared = """{"id":"p","title":"Shop","workspaceRoot":"/Users/sam/shop","createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}","repositoryIdentity":{"canonicalKey":"github.com/sam/shop","owner":"sam","name":"shop"}}""" }
}

/** Two computers give the same project names of their own, as real ones do. */
internal class OwnProjectsTest : WritingTest() {
    private fun project(id: String, title: String) = json("""{"id":"$id","title":"$title","workspaceRoot":"/Users/sam/$title","createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}"}""")
    private fun StandInMac.set(name: String) {
        projects = listOf(project("$name-shop", "shop"), project("$name-only", name), project("$name-none", "none")).map { it.toString() }
        config = json("""{"scratchWorkspaceRoot":"/Users/sam/none","newProjectsRoot":"/Users/sam","settings":{},"providers":[{"instanceId":"codex","driver":"codex","displayName":"Codex","enabled":true,"installed":true,"auth":{"status":"authenticated"},"models":[{"slug":"m","name":"GPT","isDefault":true}]}]}""")
        answers["projects.ensureScratch"] = { json("""{"projectId":"$name-none"}""") }
        answers["server.discoverSourceControl"] = { json("""{"sourceControlProviders":[]}""") }
    }

    @Test
    fun `a new task and a new project go to the computer that is chosen`() = StandInMac(id = "stand-in-2", label = "Office").use { office ->
        with(stage) {
            mac.set("first"); office.set("second")
            val here = connect(mac); val there = connect(office)
            until("both are there") { "first-none" in here.shell.value.projects && "second-none" in there.shell.value.projects && there.config.value != null && here.config.value != null }
            fun choose(to: dev.mako.vita.code.data.EnvironmentConnection) { tap("Computer:", exact = false); until("the computers") { sees("Which computer?") }; turn(300); tap(to.saved.label, first = true) }
            for ((draft, start) in listOf("task:shop" to "first-shop", "task:none" to "first-none")) {
                show { NewThreadScreen(Route.NewThread(here.id, start, draftId = draft)) }
                fun place() = graph.drafts.open(draft).place
                until("it opens") { place()?.projectId == start && words().any { it.startsWith("Computer: ") } }
                for ((to, id) in listOf(there to start.replace("first", "second"), here to start)) {
                    choose(to)
                    until("$draft goes to ${to.saved.label}: ${place()}") { place()?.environmentId == to.id && place()?.projectId == id }; turn(900)
                    assertEquals("and stays there", to.id to id, place()?.let { it.environmentId to it.projectId })
                    assertTrue("${words()}", words().none { "project is gone" in it })
                    closeSheets()
                }
            }
            // One that does not have the project takes the task without it, and so does any while no project is chosen.
            show { NewThreadScreen(Route.NewThread(here.id, "first-only", draftId = "task:only")) }
            fun only() = graph.drafts.open("task:only").place
            until("it opens") { only()?.projectId == "first-only" }; choose(there)
            until("on without the project") { only()?.environmentId == there.id && only()?.projectId == "second-none" }; turn(900); closeSheets()
            graph.drafts.open("task:only").place = null; turn(600); choose(there)
            until("from no project at all") { only()?.environmentId == there.id && only()?.projectId == "second-none" }; turn(900); assertEquals(there.id, only()?.environmentId)

            show { AddProjectScreen(Route.AddProject(here.id)) }
            until("where it can come from") { words().any { "Already on ${here.saved.label}" in it } }
            tap(there.saved.label); until("the other one") { words().any { "Already on ${there.saved.label}" in it } }
        }
    }
}

/** The folder browser asks once for a folder and searches it by itself. */
internal class FolderSearchTest : WritingTest() {
    @Test
    fun `names are found without their accents`() = with(stage) {
        mac.answers["filesystem.browse"] = { json("""{"parentPath":"/Users/sam","entries":[{"name":"Caf\u00e9","fullPath":"/Users/sam/Caf\u00e9"},{"name":"Music","fullPath":"/Users/sam/Music"},{"name":".cache","fullPath":"/Users/sam/.cache"}]}""") }
        val path = androidx.compose.runtime.mutableStateOf("/Users/sam/")
        show { FolderBrowser(host, path.value, { path.value = it }) }
        until("the folder") { words().any { "Music" in it } }; assertTrue(words().none { ".cache" in it })
        path.value = "/Users/sam/cafe"
        until("only the one that fits") { words().any { it.startsWith("Caf\u00e9") } && words().none { "Music" in it } }
        path.value = "/Users/sam/.c"; until("hidden after a dot") { words().any { it.startsWith(".cache") } }
        assertEquals(listOf("/Users/sam/"), mac.asked("filesystem.browse").map { it["partialPath"].str() }.distinct())
        assertEquals(1, mac.asked("filesystem.browse").size)
    }
}
