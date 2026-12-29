package dev.mako.vita.code.composer

import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.SavedEnvironment
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.isTriage
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.reference
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.threadRecord
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun EnvironmentConnection.link(value: Link) {
    @Suppress("UNCHECKED_CAST")
    (EnvironmentConnection::class.java.getDeclaredField("_link").apply { isAccessible = true }.get(this) as MutableStateFlow<Link>).value = value
}

private fun Stage.started(host: EnvironmentConnection): String {
    // Navigation follows the local outbox write. A subscription can still return
    // "thread not found" until the computer creates the thread.
    until("the chat opens", 60_000) { opened.lastOrNull() is Route.Thread }
    val chat = opened.last() as Route.Thread
    assertEquals(host.id, chat.environmentId)
    made += chat.threadId
    opened.clear()
    until("the computer confirms the new thread", 60_000) { chat.threadId in host.shell.value.threads }
    return chat.threadId
}

/** Where a new task works: the checkout, another branch, a worktree, or no project at all. */
class NewTaskStageLiveTest : StageTest() {
    @Test
    fun `starts where it was told to`() {
        val repo = Repo().also { folders += it.top }
        repo.git("branch", "other")
        repo.git("push", "origin", "other")
        val apart = File(repo.top, "apart").also { repo.git("worktree", "add", it.path, "-b", "taken") }
        val project = stage.addProject(host, repo.folder, "Vita stage task").also { projects += it }
        with(stage) {
            // The checkout, on another branch, which is switched once the task starts.
            show { NewThreadScreen(Route.NewThread(host.id, project)) }
            until("the place") { sees("Branch: The project folder, on main") }
            shot("new-task-live")
            tap("Branch:", exact = false); until("the branches") { sees("other") && sees("Checked out") }
            shot("work-sheet")
            tap("other"); until("the sentence follows") { sees("The project folder, switched to other") }
            assertEquals("not yet", "main", repo.git("branch", "--show-current"))
            type("On the other branch"); tap("Send")
            val first = started(host)
            state(host, first) { it.messages.any { message -> message.text == "On the other branch" } }
            assertEquals("other", repo.git("branch", "--show-current"))

            // A branch that lives in a worktree takes the task there.
            show { NewThreadScreen(Route.NewThread(host.id, project)) }
            until("the place") { sees("The project folder, on other") }
            tap("Branch:", exact = false); until("the branches") { sees("taken") && sees("In a worktree") }
            tap("taken"); until("the worktree") { sees("Worktree taken") }
            type("Next door"); tap("Send")
            val second = started(host)
            assertEquals(apart.path, host.shell.value.threads[second]?.worktreePath)

            // A new worktree from a branch, as the remote has it.
            show { NewThreadScreen(Route.NewThread(host.id, project)) }
            until("the place") { sees("The project folder, on other") }
            tap("Branch:", exact = false); tap("New worktree"); until("the branches") { sees("Start from the remote") && sees("main") }
            type("oth", into = "Start from branch"); until("only that") { sees("other") && !sees("taken") }
            type("nothing like it", into = "Start from branch"); until("none") { sees("No branch matches") }
            type("", into = "Start from branch"); until("all") { sees("main") }
            tap("Start from the remote")
            tap("main"); until("the sentence") { sees("New worktree from main on the remote") }
            type("Apart from the rest"); tap("Send")
            val third = started(host)
            until("its worktree", 40_000) { host.shell.value.threads[third]?.worktreePath != null }
            val made = worktree(project, third, repo.folder)
            assertEquals(repo.git("rev-parse", "origin/main"), sh(made, "git", "rev-parse", "HEAD"))

            // A chip of a thread on a computer this one can't read holds the task back.
            show { NewThreadScreen(Route.NewThread(host.id, project)) }
            until("the place") { sees("Branch:") }
            val draft = graph.drafts.open(checkNotNull(graph.drafts.onScreen))
            val foreign = threadRecord("another-computer", "t", "Over there")
            draft.remember(foreign); draft.setText("Look at ${foreign.reference()} ")
            // A server from before computers could be linked.
            @Suppress("UNCHECKED_CAST")
            val described = EnvironmentConnection::class.java.getDeclaredField("_descriptor").apply { isAccessible = true }.get(host) as MutableStateFlow<dev.mako.vita.protocol.EnvironmentDescriptor?>
            val now = described.value!!
            described.value = now.copy(capabilities = kotlinx.serialization.json.JsonObject(now.capabilities - "peerLinks"))
            turn(300); tap("Send")
            until("it says why not") { toasts.any { "Over there is on another computer" in it } }
            assertTrue(opened.isEmpty())
            described.value = now

            // The project goes away while the task is written. The text stays.
            opened.clear(); draft.clear(); type("Do not lose this")
            val gone = stage.addProject(host, File(repo.top, "short").also { it.mkdirs() }, "Vita stage short")
            show { NewThreadScreen(Route.NewThread(host.id, gone)) }
            until("the place") { sees("Vita stage short") }; type("Still here")
            removeProject(host, gone)
            until("another place is asked for") { sees("That project is gone.") }
            closeSheets(); assertTrue(sees("Still here"))
        }
    }
}

/** A task without a project, and one that is written while the computer is away. */
class OfflineStageLiveTest : StageTest() {
    @Test
    fun `waits for the computer and starts once`() {
        val project = host.shell.value.projects.values.first { it.title.contains("demo", true) }.id
        with(stage) {
            show { NewThreadScreen(Route.NewThread(host.id, project)) }
            until("the place") { sees("Project: demo-shop") }
            tap("Project:", exact = false); until("the projects") { sees("No project") }; tap("No project")
            until("no project") { graph.drafts.open(graph.drafts.onScreen!!).place?.projectId.let { host.shell.value.projects[it]?.isScratch == true } }
            // A previous run can leave the question or approval fixture as the default.
            // This chat must accept a follow-up without first asking for a decision.
            fun chooseConversation() {
                graph.drafts.open(checkNotNull(graph.drafts.onScreen)).model = ModelSelection("devReplay", "multi-turn")
                until("the conversation model") { sees("Multi turn") }
            }
            chooseConversation()
            type("Just a question"); tap("Send")
            val asked = started(host)
            assertTrue(host.shell.value.projects[host.shell.value.threads[asked]!!.projectId]!!.isScratch)

            // Away: the task and a message for a thread wait on the phone.
            val before = host.shell.value.threads.keys.toSet()
            host.link(Link.Connecting)
            show { NewThreadScreen(Route.NewThread(host.id, project)) }
            until("it says so") { sees("Keep Vita Code open to send") }
            chooseConversation()
            type("Later, please"); tap("Queue")
            until("the saved task opens in its chat") {
                val queued = graph.outbox.entries.value.singleOrNull()
                queued != null && queued.threadId == (opened.lastOrNull() as? Route.Thread)?.threadId
            }
            thread(host, asked); until("the box") { hasMessageField() }
            type("This too"); tap("Queue")
            until("both wait") { graph.outbox.entries.value.size == 2 && sees("1 message is sent once") }
            println("offline ${words()}")
            // A new app reads the same two from the disk.
            val again = dev.mako.vita.code.data.Graph(org.robolectric.RuntimeEnvironment.getApplication(), scope)
            until("they are on the disk") { again.outbox.entries.value.map { it.id }.toSet() == graph.outbox.entries.value.map { it.id }.toSet() }
            host.link(Link.Online)
            until("both go", 40_000) { graph.outbox.entries.value.isEmpty() }
            // Other tests may start threads of their own meanwhile.
            fun mine() = (host.shell.value.threads.keys - before).filter { id -> state(host, id) { it.messages.isNotEmpty() }.messages.first().text == "Later, please" }
            until("the task is there") { mine().isNotEmpty() }
            turn(2_000)
            val made = mine()
            this.made += made
            assertEquals("once", 1, made.size)
            assertEquals(1, state(host, asked) { state -> state.messages.any { it.text == "This too" } }.messages.count { it.text == "This too" })
        }
    }
}

/** The same screen with two computers. */
class TwoMacsStageLiveTest : StageTest() {
    @Test
    fun `a task moves between computers`() {
        val project = host.shell.value.projects.values.first { it.title.contains("demo", true) }
        SecondMac(Stage.url!!, host.id).use { second ->
            val other = stage.connect("Other Mac", second.url)
            assertEquals(second.id, other.id)
            // The test server chooses its own display name. Give only the second client
            // a distinct label here, without editing user text or frames on the wire.
            val original = host.saved.label
            val alternate = "$original 2"
            @Suppress("UNCHECKED_CAST")
            val record = EnvironmentConnection::class.java.getDeclaredField("_record").apply { isAccessible = true }
                .get(other) as MutableStateFlow<SavedEnvironment>
            record.value = other.saved.copy(label = alternate)
            with(stage) {
                show { NewThreadScreen(Route.NewThread(host.id, project.id)) }
                until("the computer") { sees("Computer: $original") }
                type("Keep these words")
                val draft = graph.drafts.open(graph.drafts.onScreen!!)
                val note = File(java.nio.file.Files.createTempDirectory("vita").toFile().also { folders += it }, "note.txt").also { it.writeText("hello") }
                wait { importShared(graph, draft, host.id, listOf(android.net.Uri.fromFile(note))) }
                until("it is up here") { graph.uploads.states.value["${host.id}/${draft.files.single().id}"] is dev.mako.vita.code.data.Upload.Done }
                tap("Computer:", exact = false); until("both") { sees("Which computer?") && sees(alternate) }
                shot("computers"); tap(alternate)
                until("it moved") { sees("Computer: $alternate") }
                assertTrue("the words stay", "Keep these words" in draft.string)
                until("the file goes up there") { graph.uploads.states.value["${other.id}/${draft.files.single().id}"] is dev.mako.vita.code.data.Upload.Done }

                // The key does the same.
                val keys = dev.mako.vita.code.ui.ScreenKeys()
                show { androidx.compose.runtime.CompositionLocalProvider(dev.mako.vita.code.ui.LocalScreenKeys provides keys) { NewThreadScreen(Route.NewThread(host.id, project.id)) } }
                until("the computer") { sees("Computer:") }
                val from = words().first { it.startsWith("Computer:") }
                assertTrue(keys.press(dev.mako.vita.code.ui.ScreenKey.NextMachine))
                until("the next one") { words().first { it.startsWith("Computer:") } != from }

                // One that looks into an issue has its playbook written again over there.
                val scratch = wait { host.call("projects.ensureScratch") }.obj()?.get("projectId").str()
                val prompt = wait { host.call("server.prepareTriage", buildJsonObject { putJsonObject("client") { put("label", "Vita stage"); put("deviceType", "mobile") } }) }.obj()?.get("prompt").str()!!
                assertTrue(prompt, isTriage(prompt))
                show { NewThreadScreen(Route.NewThread(host.id, scratch, prompt = prompt)) }
                until("the task") { sees("Computer: $original") && graph.drafts.onScreen?.let { graph.drafts.open(it).string.contains("triage-playbook") } == true }
                val triage = graph.drafts.open(graph.drafts.onScreen!!)
                triage.setText(triage.string + " It crashes on start.")
                tap("Computer:", exact = false); until("both") { sees(alternate) }; tap(alternate)
                until("it moved", 40_000) { triage.place?.environmentId == other.id }
                println("before $prompt\nafter  ${triage.string}")
                assertTrue(triage.string.endsWith(" It crashes on start."))
                assertFalse("another playbook", prompt.substringAfter("(").substringBefore(")") in triage.string)
                assertTrue(isTriage(triage.string))

                // A chosen folder is kept for each computer.
                show { AddProjectScreen(Route.AddProject(host.id)) }
                until("both computers") { sees(original) && sees(alternate) }
                tap("Folder"); type("/tmp/one/"); tap("Back"); tap(alternate); tap("Folder")
                until("its own") { !sees("/tmp/one/") }; type("/tmp/two/"); tap("Back"); tap(original); tap("Folder")
                until("the first again") { sees("/tmp/one/") }
            }
        }
    }
}
