package dev.mako.vita.code

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Picture
import android.net.Uri
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import dev.mako.vita.code.connect.R as ConnectR
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.first.FilmPage
import dev.mako.vita.code.first.FirstLight
import dev.mako.vita.code.first.film.FilmClock
import dev.mako.vita.code.settings.R as SettingsR
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import dev.mako.vita.code.ui.theme.VitaTheme
import mockwebserver3.MockResponse
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration
import java.util.Locale

/**
 * The whole first start in the real app, picture by picture, into VITA_PICTURES: film, preferences, connecting, alerts and the
 * tour in one piece. VITA_FILM says how many pictures a second. Every picture is one frame of the app, so the film is as
 * smooth as the app is drawn and not as fast as this computer is.
 */
@RunWith(PicturesOnRequest::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class FirstPictures {
    protected val rate = System.getenv("VITA_FILM")?.toFloatOrNull()

    private inner class Camera(private val phone: Phone, name: String) {
        private val folder = File(System.getenv("VITA_PICTURES"), name).apply { deleteRecursively(); mkdirs() }
        private val root = phone.activity.window.decorView.also { phone.turn(1) }
        private val taken = ArrayList<Picture>()
        private val corner = 44 * phone.activity.resources.displayMetrics.density

        // What the round corners of a phone hide.
        private val hidden = Path().apply { fillType = Path.FillType.INVERSE_WINDING; addRoundRect(0f, 0f, root.width.toFloat(), root.height.toFloat(), corner, corner, Path.Direction.CW) }
        private val black = Paint().apply { color = Color.BLACK; isAntiAlias = true }
        private val scenes = StringBuilder()
        private var at = 0
        private var due = 0.0

        private fun roots(view: View = root): List<RootForTest> = (if (view is RootForTest) listOf(view) else emptyList()) + if (view is ViewGroup) (0 until view.childCount).flatMap { roots(view.getChildAt(it)) } else emptyList()

        fun frame() {
            due += 1000.0 / rate!!
            val step = due.toLong()
            due -= step
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(step))
            roots().forEach { it.measureAndLayoutForTest() }
            // Only what is drawn is kept for now. The app waits by the clock on the wall, so a picture may take no longer than a frame.
            taken += Picture().apply { root.draw(beginRecording(root.width, root.height)); endRecording() }
        }

        /** Makes pictures of all that was taken, while nothing in the app is on its way. */
        fun develop() {
            taken.withIndex().toList().parallelStream().forEach { (n, one) ->
                val picture = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(picture).apply { drawPicture(one); drawPath(hidden, black) }
                File(folder, "%05d.jpg".format(at + n)).outputStream().use { canvas.setBitmap(null); picture.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                picture.recycle()
            }
            at += taken.size
            taken.clear()
        }

        fun roll(seconds: Double) = repeat((seconds * rate!!).toInt()) { frame() }

        /** Names what begins now, for whoever looks for it among the pictures. */
        fun scene(name: String) { if (name != "met") develop(); scenes.append("${at + taken.size} $name\n"); File(folder, "scenes.txt").writeText(scenes.toString()) }

        /** Rolls until it is [there]. What the app waits for comes from other threads, which get a moment for each picture. */
        fun until(there: () -> Boolean) { var left = 900; while (!there()) { check(left-- > 0) { "It never came: ${phone.words()}" }; frame(); Thread.sleep(8) } }
    }

    protected fun film(name: String, light: Boolean) {
        assumeTrue(rate != null && System.getenv("VITA_PICTURES") != null)
        val app = RuntimeEnvironment.getApplication() as VitaApp
        app.graph.prefs[AppearancePrefs.mode] = if (light) ThemeMode.Light else ThemeMode.Dark
        // The JVM has no Android permission dialog. Consent is tested separately in FirstBugsTest.
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val mac = workday().apply { pages["/oauth/token"] = { MockResponse(body = """{"access_token":"t","token_type":"Bearer","expires_in":3600}""") } }
        shadowOf(RuntimeEnvironment.getApplication().packageManager).setSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_ANY, true)
        with(Phone(fresh = true, film = true)) {
            org.robolectric.shadows.ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
            fun word(id: Int) = activity.getString(id)
            with(Camera(this, name)) {
                fun choose(chapter: String, id: Int, seconds: Double = 1.8) {
                    scene(chapter)
                    tap(word(id), wait = 0)
                    roll(seconds)
                }
                scene("film"); roll(11.6)
                choose("appearance", R.string.first_setup, 2.4)
                choose("theme", if (light) SettingsR.string.settings_mode_dark else SettingsR.string.settings_mode_light)
                choose("theme back", if (light) SettingsR.string.settings_mode_light else SettingsR.string.settings_mode_dark, 1.2)
                choose("style", CoreR.string.core_tour_next)
                choose("wave", SettingsR.string.settings_wave_orchid, 1.4)
                scene("pet"); tap(Pet.Kelp.title, wait = 0); roll(1.6)
                choose("navigation", CoreR.string.core_tour_next, 2.2)
                choose("gallery", CoreR.string.core_gallery, 1.4)
                choose("chat", CoreR.string.core_tour_next)
                choose("reply", SettingsR.string.settings_sample_play, 2.6)
                choose("bubbles", SettingsR.string.settings_chat_bubbles)
                choose("writing", CoreR.string.core_tour_next)
                choose("queue", SettingsR.string.settings_queue)
                choose("helpers", CoreR.string.core_tour_next, 2.4)
                choose("helpers off", SettingsR.string.settings_helpers_enable, 1.4)
                choose("review", R.string.first_review_short, 3.0)
                choose("edit", SettingsR.string.settings_page_chat, 1.2)
                choose("restore bubbles", SettingsR.string.settings_chat_bubbles, 1.4)
                choose("confirm", SettingsR.string.settings_done, 2.0)
                scene("connect"); tap(word(R.string.first_connect), wait = 0); roll(3.2)
                scene("read"); clip("${mac.url}/pair#token=GOODCODE"); tap(word(SettingsR.string.settings_pair_paste), wait = 0); roll(1.8)
                scene("connecting"); tap(word(SettingsR.string.settings_pair_connect), wait = 0); until { hears(activity.getString(R.string.first_met, StandInMac.Label)) }
                scene("met"); until { hears(word(R.string.first_notices)) }
                scene("notices"); roll(2.4)
                choose("session", ConnectR.string.connect_main_session)
                scene("home"); tap(word(R.string.first_notices_on), wait = 0); until { hears(word(R.string.first_tour_take)) }; roll(2.4)
                scene("tour"); tap(word(R.string.first_tour_take), wait = 0); until { hears(word(CoreR.string.core_tour_bar)) }; roll(3.0)
                for (step in 2..6) { scene("tour $step"); tap(word(CoreR.string.core_tour_next), wait = 0); roll(3.0) }
                scene("end"); tap(word(CoreR.string.core_tour_done), wait = 0); roll(2.0); develop()
            }
            end()
        }
        mac.close()
    }

    private fun Phone.clip(text: String) = activity.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("", text))

    /** Every page at rest, where it has the least room, the longest words or another direction. */
    protected fun pages(name: String, light: Boolean = false, font: Float = 1f, still: Boolean = false, mirrored: Boolean = false) {
        assumeTrue(rate == null && System.getenv("VITA_PICTURES") != null)
        RuntimeEnvironment.setFontScale(font)
        val app = RuntimeEnvironment.getApplication() as VitaApp
        app.graph.prefs[AppearancePrefs.mode] = if (light) ThemeMode.Light else ThemeMode.Dark
        if (still) Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val mac = workday().apply { pages["/oauth/token"] = { MockResponse(code = 400, body = "{}") } }
        shadowOf(app.packageManager).setSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_ANY, true)
        with(Phone(fresh = true)) {
            fun word(id: Int) = activity.getString(id)
            // The app has no language of its own that runs from the right.
            fun shot(name: String) { if (mirrored && activity.window.decorView.layoutDirection != View.LAYOUT_DIRECTION_RTL) { activity.window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL; turn(400) }; this@with.shot(name) }
            until("the first page") { hears(word(R.string.first_look)) }; turn(900); shot("$name-1-first")
            tap(word(R.string.first_setup), wait = 900)
            repeat(6) { step ->
                shot("$name-preferences-${step + 1}")
                tap(word(if (step == 5) R.string.first_review_short else CoreR.string.core_tour_next), wait = 900)
            }
            shot("$name-review")
            tap(word(R.string.first_connect), wait = 1_800); shot("$name-2-connect")
            tap(word(SettingsR.string.settings_pair_type), wait = 1_500); shot("$name-3-typed")
            back(900)
            clip("${mac.url}/pair#token=OLDCODE")
            tap(word(SettingsR.string.settings_pair_paste), wait = 1_500); shot("$name-4-read")
            tap(word(SettingsR.string.settings_pair_connect), wait = 0)
            until("it is refused") { hears(word(SettingsR.string.settings_pair_spent)) }; turn(1_200); shot("$name-5-refused")
            mac.pages["/oauth/token"] = { MockResponse(body = """{"access_token":"t","token_type":"Bearer","expires_in":3600}""") }
            tap(word(SettingsR.string.settings_pair_scan_again), wait = 700)
            tap(word(SettingsR.string.settings_pair_paste), wait = 700)
            tap(word(SettingsR.string.settings_pair_connect), wait = 0)
            until("the computer") { hears(activity.getString(R.string.first_met, StandInMac.Label)) }; turn(700); shot("$name-6-met")
            until("the question") { hears(word(R.string.first_notices)) }; turn(1_600); shot("$name-7-notices")
            tap(word(R.string.first_not_now), wait = 1_500); shot("$name-8-home")
            tap(word(R.string.first_tour_take), wait = 600); until("the tour") { hears(word(CoreR.string.core_tour_bar)) }; turn(1_800); shot("$name-tour-1")
            for (step in 2..6) { tap(word(CoreR.string.core_tour_next), wait = 2_000); shot("$name-tour-$step") }
            end()
        }
        mac.close()
    }
}

/** Compose draws for the first test on each Android only, so these are in two classes. */
class FirstPagePictures : FirstPictures() {
    @Test @Config(sdk = [31], qualifiers = "w411dp-h891dp-420dpi") fun phone() = pages("dark")
    @Test @Config(sdk = [32], qualifiers = "de-w320dp-h640dp-xhdpi") fun small() = pages("de-light-320", light = true)
    @Test @Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi") fun large() = pages("200", font = 2f)
}

class FirstWidePictures : FirstPictures() {
    @Test @Config(sdk = [31], qualifiers = "w891dp-h411dp-land-420dpi") fun sideways() = pages("sideways")
    @Test @Config(sdk = [32], qualifiers = "w1280dp-h800dp-land-mdpi") fun tablet() = pages("tablet", light = true)
    @Test @Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi") fun mirrored() = pages("rtl", mirrored = true)
}

class FirstStillPictures : FirstPictures() {
    @Test @Config(sdk = [31], qualifiers = "ja-w411dp-h891dp-420dpi") fun still() = pages("ja-still", still = true)
}

class FirstFilms : FirstPictures() {
    @Test @Config(sdk = [33], qualifiers = "w412dp-h915dp-420dpi") fun dark() = film("first-dark", light = false)
    @Test @Config(sdk = [34], qualifiers = "w412dp-h915dp-420dpi") fun light() = film("first-light", light = true)
}

/** The two lines of the film in every language, on a usual phone and on a narrow one. */
@RunWith(PicturesOnRequest::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FilmTitlePictures {
    private fun titles(name: String) {
        assumeTrue(System.getenv("VITA_FILM") == null && System.getenv("VITA_PICTURES") != null)
        with(Phone()) {
            var shown by mutableStateOf("en" to 3.2f)
            (activity as ComponentActivity).setContent {
                CompositionLocalProvider(LocalGraph provides graph) {
                    VitaTheme(graph.prefs) {
                        val (language, at) = shown
                        val there = remember(language) { activity.createConfigurationContext(Configuration(activity.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }) }
                        CompositionLocalProvider(LocalResources provides there.resources, LocalConfiguration provides there.resources.configuration) {
                            key(shown) { FilmPage(remember { FirstLight(FilmClock(plays = true).apply { put(at) }, still = true) }, "", {}) }
                        }
                    }
                }
            }
            for (language in listOf("en", "de", "es", "fr", "ja", "ko", "pl", "pt-BR", "ru", "sv", "zh-Hans")) for ((which, at) in listOf("a" to 3.2f, "b" to 8.0f)) {
                shown = language to at; turn(40); shot("title-$name-$language-$which")
            }
            end()
        }
    }

    @Test @Config(sdk = [33], qualifiers = "w411dp-h891dp-420dpi") fun usual() = titles("411")
    @Test @Config(sdk = [34], qualifiers = "w320dp-h640dp-xhdpi") fun narrow() = titles("320")
}
