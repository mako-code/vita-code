package dev.mako.vita.code.composer

import android.net.Uri
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Waits for a state of the thread as the server tells it. */
internal fun Stage.state(host: dev.mako.vita.code.data.EnvironmentConnection, thread: String, until: (ThreadState) -> Boolean): ThreadState =
    wait { host.thread(thread).first { it.live && until(it) } }

internal fun Stage.send(text: String, button: String = "Send") {
    type(text)
    tap(button)
}

private val ThreadState.quiet get() = runs.isNotEmpty() && runs.none { it.unfinished }

/** Writing in a finished thread: commands, mentions, model, mode, fresh sessions and side chats. */
class MessagesStageLiveTest : StageTest() {
    @Test
    fun `commands do what they say`() {
        val repo = Repo().also { folders += it.top }
        val project = stage.addProject(host, repo.folder, "Vita stage words").also { projects += it }
        val thread = stage.launch(host, project)
        with(stage) {
            thread(host, thread)
            until("the box") { hasMessageField() }

            // The menus.
            type("/")
            until("the commands") { sees("/side") && sees("/model") }
            println("commands ${words()}")
            type("Look at @READ")
            until("the file") { sees("README.md") }
            tap("README.md", first = true)
            until("its link") { graph.drafts.open(Drafts.thread(host.id, thread)).string.contains("](README.md)") }
            type("Ask @show")
            until("models and projects") { sees("Showcase") }
            type("@demo")
            until("projects") { sees("demo-shop") }
            println("mentions ${words()}")

            // Side chats need a question, and are not to be had in a side chat.
            type("/side"); tap("Send")
            until("it asks") { toasts.any { "Type your question after /side." in it } }
            type("/side What is this?"); tap("Send")
            until("the side chat", 40_000) { opened.lastOrNull() is Route.Thread }
            val aside = (opened.last() as Route.Thread).threadId.also { made += it }
            assertTrue(host.shell.value.threads[aside]!!.lineage.sideChat)
            assertEquals("What is this?", state(host, aside) { state -> state.messages.any { it.role == "user" && it.text == "What is this?" } }.messages.last { it.role == "user" }.text)
            assertEquals("the draft is empty again", "", graph.drafts.open(Drafts.thread(host.id, thread)).string)
            thread(host, aside); toasts.clear()
            until("the box") { hasMessageField() || sees("Steer the agent") || sees("Stop") }
            type("/side Another"); turn(300)
            tap(if (sees("Steer the agent")) "Steer the agent" else if (sees("Queue")) "Queue" else "Send")
            until("it says no") { toasts.any { "A side chat can’t start another one." in it } }
            state(host, aside) { it.quiet }

            // A fresh session is announced, can be called off, and goes out with the message.
            thread(host, thread)
            type("/clear"); until("the command") { sees("Start a fresh session") }; tap("/clear", first = true)
            until("the note") { sees("Your next message starts a fresh session.") }
            tap("Keep it"); until("called off") { !sees("Your next message starts a fresh session.") }
            type("/clear"); until("the command") { sees("Start a fresh session") }; tap("/clear", first = true)
            until("the note") { sees("Your next message starts a fresh session.") }
            send("From the start")
            assertTrue(state(host, thread) { state -> state.runs.any { it.freshContext } }.runs.last().freshContext)
            state(host, thread) { it.quiet }

            // Another model of the same agent is saved at once. The mode goes with the next message.
            tap("Model:", exact = false)
            tap("All models")
            until("the models") { sees("Find a model") }
            tap("Find a model")
            type("multi", into = "Find a model"); until("a match") { sees("Multi turn") }
            tap("Multi turn")
            until("the thread has it") { host.shell.value.threads[thread]?.modelSelection?.model?.let { it != "showcase" } == true && !sees("Find a model") }
            assertFalse("a model search never goes in the draft", graph.drafts.open(Drafts.thread(host.id, thread)).string.contains("multi"))
            until("back at the model card") { sees("All models") }
            tap("What the agent may do"); turn(900)
            tap("Edit files, ask for the rest")
            if (canTap("Close")) tap("Close")
            assertEquals("full-access", host.shell.value.threads[thread]?.runtimeMode)
            send("Go on carefully")
            until("the mode is saved") { host.shell.value.threads[thread]?.runtimeMode == "auto-accept-edits" }
            state(host, thread) { it.quiet }

            // A fork from the last answer.
            opened.clear(); type("/fork"); until("the command") { sees("Fork from the last response") }; tap("/fork", first = true)
            until("the fork") { opened.lastOrNull() is Route.Thread }
            made += (opened.last() as Route.Thread).threadId

            // Nothing goes to a thread in the archive, and the message comes back with the reason.
            wait { host.dispatch("thread.archive") { put("threadId", thread) } }
            until("archived") { host.shell.value.threads[thread]?.archivedAt != null || thread !in host.shell.value.threads }
            send("Too late")
            until("it comes back") { sees("Unarchive the thread to send this.") }
            assertEquals("Too late", graph.drafts.open(Drafts.thread(host.id, thread)).string)

            // To one that was deleted it is dropped, since nobody could ever read it.
            wait { host.dispatch("thread.delete") { put("threadId", aside) } }
            until("deleted") { aside !in host.shell.value.threads }
            wait { graph.outbox.send(host.id, aside, dev.mako.vita.code.data.OutgoingMessage(text = "Nobody there")) }
            until("it is gone") { graph.outbox.entries.value.isEmpty() }
            assertEquals("", graph.drafts.open(Drafts.thread(host.id, aside)).string)
        }
    }
}

/** While the agent works: steering, the queue, editing it, stopping and going on. */
class QueueStageLiveTest : StageTest() {
    @Test
    fun `the queue is kept in order, edited, stopped and resumed`() {
        val project = host.shell.value.projects.values.first { it.title.contains("demo", true) }.id
        val thread = stage.launch(host, project, "bench-stream", rest = false)
        with(stage) {
            thread(host, thread)
            until("it works") { sees("Stop") }
            fun queue() = state(host, thread) { true }.let { snapshot ->
                snapshot.runs.filter { it.status == "queued" }.sortedBy { it.queuePosition }
                    .map { run -> snapshot.messages.last { it.id == run.userMessageId }.text }
            }
            fun showQueue(count: Int) {
                val label = "$count queued"
                until("the queue") { sees(label) || sees("Queue paused") }
                if (sees(label)) tap(label, exact = false) else tap("Show")
                until("the sheet") { sees("Waiting to be sent") || sheets.open && sees("Queue paused") }
            }
            listOf("One", "Two", "Three").forEach { text ->
                type(text)
                until("a button") { canTap("Steer the agent") || canTap("Queue") }
                if (canTap("Queue")) tap("Queue") else {
                    tap("Add photos or files")
                    until("the choice") { canTap("Send when it is done") }
                    if (text == "One") shot("steer-or-queue")
                    tap("Send when it is done")
                }
                until("$text waits") { text in queue() }
            }
            assertEquals(listOf("One", "Two", "Three"), queue())
            showQueue(3)
            until("the third message") { sees("Three") }
            shot("queue")
            tap("One", long = true); until("the menu") { sees("Move down") }; tap("Move down")
            until("moved") { queue() == listOf("Two", "One", "Three") }
            tap("Three", long = true); until("the menu") { sees("Remove") }; tap("Remove")
            until("removed") { queue() == listOf("Two", "One") }

            // Editing keeps what was being written, and gives it back when it is called off.
            closeSheets(); type("My own draft")
            showQueue(2); tap("Two"); until("editing") { sees("Editing a queued message") }
            until("its text") { sees("Two") && !sees("My own draft") }
            tap("Cancel"); until("my draft") { sees("My own draft") }
            showQueue(2); tap("Two"); until("editing") { sees("Editing a queued message") }
            type("/side Two"); tap("Update queued message")
            until("no side chat") { toasts.any { "can’t move to a side chat" in it } }
            type("Two, but better"); tap("Update queued message")
            until("changed") { queue() == listOf("Two, but better", "One") }
            until("my draft again") { sees("My own draft") }

            // Sending one now steers the agent.
            showQueue(2)
            tap("One", long = true); until("the menu") { sees("Steer the agent with this") }; tap("Steer the agent with this")
            until("it went") { "One" !in queue() }
            closeSheets()

            // Stop asks once, holds the queue, and Resume lets it go.
            type(""); until("the button") { sees("Stop") }; tap("Stop")
            until("the question") { sees("Stop agent?") }; shot("stop"); tap("Stop")
            until("it stopped", 40_000) { sees("Queue paused") }
            assertEquals(listOf("Two, but better"), queue())

            // While a message is being edited it starts. The edit is not lost.
            showQueue(1); tap("Two, but better"); until("editing") { sees("Editing a queued message") }
            type("Two, changed too late")
            wait { host.dispatch("queue.resume") { put("threadId", thread) } }
            until("it says so", 40_000) { sees("That message already started") }
            println("after ${words()}")
            wait { runCatching { host.call("orchestration.forceStopThread", kotlinx.serialization.json.buildJsonObject { put("threadId", thread) }) } }
        }
    }
}

/** Answering an agent that waits for permission, by writing instead of tapping. */
class ApprovalStageLiveTest : StageTest() {
    @Test
    fun `a message declines and redirects`() {
        val project = host.shell.value.projects.values.first { it.title.contains("demo", true) }.id
        val thread = stage.launch(host, project, "approval", "approval-required", rest = false)
        with(stage) {
            thread(host, thread)
            until("the card", 40_000) { sees("Allow once") }
            val request = state(host, thread) { state -> state.requests.any { it.status == "pending" } }.requests.first { it.status == "pending" }
            println("capability ${request.responseCapability}")
            tap("Approval")
            until("what writing does") { sees("Say why not") || sees("Decline and say what to do instead") }
            shot("approval-live")
            type("Use the other script")
            tap(if (sees("Send")) "Send" else "Steer the agent")
            state(host, thread) { state -> state.requests.first { it.id == request.id }.status != "pending" }
            val after = state(host, thread) { true }
            println("declined ${after.requests.first { it.id == request.id }}")
            until("the box is empty") { graph.drafts.open(Drafts.thread(host.id, thread)).string.isEmpty() }
        }
    }
}

/** Questions answered with files, and what happens to them when somebody else answers. */
class QuestionStageLiveTest : StageTest() {
    @Test
    fun `an answer carries files, and unsent ones move to the message`() {
        val project = host.shell.value.projects.values.first { it.title.contains("demo", true) }.id
        with(stage) {
            for (elsewhere in listOf(false, true)) {
                val thread = launch(host, project, "question", rest = false)
                thread(host, thread)
                until("the question", 40_000) { sees("Send answer") || sees("Next") }
                assertFalse("the message box makes room", sees("Reply"))
                val item = state(host, thread) { state -> state.requests.any { it.status == "pending" } }.let { state -> state.items.last { it.type == "user_input_request" } }
                println("questions ${item.questions.map { q -> Triple(q.question, q.options.map { it.label }, q.allowCustomAnswer) }}")
                if (elsewhere) shot("question")
                val typed = item.questions.indexOfFirst { it.allowCustomAnswer }
                if (typed < 0) return println("this agent takes no answers of one's own")
                item.questions.forEachIndexed { index, question ->
                    if (index == typed) {
                        val note = File(java.nio.file.Files.createTempDirectory("vita").toFile().also { folders += it }, "note.txt").also { it.writeText("see here") }
                        val draft = graph.drafts.open(Drafts.question(host.id, thread, item.requestId!!, question.id))
                        type("As in the file")
                        val said = wait { importShared(graph, draft, host.id, listOf(Uri.fromFile(note))) }
                        println("attached $said ${draft.files.map { it.name }}")
                    } else tap(question.options.first().label)
                    if (index < item.questions.lastIndex && (index == typed || question.multiSelect)) tap("Next")
                }
                if (!elsewhere) {
                    tap("Send answer")
                    val done = state(host, thread) { state -> state.requests.none { it.status == "pending" } }
                    println("answered ${done.items.last { it.type == "user_input_request" }}")
                } else {
                    wait { host.dispatch("thread.user-input.dismiss") { put("threadId", thread); put("requestId", item.requestId) } }
                    until("it moves into the message") { graph.drafts.open(Drafts.thread(host.id, thread)).let { it.string.contains("As in the file") && it.files.size == 1 } }
                }
            }
        }
    }
}

/** Keys that are typed, pasted or added, and files that go up before the message does. */
class SecretStageLiveTest : StageTest() {
    @Test
    fun `keys stay out of the chat and files go up early`() {
        val project = host.shell.value.projects.values.first { it.title.contains("demo", true) }.id
        val thread = stage.launch(host, project)
        with(stage) {
            thread(host, thread)
            val draft = graph.drafts.open(Drafts.thread(host.id, thread))
            type("/secret"); until("the command") { sees("Add a key or password") }; tap("/secret", first = true)
            until("the sheet") { sees("Add a secret") }
            type("STAGE_KEY=not-a-real-value", into = "Value")
            shot("secret")
            println("sheet ${words()}")
            until("its name") { sees("STAGE_KEY") }
            tap("Add to message")
            until("the reference") { "never print it" in draft.string }
            assertFalse("the value itself is not there", "not-a-real-value" in draft.string)
            println("reference ${draft.string}")

            // A key typed into the box is caught.
            draft.clear(); turn(200)
            val key = "sk-ant-api03-" + (1..93).map { (("abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789")).random() }.joinToString("") + "AA"
            type("Use this\n$key")
            until("the question") { sees("Keep 1 key private?") }
            assertFalse(key in draft.string)
            shot("keep-private")
            tap("Keep private")
            until("the reference") { "never print it" in draft.string && key !in draft.string }

            // Files go up before anything is sent, and are gone from there when they are taken out.
            draft.clear(); turn(200)
            val folder = java.nio.file.Files.createTempDirectory("vita").toFile().also { folders += it }
            val note = File(folder, "note.txt").also { it.writeText("hello") }
            wait { importShared(graph, draft, host.id, listOf(Uri.fromFile(note))) }
            val file = draft.files.single()
            until("it is up") { graph.uploads.states.value["${host.id}/${file.id}"] is dev.mako.vita.code.data.Upload.Done }
            val id = (graph.uploads.states.value["${host.id}/${file.id}"] as dev.mako.vita.code.data.Upload.Done).attachmentId
            fun there() = wait { runCatching { host.call("assets.createUrl", kotlinx.serialization.json.buildJsonObject { put("resource", dev.mako.vita.code.data.AssetRef.attachment(host.id, id).resource) }) }.isSuccess }
            assertTrue(there())
            wait { importShared(graph, draft, host.id, listOf(Uri.fromFile(note))) }
            assertEquals("the same file twice is one", 1, draft.files.size)
            graph.uploads.drop(host.id, file); draft.detach(file.id)
            until("it is gone there") { !there() }

            // One the computer lost meanwhile goes up again on sending.
            draft.clear()
            wait { importShared(graph, draft, host.id, listOf(Uri.fromFile(note))) }
            val second = draft.files.single()
            until("it is up") { graph.uploads.states.value["${host.id}/${second.id}"] is dev.mako.vita.code.data.Upload.Done }
            val lost = (graph.uploads.states.value["${host.id}/${second.id}"] as dev.mako.vita.code.data.Upload.Done).attachmentId
            wait { host.call("attachments.delete", kotlinx.serialization.json.buildJsonObject { put("attachmentId", lost) }) }
            type("Read ${draft.string}"); tap("Send")
            val message = state(host, thread) { state -> state.messages.any { it.role == "user" && it.attachments.any { file -> file.name == "note.txt" } } }.messages.last { it.attachments.isNotEmpty() }
            println("sent again ${message.attachments}, lost $lost")
            assertNotNull(message.context.obj()?.get("records"))
            assertEquals(1, message.attachments.size)
        }
    }
}

/** A thread whose folder was deleted. */
class MissingFolderStageLiveTest : StageTest() {
    @Test
    fun `sending waits until the thread has a folder again`() {
        val repo = Repo().also { folders += it.top }
        val project = stage.addProject(host, repo.folder, "Vita stage gone").also { projects += it }
        val first = stage.launch(host, project)
        val second = stage.launch(host, project)
        val elsewhere = File(repo.top, "elsewhere").also { it.mkdirs(); File(it, "a.txt").writeText("a") }
        val aside = File(repo.top, "aside")
        with(stage) {
            assertTrue(repo.folder.renameTo(aside))
            thread(host, first)
            until("the card") { sees("This thread’s folder is gone") }
            shot("folder-gone")
            type("Not now"); turn(300)
            assertFalse("sending is blocked", canTap("Send"))
            // Put back, it goes on.
            assertTrue(aside.renameTo(repo.folder)); tap("Check again")
            until("the card goes") { !sees("This thread’s folder is gone") }
            until("sending works") { canTap("Send") }
            assertTrue(repo.folder.renameTo(aside))
            thread(host, first); until("the card") { sees("This thread’s folder is gone") }
            // Another folder.
            tap("Choose another folder"); until("the choice") { sees("Where should it work?") }
            type(elsewhere.path + "/"); tap("Use this folder")
            until("the card goes") { !sees("This thread’s folder is gone") }
            val moved = host.shell.value.threads[first]!!
            println("moved to ${moved.worktreePath} ${host.shell.value.projects[moved.projectId]?.workspaceRoot}")
            if (moved.projectId != project) projects += moved.projectId
            assertTrue(listOfNotNull(moved.worktreePath, host.shell.value.projects[moved.projectId]?.workspaceRoot).any { it.startsWith(elsewhere.path) })
            // None at all.
            thread(host, second); until("the card") { sees("This thread’s folder is gone") }
            tap("Work without one")
            until("the card goes") { !sees("This thread’s folder is gone") }
            until("it is a thread without a project") { host.shell.value.threads[second]!!.projectId.let { host.shell.value.projects[it]?.isScratch == true } }
            aside.renameTo(repo.folder)
        }
    }
}
