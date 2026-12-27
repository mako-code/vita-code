package dev.mako.vita.code

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.RemoteViews
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.ExperimentalGlanceApi
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.composeForPreview
import androidx.glance.appwidget.runComposition
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WavePrefs
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.WaveSettings
import dev.mako.vita.code.widget.AgentsWidget
import dev.mako.vita.code.widget.UsageWidget
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What placed widgets show while the app learns something new, put together as the launcher's session does it. */
@OptIn(ExperimentalGlanceApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetFeedTest {
    private class Placed(private val phone: Phone, widget: GlanceAppWidget, size: DpSize = DpSize(320.dp, 300.dp)) {
        private var drawn: RemoteViews? = null

        // Glance only knows widgets a launcher has placed, and there is none here.
        private val id = Class.forName("androidx.glance.appwidget.AppWidgetId").getConstructor(Int::class.java).newInstance(1) as GlanceId

        // Match Glance's SessionWorker. Keep composition and the launcher's view updates on Main,
        // including the frame that arrives when a background render finishes.
        private val session = phone.app.scope.launch(Dispatchers.Main.immediate) {
            widget.runComposition(phone.app, id, sizes = listOf(size)).collect { drawn = it }
        }

        private fun views(): List<View> = drawn?.apply(phone.app, FrameLayout(phone.app))?.let(::all).orEmpty()
        fun says() = views().filterIsInstance<TextView>().joinToString(" | ") { it.text }

        /** The wave is the largest picture there is. */
        fun wave(): Bitmap? = views().filterIsInstance<ImageView>().mapNotNull { (it.drawable as? BitmapDrawable)?.bitmap }.maxByOrNull { it.width * it.height }?.takeIf { it.height > 40 }

        /** What TalkBack reads of the widget as a whole. It says nothing else about words that cannot be touched by themselves. */
        fun spoken() = views().firstNotNullOfOrNull { it.contentDescription }?.toString().orEmpty()

        fun named() = views().mapNotNull { it.contentDescription?.toString() }
        fun gone() = session.cancel()
    }

    private fun limits(codex: Int, claude: Int, codexMinutesAgo: Int): String {
        val now = System.currentTimeMillis()
        fun iso(at: Long) = Instant.ofEpochMilli(at).toString()
        fun one(id: String, name: String, used: Int, minutes: Int) = StandInMac.provider(
            id, id, name, """"usageLimits":{"checkedAt":"${iso(now - minutes * 60_000L)}","windows":[{"id":"seven_day","kind":"weekly","label":"Weekly","usedPercent":$used,"resetsAt":"${iso(now + 3 * 86_400_000L)}","windowDurationMins":10080}]}""",
        )
        return """{"settings":{},"providers":[${one("codex", "Codex", codex, codexMinutesAgo)},${one("claudeAgent", "Claude", claude, 0)}]}"""
    }

    @Test
    fun `the usage widget follows what the app learns`() = StandInMac().use { mac ->
        with(Phone()) {
            mac.config = json(limits(codex = 30, claude = 20, codexMinutesAgo = 50))
            join(mac)
            val widget = Placed(this, UsageWidget())
            until("both accounts: ${widget.says()}") { "70% left" in widget.says() && "80% left" in widget.says() }
            assertTrue(widget.says(), "Codex | 70% left" in widget.says())
            assertEquals("the older account says so itself, and the widget has the time of the newest: ${widget.says()}", 2, widget.says().split("As of").size - 1)
            mac.config = json(limits(codex = 45, claude = 20, codexMinutesAgo = 0))
            until("the new numbers: ${widget.says()}") { "55% left" in widget.says() }
            assertEquals(widget.says(), 1, widget.says().split("As of").size - 1)
            widget.gone()
            end()
        }
    }

    @Test
    fun `TalkBack hears of every account and how old its numbers are`() = StandInMac().use { mac ->
        with(Phone()) {
            mac.config = json(limits(codex = 30, claude = 20, codexMinutesAgo = 50))
            join(mac)
            val widget = Placed(this, UsageWidget())
            until("both accounts: ${widget.says()}") { "70% left" in widget.says() && "80% left" in widget.says() }
            assertTrue(widget.spoken(), "Codex, 70% left" in widget.spoken() && "Claude, 80% left" in widget.spoken())
            assertEquals("of the older account and of all of them: ${widget.spoken()}", 2, widget.spoken().split("As of").size - 1)
            widget.gone()
            end()
        }
    }

    @Test
    fun `TalkBack hears what the only agent waits for`() = StandInMac().use { mac ->
        with(Phone()) {
            mac.asking("a", "q1")
            join(mac)
            val widget = Placed(this, AgentsWidget())
            until("the agent: ${widget.says()}") { "Task a" in widget.says() }
            assertEquals("Task a. Needs approval in Shop", widget.spoken())
            widget.gone()
            end()
        }
    }

    @Test
    fun `TalkBack hears that what stands below those at work is done`() = StandInMac().use { mac ->
        with(Phone()) {
            mac.asking("a", null)
            mac.thread("b", """{"title":"Task b","status":"completed","activityRunStatus":"completed","latestRunCompletedAt":"${Instant.now().minusSeconds(7_200)}","updatedAt":"${Instant.now()}"}""")
            join(mac)
            val widget = Placed(this, AgentsWidget(), DpSize(320.dp, 560.dp))
            until("both: ${widget.says()}") { "Task a" in widget.says() && "Task b" in widget.says() }
            assertEquals("Task a. Working in Shop", widget.spoken())
            assertTrue("${widget.named()}", widget.named().any { it.startsWith("Finished, ") })
            widget.gone()
            end()
        }
    }

    @Test
    fun `the wave is there although nobody drew it before, and changes with the setting`() = StandInMac().use { mac ->
        with(Phone()) {
            join(mac)
            val widget = Placed(this, AgentsWidget())
            until("the wave") { widget.wave() != null }
            fun red() = widget.wave()!!.let { one -> var red = 0L; var green = 0L; for (x in 0 until one.width step 7) for (y in 0 until one.height step 3) one.getPixel(x, y).let { red += (it ushr 24) * (it shr 16 and 255); green += (it ushr 24) * (it shr 8 and 255) }; red > green }
            assertTrue("it is green at first", !red())
            graph.prefs[WavePrefs.waves] = WaveSettings(WaveChoice(WaveSet.Ember))
            until("the other colors") { red() }
            widget.gone()
            end()
        }
    }

    @Test
    fun `the launcher gets an example of both`() = with(Phone()) {
        fun example(widget: GlanceAppWidget): RemoteViews = wait { widget.composeForPreview(app, 1, null) }
        fun words(views: RemoteViews) = all(views.apply(app, FrameLayout(app))).filterIsInstance<TextView>().map { it.text.toString() }
        val agents = words(example(AgentsWidget()))
        assertTrue("$agents", "1 needs you" in agents && "Fix the checkout" in agents)
        val usage = words(example(UsageWidget()))
        assertTrue("$usage", "All accounts have room" in usage)
        assertNotNull(app.getDrawable(R.drawable.widget_wave))
        end()
    }

    private companion object {
        fun all(view: View): List<View> = listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { all(view.getChildAt(it)) } else emptyList()
    }
}
