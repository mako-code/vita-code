package dev.mako.vita.code.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.SpeechRecognizer
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.Shell
import kotlinx.serialization.json.JsonObject
import dev.mako.vita.code.data.pairing
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAudioRecord
import org.robolectric.shadows.ShadowSpeechRecognizer

/** Writing and changing a scheduled task, as somebody does it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TaskEditorTest {
    private val tool = ToolMac()
    private val mac get() = tool.mac
    private lateinit var stage: ToolStage
    private val prompt = "What should the agent do?"
    private val offline = "Connect the computer to work on its tasks."

    @Before fun tasks() {
        mac.streams += "scheduledTasks.subscribe"
        mac.answers["scheduledTasks.subscribe"] = { json("""{"timeZone":"Europe/Berlin","tasks":[{"id":"t","title":"Tidy up","prompt":"Remove dead code","enabled":true,"projectId":"p","threadMode":"new_thread","runtimeMode":"full-access",
            "modelSelection":{"instanceId":"codex","model":"m"},"workspaceStrategy":{"type":"root"},"schedule":{"type":"interval","everyMs":3600000}}]}""") }
        mac.answers["vcs.listRefs"] = { json("""{"refs":[{"name":"trunk","isDefault":true},{"name":"other"}]}""") }
    }

    @After fun end() {
        if (::stage.isInitialized) stage.end()
        tool.close()
    }

    private fun open(path: String) = ToolStage("/${SettingsPages.Tasks}/$path", tool).also { stage = it }
    private fun ToolStage.typed(label: String) = field(label)?.config?.getOrNull(SemanticsProperties.EditableText)?.text
    private val ToolStage.host get() = page.graph.environments.connections.value!!.single()

    /** A connection takes a while to come back. */
    private fun ToolStage.wait(what: String, met: () -> Boolean) {
        repeat(20) { if (runCatching { until(what, met) }.isSuccess) return }
        until(what, met)
    }

    @Test fun `a failed task subscription is retried in place without claiming the task disappeared`() {
        val method = "scheduledTasks.subscribe"
        mac.streams.clear()
        mac.answers[method] = { throw Refusal("InternalError", "temporary failure in $method") }
        with(open("edit/t")) {
            until("a failed read") { says("Couldn’t load the tasks") && row("Check again") != null }
            assertFalse(says("Task not found") || says(method))
            tasks()
            touch("Check again")
            until("the original task") { typed("Name") == "Tidy up" }
            assertEquals(2, heard(method).size)
        }
    }

    @Test fun `a read-only task list offers neither create nor templates and can retry a failed load`() {
        val method = "scheduledTasks.subscribe"
        mac.scopes = mac.scopes - Scope.OrchestrationOperate.wire
        mac.streams.clear()
        mac.answers[method] = { throw Refusal("UnknownMethod", "No $method") }
        stage = ToolStage("/${SettingsPages.Tasks}", tool)
        with(stage) {
            until("a failed read") { row("Check again") != null }
            assertFalse(says(method))
            assertTrue(row("New task") == null)
            mac.answers[method] = { json("""{"tasks":[]}""") }
            mac.streams += method
            touch("Check again")
            until("empty list") { says("No scheduled tasks") }
            assertTrue(row("New task") == null)
            assertFalse(says("Couldn’t load the tasks") || says("Check again"))
            assertEquals(2, heard(method).size)
        }
    }

    @Test fun `a new task keeps edits across computers and explains an unsupported schedule`() {
        StandInMac(id = "laptop", label = "Laptop").use { other ->
            mac.config = JsonObject(mac.config + ("environment" to json("""{"capabilities":{"oneTimeSchedules":true}}""")))
            other.streams += "scheduledTasks.subscribe"
            other.answers["scheduledTasks.subscribe"] = { json("""{"timeZone":"UTC","tasks":[]}""") }
            stage = ToolStage("/${SettingsPages.Tasks}/new/dependency-check", tool, more = { follows(other, "Laptop", append = true) }, environmentId = mac.id)
            with(stage) {
                val words = "Keep the changes to the report"
                assertEquals(TaskTemplate.Dependencies.prompt, typed(prompt))
                type("Name", "Check tonight")
                type(prompt, words)
                touch("Once")
                touch("Laptop")
                until("the other computer cannot run a task once") { says("Update T3 Code on this computer") }
                assertEquals("Check tonight", typed("Name"))
                assertEquals(words, typed(prompt))
                val revised = "Include the second release too"
                type(prompt, revised)
                // Recreate the form when the destination's configuration becomes available again.
                val destination = checkNotNull(page.graph.environments.find(other.id))
                val config = checkNotNull(destination.config.value)
                destination.set("_config", null)
                until("the form is waiting for its computer") { field(prompt) == null }
                destination.set("_config", config)
                until("the form is ready again") { field(prompt) != null }
                assertEquals(revised, typed(prompt))
                touch("Studio Mac")
                until("the schedule works again") { !says("Update T3 Code on this computer") && says("Choose a project on this computer") }
                assertEquals(revised, typed(prompt))
                assertEquals("Check tonight", typed("Name"))
                assertTrue(heard("scheduledTasks.upsert").isEmpty() && other.asked("scheduledTasks.upsert").isEmpty())
            }
        }
    }

    @Test fun `a local draft requires a new destination and explicit discard removes only this draft`() {
        val edited = TaskDraft(
            title = "Test the build", prompt = "Review ".repeat(300), runtimeMode = "approval-required",
            schedule = TaskSchedule(TaskWhen.Interval, minutes = "73"), projectId = "previous",
        )
        stage = ToolStage("/${SettingsPages.Tasks}/draft/id", tool, more = {
            runBlocking { scheduledDrafts.all.filterNotNull().first() }
            val key = environments.connections.value!!.single().saved.pairing
            scheduledDrafts.keep(edited.local(key, "id"))
            scheduledDrafts.keep(edited.copy(title = "Other draft").local(key, "second"))
        })
        with(stage) {
            assertEquals(edited.title, typed("Name"))
            assertEquals(edited.prompt, typed(prompt))
            assertTrue(says("Choose a project on this computer"))
            assertTrue(heard("scheduledTasks.upsert").isEmpty())
            page.back()
            assertTrue(says("Discard"))
            touch("Discard")
            assertEquals(listOf("second"), page.graph.scheduledDrafts.all.value!!.map { it.commandId })
            assertTrue(heard("scheduledTasks.upsert").isEmpty())
        }
    }

    @Test fun `what was typed stays while the connection is lost`() = with(open("new")) {
        type("Name", "Read the news")
        type(prompt, "Look for new versions")
        mac.away = true
        wait("the line is gone") { host.link.value != Link.Online && says(offline) }
        assertEquals("Read the news" to "Look for new versions", typed("Name") to typed(prompt))
        mac.away = false
        wait("it is back") { host.link.value == Link.Online && !says(offline) }
        assertEquals("Read the news" to "Look for new versions", typed("Name") to typed(prompt))
    }

    @Test fun `a changed task stays changed, and one that was not read yet is not awaited without a connection`() = with(open("edit/t")) {
        wait("the task") { typed("Name") == "Tidy up" }
        type("Name", "Tidy up well")
        host.set<Link>("_link", Link.Connecting)
        wait("it says so") { says(offline) }
        assertEquals("Tidy up well", typed("Name"))
        host.set<Link>("_link", Link.Online)
        wait("it is back") { !says(offline) }
        assertEquals("Tidy up well", typed("Name"))
        end()
        mac.streams.clear()
        val reply = java.util.concurrent.CountDownLatch(1)
        mac.answers["scheduledTasks.subscribe"] = { reply.await(10, java.util.concurrent.TimeUnit.SECONDS); json("{}") }
        try {
            val next = open("edit/t")
            assertFalse(next.says(offline))
            next.host.set<Link>("_link", away)
            next.wait("nothing to wait for") { next.says("No computer connected") }
        } finally {
            reply.countDown()
        }
    }

    @Test fun `a form waits for the computer before it begins`() {
        var shell = Shell()
        // As after a start of the app: the settings of a computer can be there before its projects and before it counts as connected.
        val stage = ToolStage("/${SettingsPages.Tasks}/new", tool) { shell = this.shell.value; set<Link>("_link", Link.Connecting); set("_shell", Shell()) }.also { stage = it }
        with(stage) {
            assertEquals(null, field("Name"))
            assertFalse(says(offline))
            host.set("_shell", shell)
            host.set<Link>("_link", Link.Online)
            wait("the form") { field("Name") != null }
            assertEquals("with a project", "Shop", state("Project"))
        }
    }

    @Test fun `branches that the connection was lost over are read once it is back`() {
        val answer = mac.answers.getValue("vcs.listRefs")
        mac.answers["vcs.listRefs"] = { mac.away = true; answer(it) }
        with(open("new")) {
            wait("the line is gone") { host.link.value != Link.Online }
            mac.answers["vcs.listRefs"] = answer
            mac.away = false
            wait("the branch that all others come from") { state("Based on") == "trunk" }
        }
    }

    @Test fun `what is said goes behind the prompt that was proposed for a request`() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        shadowOf(RuntimeEnvironment.getApplication().packageManager).setSystemFeature(PackageManager.FEATURE_MICROPHONE, true)
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        ShadowAudioRecord.setSource(object : ShadowAudioRecord.AudioRecordSource {
            override fun readInByteArray(audio: ByteArray, offset: Int, size: Int, blocking: Boolean) = size.also { Thread.sleep(50) }
        })
        with(open("new")) {
            touch("Request")
            assertTrue("${typed(prompt)}", "{{body}}" in typed(prompt)!!)
            touch("Dictate")
            fun recognizer() = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
            wait("it listens") { ShadowSpeechRecognizer.getLatestSpeechRecognizer() != null && recognizer().lastRecognizerIntent != null && row("Finish recording") != null }
            recognizer().triggerOnSegmentResults(Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("and answer it")) })
            // What is shorter than a moment counts as nothing said.
            repeat(3) { page.linger() }
            touch("Finish recording")
            wait("the words") { recognizer().triggerOnEndOfSegmentedSession(); "and answer it" in typed(prompt)!! }
            assertTrue("${typed(prompt)}", typed(prompt)!!.startsWith("Handle this webhook:\n{{body}}"))
        }
    }
}
