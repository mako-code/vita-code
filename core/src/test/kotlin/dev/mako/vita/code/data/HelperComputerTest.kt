package dev.mako.vita.code.data

import android.app.Application
import dev.mako.vita.code.data.HelperComputer.Companion.json
import dev.mako.vita.protocol.HomeMachine
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.homeThreads
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.str
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Shows that the stand-in computer notices what an engine must not do, before it judges one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class HelperComputerTest {
    private fun launch(id: String, title: String) = json("""{"commandId":"c-$id","threadId":"$id","projectId":"scratch","title":"$title","runtimeMode":"approval-required","interactionMode":"default","modelSelection":{"instanceId":"claudeAgent","model":"claude-haiku-5-5"},"workspaceStrategy":{"type":"root"},"initialMessage":{"text":"Polish this","attachments":[]}}""")
    private fun command(type: String, id: String) = json("""{"type":"$type","commandId":"$type-$id","threadId":"$id"}""")

    private suspend fun until(what: String, check: () -> Boolean) = withTimeout(5_000) { while (!check()) delay(10) }.also { println("$what: yes") }

    @Test
    fun `a helper is hidden from the first moment, and one left behind is noticed`(): Unit = HelperComputer().use { mac ->
        HelperPhone(mac).use { phone ->
            runBlocking(Dispatchers.Default) {
                mac.thread("mine", "Fix the crash")
                phone.connect()
                val host = phone.connections.single()
                val listed = ConcurrentHashMap.newKeySet<String>()
                val eye = phone.scope.launch { host.shell.collect { listed += it.threads.keys } }

                mac.agent = { turn -> turn.say("Half an ans") }
                host.call("orchestration.launchThread", launch("h", "Vita Code · Polish"))
                until("running") { host.shell.value.helpers["h"]?.activeRunId != null }
                assertEquals(listOf("Vita Code · Polish (running)"), mac.leftBehind())

                host.call("orchestration.dispatchCommand", command("thread.stop", "h"))
                assertEquals(listOf("Vita Code · Polish (not gone)"), mac.leftBehind())
                host.call("orchestration.dispatchCommand", command("thread.archive", "h"))
                assertEquals("the archive is not gone", listOf("Vita Code · Polish (not gone)"), mac.leftBehind())
                until("out of the list") { "h" !in host.shell.value.helpers }
                assertThrows(RpcException::class.java) { runBlocking { host.call("orchestration.dispatchCommand", command("thread.archive", "h")) } }

                val archive = host.call("orchestration.getArchivedShellSnapshot", JsonObject(emptyMap())).obj()!!["threads"].arr()!!
                assertEquals(emptyList<String?>(), archive.map { it.obj()!!["id"].str() })
                assertEquals(setOf("mine"), listed)
                assertEquals(listOf("mine"), homeThreads(listOf(HomeMachine(host.id, host.shell.value.threads))).map { it.id })
                eye.cancel()
                host.call("orchestration.dispatchCommand", command("thread.delete", "h"))
                assertEquals(emptyList<String>(), mac.leftBehind())
                assertThrows(RpcException::class.java) { runBlocking { host.call("orchestration.dispatchCommand", command("thread.stop", "h")) } }
                assertThrows("its name is used up", RpcException::class.java) { runBlocking { host.call("orchestration.launchThread", launch("h", "Vita Code · Polish")) } }
            }
        }
    }

    @Test
    fun `a helper with a task of its own can only be archived once that is stopped`(): Unit = HelperComputer().use { mac ->
        HelperPhone(mac).use { phone ->
            runBlocking(Dispatchers.Default) {
                phone.connect()
                val host = phone.connections.single()
                mac.agent = { turn -> turn.delegates() }
                host.call("orchestration.launchThread", launch("h", "Vita Code · Recap"))
                until("task") { mac.rows["h"]!!.tasks.isNotEmpty() }
                val refused = assertThrows(RpcException::class.java) { runBlocking { host.call("orchestration.dispatchCommand", command("thread.archive", "h")) } }
                assertTrue(refused.message!!, "delegated tasks" in refused.message!!)
                host.call("orchestration.dispatchCommand", command("thread.stop", "h"))
                host.call("orchestration.dispatchCommand", command("thread.archive", "h"))
                // The task's own thread stays, and counts as left behind.
                assertEquals(listOf("Vita Code · Recap (not gone)", "Look around (not gone)"), mac.leftBehind())
                host.call("orchestration.dispatchCommand", command("thread.delete", "h"))
                assertEquals("a deleted thread takes its tasks along", emptyList<String>(), mac.leftBehind())
            }
        }
    }

    @Test
    fun `a side chat hangs on its parent, takes its rights and goes with it`(): Unit = HelperComputer().use { mac ->
        fun fork(from: String, id: String) = json("""{"type":"thread.fork","commandId":"f-$id","sourceThreadId":"$from","targetThreadId":"$id","sourcePoint":{"type":"latest_stable"},"sideChat":true,"title":"Vita Code · Polish"}""")
        HelperPhone(mac).use { phone ->
            runBlocking(Dispatchers.Default) {
                phone.connect()
                val host = phone.connections.single()
                suspend fun send(command: JsonObject) = host.call("orchestration.dispatchCommand", command)
                fun refused(command: JsonObject) = assertThrows(RpcException::class.java) { runBlocking { send(command) } }.message!!
                host.call("orchestration.launchThread", JsonObject(launch("home", "Vita Code · Writing help") - "initialMessage"))
                send(command("thread.archive", "home"))
                send(fork("home", "a"))
                val side = mac.rows.getValue("a")
                assertEquals(listOf("home", "approval-required", "scratch"), listOf(side.parent, side.runtimeMode, side.projectId))
                assertTrue(refused(fork("home", "a")), "already exists" in refused(fork("home", "a")))
                assertTrue("cannot start another" in refused(fork("a", "b")))
                assertTrue("No orchestration projection exists" in refused(fork("nowhere", "b")))
                until("there") { host.shell.value.helpers["a"]?.lineage?.sideChat == true }
                send(command("thread.delete", "home"))
                assertTrue(side.deleted)
                assertTrue("was deleted" in refused(fork("home", "b")))
            }
        }
    }

    @Test
    fun `it comes back after a lost connection with what happened meanwhile`(): Unit = HelperComputer().use { mac ->
        HelperPhone(mac).use { phone ->
            runBlocking(Dispatchers.Default) {
                phone.connect()
                val host = phone.connections.single()
                lateinit var turn: HelperComputer.Turn
                mac.agent = { turn = it; it.say("One ") }
                host.call("orchestration.launchThread", launch("h", "Vita Code · Polish"))
                withTimeout(5_000) { host.thread("h").first { state -> state.items.any { it.text == "One " } } }
                mac.away = true
                withTimeout(10_000) { host.link.first { it != Link.Online } }
                turn.answer("two")
                mac.away = false
                host.wake()
                withTimeout(20_000) { host.thread("h").first { state -> state.items.any { it.text == "One two" } && state.runs.single().status == "completed" } }
            }
        }
    }
}
