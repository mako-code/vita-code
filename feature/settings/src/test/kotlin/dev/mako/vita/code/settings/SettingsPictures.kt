package dev.mako.vita.code.settings

import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.code.ui.theme.WavePrefs
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.WaveSettings
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.kit.Rows
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The settings pages, to look at when VITA_PICTURES names a folder. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsPictures {
    @Before fun wanted() = assumeTrue(System.getenv("VITA_PICTURES") != null)

    private fun shot(name: String, link: String?, dark: Boolean = true, font: Float = 1f, rtl: Boolean = false, prepare: dev.mako.vita.code.data.Graph.() -> Unit = { twoComputers() }) {
        val page = StrandPage(dark, font, rtl, prepare) { Settings(link) }
        page.ready()
        page.turn(90)
        page.shot("s-$name")
        page.end()
    }

    @Test fun phone() {
        shot("list", null)
        shot("list-light", null, dark = false)
        shot("computers", SettingsPages.Computers)
        shot("agents", SettingsPages.Agents)
        shot("agents-open", Spot.Permissions.link) { settledMac() }
        shot("chat", SettingsPages.Chat)
        shot("chat-advanced", Spot.ReturnKey.link, dark = false)
        shot("threads", SettingsPages.ThreadList)
        shot("settle", Spot.SettleInactive.link, dark = false)
        shot("threads-own", Spot.RowSpace.link) { twoComputers(); prefs[dev.mako.vita.code.data.DevicePrefs.threadRowLayout] = dev.mako.vita.code.data.ThreadRowLayout.Default.stored() }
        shot("code", SettingsPages.Code)
        shot("notifications", SettingsPages.Notifications)
        shot("notifications-on", SettingsPages.Notifications, dark = false) { twoComputers(); prefs[dev.mako.vita.code.connect.AlertPrefs.alerts] = true }
        shot("hosts", SettingsPages.Hosts)
        shot("look", SettingsPages.Appearance)
        shot("look-advanced", Spot.CodeSize.link)
        shot("about", SettingsPages.About)
    }

    @Test @Config(sdk = [35], qualifiers = "w320dp-h640dp-420dpi")
    fun small() {
        shot("list-small", null)
        shot("agents-small", SettingsPages.Agents, dark = false)
        shot("chat-small", SettingsPages.Chat)
    }

    @Test @Config(sdk = [35], qualifiers = "ja-w360dp-h800dp-420dpi")
    fun japanese() {
        shot("list-ja", null)
        shot("agents-ja", Spot.Permissions.link) { settledMac() }
        shot("threads-ja", Spot.SettleInactive.link)
        shot("look-ja", SettingsPages.Appearance, dark = false)
    }

    /** The page of the wave: as it is found, with colors of one's own, in the light, and large. */
    @Test fun wave() {
        fun set(waves: WaveSettings, name: String, link: String, dark: Boolean = true, font: Float = 1f, rtl: Boolean = false) {
            val page = StrandPage(dark, font, rtl, { settledMac(); prefs[WavePrefs.waves] = waves }) { Settings(link) }
            page.ready()
            page.turn(40)
            page.shot("s-wave-$name")
            page.end()
        }
        val own = WaveSettings(WaveChoice(WaveSet.Own, height = 13, speed = 6, particles = 15, ribbon = 13))
        set(WaveSettings(), "page", SettingsPages.Wave)
        for (dark in listOf(true, false)) StrandPage(dark, 1f, false, { settledMac() }) {
            var colors by remember { mutableStateOf(listOf(0x1FA57A, 0x45F0A8, 0x9A6BFF)) }
            Rows(Modifier.padding(top = 40.dp)) { OwnColors(colors) { colors = it } }
        }.run { ready(); turn(20); shot("s-wave-own${if (dark) "" else "-light"}"); end() }
        set(own, "shape", Spot.WaveRibbon.link)
        set(WaveSettings(WaveChoice(WaveSet.Dusk), apart = true), "light", SettingsPages.Wave, dark = false)
        set(WaveSettings(), "polish", Spot.PolishColors.link)
        // With the theme of the app, which follows the settings.
        for ((name, set, mode) in listOf(Triple("polish-own", WaveSet.Dusk, ThemeMode.Dark), Triple("polish-light", WaveSet.Coral, ThemeMode.Light))) {
            val page = StrandPage(mode == ThemeMode.Dark, 1f, false, { settledMac(); prefs[AppearancePrefs.mode] = mode; prefs[WavePrefs.waves] = WaveSettings(polishApart = true, polish = WaveChoice(set)) }) {
                VitaTheme(LocalGraph.current.prefs) { Settings(Spot.PolishColors.link) }
            }
            page.ready(); page.turn(40); page.shot("s-wave-$name"); page.end()
        }
        set(WaveSettings(), "polish-large", Spot.PolishColors.link, font = 2f, rtl = true)
        set(WaveSettings(byDay = true), "day", Spot.WaveDay.link, dark = false)
        set(WaveSettings(WaveChoice(WaveSet.Gold)), "large", SettingsPages.Wave, font = 2f, rtl = true)
    }

    @Test fun others() {
        shot("accounts", SettingsPages.Providers)
        shot("task", "${SettingsPages.Tasks}/new")
        shot("tools", SettingsPages.Tools)
        shot("voice", SettingsPages.Voice)
        shot("aloud", SettingsPages.ReadAloud, dark = false)
        shot("help", SettingsPages.Help)
        shot("help-each", SettingsPages.HelpEach)
        shot("labs", SettingsPages.Labs)
        shot("computer", Spot.MachineRouting.link.replace("environments/", "environments/mac"))
    }

    @Test fun large() {
        shot("list-large", null, font = 2f)
        shot("agents-large", SettingsPages.Agents, font = 2f)
        shot("look-large", SettingsPages.Appearance, font = 2f)
        shot("chat-rtl", SettingsPages.Chat, rtl = true)
        shot("threads-rtl", SettingsPages.ThreadList, dark = false, rtl = true)
    }

    @Test @Config(sdk = [35], qualifiers = "de-w360dp-h800dp-420dpi")
    fun german() {
        shot("list-de", null)
        shot("agents-de", Spot.Permissions.link) { settledMac() }
        shot("chat-de", SettingsPages.Chat)
        shot("threads-de", Spot.SettleInactive.link)
        shot("look-de", SettingsPages.Appearance)
        shot("code-de", SettingsPages.Code)
    }

    @Test @Config(sdk = [35], qualifiers = "w1280dp-h800dp-land-mdpi")
    fun wide() {
        shot("wide", null)
        shot("wide-light", null, dark = false)
    }
}
