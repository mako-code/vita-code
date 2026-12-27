package dev.mako.vita.code

import android.view.View
import androidx.compose.ui.geometry.Offset
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Strips of frames and pages at other sizes, only for somebody who wants to look. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class FramePictures {
    @Before fun wanted() = assumeTrue(System.getenv("VITA_PICTURES") != null)

    internal fun day(dark: Boolean = true, font: Float = 1f, language: String? = null, show: Phone.(StandInMac) -> Unit) = workday().use { mac ->
        RuntimeEnvironment.setFontScale(font)
        if (language != null) (RuntimeEnvironment.getApplication() as VitaApp).graph.prefs[DevicePrefs.language] = language
        with(Phone()) {
            graph.prefs[AppearancePrefs.mode] = if (dark) ThemeMode.Dark else ThemeMode.Light
            join(mac)
            until("Home", 10_000) { sees("rm -rf build dist") }; turn(700)
            show(mac)
            end()
        }
    }

    /** The main pages at the size of the window. */
    internal fun pages(name: String, dark: Boolean = true, font: Float = 1f, language: String? = null, rtl: Boolean = false, bars: Boolean = false) = day(dark, font, language) { mac ->
        if (rtl) activity.window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        // A tall camera notch above, and three buttons below.
        fun bars() = if (bars) (activity.resources.displayMetrics.density.let { d -> WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, (52 * d).toInt(), 0, 0)).setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(0, (52 * d).toInt(), 0, 0)).setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (48 * d).toInt())).build() }).let { ViewCompat.dispatchApplyWindowInsets(activity.window.decorView, it); Unit } else Unit
        fun look(page: String) { bars(); turn(700); shot("size-$name-$page"); java.io.File(System.getenv("VITA_PICTURES"), "size-$name-$page.txt").writeText((wrongs().map { "WRONG $it" } + heard()).joinToString("\n")) }
        look("1home")
        if (!workspace.room.rail) { places(700); look("2places"); back() }
        follow("vitacode://threads"); look("3threads")
        follow("vitacode://threads/${mac.id}/done"); look("4chat")
        follow("vitacode://new"); look("5new")
        follow("vitacode://settings"); look("6settings")
        follow("vitacode://settings/appearance"); look("7page")
        follow("vitacode://settings/usage"); look("8usage")
    }
}

/** Opened, closed, held, turned back half way and touched twice. */
class PageFilms : FramePictures() {
    @Test
    fun films() = day { mac ->
        fun film(name: String, body: Film.() -> Unit) = Film(this, name, columns = 10, scale = 0.24f).apply(body).save()
        film("film-chat") { tap(Row, wait = 0); roll(56, 3); repeat(20) { frame() }; back(0); roll(48, 3) }
        film("film-chat-turned") { tap(Row, wait = 0); roll(20, 3); back(0); roll(40, 3) }
        film("film-chat-held") { tap(Row, wait = 0); repeat(90) { frame() }; holdBack(0.6f); shot("held"); activity.onBackPressedDispatcher.dispatchOnBackCancelled(); roll(24, 3); holdBack(0.6f); back(0); roll(40, 3) }
        film("film-two") { tap(Row, wait = 0); repeat(14) { frame() }; workspace.fromMain.open(dev.mako.vita.code.ui.Route.Thread(mac.id, "done2", "Round prices the same way everywhere")); roll(60, 3); back(0); roll(20, 3); back(0); roll(40, 3) }
        film("film-new") { tap("New thread", wait = 0); roll(50, 3); back(0); roll(40, 3) }
        go("Settings"); turn(500)
        film("film-page") { tap("Appearance and language", wait = 0); roll(50, 3); back(0); roll(40, 3) }
        film("film-page-place") { tap("Appearance and language", wait = 0); repeat(90) { frame() }; places(600); tap("Issues", wait = 0); roll(50, 3) }
    }

    private companion object { const val Row = "Clean up the build folder" }
}

/** From place to place, by the places and by Back, and the places pulled up. */
class PlaceFilms : FramePictures() {
    @Test
    fun films() = day { _ ->
        fun film(name: String, body: Film.() -> Unit) = Film(this, name, columns = 10, scale = 0.24f).apply(body).save()
        film("film-places") { places(0); roll(36, 3); tap("Issues", wait = 0); roll(50, 3) }
        film("film-places-back") { back(0); roll(40, 3) }
        val hand = Hand(this)
        val capsule = Offset(activity.window.decorView.width * 0.44f, activity.window.decorView.height - 90f)
        film("film-pulled") { hand.swipe(capsule, capsule - Offset(0f, 300f), 6); roll(40, 3); back(0); roll(30, 3) }
        film("film-to-settings") { go("Usage"); go("Settings"); roll(50, 3) }
        film("film-sheet") { workspace.fromOutside.sheet { close -> dev.mako.vita.code.ui.SheetBody("Delete this thread?") { dev.mako.vita.code.ui.Button("Delete", onClick = close) } }; roll(40, 3); back(0); roll(30, 3) }
    }
}

class SizeUsual : FramePictures() { @Test fun look() = pages("411") }
@Config(sdk = [32], qualifiers = "w320dp-h568dp-xhdpi") class SizeSmall : FramePictures() { @Test fun look() = pages("320") }
@Config(sdk = [32], qualifiers = "w320dp-h568dp-xhdpi") class SizeSmallLarge : FramePictures() { @Test fun look() = pages("320-de-200", font = 2f, language = "de") }
class SizeJapanese : FramePictures() { @Test fun look() = pages("411-ja", language = "ja") }
class SizeBars : FramePictures() { @Test fun look() = pages("411-bars", bars = true) }
@Config(sdk = [32], qualifiers = "w448dp-h997dp-480dpi") class SizeSecond : FramePictures() { @Test fun look() = pages("448", dark = false) }
@Config(sdk = [32], qualifiers = "w673dp-h841dp-port-420dpi") class SizeFold : FramePictures() { @Test fun look() = pages("673") }
@Config(sdk = [32], qualifiers = "w891dp-h411dp-land-420dpi") class SizeLandscape : FramePictures() { @Test fun look() = pages("land") }
@Config(sdk = [32], qualifiers = "w1280dp-h800dp-land-mdpi") class SizeTablet : FramePictures() { @Test fun look() = pages("tablet", dark = false) }
@Config(sdk = [32], qualifiers = "w411dp-h420dp-420dpi") class SizeSplit : FramePictures() { @Test fun look() = pages("split") }
@Config(sdk = [32], qualifiers = "w610dp-h960dp-port-mdpi") class SizeRail : FramePictures() { @Test fun look() = pages("rail") }
class SizeRtl : FramePictures() { @Test fun look() = pages("rtl", rtl = true) }
