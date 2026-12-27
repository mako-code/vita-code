package dev.mako.vita.code.settings

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.Route
import java.util.Locale
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** How a computer is doing, to look at when VITA_PICTURES names a folder. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HealthPictures {
    @Before fun wanted() = assumeTrue(System.getenv("VITA_PICTURES") != null)

    private val loads = listOf(0.12, 0.14, 0.11, 0.18, 0.35, 0.62, 0.58, 0.41, 0.29, 0.33, 0.27, 0.22, 0.24, 0.19, 0.31, 0.45, 0.38, 0.26, 0.21, 0.24, 0.2, 0.22, 0.26, 0.25, 0.23)

    /** The page after so many measurements, with everything that [then] happens. */
    private fun shot(
        name: String, looks: Int = 25, dark: Boolean = true, font: Float = 1f, rtl: Boolean = false, locale: Locale = Locale.US, numbers: Numbers = Numbers(), load: List<Double> = loads,
        page: (StandInMac) -> @androidx.compose.runtime.Composable () -> Unit = { mac -> { EnvironmentScreen(Route.Environment(mac.id)) } }, then: StrandPage.(StandInMac) -> Unit = { },
    ) = StandInMac().use { mac ->
        Locale.setDefault(locale)
        mac.thread("t", """{"title":"Rework the checkout"}"""); mac.thread("u", """{"title":"Look into the slow search"}""")
        mac.answers[Asking] = { if (numbers.cpu != null) numbers.cpu = load[(load.size - looks + mac.askedHealth - 1).coerceIn(load.indices)]; numbers.next() }
        val shown = healthPage(mac, dark, font, rtl, content = page(mac))
        shown.await("the first numbers") { mac.askedHealth == 1 }
        while (mac.askedHealth < looks) shown.skip(1)
        shown.pass(1.0)
        shown.then(mac)
        shown.pass(1.0)
        shown.shot("health-$name")
        shown.end()
    }

    private val heavy = """"heaviestAgents":[{"threadId":"t","agent":"claude","memoryBytes":25769803776,"cpuCores":6.5},{"threadId":"u","agent":"codex","memoryBytes":9663676416,"cpuCores":2},{"threadId":null,"agent":"codex","memoryBytes":3221225472,"cpuCores":0.5}]"""

    @Test fun page() { shot("dark"); shot("light", dark = false) }
    @Test fun beginning() { shot("first-look", 1); shot("two-looks", 2); shot("four-looks", 4, dark = false); shot("no-load-yet", 1, numbers = Numbers(cpu = null)) }
    @Test fun strain() {
        for (dark in listOf(true, false)) shot(if (dark) "severe-dark" else "severe-light", dark = dark, numbers = Numbers(used = 62)) { it.strained("""{"memory":"severe",$heavy}""") }
        shot("sheet", numbers = Numbers(used = 62)) { it.strained("""{"memory":"severe","cpu":"severe","severeSince":{"cpu":1},$heavy}"""); await("the word for it") { says("Low on memory") }; press("Low on memory") }
        shot("over", dark = false) { it.strained("""{"memory":"severe",$heavy}"""); await("the word for it") { says("Low on memory") }; it.strained("""{"memory":"none"}""") }
        shot("elevated", numbers = Numbers(disks = listOf(disk("/", 41, 994, t3 = true))), load = loads.map { 0.4 + it }) { it.strained("""{"cpu":"elevated","disk":"elevated","io":"severe","diskFreeBytes":${41L shl 30},$heavy}"""); skip(40) }
    }
    @Test fun disks() {
        shot("one-disk", numbers = Numbers(disks = listOf(MainDisk)))
        shot("three-disks", dark = false, numbers = Numbers(disks = listOf(MainDisk, Archive, disk("/Volumes/Scratch", 7, 250, "Scratch"))))
        shot("nine-disks", numbers = Numbers(disks = listOf(MainDisk) + (1..8).map { disk("/Volumes/D$it", 90L * it, 1000, "Shelf $it") }))
        shot("windows", numbers = Numbers(disks = listOf(disk("C:\\\\", 120, 476, "Windows", t3 = true), disk("D:\\\\", 800, 1863))))
    }
    @Test fun away() = shot("away", dark = false) { it.away = true; await("their age") { says("Measured") }; skip(130) }
    @Test fun large() { shot("large", font = 2f); shot("rtl", rtl = true) }
    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp-420dpi") fun small() { shot("small"); shot("small-large", dark = false, font = 2f) }
    @Test @Config(qualifiers = "de-rDE-w360dp-h800dp-420dpi") fun german() = shot("de", locale = Locale.GERMANY)
    @Test @Config(qualifiers = "ru-rRU-w360dp-h800dp-420dpi") fun russian() = shot("ru", dark = false, locale = Locale.forLanguageTag("ru-RU"))
    @Test @Config(qualifiers = "ja-rJP-w411dp-h891dp-420dpi") fun japanese() = shot("ja", locale = Locale.JAPAN)
    @Test @Config(qualifiers = "en-rUS-w1000dp-h800dp-320dpi") fun panes() = shot("panes", 3, page = { { SettingsScreen(Route.Settings()) } }) { press(StandInMac.Label); await("the page") { says("Memory") }; skip(60) }
    @Test fun list() {
        for (dark in listOf(true, false)) shot(if (dark) "list-dark" else "list-light", 2, dark = dark, page = { { ComputersPage(null) } })
        shot("list-strained", 2, numbers = Numbers(used = 62), page = { { ComputersPage(null) } }) { it.strained("""{"memory":"severe"}""") }
    }
}
