package dev.mako.vita.code

import android.content.Context
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import dev.mako.vita.code.data.DraftFile
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.Outgoing
import dev.mako.vita.code.data.OutgoingMessage
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.watch.OutboxWork
import dev.mako.vita.code.watch.Wake
import dev.mako.vita.code.watch.WakeBudget
import dev.mako.vita.code.watch.wakeComputers
import dev.mako.vita.code.watch.wakeTexts
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OutboxWorkTest {
    @Test fun `a wake belongs only to computers with eligible text at the head of a queue`() {
        val text = OutgoingMessage(text = "Send later")
        val chat = Outgoing(environmentId = "on", threadId = "a", method = "send", payload = JsonObject(emptyMap()), message = text)
        val enabled = setOf("on")
        fun wake(vararg entries: Outgoing) = entries.toList().wakeComputers(enabled)
        assertEquals(enabled, wake(chat, chat.copy(threadId = "b")))
        assertEquals(emptySet<String>(), wake(chat.copy(environmentId = "off")))
        assertEquals(emptySet<String>(), wake(chat.copy(held = true), chat))
        assertEquals(emptySet<String>(), wake(chat.copy(saving = true), chat))
        assertEquals(enabled, wake(chat.copy(held = true), chat.copy(threadId = "b")))
        assertEquals(emptySet<String>(), wake(chat.copy(refusal = "denied")))
        assertEquals(emptySet<String>(), wake(chat.copy(message = null), chat))
        assertEquals(emptySet<String>(), wake(chat.copy(message = text.copy(place = TaskPlace("on", "p")))))
        assertEquals(emptySet<String>(), wake(chat.copy(message = text.copy(text = "/compact"))))
        assertEquals(emptySet<String>(), wake(chat.copy(message = text.copy(restorable = false))))
        assertEquals(emptySet<String>(), wake(chat.copy(message = text.copy(records = listOf(JsonObject(emptyMap()))))))
        assertEquals(emptySet<String>(), wake(chat.copy(message = text.copy(compactFirst = true))))
        assertEquals(emptySet<String>(), wake(chat.copy(message = text.copy(text = ""))))
        val file = DraftFile(name = "picture.png", mimeType = "image/png", sizeBytes = 10, file = "photo")
        assertEquals(emptySet<String>(), wake(chat.copy(message = text.copy(files = listOf(file)))))
        val request = OutboxWork.request().workSpec
        assertEquals(androidx.work.NetworkType.CONNECTED, request.constraints.requiredNetworkType)
        assertEquals(androidx.work.BackoffPolicy.EXPONENTIAL, request.backoffPolicy)
        assertTrue(request.input.keyValueMap.isEmpty())
        assertTrue(request.expedited)
        assertEquals(androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST, request.outOfQuotaPolicy)
    }

    @Test fun `only a new text sent out of sight is granted attempts of its own`() {
        val budget = WakeBudget()
        assertEquals("the app in front needs no grant", Wake(true, true, 0), budget.next(true, setOf("a")))
        assertEquals("leaving keeps the attempts there are", Wake(false, true, 0), budget.next(false, setOf("a")))
        assertEquals("a reply from the shade", Wake(false, true, 1), budget.next(false, setOf("a", "b")))
        assertEquals("a delivery grants nothing to the rest", Wake(false, true, 1), budget.next(false, setOf("a")))
        assertEquals(Wake(false, false, 1), budget.next(false, emptySet()))
        assertEquals("the next one after an empty queue", Wake(false, true, 2), budget.next(false, setOf("c")))
    }

    @Test fun `a text counts for a wake only where the head of its chat does`() {
        val text = OutgoingMessage(text = "Send later")
        val head = Outgoing(id = "head", environmentId = "on", threadId = "a", method = "send", payload = JsonObject(emptyMap()), message = text)
        val next = head.copy(id = "next")
        fun texts(vararg entries: Outgoing) = entries.toList().wakeTexts(setOf("on"))
        assertEquals(setOf("head", "next"), texts(head, next))
        assertEquals(setOf("head"), texts(head, next.copy(saving = true)))
        assertEquals(setOf("head"), texts(head, next.copy(message = text.copy(text = "/compact"))))
        assertEquals(emptySet<String>(), texts(head.copy(message = null), next))
        assertEquals(emptySet<String>(), texts(head.copy(held = true), next))
        assertEquals(setOf("next"), texts(head.copy(refusal = "denied"), next))
        assertEquals(emptySet<String>(), texts(head.copy(environmentId = "off")))
    }

    /** The library keeps one instance for the whole process, and other tests start their own. */
    private fun forgetWork() {
        val work = Class.forName("androidx.work.impl.WorkManagerImpl")
        for (field in listOf("sDelegatedInstance", "sDefaultInstance")) ReflectionHelpers.setStaticField(work, field, null)
    }

    @Test fun `a reply sent out of sight is scheduled again after an older one used up its attempts`() = StandInMac().use { mac ->
        forgetWork()
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val waits = object : WorkerFactory() {
            override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters) =
                object : Worker(appContext, workerParameters) { override fun doWork() = Result.retry() }
        }
        WorkManager.initialize(app, Configuration.Builder().setWorkerFactory(waits).build())
        val manager = WorkManager.getInstance(app)
        fun work() = manager.getWorkInfosForUniqueWork(OutboxWork.Name).get().singleOrNull()
        fun pending() = work()?.takeIf { !it.state.isFinished }
        try {
            Phone().use { phone ->
                with(phone) {
                    mac.thread("a")
                    val host = join(mac)
                    mac.away = true
                    until("the line is gone") { host.link.value != Link.Online }
                    leave()
                    wait { graph.outbox.send(host.id, "a", OutgoingMessage(text = "One")) }
                    until("the first is scheduled") { pending() != null }
                    val first = checkNotNull(pending()).id
                    // Ends the work for good, as its last attempt does.
                    manager.cancelUniqueWork(OutboxWork.Name).result.get()
                    turn(500)
                    assertEquals("nothing new was written", null, pending())

                    wait { graph.outbox.send(host.id, "a", OutgoingMessage(text = "Two")) }
                    until("the second is scheduled") { pending() != null }
                    val second = checkNotNull(pending()).id
                    assertNotEquals(first, second)

                    wait { graph.outbox.send(host.id, "a", OutgoingMessage(text = "Three")) }
                    until("work that waits starts over for a new text") { pending()?.id.let { it != null && it != second } }

                    mac.away = false
                    host.wake()
                    until("all delivered") { graph.outbox.idle }
                    until("nothing is left to do") { pending() == null }
                    assertEquals(listOf("One", "Two", "Three"), mac.asked("message.dispatch").map { it["text"].str() })
                }
            }
        } finally {
            manager.cancelAllWork().result.get()
            forgetWork()
        }
    }

    @Test fun `a lost acknowledgement reuses the command id and the next message waits its turn`() = StandInMac().use { mac ->
        Phone().use { phone ->
            with(phone) {
                mac.thread("a")
                val host = join(mac)
                val received = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
                val applied = java.util.concurrent.CopyOnWriteArrayList<String>()
                mac.answers["message.dispatch"] = { command ->
                    val id = checkNotNull(command["commandId"].str())
                    val text = checkNotNull(command["text"].str())
                    if (received.add(id)) {
                        applied += text
                        if (text == "One") mac.away = true
                    }
                    mac.receipt()
                }
                val first = wait { graph.outbox.send(host.id, "a", OutgoingMessage(text = "One")) }
                until("lost the reply") { mac.away && host.link.value != dev.mako.vita.code.data.Link.Online }
                val second = wait { graph.outbox.send(host.id, "a", OutgoingMessage(text = "Two")) }
                leave()
                assertEquals(listOf(first.id, second.id), graph.outbox.entries.value.map { it.id })
                mac.away = false
                host.wake()
                until("both delivered") { graph.outbox.idle }
                assertEquals(listOf("One", "Two"), applied.toList())
                assertEquals(listOf(first.id, first.id, second.id), mac.asked("message.dispatch").map { it["commandId"].str() })
            }
        }
    }
}
