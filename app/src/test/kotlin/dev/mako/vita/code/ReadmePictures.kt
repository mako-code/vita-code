package dev.mako.vita.code

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.provider.Settings
import android.text.format.DateFormat
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.settings.R as SettingsR
import dev.mako.vita.code.ui.motion.waveStill
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.waveLook
import java.io.File
import java.util.Date
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test
import org.robolectric.RuntimeEnvironment

/** Shared by the README and the moving Home example. */
internal fun Day.storefront() {
    mac.projects = listOf("p", "s", "w").map { id ->
        """{"id":"$id","title":"Storefront","workspaceRoot":"/storefront/$id","createdAt":"2026-01-01T00:00:00Z","updatedAt":"2026-01-01T00:00:00Z"}"""
    }
    works("cart", "Shopping cart", "w", 6, "Checking sign-in flow", 5, 3)
    works("coupons", "Coupon codes", "p", 3, "Running tests", 4, 1)
    rests("theme", "Dark mode", "w", 21, "Fixed checkout contrast")
    rests("orders", "Order emails", "s", 38, "Updated receipt layout")
    rests("delivery", "Shipping rates", "p", 55, "All 24 tests pass")
    rests("saved", "Wishlist", "s", 75, "Fixed a sync error")
}

/** Only the local test server supplies content. HeaderPictures supplies the phone size and insets. */
class ReadmePictures : HeaderPictures() {
    private fun Bitmap.save(name: String) {
        File(System.getenv("VITA_PICTURES")!!, "$name.png").outputStream().use {
            check(compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    private fun header(dark: Boolean) {
        val app = RuntimeEnvironment.getApplication()
        val image = Bitmap.createBitmap(1960, 360, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        val wave = waveStill(waveLook(app, WaveChoice(), dark), dark, 0.8f, false, 1280, image.height, 3f)
        // Fade the glow into the page at every edge before adding the wordmark.
        val mask = Paint().apply { blendMode = BlendMode.DST_IN }
        val fade = intArrayOf(Color.TRANSPARENT, Color.BLACK, Color.BLACK, Color.TRANSPARENT)
        Canvas(wave).apply {
            mask.shader = LinearGradient(0f, 0f, width.toFloat(), 0f, fade, floatArrayOf(.14f, .35f, .81f, 1f), Shader.TileMode.CLAMP)
            drawPaint(mask)
            mask.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), fade, floatArrayOf(0f, .18f, .82f, 1f), Shader.TileMode.CLAMP)
            drawPaint(mask)
        }
        canvas.drawBitmap(wave, 680f, 0f, null)
        app.getDrawable(if (dark) R.drawable.ic_mark else R.drawable.ic_mark_ink)!!.apply {
            setBounds(-8, 0, 352, 360)
            draw(canvas)
        }
        canvas.drawText("Vita Code", 300f, 224f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(app.resources.getFont(dev.mako.vita.code.core.R.font.geist), 600, false)
            letterSpacing = -0.022f
            textSize = 123f
            color = if (dark) 0xfff3f3f3.toInt() else 0xff181818.toInt()
        })
        image.save(if (dark) "header-dark" else "header-light")
    }

    private fun Phone.readmeFrame(time: Date): Bitmap {
        bars()
        turn(1800)
        val screen = activity.window.decorView
        val pixels = Bitmap.createBitmap(screen.width, screen.height, Bitmap.Config.ARGB_8888)
        screen.draw(Canvas(pixels))
        val rim = 22f
        val radius = 108f
        val image = Bitmap.createBitmap(pixels.width + 44, pixels.height + 44, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val w = image.width.toFloat()
        val h = image.height.toFloat()
        paint.color = 0xff525559.toInt()
        canvas.drawRoundRect(0f, 0f, w, h, radius + rim, radius + rim, paint)
        paint.color = Color.BLACK
        canvas.drawRoundRect(4f, 4f, w - 4, h - 4, radius + rim - 4, radius + rim - 4, paint)
        canvas.translate(rim, rim)
        paint.shader = BitmapShader(pixels, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(0f, 0f, w - 2 * rim, h - 2 * rim, radius, radius, paint)
        paint.shader = null
        paint.color = if (graph.prefs[AppearancePrefs.mode] == ThemeMode.Light) Color.BLACK else Color.WHITE
        paint.textSize = 38f
        paint.typeface = Typeface.create(Typeface.DEFAULT, 500, false)
        canvas.drawText(DateFormat.getTimeFormat(activity).format(time), 76f, 74f, paint)
        canvas.drawRoundRect(951f, 47f, 1002f, 73f, 7f, 7f, paint)
        canvas.drawRoundRect(1004f, 54f, 1009f, 66f, 2f, 2f, paint)
        canvas.drawRoundRect(396f, h - 75, 682f, h - 64, 6f, 6f, paint)
        return Bitmap.createScaledBitmap(image, 720, image.height * 720 / image.width, true)
    }

    private fun savePhones(name: String, screens: List<Bitmap>) {
        val stride = screens.first().width + 56
        val group = Bitmap.createBitmap(stride * screens.size - 56, screens.first().height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(group)
        screens.forEachIndexed { index, screen -> canvas.drawBitmap(screen, (index * stride).toFloat(), 0f, null) }
        group.save(name)
    }

    /** Preferences after pairing with a test computer. */
    @Test fun setup() = workday().use { mac ->
        val settings = RuntimeEnvironment.getApplication().contentResolver
        Settings.System.putString(settings, Settings.System.TIME_12_24, "24")
        Settings.Global.putFloat(settings, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        Phone(fresh = true).use { phone ->
            with(phone) {
                val time = Date()
                until("welcome") { hears(word(R.string.first_connect)) }
                join(mac)
                until("notifications") { hears(word(R.string.first_notices)) }
                tap(word(R.string.first_not_now), wait = 600)
                tap(word(R.string.first_personalize), wait = 600)
                tap(word(SettingsR.string.settings_mode_dark))
                tap(word(CoreR.string.core_tour_next))
                tap(word(SettingsR.string.settings_wave_orchid))
                tap(Pet.Kelp.title)
                val style = readmeFrame(time)
                tap(word(CoreR.string.core_tour_next))
                tap(word(CoreR.string.core_tour_next))
                tap(word(SettingsR.string.settings_sent_color))
                tap(word(SettingsR.string.settings_bubble_custom))
                tap(word(SettingsR.string.settings_wave_tide))
                val chat = readmeFrame(time)
                tap(word(CoreR.string.core_tour_next))
                tap(word(SettingsR.string.settings_queue))
                tap(word(R.string.first_review_short))
                val review = readmeFrame(time)
                savePhones("setup", listOf(style, chat, review))
            }
        }
    }

    @Test
    fun pictures() {
        val settings = RuntimeEnvironment.getApplication().contentResolver
        Settings.System.putString(settings, Settings.System.TIME_12_24, "24")
        // Keep elapsed times legible even when a frame falls during a digit change.
        Settings.Global.putFloat(settings, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        header(false)
        header(true)
        val forge = StandInForge()
        fun pull(number: Int, title: String, additions: Int, deletions: Int, minutes: Int, checks: String = "passing") =
            """{"provider":"github","host":"github.com","projectId":"p","repository":"example/storefront","number":$number,
                "title":${JsonPrimitive(title)},"url":"https://github.com/example/storefront/pull/$number","author":{"login":"mako"},
                "state":"open","additions":$additions,"deletions":$deletions,"checksState":"$checks",
                "createdAt":${forge.ago(900)},"updatedAt":${forge.ago(minutes)}}"""
        forge.rows = listOf(
            pull(128, "Keep cart items after sign-in", 18, 5, 8, "pending"),
            pull(127, "Keep cart on payment failure", 42, 16, 27),
            pull(126, "Add guest checkout", 87, 12, 46),
            pull(125, "Fix dark mode in checkout", 31, 24, 65),
            pull(124, "Add keyboard shortcuts", 56, 7, 84),
            pull(123, "Translate order emails", 14, 2, 103),
        )
        Day(forge.mac).use { day ->
            val mac = day.mac
            day.storefront()
            with(Phone()) {
                graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
                val host = join(mac)
                until("Home") { sees("Dark mode") }
                val time = Date()
                val home = readmeFrame(time)
                val talk = Talk(mac, "checkout", "Failed payments", ago = 120_000L).apply {
                    turn("Why did my cart disappear?", "Checkout clears the cart even if payment fails.")
                    starts()
                    said("Keep the cart when payment fails. Add a regression test.")
                    ran("npm test")
                    answers("The cart now clears only after payment succeeds.\n\n**Tests**\n\n- 24 passed\n- Declined cards keep the cart\n\nReady for review.")
                    ends()
                    tell()
                }
                graph.prefs[AppearancePrefs.mode] = ThemeMode.Light
                follow("vitacode://threads/${host.id}/${talk.id}")
                until("the conversation", 12_000) { sees("24 passed") }
                val thread = readmeFrame(time)
                back()
                graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
                go("Pull requests")
                until("pull requests") { sees("Keep cart on payment failure") }
                val pulls = readmeFrame(time)
                end()
                savePhones("phones", listOf(home, thread, pulls))
                savePhones("phones-small", listOf(home, thread))
            }
        }
    }
}
