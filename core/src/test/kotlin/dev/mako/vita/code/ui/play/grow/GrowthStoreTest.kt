package dev.mako.vita.code.ui.play.grow

import dev.mako.vita.code.data.Outgoing
import dev.mako.vita.code.data.OutgoingMessage
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.play.BadgeId
import dev.mako.vita.protocol.play.Count
import dev.mako.vita.protocol.play.Deed
import dev.mako.vita.protocol.play.Growth
import dev.mako.vita.protocol.play.How
import dev.mako.vita.protocol.play.News
import dev.mako.vita.protocol.play.badge
import dev.mako.vita.protocol.play.get
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val Minute = 60_000L

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GrowthStoreTest {
    private val folder = File.createTempFile("growth", "").let { it.delete(); it.mkdirs(); it }
    private val file = File(folder, "growth.json")
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val prefs = Prefs(File(folder, "prefs.json"), scope).also { it[PlayPrefs.pet] = Pet.Kelp }
    private var now = 1_780_000_000_000L
    private val clocks = Clocks({ now }, { now - 1_779_990_000_000L }, { 1 })
    private var store = GrowthStore(file, prefs, scope, clocks)

    @After fun end() { scope.cancel(); folder.deleteRecursively() }

    private fun until(what: (Growth) -> Boolean): Growth = runBlocking { withTimeout(10_000) { store.growth.first(what) } }
    private fun message(id: String, text: String = id, at: Long = now, change: OutgoingMessage.() -> OutgoingMessage = { this }) =
        Outgoing(id = "c-$id", environmentId = "mac", threadId = "t", method = "x", payload = JsonObject(emptyMap()), createdAt = at, message = OutgoingMessage(messageId = id, text = text).change())

    private fun list(written: Long, id: String = "t", live: Boolean = true) =
        Shell(live = live, threads = mapOf(id to ThreadShell(id, "p", id, ModelSelection("codex", "m"), createdAt = 0, latestUserAuthoredMessageAt = written)))

    @Test
    fun `a message that goes out twice counts once, and one that waited counts from when it was written`() {
        store.sent(message("a"))
        store.sent(message("a"))
        // Both were written far apart and go out together.
        store.sent(message("b", at = now - 9 * Minute))
        store.sent(message("c", at = now - 5 * Minute) { copy(plan = true, ways = setOf(How.Voice)) })
        store.sent(message("d", at = now - 2 * Minute) { copy(restorable = false) })
        store.did(Deed.Settle, "end")
        val growth = until { it[Count.Settles] == 1 }
        assertEquals(3, growth[Count.Messages])
        assertEquals(1, growth[Count.Plans])
        assertEquals(1, growth[Count.Voiced])
        assertTrue(growth.of(Pet.Kelp).total > 0)
    }

    @Test
    fun `what is written at a computer counts once, and what this phone sent does not come back as that`() = runBlocking {
        // No computers here, so the moment since the pet is out is set by hand.
        store.did(Deed.Settle, "begin")
        until { it[Count.Settles] == 1 }
        val from = store.javaClass.getDeclaredField("_growth").apply { isAccessible = true }.get(store) as kotlinx.coroutines.flow.MutableStateFlow<Growth>
        from.value = from.value.copy(from = now - 60 * Minute)

        store.heard("mac", list(now - 90 * Minute), now)
        store.heard("mac", list(now - 5 * Minute, live = false), now)
        store.heard("mac", list(now - 5 * Minute), now)
        store.heard("mac", list(now - 5 * Minute), now)
        // The same thread as it looks after the app was started again.
        GrowthStore::class.java.getDeclaredField("looked").apply { isAccessible = true }.let { (it.get(store) as MutableMap<*, *>).clear() }
        store.heard("mac", list(now - 5 * Minute), now)
        store.did(Deed.Settle, "end")
        assertEquals(1, until { it[Count.Settles] == 2 }[Count.Messages])

        @Suppress("UNCHECKED_CAST")
        val own = GrowthStore::class.java.getDeclaredField("own").apply { isAccessible = true }.get(store) as MutableMap<String, Long>
        own["mac/t"] = now
        store.sent(message("mine"))
        store.heard("mac", list(now + 200), now + 300)
        now += 10 * Minute
        // Its turn has come, and the computer gives it a new time.
        store.heard("mac", list(now), now)
        store.did(Deed.Settle, "end2")
        assertEquals(2, until { it[Count.Settles] == 3 }[Count.Messages])
    }

    @Test
    fun `without a pet nothing is counted and nothing is written`() = runBlocking {
        prefs[PlayPrefs.pet] = null
        store.did(Deed.Message, "a")
        store.sent(message("b"))
        delay(300)
        assertEquals(Growth(), store.growth.value)
        assertFalse(file.exists())
    }

    @Test
    fun `it is still there after the app was started again, and what cannot be read is kept aside`() = runBlocking {
        store.did(Deed.Message, "a")
        store.name(Pet.Kelp, "Otto")
        until { it.of(Pet.Kelp).name == "Otto" }
        withTimeout(10_000) { while (!file.exists() || "Otto" !in file.readText()) delay(50) }
        store = GrowthStore(file, prefs, scope, clocks)
        val growth = until { it[Count.Messages] == 1 }
        assertEquals(1, growth.badge(BadgeId("named")).step)
        assertEquals("Otto", growth.nameOf(Pet.Kelp))

        file.writeText("{ broken")
        store = GrowthStore(file, prefs, scope, clocks)
        store.did(Deed.Message, "b")
        until { it[Count.Messages] == 1 }
        assertEquals("{ broken", folder.listFiles()!!.single { it.name.startsWith("growth.json.unread.") }.readText())
    }

    @Test
    fun `news that came while nobody listened is told once`() = runBlocking {
        store.did(Deed.Message, "a")
        until { it[Count.Messages] == 1 }
        delay(100)
        assertEquals(News.Earned(BadgeId("firstwords"), 1), withTimeout(5_000) { store.news.first { it is News.Earned } })
    }
}
