package dev.mako.vita.code

import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.SystemClock
import android.view.MotionEvent
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.first.FirstPrefs
import dev.mako.vita.code.first.Step
import dev.mako.vita.code.first.film.FilmPrefs
import dev.mako.vita.code.home.R as HomeR
import dev.mako.vita.code.settings.R as SettingsR
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import kotlin.math.abs
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The first start as one scene, walked through in the real app: from the film to Home and through the tour, back, half way, turned, ended, and with everything that can go wrong. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FirstWalkTest {
    @Before fun phone() {
        val app = RuntimeEnvironment.getApplication() as VitaApp
        app.graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_CAMERA_ANY, true)
    }

    private fun Phone.word(id: Int, vararg with: Any) = activity.getString(id, *with)
    private fun Phone.copied(text: String) = activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", text))
    private fun Phone.welcomed() = until("the first page") { hears(word(R.string.first_look)) }
    private fun Phone.scans() = until("the page to connect") { word(SettingsR.string.settings_pair_paste) in spoken() && hears("Sharing & access") }
    private fun StandInMac.answers(code: Int, body: String) = apply { pages["/oauth/token"] = { MockResponse(code = code, body = body) } }
    private fun StandInMac.takesCode() = answers(200, """{"access_token":"t","token_type":"Bearer","expires_in":3600}""")
    private fun StandInMac.refusesCode() = answers(401, """{"_tag":"EnvironmentAuthInvalidError","code":"auth_invalid","reason":"invalid_credential"}""")

    /** How much green light there is, and how high up its middle is as a share of the screen. The wave is by far the most of it. */
    private fun Phone.light(): Pair<Float, Float> {
        val seen = seen()
        var all = 0.0
        var high = 0.0
        for (y in 0 until seen.height step 6) for (x in 0 until seen.width step 6) {
            val pixel = seen.getPixel(x, y)
            val green = (Color.green(pixel) - Color.red(pixel) - 6).coerceAtLeast(0)
            all += green
            high += green.toDouble() * y
        }
        seen.recycle()
        return (all / 1_000).toFloat() to (high / all.coerceAtLeast(1.0) / activity.window.decorView.height).toFloat()
    }

    @Test
    fun `from the film to Home and through the tour, in one go`() = workday().takesCode().use { mac ->
        with(Phone(fresh = true, film = true)) {
            // Welcome controls become available after the animation or a tap to skip.
            turn(300)
            assertTrue(graph.prefs[FilmPrefs.seen])
            assertFalse(word(R.string.first_connect) in spoken())
            val now = SystemClock.uptimeMillis()
            for (what in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) MotionEvent.obtain(now, now, what, 500f, 700f, 0).let { activity.dispatchTouchEvent(it); it.recycle() }
            turn(1_000); welcomed()
            assertTrue(word(R.string.first_connect) in spoken())

            tap(word(R.string.first_connect)); scans()
            // Everything that adds a computer is one touch away.
            val ways = listOf(SettingsR.string.settings_pair_use_camera, SettingsR.string.settings_pair_type, SettingsR.string.settings_pair_paste, SettingsR.string.settings_pair_picture, SettingsR.string.settings_pair_sign_in).map { word(it) }
            assertTrue("$ways in ${spoken()}", spoken().containsAll(ways))
            copied("${mac.url}/pair#token=GOODCODE")
            tap(word(SettingsR.string.settings_pair_paste))
            until("the address") { hears(mac.url.substringAfter("//")) }
            assertTrue("nothing connects before the yes", graph.environments.connections.value.orEmpty().isEmpty())
            tap(word(SettingsR.string.settings_pair_connect), wait = 0)
            until("the computer") { hears(word(R.string.first_met, StandInMac.Label)) }
            until("the question, by itself") { hears(word(R.string.first_notices)) }
            tap(word(R.string.first_not_now), wait = 700)
            assertTrue(hears("Appearance") && !hears("Enable notifications"))
            tap(word(R.string.first_review_short), wait = 700)
            tap(word(R.string.first_finish), wait = 0)
            until("Home") {
                assertFalse("it is connected already: ${words()}", sees(word(HomeR.string.home_headline_connecting)))
                on("Home") && hears(word(R.string.first_tour_take))
            }
            assertEquals(Step.Done, graph.prefs[FirstPrefs.step])
            assertFalse(graph.prefs[AlertPrefs.alerts])

            tap(word(R.string.first_tour_take), wait = 600)
            val titles = listOf(CoreR.string.core_tour_bar, CoreR.string.core_tour_thread, CoreR.string.core_tour_answer, CoreR.string.core_tour_send, CoreR.string.core_tour_follow, CoreR.string.core_tour_push, CoreR.string.core_tour_model).map { word(it) }
            titles.forEachIndexed { at, title ->
                until("card ${at + 1}") { hears(title) && hears(word(CoreR.string.core_tour_count, at + 1, titles.size)) }
                assertEquals("one card at a time: ${spoken()}", 1, titles.count { hears(it) })
                tap(word(if (at == titles.lastIndex) CoreR.string.core_tour_done else CoreR.string.core_tour_next), wait = 700)
            }
            until("one's own Home") { on("Home") && !hears(word(R.string.first_examples)) }
            assertFalse("offered once", hears(word(R.string.first_tour_take)))
            end()
        }
    }

    @Test @Config(sdk = [33])
    fun `the light goes on from page to page and turns round with them`() = workday().takesCode().use { mac ->
        with(Phone(fresh = true)) {
            welcomed(); turn(1_200)
            /** No picture without the wave, none in which it is somewhere else all of a sudden. */
            fun steady(what: String, most: Float = 0.2f, ends: () -> Boolean) {
                var (_, before) = light()
                var left = 700
                while (!ends()) {
                    assertTrue("$what comes to an end: ${spoken()}", left-- > 0)
                    frame(16)
                    val (much, high) = light()
                    assertTrue("$what: the light is there, $much", much > 3f)
                    assertTrue("$what: from $before to $high in one picture", abs(high - before) < most)
                    before = high
                }
            }
            var pictures = 0
            fun some(many: Int): () -> Boolean { pictures = many; return { pictures-- <= 0 } }
            val first = light().second
            tap(word(R.string.first_connect), wait = 0)
            steady("to connect", ends = some(60))
            val up = light().second
            assertTrue("the wave has drawn back: $first, $up", up < first - 0.05f)

            // Held half way, let go, and then taken all the way.
            holdBack(1f)
            assertTrue("it comes along with the hand", light().second != up)
            cancelBack(); scans()
            back(0)
            steady("back", ends = some(60))
            welcomed(); assertNull(workspace.front)
            // Turned round before it is there.
            tap(word(R.string.first_connect), wait = 0); repeat(16) { frame(16) }; back(0)
            steady("turned round", ends = some(60))
            welcomed()

            tap(word(R.string.first_connect), wait = 900)
            copied("${mac.url}/pair#token=GOODCODE"); tap(word(SettingsR.string.settings_pair_paste), wait = 900)
            tap(word(SettingsR.string.settings_pair_connect), wait = 0)
            steady("connected") { hears(word(R.string.first_notices)) }
            steady("the question", ends = some(40))
            tap(word(R.string.first_not_now), wait = 0)
            steady("phone settings", ends = some(45))
            tap(word(R.string.first_review_short), wait = 0)
            steady("review", ends = some(45))
            tap(word(R.string.first_finish), wait = 0)
            steady("Home", ends = some(20))
            until("Home") { on("Home") }
            end()
        }
    }

    @Test fun `a previous camera grant never starts a scan when choosing another method`() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.CAMERA)
        with(Phone(fresh = true)) {
            try {
                welcomed()
                tap(word(R.string.first_connect), wait = 800)
                scans()
                assertTrue(hears(word(SettingsR.string.settings_pair_use_camera)))
                assertFalse(hears(word(SettingsR.string.settings_pair_stop)))
                tap(word(SettingsR.string.settings_pair_type), wait = 700)
                assertTrue(hears(word(SettingsR.string.settings_pair_address)))
                back(800)
                assertTrue(hears(word(SettingsR.string.settings_pair_use_camera)))
            } finally { end() }
        }
    }

    @Test @Config(sdk = [34])
    fun `whatever goes wrong is said, and leads on`() = workday().refusesCode().use { mac ->
        with(Phone(fresh = true)) {
            welcomed(); tap(word(R.string.first_connect)); scans()
            tap(word(SettingsR.string.settings_pair_paste)); assertTrue("${spoken()}", hears(word(SettingsR.string.settings_pair_nothing_copied)))
            copied("just words"); tap(word(SettingsR.string.settings_pair_paste)); until("not a link") { hears(word(SettingsR.string.settings_pair_not_link)) }
            assertTrue("the ways stay", word(SettingsR.string.settings_pair_type) in spoken())

            copied("${mac.url}/pair#token=OLDCODE"); tap(word(SettingsR.string.settings_pair_paste), wait = 700)
            tap(word(SettingsR.string.settings_pair_connect), wait = 0)
            until("the code is spent") { hears(word(SettingsR.string.settings_pair_spent)) }; turn(500)
            assertFalse("it would only be refused again", word(SettingsR.string.settings_pair_retry) in spoken())
            tap(word(SettingsR.string.settings_pair_scan_again), wait = 700); scans()

            // Nobody answers there.
            copied("http://127.0.0.1:9/pair#token=GOODCODE"); tap(word(SettingsR.string.settings_pair_paste), wait = 700)
            tap(word(SettingsR.string.settings_pair_connect), wait = 0)
            until("out of reach") { hears(word(SettingsR.string.settings_pair_unreachable)) }; turn(500)
            assertTrue("what can be tried", hears(word(SettingsR.string.settings_pair_try_network)) && hears(word(SettingsR.string.settings_pair_try_tailnet)))
            assertTrue("the same code may do", word(SettingsR.string.settings_pair_retry) in spoken())
            // From here to typing, with the address already there, and Back.
            tap(word(SettingsR.string.settings_pair_type), wait = 700)
            assertTrue("${spoken()}", hears("127.0.0.1:9"))
            back(700); back(700); scans()

            // The camera is refused for good.
            tap(word(SettingsR.string.settings_pair_use_camera))
            shadowOf(activity).lastRequestedPermission.let { activity.onRequestPermissionsResult(it.requestCode, it.requestedPermissions, intArrayOf(PackageManager.PERMISSION_DENIED)) }
            until("it says so") { hears(word(SettingsR.string.settings_pair_camera_blocked)) && word(SettingsR.string.settings_open_settings) in spoken() }

            tap(word(SettingsR.string.settings_pair_sign_in), wait = 900)
            assertTrue("${workspace.front}", workspace.front is Route.Settings)
            back(900); scans()
            back(900); welcomed()
            end()
        }
    }

    @Test @Config(sdk = [35])
    fun `turned or ended by Android it is at the same place, with the same words`() = workday().takesCode().use { mac ->
        with(Phone(fresh = true)) {
            welcomed()
            // Once there and back, so that the page is not the first one there was.
            tap(word(R.string.first_connect), wait = 700); back(700)
            tap(word(R.string.first_connect), wait = 700)
            tap(word(SettingsR.string.settings_pair_type), wait = 700)
            type("192.168.1.20:3773")
            fold("w891dp-h411dp-land"); turn(500)
            assertTrue("turned: ${words()}", sees("192.168.1.20:3773"))
            fold("w411dp-h891dp-port"); turn(500)
            kill(); turn(500)
            assertTrue("ended: ${words()}", sees("192.168.1.20:3773"))
            back(700); scans()
            copied("${mac.url}/pair#token=GOODCODE"); tap(word(SettingsR.string.settings_pair_paste), wait = 700)
            kill()
            until("the code that was read is still there") { hears(mac.url.substringAfter("//")) }
            tap(word(SettingsR.string.settings_pair_connect), wait = 0)
            until("the question") { hears(word(R.string.first_notices)) }; turn(500)
            tap(word(R.string.first_notices_done)); turn(500)
            kill()
            until("the question again") { hears(word(R.string.first_notices)) }
            shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
            tap(word(R.string.first_notices_on), wait = 0)
            until("what was chosen stays") { graph.prefs[AlertPrefs.alerts] && graph.prefs[AlertPrefs.onlyWhenNeeded] }
            until("phone setup") { hears("Appearance") }
            turn(700)
            tap(word(R.string.first_review_short), wait = 700)
            tap(word(R.string.first_finish), wait = 0)
            until("Home") { on("Home") && hears(word(R.string.first_tour_take)) }
            tap(word(R.string.first_tour_take), wait = 700)
            repeat(2) { tap(word(CoreR.string.core_tour_next), wait = 700) }
            kill()
            until("the third card again") { hears(word(CoreR.string.core_tour_count, 3, 7)) && hears(word(CoreR.string.core_tour_answer)) }
            tap(word(CoreR.string.core_tour_leave), wait = 900)
            kill(); turn(700)
            assertFalse("left is left", hears(word(CoreR.string.core_tour_leave)))
            end()
        }
    }

    @Test @Config(sdk = [31])
    fun `with animations off everything stands at once, and is heard from the top down`() {
        android.provider.Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        workday().takesCode().use { mac ->
            with(Phone(fresh = true, film = true)) {
                fun order(vararg words: String) {
                    val labels = spoken().map { it.replace('\n', ' ') }
                    val at = words.map { word ->
                        labels.indexOf(word.replace('\n', ' ')).also { assertTrue("$word in $labels", it >= 0) }
                    }
                    assertEquals(labels.toString(), at.sorted(), at)
                }
                turn(100); welcomed()
                order(word(R.string.first_welcome), word(R.string.first_welcome_about), word(R.string.first_connect), word(R.string.first_look))
                tap(word(R.string.first_connect), wait = 500); scans()
                order(word(SettingsR.string.settings_back), word(SettingsR.string.settings_pair_title), word(SettingsR.string.settings_pair_use_camera), word(SettingsR.string.settings_pair_step_code), word(SettingsR.string.settings_pair_type), word(SettingsR.string.settings_pair_sign_in))
                copied("${mac.url}/pair#token=GOODCODE"); tap(word(SettingsR.string.settings_pair_paste), wait = 500)
                tap(word(SettingsR.string.settings_pair_connect), wait = 0)
                until("the computer") { hears(word(R.string.first_met, StandInMac.Label)) }
                until("the question") { hears(word(R.string.first_notices)) }; turn(300)
                order(word(R.string.first_notices), word(R.string.first_notices_needed), word(R.string.first_notices_on), word(R.string.first_not_now))
                assertFalse("the owl says nothing", hears("Hush"))
                end()
            }
        }
    }
}
