package dev.mako.vita.code.data

import android.app.Application
import android.os.Looper
import java.io.IOException
import java.security.ProviderException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What waits to be sent is there after every start, and what cannot be saved never looks as if it were. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class OutboxKeptTest {
    private val scopes = ArrayList<CoroutineScope>()

    @Before
    fun keys() { PhoneKeys.install() }

    @After
    fun mend() {
        PhoneKeys.trouble = null
        scopes.forEach { it.cancel() }
    }

    /** Android ends the app, and it starts again on the same phone. */
    private fun start(): Outbox {
        scopes.forEach { it.cancel() }
        return Graph(RuntimeEnvironment.getApplication(), CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it }).outbox
    }

    /** A key store that hands out nothing until the latch is open. */
    private fun slowKeys() = CountDownLatch(1).also { open -> PhoneKeys.trouble = { check(open.await(10, TimeUnit.SECONDS)) { "Nobody opened the key store" } } }

    private val Outbox.words get() = entries.value.map { it.message?.text }
    private suspend fun Outbox.write(text: String) = send("mac", "t", OutgoingMessage(text = text))
    private suspend fun until(what: String, check: () -> Boolean) = assertNotNull("not in time: $what", withTimeoutOrNull(10_000) { while (!check()) delay(10) })

    @Test
    fun `messages that a silent key store hides at the start come back, and new ones stay beside them`() = runBlocking {
        start().write("Before")
        PhoneKeys.trouble = { throw ProviderException("Keystore operation failed") }
        val outbox = start()
        delay(500)
        assertEquals(emptyList<String>(), outbox.words)
        PhoneKeys.trouble = null
        until("the first is back") { outbox.words == listOf("Before") }
        outbox.write("After")
        val next = start()
        until("both are on the disk") { next.words == listOf("Before", "After") }
    }

    @Test
    fun `a message is not said to be saved while the key store is silent`() = runBlocking {
        start().write("Before")
        PhoneKeys.trouble = { throw ProviderException("Keystore operation failed") }
        val outbox = start()
        val refused = runCatching { outbox.write("After") }.exceptionOrNull()
        assertTrue("$refused", refused is IOException)
        assertEquals("it goes back to where it was written", emptyList<String>(), outbox.words)
    }

    @Test
    fun `a message that comes before the others are read is on the disk when it is said to be`() = runBlocking {
        start().write("Before")
        // The first use of the key takes its time, as on a phone that has just started the app for a notification.
        val answers = slowKeys()
        val outbox = start()
        val sending = launch { outbox.write("At once") }
        until("it is on its way") { outbox.words == listOf("At once") }
        assertTrue("nothing is said yet", sending.isActive)
        answers.countDown()
        sending.join()
        PhoneKeys.trouble = null
        val next = start()
        until("both are there") { next.words == listOf("Before", "At once") }
    }

    @Test
    fun `a message whose chat is left while it is being saved is sent all the same`() = runBlocking {
        start().write("Before")
        val answers = slowKeys()
        val outbox = start()
        val chat = launch { outbox.write("On the way out") }
        until("it is on its way") { outbox.words == listOf("On the way out") }
        chat.cancel()
        answers.countDown()
        chat.join()
        PhoneKeys.trouble = null
        assertEquals(listOf("Before", "On the way out"), outbox.words)
        val next = start()
        until("both are there") { next.words == listOf("Before", "On the way out") }
    }

    @Test
    fun `an interrupted confirmation leaves an editable draft after a restart`() = runBlocking {
        val before = start()
        before.hold(before.write("Delete me?").id, true)
        scopes.forEach { it.cancel() }
        val next = Graph(RuntimeEnvironment.getApplication(), CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it })
        next.outbox.awaitLoaded()
        until("returned instead of released to the sender") {
            shadowOf(Looper.getMainLooper()).idle()
            next.outbox.idle
        }
        assertEquals("Delete me?", next.drafts.open(Drafts.thread("mac", "t")).string)
    }
}
