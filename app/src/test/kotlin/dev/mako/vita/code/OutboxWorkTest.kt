package dev.mako.vita.code

import dev.mako.vita.code.data.DraftFile
import dev.mako.vita.code.data.Outgoing
import dev.mako.vita.code.data.OutgoingMessage
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.watch.OutboxWork
import dev.mako.vita.code.watch.wakeComputers
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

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
