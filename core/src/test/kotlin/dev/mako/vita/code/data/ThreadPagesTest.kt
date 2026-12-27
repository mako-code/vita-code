package dev.mako.vita.code.data

import android.app.Application
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ThreadPagesTest {
    @Test
    fun `a helper is opened by its own id, signs and all`(): Unit = HelperComputer().use { mac ->
        val id = "thread:delegated-task:command%3Amcp%3A7f%3Adelegate-task%3A3f"
        mac.thread(id, "Look it through", reply = "It holds.")
        HelperPhone(mac).use { phone ->
            runBlocking(Dispatchers.Default) {
                phone.connect()
                assertEquals("It holds.", latestPage(phone.connections.single(), id)!!.messages.last().text)
            }
        }
    }

    @Test
    fun `a thread that ends unseen is saved without being followed`(): Unit = HelperComputer().use { mac ->
        val old = mac.thread("old", "Done before")
        val work = mac.thread("work", "Fix the crash", reply = null)
        val open = mac.thread("open", "On screen", reply = null)
        HelperPhone(mac).use { phone ->
            runBlocking(Dispatchers.Default) {
                phone.connect()
                val host = phone.connections.single()
                val cache = ThreadCache(RuntimeEnvironment.getApplication())
                cache.opened("mac", "open")
                ThreadPages(cache, pause = 0).start(MutableStateFlow(phone.connections), phone.scope)
                delay(300)
                work.turns.last().answer("Fixed it.")
                open.turns.last().answer("Also done.")
                mac.thread("new", "Began and ended")
                val end = System.currentTimeMillis() + 8_000
                while (cache.load("mac", "work") == null || cache.load("mac", "new") == null) if (System.currentTimeMillis() > end) error("not saved, asked ${mac.calls.map { it.method }}") else delay(20)
                assertEquals("Fixed it.", cache.load("mac", "work")!!.messages.last().text)
                delay(200)
                assertNull("whoever has it open saves it", cache.load("mac", "open"))
                assertNull("it was there from the start", cache.load("mac", old.id))
                assertEquals(false, host.shell.value.threads.isEmpty())
                assertEquals("nobody follows it", 0, mac.followed("work"))
            }
        }
    }

    @Test
    fun `out of sight a thread that ends again and again is fetched once, and at once when somebody looks`(): Unit = HelperComputer().use { mac ->
        val work = mac.thread("work", "Fix the crash", reply = null)
        HelperPhone(mac).use { phone ->
            runBlocking(Dispatchers.Default) {
                phone.connect()
                val host = phone.connections.single()
                val cache = ThreadCache(RuntimeEnvironment.getApplication())
                ThreadPages(cache, pause = 0, gather = 60_000).start(MutableStateFlow(phone.connections), phone.scope)
                delay(300)
                host.alertness = Alertness.Listening
                work.turns.last().answer("Fixed it.")
                delay(1_000)
                assertNull("nobody waits for it", cache.load("mac", "work"))
                host.alertness = Alertness.Awake
                val end = System.currentTimeMillis() + 5_000
                while (cache.load("mac", "work") == null) if (System.currentTimeMillis() > end) error("not saved") else delay(20)
                assertEquals("Fixed it.", cache.load("mac", "work")!!.messages.last().text)
            }
        }
    }
}
