package dev.mako.vita.code

import android.graphics.Bitmap
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import dev.mako.vita.code.ui.theme.Tint
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WavePrefs
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.WaveSettings
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Films of the opening, only on demand, since one is long to make. 240 pictures a second: every fourth is the film, and
 * all of them are the same at a quarter of its speed.
 */
@Config(sdk = [32], qualifiers = "w411dp-h914dp-420dpi")
abstract class OpeningFilm : OpeningStand() {
    protected fun film(name: String, link: String? = null, mode: ThemeMode = ThemeMode.Dark, frames: Int = 288, every: Int = 1, mirrored: Boolean = false, set: (VitaApp) -> Unit = {}, talk: (StandInMac) -> Unit = {}, there: Phone.() -> Boolean = { sees("rm -rf build dist") }) {
        val folder = File(System.getenv("VITA_FILMS") ?: return, "$name-${mode.name.lowercase()}").apply { mkdirs() }
        atHome(link, mode, set, talk) {
            if (mirrored) activity.window.decorView.layoutDirection = android.view.View.LAYOUT_DIRECTION_RTL
            val cover = cover()
            until("the page", 20_000) { runCatching { there() }.getOrDefault(false) }; keyboard(0); turn(500)
            handOver(cover)
            val opening = activity.opening!!
            opening.clocked = false
            repeat(3) { frame(4) }
            for (n in 0 until frames) {
                opening.put(n / 240f)
                frame(4)
                if (n % every != 0) continue
                seen().let { picture -> File(folder, "%03d.png".format(n)).outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }; picture.recycle() }
            }
        }
    }

    /** What is seen from the mark on, picture by picture, [does] with each, for whatever does not go by the clock of the opening alone. */
    protected fun Phone.live(name: String, frames: Int, does: Phone.(Int) -> Unit = {}) {
        val folder = File(System.getenv("VITA_FILMS") ?: return, name).apply { mkdirs() }
        for (n in 0 until frames) {
            does(n); frame(8)
            seen().let { picture -> File(folder, "%03d.png".format(n)).outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }; picture.recycle() }
        }
    }

    protected fun first(name: String, mode: ThemeMode, film: Boolean, frames: Int): Unit = if (System.getenv("VITA_FILMS") == null) Unit else with(Phone(fresh = true, film = film)) {
        graph.prefs[AppearancePrefs.mode] = mode
        opened(); keyboard(0)
        val cover = cover(); turn(300)
        handOver(cover); until("it begins", 6_000) { activity.opening!!.runs }
        live("$name-${mode.name.lowercase()}", frames)
        end()
    }

    protected fun touched(mode: ThemeMode) = atHome(mode = mode) {
        val cover = cover(); until("Home") { sees("rm -rf build dist") }; turn(400)
        handOver(cover); until("it begins", 6_000) { activity.opening!!.runs }
        val hand = Hand(this); var y = 1_700f
        live("touch-${mode.name.lowercase()}", 90) { n -> val at = { androidx.compose.ui.geometry.Offset(520f, y) }; if (n == 36) hand.down(at()); if (n in 37..60) { y -= 16f; hand.move(at()) }; if (n == 61) hand.up(at()) }
    }

    protected fun saver(mode: ThemeMode) {
        org.robolectric.Shadows.shadowOf(org.robolectric.RuntimeEnvironment.getApplication().getSystemService(android.os.PowerManager::class.java)).setIsPowerSaveMode(true)
        atHome(mode = mode) { val cover = cover(); until("Home") { sees("rm -rf build dist") }; turn(400); handOver(cover); live("saver-${mode.name.lowercase()}", 50) }
    }

    /** An agent at work, whose notification somebody has touched. */
    protected fun chat(mode: ThemeMode) = film("chat", "vitacode://threads/MAC/quick", mode, talk = { mac ->
        Talk(mac, "quick", "Make the list quick").apply {
            turn("Why does the list stutter when I scroll?", "Every row measures its text twice: once for its height, and once more as it is drawn. With forty rows on the way that is most of the frame.\n\nI would keep what was measured with the row and only measure again when the words or the width change.")
            starts(); said("Do that, and show me how much it saves."); ran("./gradlew :list:test", "running"); tell()
        }
    }) { sees("Every row measures") }
}

@RunWith(RobolectricTestRunner::class) class OpeningFilmHomeDark : OpeningFilm() { @Test fun film() = film("home") }
@RunWith(RobolectricTestRunner::class) class OpeningFilmHomeLight : OpeningFilm() { @Test fun film() = film("home", mode = ThemeMode.Light) }
@RunWith(RobolectricTestRunner::class) class OpeningFilmChatDark : OpeningFilm() { @Test fun film() = chat(ThemeMode.Dark) }
@RunWith(RobolectricTestRunner::class) class OpeningFilmChatLight : OpeningFilm() { @Test fun film() = chat(ThemeMode.Light) }
@RunWith(RobolectricTestRunner::class) class OpeningFilmSettingsDark : OpeningFilm() { @Test fun film() = film("settings", "vitacode://settings/appearance") { sees("App colors") } }
@RunWith(RobolectricTestRunner::class) class OpeningFilmSettingsLight : OpeningFilm() { @Test fun film() = film("settings", "vitacode://settings/appearance", ThemeMode.Light) { sees("App colors") } }
@RunWith(RobolectricTestRunner::class) class OpeningFilmRight : OpeningFilm() { @Test fun film() = film("right", every = 12, mirrored = true) }
@RunWith(RobolectricTestRunner::class) class OpeningFilmColors : OpeningFilm() { @Test fun film() = film("nebula", every = 12, set = { it.graph.prefs[WavePrefs.waves] = WaveSettings(WaveChoice(WaveSet.Nebula, height = 20, ribbon = 20)); it.graph.prefs[AppearancePrefs.darkTint] = Tint.Dusk }) }
@RunWith(RobolectricTestRunner::class) @Config(sdk = [32], qualifiers = "w1280dp-h800dp-land-mdpi") class OpeningFilmTablet : OpeningFilm() { @Test fun film() = film("tablet", every = 12) }
@RunWith(RobolectricTestRunner::class) class OpeningFilmFirstDark : OpeningFilm() { @Test fun film() = first("first", ThemeMode.Dark, true, 560) }
@RunWith(RobolectricTestRunner::class) class OpeningFilmFirstLight : OpeningFilm() { @Test fun film() = first("first", ThemeMode.Light, true, 560) }
@RunWith(RobolectricTestRunner::class) class OpeningFilmPageDark : OpeningFilm() { @Test fun film() = first("page", ThemeMode.Dark, false, 170) }
@RunWith(RobolectricTestRunner::class) class OpeningFilmTouchDark : OpeningFilm() { @Test fun film() = touched(ThemeMode.Dark) }
@RunWith(RobolectricTestRunner::class) class OpeningFilmTouchLight : OpeningFilm() { @Test fun film() = touched(ThemeMode.Light) }
@RunWith(RobolectricTestRunner::class) class OpeningFilmSaver : OpeningFilm() { @Test fun film() = saver(ThemeMode.Light) }
