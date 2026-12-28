package dev.mako.vita.code.push

import dev.mako.vita.code.Phone
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.testing.StandInMac
import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.plus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What was agreed with the computers is kept through a start at which the phone cannot read it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PushKeptTest {
    private val firebase = StandInMessenger()
    private var running: Job? = null

    /** The app ends, and with it all that its [Push] was doing. */
    private fun Phone.ends() { running?.let { old -> wait { old.cancelAndJoin() } }; running = null }

    /** What was agreed on is in the file, and not only on its way there. */
    private fun Phone.hasWritten(push: Push) = graph.vault.trouble.value.unsaved.isEmpty() && graph.vault.read("push", PushBook.serializer())?.computers == push.book.value.computers

    private fun Phone.push(startLook: (Long) -> Unit = {}): Push {
        check(running == null) { "An app has one of these at a time" }
        entered(relayAt())
        val life = SupervisorJob(app.scope.coroutineContext[Job]).also { running = it }
        return Push(app, graph, app.scope + life, firebase, { address, _ -> RelayAnswer.Good(relayAt(address)) }, lookMs = 1_500, tryLater = { }, startLook = startLook).also { it.start() }
    }

    @Test
    fun `a book that cannot be read at a start is waited for, and no computer gets a second sign-in`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            joinPrivately(mac)
            val first = push()
            graph.prefs[AlertPrefs.alerts] = true
            graph.prefs[AlertPrefs.push] = true
            until("Firebase is asked") { "register" in firebase.asked }
            first.registered("this-phone-at-firebase")
            until("it tells") { wait { first.pushed.first() } }
            val saved = File(app.filesDir, "vault/push")
            until("the book is saved") { hasWritten(first) }
            val agreed = assertNotNull(first.book.value.computers[mac.id]?.token).let { first.book.value.computers.getValue(mac.id) }

            // The app starts again, and the file is there and not to be read.
            ends()
            saved.setReadable(false)
            val second = try {
                push().also { next ->
                    next.registered("this-phone-at-firebase")
                    until("the user is told") { words().any { "can’t be read right now" in it } }
                    turn(1_500)
                    assertEquals("nothing is agreed on a guess", PushBook(), next.book.value)
                    assertEquals("still the one sign-in", 1, events.clients.size)
                }
            } finally {
                saved.setReadable(true)
            }
            // What the button beside the sentence does.
            graph.environments.wakeAll()
            until("the book is back") { second.book.value.computers[mac.id]?.token == agreed.token }
            assertEquals(agreed.secret, second.book.value.computers.getValue(mac.id).secret)
            turn(1_500)
            assertEquals("and nobody was signed in again", 1, events.clients.size)
            assertTrue(graph.vault.trouble.value.waiting.isEmpty())
            end()
        }
    }

    @Test
    fun `a push that comes while the book cannot be read is looked at once it can`() = StandInMac().use { mac ->
        StandInEvents(mac)
        with(Phone()) {
            joinPrivately(mac)
            val first = push()
            graph.prefs[AlertPrefs.alerts] = true
            graph.prefs[AlertPrefs.push] = true
            until("Firebase is asked") { "register" in firebase.asked }
            first.registered("this-phone-at-firebase")
            until("it tells") { wait { first.pushed.first() } }
            val saved = File(app.filesDir, "vault/push")
            until("the book is saved") { hasWritten(first) }
            val word = first.book.value.computers.getValue(mac.id).word
            val sent = System.currentTimeMillis()
            val looks = java.util.concurrent.atomic.AtomicInteger()

            ends()
            saved.setReadable(false)
            val second = try {
                push { looks.incrementAndGet() }.also { next ->
                    until("it cannot be read") { "push" in graph.vault.trouble.value.waiting }
                    wait { next.heard("a word nobody gave out", sent - 5_000) }
                    wait { next.heard(word, sent) }
                    wait { next.heard(word, sent + 1_000) }
                    assertNull("whose word that is nobody knows yet", next.newsSince(mac.id))
                    assertEquals(0, looks.get())
                }
            } finally {
                saved.setReadable(true)
            }
            graph.environments.wakeAll()
            until("it is known") { second.newsSince(mac.id) == sent }
            until("a look is asked for") { looks.get() > 0 }
            assertTrue(wait { second.look {} })
            until("nothing is owed") { second.newsSince(mac.id) == null }
            assertFalse("one look was enough", wait { second.look {} })
            end()
        }
    }
}
