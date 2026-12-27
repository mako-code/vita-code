package dev.mako.vita.code.settings

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.Route
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What a computer runs short of, on its page and in the list of all. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h1800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HealthStrainTest {
    @Before fun english() { Locale.setDefault(Locale.US); Nowhere.opened.clear() }

    private val heavy = """"heaviestAgents":[{"threadId":"t","agent":"claude","memoryBytes":32212254720},{"threadId":null,"agent":"codex","memoryBytes":5368709120},{"threadId":null,"agent":"codex","memoryBytes":1073741824}]"""

    @Test fun `what it is short of stands below, and a touch says who weighs on it and leads to their threads`() = StandInMac().says(Numbers(used = 62)).use { mac ->
        mac.thread("t", """{"title":"Fix the cart"}""")
        val page = healthPage(mac)
        page.await("the first numbers") { page.says("Memory, 62 of 64") }
        assertFalse(page.says("Low on memory"))
        mac.strained("""{"memory":"severe",$heavy}""")
        page.await("the word for it") { page.says("Low on memory") }
        page.press("Low on memory")
        page.await("the agents") { page.says("Fix the cart, 30 GB") && page.says("codex (shared), 5 GB") && page.says("codex (shared), 1 GB") && page.says("Agents keep waiting") }
        page.press("Fix the cart")
        assertEquals(Route.Thread(mac.id, "t", "Fix the cart"), Nowhere.opened.single())
        mac.strained("""{"memory":"none","heaviestAgents":[]}""")
        page.await("the end of it") { page.says("Has room to work again") && !page.says("Low on memory") }
        page.end()
    }

    @Test fun `what Home is silent about is no strain here either`() = StandInMac().says(Numbers()).use { mac ->
        val page = healthPage(mac)
        page.await("the first numbers") { page.says(Memory41) }
        mac.strained("""{"memory":"severe","macOSMemory":null,$heavy}""")
        page.pass(1.0)
        assertFalse(page.says("Low on memory"))
        page.end()
    }

    @Test fun `for half a minute of peaks nothing is said, and a disk that stays slow is`() = StandInMac().says(Numbers()).use { mac ->
        val page = healthPage(mac)
        page.await("the first numbers") { page.says(Memory41) }
        repeat(5) { mac.strained("""{"cpu":"${if (it % 2 == 0) "severe" else "none"}"}"""); page.skip(6); assertFalse("after ${it * 6} seconds", page.says("Overloaded")) }
        mac.strained("""{"io":"elevated"}""")
        page.skip(20)
        assertFalse(page.says("Waits for its disk"))
        page.skip(20)
        page.await("the word for it") { page.says("Waits for its disk") }
        page.end()
    }

    @Test fun `the list says how busy each one is that answers, every 15 seconds`() = StandInMac().says(Numbers()).use { mac ->
        val page = healthPage(mac) { ComputersPage(null) }
        page.await("its number") { page.says("${StandInMac.Label}, 23% busy") }
        page.pass(13.0)
        assertEquals(1, mac.askedHealth)
        page.pass(3.0)
        assertEquals(2, mac.askedHealth)
        mac.strained("""{"memory":"severe"}""")
        page.await("what it is short of") { page.says("${StandInMac.Label}, Memory 64%") }
        mac.strained("""{"disk":"elevated","diskFreeBytes":${20L shl 30}}""")
        page.await("the disk") { page.says("${StandInMac.Label}, 412 GB free") }
        page.end()
    }

    @Test fun `in the list an older computer is just connected`() = StandInMac().use { mac ->
        val page = healthPage(mac) { ComputersPage(null) }
        page.await("a question") { mac.askedHealth == 1 }
        page.pass(1.0)
        assertTrue("${page.spoken()}", page.says("${StandInMac.Label}, Connected"))
        page.end()
    }

}
