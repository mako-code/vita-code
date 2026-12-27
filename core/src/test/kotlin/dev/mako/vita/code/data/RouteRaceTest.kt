package dev.mako.vita.code.data

import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.SavedRoute
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteRaceTest {
    private fun paired(address: String) = SavedRoute.paired(address.toHttpUrl(), Credential.Bearer("t"))
    private val home = paired("http://192.168.1.4:3773/")
    private val office = paired("http://10.0.0.4:3773/")
    private val tail = paired("https://studio.tail1.ts.net/")
    private val relay = SavedRoute.Relay
    private val all = listOf(home, office, tail, relay)

    private val tried = CopyOnWriteArrayList<SavedRoute>()

    /** Milliseconds until each route answers. One that is not named stays silent, one with null refuses at once. */
    private fun race(answers: Map<SavedRoute, Long?>, connects: Set<SavedRoute> = answers.keys + relay, soon: Boolean = false) = RouteRace<String, SavedRoute>(
        check = { route -> if (route !in answers) awaitCancellation() else answers[route]?.let { delay(it); route.id } },
        connect = { route, _ -> tried += route; if (route in connects) Tried.Connected(route) else Tried.Failed(soon) },
        headStartMs = 300, graceMs = 60,
    )

    private fun <T> timed(block: suspend () -> T): Pair<T, Long> {
        val started = System.nanoTime()
        return runBlocking { block() } to (System.nanoTime() - started) / 1_000_000
    }

    @Test
    fun `the last route leads, then the saved order`() {
        assertEquals(listOf(tail, home, office, relay), all.leadingWith(tail.id).routes)
        assertEquals("unknown changes nothing", all, all.leadingWith("gone").routes)
        assertEquals("one that keeps failing does not lead", all, all.leadingWith(tail.id, setOf(tail.id)).routes)
        assertEquals("a relay the user put first stays first", listOf(relay, home), listOf(relay, home).leadingWith(home.id).routes)
        val (used, _) = timed { race(mapOf(home to 0L, tail to 20L)).run(all.leadingWith(tail.id)) }
        assertEquals(tail, used)
    }

    @Test
    fun `the better of those that answer is taken, and the quicker of two alike`() {
        assertEquals(office, timed { race(mapOf(home to 200L, office to 20L, tail to 0L)).run(RoutePlan(all, null)) }.first)
        assertEquals(home, timed { race(mapOf(home to 30L, tail to 0L)).run(RoutePlan(listOf(home, tail, relay), null)) }.first)
    }

    @Test
    fun `a silent home address holds up nobody`() {
        val (used, took) = timed { race(mapOf(tail to 10L)).run(RoutePlan(all, null)) }
        assertEquals(tail, used)
        assertTrue("$took ms", took < 250)
        val (far, waited) = timed { race(emptyMap()).run(RoutePlan(all, null)) }
        assertEquals(relay, far)
        assertTrue("$waited ms", waited in 250..900)
    }

    @Test
    fun `one that answers late is still taken when nothing else works`() {
        assertEquals(tail, timed { race(mapOf(home to null, office to null, tail to 500L), connects = setOf(tail)).run(RoutePlan(all, null)) }.first)
        assertEquals(listOf(relay, tail), tried.toList())
    }

    @Test
    fun `routes that just failed go last`() {
        assertEquals(tail, timed { race(mapOf(home to 0L, tail to 0L)).run(RoutePlan(all, null), cooling = setOf(home.id, office.id)) }.first)
        assertEquals(home, timed { race(mapOf(home to 0L), connects = setOf(home)).run(RoutePlan(listOf(home, relay), null), cooling = setOf(home.id)) }.first)
    }

    @Test
    fun `among dead routes another one comes first each time`() {
        val dead = mapOf<SavedRoute, Long?>(home to null, office to null, tail to null)
        val direct = listOf(home, office, tail)
        for ((turn, first) in listOf(0 to home, 1 to office, 2 to tail, 3 to home)) {
            tried.clear()
            assertNull(timed { race(dead, connects = emptySet()).run(RoutePlan(direct, null), turn = turn) }.first)
            assertEquals(first, tried.first())
            assertEquals(direct.toSet(), tried.toSet())
        }
    }
}
