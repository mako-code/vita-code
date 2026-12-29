package dev.mako.vita.code.data

import android.app.Application
import dev.mako.vita.protocol.Message
import dev.mako.vita.protocol.Question
import dev.mako.vita.protocol.Run
import dev.mako.vita.protocol.RuntimeRequest
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.TurnItem
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What becomes of an answer that was typed and never sent. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class UnsentAnswersTest {
    private fun question(id: String, prefilled: String? = null) = Question(id, id, "What about $id?", initialAnswer = prefilled)
    private fun item(request: String, vararg questions: Question) =
        TurnItem("i-$request", "user_input_request", "t", ordinal = 1, status = "waiting", updatedAt = 1, requestId = request, questions = questions.toList())

    private fun request(id: String, status: String, answered: Boolean = false, at: Long = 1) =
        RuntimeRequest(id, "user_input", status, createdAt = at, answers = JsonObject(mapOf("q1" to JsonPrimitive("Red"))).takeIf { answered })

    private fun state(vararg requests: RuntimeRequest, items: List<TurnItem>) = ThreadState(sequence = 1, requests = requests.toList(), items = items)

    private fun told(block: suspend CoroutineScope.(Drafts, MutableStateFlow<ThreadState>) -> Unit) {
        PhoneKeys.install()
        val folder = Files.createTempDirectory("answers").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            runBlocking {
                val drafts = Drafts(Vault(folder), AttachmentFiles(File(folder, "files")), scope).also { it.awaitLoaded() }
                val states = MutableStateFlow(ThreadState())
                val follows = launch(start = CoroutineStart.UNDISPATCHED) { drafts.followQuestions("mac", "t", states) }
                val asked = launch(start = CoroutineStart.UNDISPATCHED) { drafts.followAsked("mac", "t", states) }
                block(drafts, states)
                follows.cancel(); asked.cancel()
            }
        } finally {
            scope.cancel(); folder.deleteRecursively()
        }
    }

    private fun Drafts.answer(request: String, question: String) = open(Drafts.question("mac", "t", request, question))
    private fun Drafts.message() = open(Drafts.thread("mac", "t"))

    @Test
    fun `an answer comes back when its question closes without one`() {
        for (status in listOf("resolved", "cancelled", "expired")) told { drafts, states ->
            val items = listOf(item("a", question("q1"), question("q2", "Yes"), question("q3")))
            states.value = state(request("a", "pending"), items = items); yield()
            drafts.message().setText("Half a message")
            drafts.answer("a", "q3").setText("Later")
            drafts.answer("a", "q1").setText("Something in green")
            drafts.answer("a", "q2").setText("Yes")
            states.value = state(request("a", status), items = items); yield()
            assertEquals("$status, in the order of the questions, without what was filled in for the user", "Half a message\n\nSomething in green\n\nLater", drafts.message().string)
            assertTrue(drafts.answer("a", "q1").blank)
            // Told again it changes nothing.
            states.value = state(request("a", status), request("b", "pending"), items = items); yield()
            assertEquals("Half a message\n\nSomething in green\n\nLater", drafts.message().string)
        }
    }

    @Test
    fun `an answer that was given takes its words along`() = told { drafts, states ->
        val items = listOf(item("a", question("q1")), item("b", question("q1")))
        states.value = state(request("a", "pending"), request("b", "pending"), items = items); yield()
        drafts.answer("a", "q1").setText("Red")
        drafts.answer("b", "q1").setText("Not yet")
        states.value = state(request("a", "resolved", answered = true), request("b", "pending"), items = items); yield()
        assertTrue(drafts.message().blank)
        assertTrue(drafts.answer("a", "q1").blank)
        assertEquals("the other one still waits", "Not yet", drafts.answer("b", "q1").string)
        // A tick is no words, and goes with its question.
        drafts.answer("b", "q1").run { setText(""); chosen = listOf("Red") }
        states.value = state(request("a", "resolved", answered = true), request("b", "expired"), items = items); yield()
        assertTrue(drafts.message().blank)
        assertTrue(drafts.answer("b", "q1").chosen.isEmpty())
    }

    @Test
    fun `it comes back too when the question closed while nobody looked, or was forgotten`() {
        told { drafts, states ->
            drafts.answer("a", "q1").setText("Typed on the list")
            states.value = state(request("a", "resolved"), items = listOf(item("a", question("q1")))); yield()
            assertEquals("Typed on the list", drafts.message().string)
        }
        told { drafts, states ->
            states.value = state(request("a", "pending"), items = listOf(item("a", question("q1")))); yield()
            drafts.answer("a", "q1").setText("Typed here")
            states.value = state(items = emptyList()); yield()
            assertEquals("Typed here", drafts.message().string)
        }
    }

    @Test
    fun `files come along with the words that name them`() = told { drafts, states ->
        val items = listOf(item("a", question("q1")))
        states.value = state(request("a", "pending"), items = items); yield()
        drafts.answer("a", "q1").run {
            setText("See ")
            attach(listOf(DraftFile(id = "f1", name = "note.txt", mimeType = "text/plain", sizeBytes = 4, file = "f1.txt")))
        }
        states.value = state(request("a", "expired"), items = items); yield()
        val message = drafts.message()
        assertTrue(message.string, message.string.startsWith("See "))
        assertEquals(listOf("f1"), message.liveFiles().map { it.id })
        assertEquals("its chip has something behind it", 1, message.liveRecords().size)
    }

    private val alert = AnswerTarget("mac", "t", "a", "q1")

    private suspend fun Drafts.refused(words: String, anotherEdit: () -> Unit = {}) {
        try {
            answerFromNotification(alert, words) { saved ->
                assertTrue(saved)
                anotherEdit()
                throw IOException("offline")
            }
        } catch (_: IOException) {}
    }

    @Test
    fun `a failed answer is restored on screen without a new server event and later edits survive a different answer`() = told { drafts, states ->
        val items = listOf(item("a", question("q1")))
        states.value = state(request("a", "pending"), items = items).copy(live = true)
        yield()
        drafts.refused("Navy")
        yield()
        assertEquals("Navy", drafts.answer("a", "q1").string)
        drafts.answer("a", "q1").setText("Dark navy")
        states.value = state(request("a", "resolved", answered = true), items = items).copy(live = true)
        yield()
        assertEquals("Dark navy", drafts.message().string)
    }

    @Test
    fun `notification drafts are independent of simultaneous edits`() = told { drafts, states ->
        states.value = state(request("a", "pending"), items = listOf(item("a", question("q1"))))
        yield()
        drafts.message().setText("Also")
        drafts.refused("Green") { drafts.answer("a", "q1").setText("Blue") }
        yield()
        assertEquals("Blue", drafts.answer("a", "q1").string)
        assertEquals("Also\n\nGreen", drafts.message().string)
        drafts.answerFromNotification(alert, "Purple") { drafts.answer("a", "q1").setText("Teal") }
        assertEquals("Teal", drafts.answer("a", "q1").string)
        assertEquals("Also\n\nGreen", drafts.message().string)
    }

    @Test
    fun `the saved answer survives death during dispatch, a forgotten request and a lost acknowledgement`() {
        PhoneKeys.install()
        val folder = Files.createTempDirectory("notification").toFile()
        val files = AttachmentFiles(File(folder, "files"))
        val pending = state(request("a", "pending"), items = listOf(item("a", question("q1")))).copy(live = true)
        val closed = state(items = emptyList()).copy(live = true)
        fun restart(block: suspend (Drafts) -> Unit) = runBlocking {
            val process = SupervisorJob()
            try {
                // Let the initial vault read finish before the constructor returns.
                val drafts = Drafts(Vault(folder), files, CoroutineScope(process + Dispatchers.Default), io = Dispatchers.Unconfined)
                kotlinx.coroutines.withTimeout(5_000) { drafts.awaitLoaded() }
                block(drafts)
            } finally {
                process.cancel()
                process.join()
            }
        }
        try {
            restart { it.refused("Blue") }
            restart {
                it.followQuestions("mac", "other", flowOf(closed))
                it.followQuestions("other", "t", flowOf(closed))
                assertTrue(it.open(Drafts.thread("other", "t")).blank)
                assertTrue(it.open(Drafts.thread("mac", "other")).blank)
                it.followQuestions("mac", "t", flowOf(pending))
                assertEquals("Blue", it.answer("a", "q1").string)
                assertTrue(it.saveBeforeUpdate())
            }
            restart {
                it.followQuestions("mac", "t", flowOf(closed))
                assertEquals("Blue", it.message().string)
                assertTrue(it.saveBeforeUpdate())
            }
            restart {
                it.followQuestions("mac", "t", flowOf(closed))
                assertEquals("Blue", it.message().string)
                it.refused("Red")
            }
            restart {
                val resolved = state(request("a", "resolved", answered = true), items = pending.items).copy(live = true)
                it.followQuestions("mac", "t", flowOf(resolved))
                assertEquals("Blue", it.message().string)
                assertTrue(it.answer("a", "q1").blank)
                assertTrue(it.saveBeforeUpdate())
            }
            restart {
                it.followQuestions("mac", "t", flowOf(closed))
                assertEquals("Blue", it.message().string)
                folder.setWritable(false)
                it.answerFromNotification(alert, "Green") { saved -> assertFalse(saved) }
            }
        } finally {
            folder.setWritable(true)
            folder.deleteRecursively()
        }
    }

    private fun said(id: String, text: String, role: String = "assistant") = Message(id, role, text, createdAt = 1, updatedAt = 1)
    private fun run(ordinal: Long, status: String) = Run("r$ordinal", ordinal, status, requestedAt = 1)
    private val asks = said("a1", "I have two questions:\n\n1. CSV or JSON?\n2. What about old orders?")
    private fun talk(vararg messages: Message, live: Boolean = true, runs: List<Run> = listOf(run(1, "completed"))) = ThreadState(sequence = 1, live = live, runs = runs, messages = messages.toList())

    @Test
    fun `answers to questions in the agent's own words come back when the thread goes on by itself`() {
        // While it is on screen, and while it was not.
        for (looks in listOf(true, false)) told { drafts, states ->
            if (looks) { states.value = talk(asks); yield() }
            drafts.message().setText("Half a message")
            drafts.answer("a1", "1").setText("Leave them out")
            states.value = talk(asks, runs = listOf(run(1, "completed"), run(2, "running"))); yield()
            assertEquals("Half a message\n\n2. What about old orders?\n   Leave them out", drafts.message().string)
            assertTrue(drafts.answer("a1", "1").blank)
            states.value = talk(asks, said("a2", "All done.")); yield()
            assertEquals("Half a message\n\n2. What about old orders?\n   Leave them out", drafts.message().string)
        }
    }

    @Test
    fun `they stay while the question stands, whatever was saved before it`() = told { drafts, states ->
        drafts.answer("a1", "0").setText("CSV")
        states.value = talk(asks, live = false, runs = listOf(run(1, "running"))); yield()
        states.value = talk(asks); yield()
        states.value = talk(asks, live = false); yield()
        assertTrue(drafts.message().blank)
        assertEquals("CSV", drafts.answer("a1", "0").string)
    }

    @Test
    fun `they stay while the phone hears what it missed`() = told { drafts, states ->
        states.value = talk(asks, live = false); yield()
        drafts.answer("a2", "0").setText("PDF")
        val again = said("a2", "Two more:\n\n1. PDF or HTML?\n2. Which folder?").copy(runId = "r2")
        states.value = talk(asks, again, live = false, runs = listOf(run(1, "completed"), run(2, "running"))); yield()
        states.value = talk(asks, again, runs = listOf(run(1, "completed"), run(2, "completed"))); yield()
        assertTrue(drafts.message().blank)
        assertEquals("PDF", drafts.answer("a2", "0").string)
    }

    @Test
    fun `those that were handed over are not said twice`() = told { drafts, states ->
        states.value = talk(asks); yield()
        drafts.answer("a1", "0").setText("CSV")
        drafts.handedOver("mac", "t", "a1", "1. CSV or JSON?\n   CSV")
        states.value = talk(asks, said("u2", "CSV", role = "user"), runs = listOf(run(1, "completed"), run(2, "running"))); yield()
        assertTrue(drafts.message().blank)
        assertTrue(drafts.answer("a1", "0").blank)
    }

    @Test
    fun `an answer that is still being said is waited for`() = told { drafts, _ ->
        val said = CompletableDeferred<Unit>()
        val states = MutableStateFlow(talk(asks))
        val follows = launch(start = CoroutineStart.UNDISPATCHED) { drafts.followAsked("mac", "t", states) { if (states.value.runs.size > 1) said.await() } }
        yield()
        states.value = talk(asks, runs = listOf(run(1, "completed"), run(2, "running"))); yield()
        drafts.answer("a1", "0").setText("CSV"); said.complete(Unit); yield()
        assertEquals("1. CSV or JSON?\n   CSV", drafts.message().string)
        follows.cancel()
    }
}
