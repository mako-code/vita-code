package dev.mako.vita.code.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.PicturesOnRequest
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Graph
import java.util.Locale
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The whole usage page at once, in the forms it can take, to look at when VITA_PICTURES names a folder. */
@RunWith(PicturesOnRequest::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h2500dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UsagePictures {
    @Before fun wanted() = assumeTrue(System.getenv("VITA_PICTURES") != null)

    private fun shot(name: String, dark: Boolean = true, font: Float = 1f, rtl: Boolean = false, scroll: Float = 0f, prepare: Graph.() -> Unit = { office() }) {
        val page = StrandPage(dark, font, rtl, prepare) { UsageContent(page(), UsageView.Limits) }
        page.ready()
        if (scroll > 0f) page.semantics.semanticsOwner.getAllSemanticsNodes(true).first { SemanticsActions.ScrollBy in it.config && SemanticsProperties.VerticalScrollAxisRange in it.config }.config[SemanticsActions.ScrollBy].action!!(0f, scroll)
        page.turn(90)
        page.shot(name)
        page.end()
    }

    private fun limits(count: Int) {
        for (dark in listOf(true, false)) for (scale in listOf(100, 130, 200)) {
            val theme = if (dark) "dark" else "light"
            val list = LazyListState()
            val page = StrandPage(dark, scale / 100f, prepare = { limitAccounts(count) }) { UsageContent(page(), UsageView.Limits, list) }
            val name = "$count-$theme-$scale"
            try {
                page.ready()
                page.turn(90)
                // The capture must include the last card, even at double text size.
                val layout = list.layoutInfo
                check(!list.canScrollForward) { "$name extends past the ${layout.viewportSize.height}px capture" }
                val height = layout.beforeContentPadding + layout.visibleItemsInfo.sumOf { it.size } + layout.afterContentPadding
                page.shot(name, height)
            } finally {
                page.end()
            }
        }
    }

    @Test @Config(qualifiers = "en-rUS-w411dp-h2200dp-xhdpi") fun limitsOne() = limits(1)
    @Test @Config(qualifiers = "en-rUS-w411dp-h3300dp-xhdpi") fun limitsThree() = limits(3)
    @Test @Config(qualifiers = "en-rUS-w411dp-h4600dp-xhdpi") fun limitsEight() = limits(8)
    @Test @Config(qualifiers = "en-rUS-w900dp-h1250dp-xhdpi") fun limitsWide() = shot("wide") { limitAccounts(3) }

    @Test fun all() = shot("all")
    @Test @Config(qualifiers = "en-rUS-w412dp-h892dp-xxhdpi") fun first() = shot("first")
    @Test @Config(qualifiers = "en-rUS-w412dp-h892dp-xxhdpi") fun scrolled() = shot("scrolled", scroll = 1_500f)
    @Test @Config(qualifiers = "en-rUS-w412dp-h892dp-xxhdpi") fun light() = shot("light", dark = false)
    @Test fun month() = shot("month") { office(); prefs[ChosenSpan] = dev.mako.vita.protocol.UsageSpan.Month }
    @Test fun today() = shot("today") { office(); prefs[ChosenSpan] = dev.mako.vita.protocol.UsageSpan.Today }
    @Test @Config(qualifiers = "en-rUS-w320dp-h3600dp-xhdpi") fun large() = shot("large-320", font = 2f)
    @Test @Config(qualifiers = "de-w360dp-h2000dp-xhdpi") fun german() { Locale.setDefault(Locale.GERMANY); shot("german") }
    @Test @Config(qualifiers = "ja-w360dp-h2000dp-xhdpi") fun japanese() { Locale.setDefault(Locale.JAPAN); shot("ja", dark = false) }
    @Test @Config(qualifiers = "en-rUS-w900dp-h1300dp-xhdpi") fun tablet() = shot("tablet")
    @Test fun rtl() = shot("rtl", rtl = true)
    @Test fun alone() = shot("alone") { studioMac(seen = true).let { mac -> mac.set("_config", mac.config.value!!.let { it.copy(providers = it.providers.filter { one -> one.driver == "codex" }) }) } }

    private fun StrandPage.touch(words: String) = semantics.semanticsOwner.getAllSemanticsNodes(true).first { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { words in it.text } && SemanticsActions.OnClick in node.config }.config[SemanticsActions.OnClick].action!!()

    @Test
    fun opened() {
        for ((name, words) in listOf("model" to "Opus 5.6", "period" to "7 days", "threads" to "Threads")) {
            val page = StrandPage(prepare = { office() }) { UsageContent(PaddingValues(top = 36.dp, bottom = 48.dp), UsageView.Limits) }
            page.ready(); page.touch(words); page.ready(); page.turn(30); page.shot("open-$name")
            page.end()
        }
    }

    @Test @Config(qualifiers = "en-rUS-w412dp-h2200dp-xhdpi")
    fun more() {
        val page = StrandPage(prepare = { office() }) { UsageMorePage {} }
        page.ready(); page.turn(30); page.shot("more")
        page.end()
        val filter = StrandPage(prepare = { office() }) { UsageFilter() }
        filter.ready(); filter.turn(30); filter.shot("filter")
        filter.end()
    }

    private fun page() = PaddingValues(top = 50.dp, bottom = 48.dp)

    /** The wave's flat line becomes the curve. A frame every 80 ms. */
    @Test @Config(qualifiers = "en-rUS-w412dp-h700dp-xhdpi")
    fun moves() {
        val page = StrandPage(prepare = { threeAccounts() }) { UsageContent(page(), UsageView.Limits) }
        page.turn(2)
        repeat(60) { if (page.semantics.semanticsOwner.getAllSemanticsNodes(true).none { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { "Codex" in it.text } }) { page.turn(1); Thread.sleep(10) } }
        repeat(12) { page.shot("come-%02d".format(it)); page.turn(5) }
        page.turn(60)
        page.end()
    }

    /** What a limit can be. */
    @Test @Config(qualifiers = "en-rUS-w412dp-h470dp-xhdpi")
    fun cases() {
        val hour = 3_600_000L
        fun claude(vararg windows: String, name: String = "Claude") = account("claude", "claudeAgent", name, "/Users/sam/.claude", "sam@example.com", "Max", *windows)
        fun week(used: Int, resetsIn: Double) = window("seven_day", "weekly", "Weekly", used, 10_080, (resetsIn * 24 * hour).toLong())
        fun short(used: Int, resetsIn: Double) = window("five_hour", "session", "5 hours", used, 300, (resetsIn * hour).toLong())
        val cases = listOf<Pair<String, Graph.() -> Unit>>(
            "lasts" to { wasRead(only(claude(week(28, 3.1))), "Claude", 0.1 to 3.0, 0.2 to 9.0, 0.35 to 11.0, 0.45 to 22.0, 0.52 to 26.0) },
            "no-history" to { only(claude(week(46, 4.4))) },
            "short-empty" to { only(claude(short(78, 2.4))) },
            "short-lasts" to { wasRead(only(claude(short(30, 1.6))), "Claude", 0.2 to 4.0, 0.4 to 16.0, 0.5 to 27.0) },
            "begun" to { only(claude(week(3, 6.8))) },
            "minutes" to { only(claude(week(1, 6.99))) },
            "full" to { only(claude(week(0, 4.2))) },
            "empty" to { wasRead(only(claude(week(100, 1.6))), "Claude", 0.2 to 20.0, 0.4 to 48.0, 0.6 to 90.0) },
            "nearly-empty" to { wasRead(only(claude(week(98, 2.6))), "Claude", 0.2 to 20.0, 0.4 to 62.0, 0.55 to 95.0) },
            "given-back" to { wasRead(only(claude(week(18, 2.4))), "Claude", 0.1 to 25.0, 0.25 to 66.0, 0.38 to 82.0, 0.4 to 0.0, 0.55 to 11.0) },
            "month" to { wasRead(only(claude(window("monthly", "monthly", "Monthly", 64, 43_200, 14 * 24 * hour))), "Claude", 0.1 to 8.0, 0.2 to 22.0, 0.4 to 41.0) },
            "counts-up" to { threeAccounts(); prefs[DevicePrefs.showUsageConsumed] = true },
            "no-reset" to { only(claude("""{"id":"seven_day","kind":"weekly","label":"Weekly","usedPercent":30}""")) },
            "no-limits" to { only(account("pi", "pi", "Pi", "/Users/sam/.pi", "sam@example.com", "Key")) },
        )
        for ((name, prepare) in cases) {
            val page = StrandPage(prepare = { prefs[DevicePrefs.showUsageConsumed] = false; spent(); if (name == "no-limits") unused(); prepare() }) { UsageContent(page(), UsageView.Limits) }
            page.ready(); page.turn(90); page.shot("case-$name")
            page.end()
        }
    }

    @Test @Config(qualifiers = "en-rUS-w412dp-h560dp-xhdpi") fun drawn() = shot("drawn", prepare = { threeAccounts() })
    @Test @Config(qualifiers = "en-rUS-w412dp-h892dp-xhdpi") fun drawnLight() = shot("drawn-light", dark = false, prepare = { threeAccounts() })
    @Test @Config(qualifiers = "de-w320dp-h900dp-xhdpi") fun drawnGerman() { Locale.setDefault(Locale.GERMANY); shot("drawn-german", font = 2f, prepare = { threeAccounts() }) }
    @Test @Config(qualifiers = "en-rUS-w900dp-h1000dp-xhdpi") fun drawnTablet() = shot("drawn-tablet")
}
