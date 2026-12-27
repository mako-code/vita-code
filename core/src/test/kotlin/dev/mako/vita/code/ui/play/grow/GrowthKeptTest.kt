package dev.mako.vita.code.ui.play.grow

import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.play.Count
import dev.mako.vita.protocol.play.Deed
import dev.mako.vita.protocol.play.Growth
import dev.mako.vita.protocol.play.Kept
import dev.mako.vita.protocol.play.WearId
import dev.mako.vita.protocol.play.experienceOf
import dev.mako.vita.protocol.play.get
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Whatever the phone does with its files, nobody loses the levels, the achievements and the names of their pets. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GrowthKeptTest {
    private val folder = Files.createTempDirectory("growth").toFile()
    private val file = File(folder, "growth.json")

    /** What reached the app's scope, which has no handler: any of it would have ended the app. */
    private val ended = CopyOnWriteArrayList<Throwable>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, error -> ended += error })
    private val prefs = Prefs(File(Files.createTempDirectory("prefs").toFile(), "prefs.json"), scope).also { it[PlayPrefs.pet] = Pet.Kelp }
    private val now = 1_780_000_000_000L

    /** Somebody who has been at it for months. */
    private val months = Growth(pets = mapOf("kelp" to Kept(experienceOf(23), 20_000, 90, "Otto", listOf(WearId("scarf")))), counts = mapOf("Messages" to 900))

    private fun start(io: CoroutineDispatcher = Dispatchers.IO) = GrowthStore(file, prefs, scope, Clocks({ now }, { now - 1_779_990_000_000L }, { 1 }), io) { 20 }
    private fun written() = WireJson.decodeFromString(Growth.serializer(), file.readText())
    private fun save(growth: Growth) = file.writeText(WireJson.encodeToString(Growth.serializer(), growth))

    private suspend fun until(what: String, check: () -> Boolean) = assertNotNull("never: $what", withTimeoutOrNull(15_000) { while (!check()) delay(10); true })

    @After
    fun mend() {
        file.setReadable(true)
        folder.setWritable(true)
        scope.cancel()
        assertEquals("nothing would have ended the app", emptyList<String>(), ended.map { it.toString() })
        folder.deleteRecursively()
    }

    @Test
    fun `an upgrade from 0_12_1 keeps the pet and every award and retires the scores`() = runBlocking {
        val settings = File(folder, "prefs.json").apply {
            writeText("""{"playPet":"kelp","playBests":{"chase":17,"echo":9},"playTreats":{"left":4}}""")
        }
        val old = Prefs(settings, scope)
        assertEquals(Pet.Kelp, old[PlayPrefs.pet])
        file.writeText("""
            {"version":1,"pets":{"kelp":{"total":8250,"since":20000,"days":90,"name":"Otto","wear":["scarf"]}},
             "counts":{"Cares":74,"Plays":51,"Strokes":22,"Treats":1,"wish/play":1},
             "today":{"day":20500,"at":1771200000000,"counts":{"Cares":1,"Plays":1},"wishes":["play","read","hello"],"granted":["play"]},
             "earned":{"plays":[20001,20498],"allcare":[20499]},"finds":{"sock":20008,"echo":20500}}
        """.trimIndent())
        val before = written()
        val expected = before.copy(counts = before.counts - "Plays", today = before.today!!.copy(counts = mapOf("Cares" to 1)))
        val store = start()
        until("read") { store.growth.value.pets.isNotEmpty() }
        assertEquals(expected, store.growth.value)
        assertEquals(23, expected.of(Pet.Kelp).level)
        until("rewritten") { written() == expected && "playBests" !in settings.readText() }
        assertEquals("""{"playPet":"kelp","playTreats":{"left":4}}""", settings.readText())
    }

    @Test
    fun `growth that cannot be read now is not written over, and what is done meanwhile joins it`() = runBlocking {
        save(months)
        val before = file.readBytes()
        file.setReadable(false)
        val store = start()
        store.did(Deed.Message, "a")
        store.name(Pet.Tod, "Rust")
        assertEquals("nobody knows yet what there is", Growth(), store.growth.value)
        // Longer than it takes to save.
        delay(3_600)
        assertEquals(Growth(), store.growth.value)
        file.setReadable(true)
        assertArrayEquals("the file is as it was", before, file.readBytes())

        until("all of it") { store.growth.value[Count.Messages] == 901 && store.growth.value.nameOf(Pet.Tod) == "Rust" }
        assertEquals("Otto", store.growth.value.nameOf(Pet.Kelp))
        assertEquals(23, store.growth.value.of(Pet.Kelp).level)
        until("and saved") { written().let { it[Count.Messages] == 901 && it.nameOf(Pet.Tod) == "Rust" && it.nameOf(Pet.Kelp) == "Otto" } }
    }

    @Test
    fun `a phone that is full ends nothing, and all of it is written once there is room`() = runBlocking {
        save(months)
        val store = start()
        until("read") { store.growth.value[Count.Messages] == 900 }
        folder.setWritable(false)
        store.did(Deed.Message, "a")
        until("counted") { store.growth.value[Count.Messages] == 901 }
        delay(300)
        store.did(Deed.Settle, "b")
        until("counted, too") { store.growth.value[Count.Settles] == 1 }
        delay(300)
        assertEquals("what was there is still there", 900, written()[Count.Messages])
        folder.setWritable(true)
        until("the newest is written by itself") { written().let { it[Count.Messages] == 901 && it[Count.Settles] == 1 } }
    }

    @Test
    fun `what is done before anybody watches for something to save is saved`() = runBlocking {
        save(months)
        val turns = AtomicInteger()
        val free = CountDownLatch(1)
        // The first turn reads. Whoever comes to save gets theirs only later, as on a phone that is busy with a start.
        val busy = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                val turn = turns.getAndIncrement()
                Dispatchers.IO.dispatch(context, Runnable { if (turn > 0) free.await(); block.run() })
            }
        }
        val store = start(busy)
        store.did(Deed.Message, "only this one")
        until("counted") { store.growth.value[Count.Messages] == 901 }
        free.countDown()
        until("and saved") { written()[Count.Messages] == 901 }
    }
}
