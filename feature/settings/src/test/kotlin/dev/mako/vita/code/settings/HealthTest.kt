package dev.mako.vita.code.settings

import dev.mako.vita.code.testing.StandInMac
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

/** How a computer is doing, on its page. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h1800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HealthTest {
    @Before fun english() { Locale.setDefault(Locale.US); Nowhere.opened.clear() }

    @Test fun `every number is said once, as a whole sentence`() = StandInMac().says(Numbers()).use { mac ->
        val page = healthPage(mac)
        page.await("the first numbers") { page.says(Memory41) }
        val said = page.spoken()
        for (sentence in listOf("Processor, 23% in use, 12 cores", Memory41, "System disk, used by T3, 412 gigabytes free of 994 gigabytes", "Archive, 1.6 terabytes free of 3.6 terabytes")) assertEquals("$said", 1, said.count { sentence == it })
        for (number in listOf("23%", "41", "412", "1.6")) assertEquals("$number in $said", 1, said.count { Regex("(^|\\D)${Regex.escape(number)}(\\D|$)").containsMatchIn(it) })
        page.end()
    }

    @Test fun `in the first moment the load is not known, and the rest is`() = StandInMac().says(Numbers(cpu = null)).use { mac ->
        val page = healthPage(mac)
        page.await("the memory") { page.says(Memory41) }
        assertTrue(page.says("Processor, not measured yet, 12 cores"))
        page.end()
    }

    @Test fun `the only disk is called just that`() = StandInMac().says(Numbers(disks = listOf(MainDisk))).use { mac ->
        val page = healthPage(mac)
        page.await("the disk") { page.says("Disk, 412 gigabytes free of 994 gigabytes") }
        assertFalse(page.says("used by T3"))
        page.end()
    }

    @Test fun `of many disks a few are there, and all of them behind a touch`() = StandInMac().says(Numbers(disks = listOf(MainDisk) + (1..8).map { disk("/Volumes/D$it", 10L * it, 100, "Shelf $it") })).use { mac ->
        val page = healthPage(mac)
        page.await("the disks") { page.says("Shelf 3") }
        assertFalse(page.says("Shelf 4"))
        page.press("Show all 9")
        page.pass(0.5)
        assertTrue(page.says("Shelf 8"))
        page.press("Show less")
        page.pass(0.5)
        assertFalse(page.says("Shelf 8"))
        page.end()
    }

}
