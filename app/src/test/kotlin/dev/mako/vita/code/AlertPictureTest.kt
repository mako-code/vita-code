package dev.mako.vita.code

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.os.PowerManager
import android.view.View
import android.widget.FrameLayout
import dev.mako.vita.code.connect.Alert
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.connect.Phase
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.PictureFiles
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.sign.TilePrefs
import dev.mako.vita.code.ui.sign.TileShow
import dev.mako.vita.code.watch.Notices
import dev.mako.vita.code.thread.mayLoadUnasked
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A page as an app shows it: the time, a heading in [accent], and rows. */
internal fun sampleOrdersPage(width: Int, height: Int, accent: Int): ByteArray {
    val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val unit = minOf(width, 1080) / 100f
    Canvas(picture).run {
        drawColor(Color.rgb(247, 248, 250))
        fun box(x: Float, y: Float, w: Float, h: Float, color: Int, round: Float = 1.5f) { paint.color = color; drawRoundRect(RectF(x, y, x + w, y + h), unit * round, unit * round, paint) }
        paint.color = Color.DKGRAY; paint.textSize = unit * 3.6f; drawText("9:41", unit * 6, unit * 6, paint)
        paint.color = accent; paint.textSize = unit * 9; drawText("Orders", unit * 6, unit * 22, paint)
        repeat(60) { row ->
            val y = unit * 30 + row * unit * 19
            if (y > height) return@repeat
            box(unit * 4, y, width - unit * 8, unit * 16, Color.WHITE, 4f)
            box(unit * 8, y + unit * 4, unit * 8, unit * 8, accent, 4f)
            box(unit * 20, y + unit * 4.5f, width * 0.4f, unit * 2.6f, Color.DKGRAY)
            box(unit * 20, y + unit * 9.5f, width * 0.55f, unit * 2f, Color.LTGRAY)
        }
    }
    return ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}

/** A computer whose agent has just finished with pictures in its answer, and the alert about it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class AlertPictureScene {
    internal val phone = Phone()
    internal val app get() = phone.app
    internal val graph get() = phone.graph
    internal val mac = StandInMac()
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> })
    private val shade = app.getSystemService(NotificationManager::class.java)
    internal val ended = System.currentTimeMillis() / 1000 * 1000
    private val version = System.nanoTime()
    internal val asked = AtomicInteger()

    internal fun alert(at: Long, phase: Phase = Phase.Completed) = Alert("id$at", "stand-in", "t", phase, "Orders on small phones", "Shop", ended)
    internal val shown get() = shade.activeNotifications.singleOrNull { it.tag == "stand-in/t" }?.notification
    internal val Notification.said get() = extras.getCharSequence(Notification.EXTRA_TEXT).toString()
    @Suppress("DEPRECATION")
    internal val Notification.picture get() = extras.getParcelable<Bitmap>(Notification.EXTRA_PICTURE)

    internal suspend fun waitFor(what: String, there: () -> Boolean) {
        repeat(400) { if (there()) return; delay(10) }
        throw AssertionError("$what never came, shows ${shown?.said} with ${shown?.picture}")
    }

    /** What the computer hands out, by the name of the file. */
    internal fun gives(vararg files: Pair<String, ByteArray>) {
        mac.answers["assets.createUrl"] = { payload ->
            // Home asks for the icon of the project, which has nothing to do with the alert.
            if ("project-favicon" !in payload.toString()) asked.incrementAndGet()
            val name = files.firstOrNull { it.first in payload.toString() }?.first ?: throw Refusal("AssetWorkspaceAssetNotFoundError", "Not found")
            json("""{"relativeUrl":"/api/assets/key/$name","expiresAt":${System.currentTimeMillis() + 3_000_000},"fileRevision":"$version"}""")
        }
        files.forEach { (name, bytes) -> mac.pages["/api/assets/key/$name"] = { MockResponse.Builder().code(200).setHeader("Content-Type", "image/png").body(Buffer().write(bytes)).build() } }
    }

    internal fun join(): EnvironmentConnection {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        // Robolectric's decoder sets itself up with the first picture. Two threads that do so at once stop the whole machine for good.
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(sampleOrdersPage(20, 20, Color.RED))))
        return phone.join(mac)
    }

    internal fun leftovers() = app.cacheDir.listFiles().orEmpty().filter { it.name.startsWith("alert") }
    internal fun copies() = PictureFiles.copies(app, "stand-in").walk().filter { it.isFile }.toList()

    @After fun close() {
        scope.cancel()
        try { phone.end() } finally { mac.close() }
    }
}

private const val Answer = "The orders fit on small phones now.\\n\\n![The list on a small phone](/tmp/orders.png)"
private fun answer(text: String) = text.replace("\\n", "\n")

class AlertPictureJoinsTest : AlertPictureScene() {
    @Test
    fun `the picture joins the words silently, whatever else comes before or after it`() = runBlocking {
        gives("orders.png" to sampleOrdersPage(1080, 2400, Color.rgb(30, 110, 160)))
        mac.turn("t", "completed", ended, answer(Answer))
        val host = join()
        var sentence = CompletableDeferred<String?>()
        var may = CompletableDeferred<Unit>()
        val notices = Notices(app, graph, { runBlocking { may.await() }; true }) { _, _ -> sentence.await() }.also { it.makeChannels() }

        // The words are there before anything was loaded.
        val first = scope.async { notices.post(host, alert(1)) }
        waitFor("the words") { shown?.said?.contains("The orders fit") == true }
        assertNull(shown!!.picture); assertEquals(0, asked.get())
        may.complete(Unit); waitFor("the picture") { shown?.picture != null }
        val picture = shown!!.picture!!
        assertEquals("the full width of a tall page, and its top", 1.4f, picture.width.toFloat() / picture.height, 0.02f)
        // Android makes it fit its own limits, and that must not cost it its shape.
        assertTrue("${picture.width}", picture.width in 900..1080)
        assertTrue("the words stay", "The orders fit" in shown!!.said)
        assertTrue("without a sound", shown!!.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        assertEquals("The list on a small phone", shown!!.extras.getCharSequence(Notification.EXTRA_PICTURE_CONTENT_DESCRIPTION).toString())
        sentence.complete("Orders fit on small phones."); first.await()
        assertEquals("Orders fit on small phones.", shown!!.said)
        assertNotNull("the sentence does not take the picture away", shown!!.picture)
        assertTrue("the reply button stays", shown!!.actions.any { it.remoteInputs != null })

        // Locked, a phone says neither what was said nor what was shown.
        assertEquals(Notification.VISIBILITY_PRIVATE, shown!!.visibility)
        shown!!.publicVersion!!.let { assertNull(it.picture); assertNull(it.getLargeIcon()); assertFalse("orders" in it.said.lowercase()) }

        // The gallery has its copy, and nothing else is left.
        assertEquals(1, copies().size); assertEquals(emptyList<File>(), leftovers())

        // The other way round, and this time nothing has to be loaded.
        val before = asked.get()
        sentence = CompletableDeferred<String?>().also { it.complete("Short.") }
        may = CompletableDeferred()
        val second = scope.async { notices.post(host, alert(2)) }
        waitFor("the sentence") { shown?.said == "Short." }
        may.complete(Unit); second.await()
        assertNotNull(shown!!.picture); assertEquals("Short.", shown!!.said); assertEquals(before, asked.get())

        // Swiped away before the picture came: it stays away.
        copies().forEach { it.delete() }
        may = CompletableDeferred()
        sentence = CompletableDeferred()
        val third = scope.async { notices.post(host, alert(3)) }
        waitFor("the words") { shown != null && shown?.picture == null }
        notices.clear("stand-in", "t"); sentence.complete("Late."); may.complete(Unit); third.await()
        assertNull(shown)

        // The user does not want them.
        graph.prefs[AlertPrefs.picture] = false
        notices.post(host, alert(4)); assertNull(shown!!.picture)
        graph.prefs[AlertPrefs.picture] = true

        // An alert that waits for an answer never has one.
        notices.post(host, alert(5, Phase.Input)); assertNull(shown!!.picture)
    }
}

class AlertPictureLimitsTest : AlertPictureScene() {
    @Test
    fun `nothing is loaded that may not be, that is too large or that is gone`() = runBlocking {
        var may = false
        gives("orders.png" to ByteArray(7 * 1024 * 1024))
        mac.turn("t", "completed", ended, answer(Answer))
        val host = join()
        val notices = Notices(app, graph, { may }) { _, _ -> null }.also { it.makeChannels() }
        notices.post(host, alert(1))
        assertNull(shown!!.picture); assertEquals("mobile data, or a low battery", 0, asked.get())

        may = true
        notices.post(host, alert(2))
        assertEquals(1, asked.get()); assertNull("too large", shown!!.picture)
        assertEquals(0, copies().size); assertEquals(emptyList<File>(), leftovers())

        // The last one is gone, so the one before it stands in.
        gives("before.png" to sampleOrdersPage(1600, 900, Color.rgb(150, 70, 40)))
        mac.turn("t", "completed", ended + 1_000, answer("Two.\\n\\n![Before](/tmp/before.png)\\n\\n![After](/tmp/gone.png)"))
        waitFor("the newer turn") { host.shell.value.threads["t"]?.latestRunCompletedAt == ended + 1_000 }
        notices.post(host, alert(3).copy(at = ended + 1_000))
        val wide = shown!!.picture!!
        assertEquals("a wide one is whole", 16f / 9, wide.width.toFloat() / wide.height, 0.02f)
        assertEquals("Before", shown!!.extras.getCharSequence(Notification.EXTRA_PICTURE_CONTENT_DESCRIPTION).toString())
    }
}

/** What stands in the shade, drawn with Android's own templates. */
abstract class AlertPictureLooks : AlertPictureScene() {
    @Suppress("DEPRECATION")
    internal fun draw(name: String, one: Notification) {
        val folder = System.getenv("VITA_PICTURES")?.let(::File) ?: return
        val dark = app.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val builder = Notification.Builder.recoverBuilder(app, one)
        val density = app.resources.displayMetrics.density
        val wide = (379 * density).toInt()
        val views = listOf(builder.createContentView() to 104, builder.createBigContentView() to 420).map { (remote, most) ->
            FrameLayout(app).apply {
                setBackgroundColor(if (dark) Color.rgb(27, 27, 30) else Color.rgb(245, 245, 250))
                addView(remote.apply(app, this))
                measure(View.MeasureSpec.makeMeasureSpec(wide, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec((most * density).toInt(), View.MeasureSpec.AT_MOST))
                layout(0, 0, measuredWidth, measuredHeight)
            }
        }
        val gap = (14 * density).toInt()
        val sheet = Bitmap.createBitmap(wide + gap * 2, views.sumOf { it.height + gap } + gap, Bitmap.Config.ARGB_8888)
        Canvas(sheet).apply { drawColor(if (dark) Color.BLACK else Color.rgb(200, 204, 214)); translate(gap.toFloat(), gap.toFloat()); views.forEach { it.draw(this); translate(0f, it.height + gap.toFloat()) } }
        folder.mkdirs()
        File(folder, "$name.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

class FinishedAlertTest : AlertPictureLooks() {
    @Test
    fun `a finished alert offers two authenticated actions beside Reply`() = checkActions("light")

    @Test
    @Config(qualifiers = "w411dp-h891dp-night-420dpi")
    fun `the actions in the dark`() = checkActions("dark")

    private fun checkActions(theme: String) = runBlocking {
        mac.turn("t", "completed", ended, "The order summary now fits on small screens. All tests pass.")
        val host = join()
        Notices(app, graph, { false }) { _, _ -> null }.also { it.makeChannels() }.post(host, alert(ended))
        val notice = shown!!
        assertEquals(listOf("Reply", "Mark as read", "Settle"), notice.actions.map { it.title.toString() })
        assertTrue(notice.actions.all { it.isAuthenticationRequired })
        assertTrue(notice.actions.drop(1).all { it.actionIntent.isImmutable && it.remoteInputs == null })
        assertEquals(3, notice.actions.map { it.actionIntent }.distinct().size)
        // Android templates use the test clock when they say how long ago the alert arrived.
        android.os.SystemClock.setCurrentTimeMillis(ended)
        draw("finished-$theme", notice)
    }
}

class AlertPictureLooksTest : AlertPictureLooks() {
    @Test
    fun `folded it is words with a small picture, unfolded the picture with the first words`() = runBlocking {
        gives("phone.png" to sampleOrdersPage(1080, 2400, Color.rgb(30, 110, 160)), "laptop.png" to sampleOrdersPage(1600, 900, Color.rgb(150, 70, 40)), "long.png" to sampleOrdersPage(1080, 9000, Color.rgb(40, 130, 90)))
        mac.turn("t", "completed", ended, "One.")
        val host = join()
        val notices = Notices(app, graph, { true }) { _, _ -> null }.also { it.makeChannels() }
        listOf("phone", "laptop", "long").forEachIndexed { at, name ->
            val now = ended + (at + 1) * 1_000L
            mac.turn("t", "completed", now, "The orders fit on small phones now. All 212 tests pass, and nothing is pushed yet.\n\n![The list](/tmp/$name.png)")
            waitFor("the turn") { host.shell.value.threads["t"]?.latestRunCompletedAt == now }
            notices.post(host, alert(now).copy(at = now))
            val picture = shown!!.picture!!
            assertTrue("$name: ${picture.width} x ${picture.height}", picture.width <= 1_080 && picture.width >= picture.height)
            draw("alert-$name", shown!!)
        }
    }
}

/** Without a picture of its own a notice has the window of its project, in full color. */
class AlertWindowTest : AlertPictureLooks() {
    @Test
    fun `a notice has the window of its project, with the sign of the agent if the lists show that`() = runBlocking {
        mac.turn("t", "completed", ended, "One.")
        val host = join()
        val notices = Notices(app, graph, { true }) { _, _ -> null }.also { it.makeChannels() }
        val seen = listOf(TileShow.SignProgress, TileShow.Letter, TileShow.Agent).mapIndexed { at, show ->
            graph.prefs[TilePrefs.show] = show
            val now = ended + (at + 1) * 1_000L
            waitFor("the choice") { graph.tiles.look.show == show }
            mac.turn("t", "completed", now, "The orders fit on small phones now. All 212 tests pass.")
            waitFor("the turn") { host.shell.value.threads["t"]?.latestRunCompletedAt == now }
            notices.post(host, alert(now).copy(at = now))
            draw("notice-${show.name.lowercase()}", shown!!)
            (shown!!.getLargeIcon().loadDrawable(app) as android.graphics.drawable.BitmapDrawable).bitmap
        }
        for (one in seen) {
            assertEquals("round", 0, Color.alpha(one.getPixel(1, 1)))
            assertTrue("in color", (0 until one.width step 3).any { x -> (0 until one.height step 3).any { y -> FloatArray(3).let { Color.colorToHSV(one.getPixel(x, y), it); it[1] > 0.15f && it[2] > 0.4f } } })
        }
        assertFalse(seen[0].sameAs(seen[1]) || seen[1].sameAs(seen[2]) || seen[0].sameAs(seen[2]))
        graph.prefs[TilePrefs.show] = TileShow.SignProgress
    }
}

/** When something may be loaded that nobody asked for. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AlertMeansTest {
    @Test
    @Suppress("DEPRECATION")
    fun `not on mobile data, not while saving, not with a low battery`() {
        val app = RuntimeEnvironment.getApplication()
        val network = app.getSystemService(ConnectivityManager::class.java)
        fun net(type: Int) = shadowOf(network).setActiveNetworkInfo(org.robolectric.shadows.ShadowNetworkInfo.newInstance(android.net.NetworkInfo.DetailedState.CONNECTED, type, 0, true, android.net.NetworkInfo.State.CONNECTED))
        fun battery(low: Boolean, plugged: Int = 0) = app.sendStickyBroadcast(Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_BATTERY_LOW, low).putExtra(BatteryManager.EXTRA_PLUGGED, plugged))
        net(ConnectivityManager.TYPE_WIFI); battery(low = false)
        assertTrue(mayLoadUnasked(app))
        net(ConnectivityManager.TYPE_MOBILE); assertFalse("mobile data", mayLoadUnasked(app))
        net(ConnectivityManager.TYPE_WIFI)
        shadowOf(app.getSystemService(Context.POWER_SERVICE) as PowerManager).setIsPowerSaveMode(true); assertFalse("power is saved", mayLoadUnasked(app))
        shadowOf(app.getSystemService(Context.POWER_SERVICE) as PowerManager).setIsPowerSaveMode(false)
        battery(low = true); assertFalse("the battery is low", mayLoadUnasked(app))
        battery(low = true, plugged = BatteryManager.BATTERY_PLUGGED_AC); assertTrue("it is being charged", mayLoadUnasked(app))
        battery(low = false)
        shadowOf(network).setRestrictBackgroundStatus(ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED); assertFalse("data is saved", mayLoadUnasked(app))
    }
}
