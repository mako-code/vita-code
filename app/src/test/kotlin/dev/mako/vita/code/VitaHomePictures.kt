package dev.mako.vita.code

import android.provider.Settings
import dev.mako.vita.code.ui.motion.Beat
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import java.io.File
import java.util.Locale
import org.junit.Test
import org.robolectric.RuntimeEnvironment

/** Storefront clips at 30 fps. Both screens use the app clock, independent of PNG write time. */
class VitaHomePictures : HeaderPictures() {
    @Test fun home() = Day().use { day ->
        val folder = File(System.getenv("VITA_PICTURES")!!, "home")
        check(folder.mkdirs() || folder.isDirectory)
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        day.storefront()
        withTestPhone {
            graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
            join(day.mac)
            bars()
            until("the two running agents and recent work") {
                sees("Shopping cart") && sees("Coupon codes") && sees("Dark mode")
            }
            turn(1_800)
            Beat.of.resume()
            PngFrames(activity.window.decorView).use { frames ->
                repeat(135) { i ->
                    frame((i + 1) * 1_000L / 30 - i * 1_000L / 30)
                    frames.save(File(folder, "%04d.png".format(Locale.ROOT, i)))
                }
            }
        }
    }

    @Test fun result() = Day().use { day ->
        val folder = File(System.getenv("VITA_PICTURES")!!, "result")
        check(folder.mkdirs() || folder.isDirectory)
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        val mac = day.mac
        mac.projects = listOf("""{"id":"p","title":"Storefront","workspaceRoot":"/storefront","createdAt":"2026-01-01T00:00:00Z","updatedAt":"2026-01-01T00:00:00Z"}""")
        val talk = Talk(mac, "cart", "Failed payments", ago = 20_000L).apply {
            turn("Why did my cart disappear?", "Checkout clears the cart even if payment fails.")
            starts()
            said("Keep the cart when payment fails. Add a regression test.")
            ran("npm test", "running", key = "test")
            tell()
        }
        withTestPhone {
            graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
            graph.prefs[PlayPrefs.pet] = Pet.Soot
            val host = join(mac)
            follow("vitacode://threads/${host.id}/${talk.id}")
            until("the checkout request") { sees("regression test") }
            bars()
            turn(1_200)
            Beat.of.resume()
            PngFrames(activity.window.decorView).use { frames ->
                repeat(120) { i ->
                    if (i == 22) {
                        talk.ran("npm test", key = "test")
                        talk.answers("The cart now clears only after payment succeeds.\n\n**24 tests passed**")
                        talk.ends()
                        talk.tell()
                    }
                    frame((i + 1) * 1_000L / 30 - i * 1_000L / 30)
                    frames.save(File(folder, "%04d.png".format(Locale.ROOT, i)))
                }
            }
            check(sees("24 tests passed"))
        }
    }
}
