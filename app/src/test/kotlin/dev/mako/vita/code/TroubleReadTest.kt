package dev.mako.vita.code

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.pressureTitle
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import dev.mako.vita.protocol.PressureKind
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The amber point on the capsule says that something new is wrong, unless Home itself can be seen saying it. Whoever has read it in either is not told again. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TroubleReadTest {
    private fun StandInMac.strained(what: String?) { config = JsonObject(config + ("hostPressure" to json("""{"memory":"${if (what == "memory") "severe" else "none"}","disk":"${if (what == "disk") "severe" else "none"}"}"""))) }

    /** Whether the amber point can be seen. It lies on the capsule, at the lower edge. */
    private fun Phone.point(): Boolean {
        val root = activity.window.decorView
        val picture = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
        val high = (90 * activity.resources.displayMetrics.density).toInt()
        val pixels = IntArray(root.width * high).also { picture.getPixels(it, 0, root.width, 0, root.height - high, root.width, high) }
        return pixels.count { Color.red(it) in 0xE8..0xFA && Color.green(it) in 0xA8..0xC0 && Color.blue(it) in 0x4C..0x64 } > 40
    }

    @Test
    fun `trouble that was read stays read, on every page and after a break, until it is over`() = workday().use { mac ->
        mac.remove("allow"); mac.remove("ask")
        with(Phone()) {
            graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
            join(mac)
            until("Home", 10_000) { on("Home") && sees("Write tests for refunds") }; turn(800)
            assertFalse("nothing is wrong", point())
            mac.strained("memory")
            val memory = pressureTitle(PressureKind.Memory, StandInMac.Label)
            val disk = pressureTitle(PressureKind.Disk, StandInMac.Label)
            until("Home says it", 8_000) { hears(memory) }; turn(900); shot("trouble-1-new")
            assertFalse("the bar does not say it as well", point())
            places(); assertFalse("nor do the places", hears(memory)); back(); turn(600); shot("trouble-2-read")
            go("Settings"); turn(400); assertFalse("also in another place", point())
            tap("Appearance and language"); turn(900); shot("trouble-3-page")
            assertFalse("and on a page of the settings", point())
            back(); go("Home"); turn(400)

            mac.away = true; until("the computer is gone", 15_000) { graph.environments.connections.value!!.single().link.value != dev.mako.vita.code.data.Link.Online }; turn(600)
            mac.away = false; graph.environments.wakeAll(); until("and back", 20_000) { graph.environments.connections.value!!.single().link.value == dev.mako.vita.code.data.Link.Online }; turn(1_200)
            assertFalse("a short break is no news", point())

            kill(); until("Home again", 10_000) { on("Home") }; turn(1_200)
            assertFalse("neither is a restart of the app", point())

            go("Settings"); turn(400)
            mac.strained("disk"); until("something else is wrong", 8_000) { point() }
            places(); back(); turn(600); assertFalse(point())
            mac.strained(null); turn(1_200)
            mac.strained("disk"); until("over and back again is news", 8_000) { point() }
            assertTrue(point())

            go("Home"); until("Home says it too", 8_000) { hears(disk) }; turn(600)
            tap("Hide until it clears"); until("quiet", 8_000) { !hears(disk) }
            go("Settings"); turn(600); assertFalse("put away on Home, it is put away here", point())
            places(); assertFalse(hears(disk)); back()
            end()
        }
    }
}
