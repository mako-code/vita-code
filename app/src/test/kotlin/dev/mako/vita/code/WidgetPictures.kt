package dev.mako.vita.code

import android.appwidget.AppWidgetHostView
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import dev.mako.vita.code.connect.ActivityCard
import dev.mako.vita.code.connect.ActivityRow
import dev.mako.vita.code.connect.Phase
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.settings.UsageBrief
import dev.mako.vita.code.ui.motion.waveEnergy
import dev.mako.vita.code.ui.motion.waveStill
import dev.mako.vita.code.ui.sign.exampleWindow
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WavePrefs
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.WaveSettings
import dev.mako.vita.code.widget.AgentLine
import dev.mako.vita.code.widget.Agents
import dev.mako.vita.code.widget.AgentsNow
import dev.mako.vita.code.widget.AgentsPlan
import dev.mako.vita.code.widget.FramePlan
import dev.mako.vita.code.widget.Sign
import dev.mako.vita.code.widget.Stills
import dev.mako.vita.code.widget.Usage
import dev.mako.vita.code.widget.UsagePlan
import dev.mako.vita.code.widget.WidgetLook
import dev.mako.vita.code.widget.WidgetTheme
import dev.mako.vita.protocol.LimitNotice
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Both widgets in every state, from the smallest size to a whole page and a tablet. No line may be cut, and no sentence of ours shortened. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class WidgetStates {
    private val app get() = RuntimeEnvironment.getApplication()
    private val now = System.currentTimeMillis()
    private val sizes = listOf(
        "1small" to DpSize(150.dp, 100.dp), "2wide" to DpSize(340.dp, 120.dp), "3middle" to DpSize(213.dp, 230.dp),
        "4large" to DpSize(364.dp, 397.dp), "5page" to DpSize(364.dp, 760.dp), "6tablet" to DpSize(820.dp, 460.dp),
    )

    private class Task(val title: String, val project: String, val phase: Phase, val minutes: Int, val says: String?, val set: WaveSet)

    private val tasks = listOf(
        Task("Write tests for refunds", "Shop", Phase.Running, 12, "The first six pass. Now the partial refunds.", WaveSet.Coral),
        Task("Move payments to the new API", "Shop", Phase.Running, 74, "I found two more callers and move them over as well.", WaveSet.Lagoon),
        Task("Upgrade the image pipeline", "Studio", Phase.Running, 3, null, WaveSet.Aurora),
        Task("Fix the race between saving a draft and sending it", "Notes", Phase.Approval, 5, "The fix is ready. May I run the whole suite?", WaveSet.Dusk),
        Task("New start page", "Website", Phase.Failed, 9, "The build stopped at a missing font.", WaveSet.Gold),
        Task("Translate the settings", "Notes", Phase.Running, 41, null, WaveSet.Fern),
        Task("Describe the release", "Website", Phase.Completed, 8, "The notes are written, with a picture for each change.", WaveSet.Rose),
        Task("Clean up old branches", "Studio", Phase.Starting, 0, null, WaveSet.Tide),
    )

    private fun line(task: Task, dark: Boolean): AgentLine {
        val sign = exampleWindow(app, task.set, task.title.length, (Sign.Size * app.resources.displayMetrics.density).toInt(), dark)
        return AgentLine(ActivityRow("e", task.title, task.title, task.project, task.phase, now - task.minutes * 60_500L), task.says, Sign(sign, sign))
    }

    private fun busy(dark: Boolean, vararg which: Int) = which.map { line(tasks[it], dark) }.let { lines ->
        AgentsNow.Busy(ActivityCard(lines.map { it.row }, active = lines.count { !it.row.phase.finished }, attention = lines.count { it.row.phase.needsUser }), lines, done(dark))
    }

    private fun done(dark: Boolean) = listOf(6, 5, 7).map { line(tasks[it], dark) }.mapIndexed { index, it -> AgentLine(it.row.copy(phase = Phase.Completed, since = now - (index + 1) * 47 * 60_000L), it.says, it.sign) }

    private fun agents(dark: Boolean): Map<String, AgentsNow> = mapOf(
        "working" to busy(dark, 0, 1, 2), "waiting" to busy(dark, 0, 1, 3), "failed" to busy(dark, 0, 1, 4), "eight" to busy(dark, 0, 1, 2, 3, 4, 5, 6, 7),
        "one" to busy(dark, 1), "oneasks" to busy(dark, 3), "quiet" to AgentsNow.Quiet(listOf(6, 4, 0, 2).map { line(tasks[it], dark) }.map { AgentLine(it.row.copy(phase = if (it.row.phase == Phase.Failed) Phase.Failed else Phase.Completed), it.says, it.sign) }),
        "quietnew" to AgentsNow.Quiet(), "offline" to AgentsNow.Away, "nobody" to AgentsNow.Nobody,
    )

    private val hour = 3_600_000L
    private fun week(left: Int, days: Double, empty: Double? = null, label: String = "Weekly") = UsageBrief.Limit("weekly", label, left, now + (days * 24 * hour).toLong(), 10_080, empty?.let { now + (it * hour).toLong() })
    private fun session(left: Int, hours: Double, empty: Double? = null) = UsageBrief.Limit("session", "Session", left, now + (hours * hour).toLong(), 300, empty?.let { now + (it * hour).toLong() })
    private fun account(name: String, vararg limits: UsageBrief.Limit, age: Int = 2) = UsageBrief.Account(name, now - age * 60_000L, limits.toList())

    private val usages: Map<String, UsageBrief?> = mapOf(
        "room" to UsageBrief(listOf(account("Claude", week(46, 3.0), session(71, 2.5)), account("Codex", week(82, 5.0), session(90, 4.0)))),
        "early" to UsageBrief(listOf(account("Claude · work", week(13, 3.0, empty = 30.0), session(64, 2.5)), account("Claude · home", week(69, 4.0)), account("Codex", week(82, 5.0), age = 51))),
        "low" to UsageBrief(listOf(account("Codex", session(8, 1.5), week(55, 5.0)))),
        "empty" to UsageBrief(listOf(account("Claude", session(0, 1.2), week(55, 5.0), week(80, 5.0, label = "Opus weekly")))),
        "silent" to UsageBrief(listOf(account("Claude", week(46, 3.0))), listOf(UsageBrief.Silent("Codex", LimitNotice.Reason.Unread), UsageBrief.Silent("Antigravity", LimitNotice.Reason.NoLimits))),
        "seven" to UsageBrief(List(7) { account(listOf("Claude · work", "Claude · home", "Codex", "Antigravity", "OpenCode", "Pi", "Muse Code")[it], week(20 + it * 11, 1.0 + it), session(90 - it * 6, 1.0 + it * 0.5)) }),
        "old" to UsageBrief(listOf(account("Claude", week(46, 3.0), age = 1_500), account("Codex", week(82, 5.0), age = 1_490))),
        "none" to UsageBrief(emptyList(), listOf(UsageBrief.Silent("Codex", LimitNotice.Reason.NoLimits))),
        "nothing" to null,
    )

    private val activity by lazy {
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    }

    private fun show(name: String, size: DpSize, view: (ViewGroup) -> View): View {
        val density = activity.resources.displayMetrics.density
        val width = (size.width.value * density).toInt()
        val height = (size.height.value * density).toInt()
        val host = AppWidgetHostView(activity)
        activity.setContentView(FrameLayout(activity).apply { addView(host, ViewGroup.LayoutParams(width, height)) })
        host.addView(view(host))
        shadowOf(Looper.getMainLooper()).idle()
        // The window of the test is as small as a phone.
        host.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        host.layout(0, 0, width, height)
        System.getenv("VITA_PICTURES")?.let { folder ->
            File(folder).mkdirs()
            val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { host.draw(Canvas(it)) }
            File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
        }
        return host
    }

    @OptIn(ExperimentalGlanceRemoteViewsApi::class)
    private fun widget(name: String, size: DpSize, look: WidgetLook, stills: Stills, ours: Boolean, content: @Composable () -> Unit) {
        val views = runBlocking { GlanceRemoteViews().compose(activity, size) { WidgetTheme(look, stills, content) } }.remoteViews
        val lines = texts(show(name, size) { views.apply(activity, it) })
        val height = (size.height.value * activity.resources.displayMetrics.density).toInt()
        // A line that starts above the widget or ends below it is cut through.
        assertEquals("$name shows whole lines", emptyList<Any>(), lines.filter { (view, top) -> view.text.isNotBlank() && (top < 0 || top + view.height > height || (view.layout?.height ?: 0) > view.height) }.map { it.first.text.toString() })
        val headline = lines.first().first
        if (ours) assertEquals("$name says all of \"${headline.text}\"", 0, headline.layout.let { it.getEllipsisCount(it.lineCount - 1) })
    }

    private fun texts(view: View, above: Int = 0): List<Pair<TextView, Int>> {
        val top = above + view.top
        return when (view) {
            is TextView -> listOf(view to top)
            is ViewGroup -> (0 until view.childCount).flatMap { texts(view.getChildAt(it), top) }
            else -> emptyList()
        }
    }

    private fun look(mode: ThemeMode, set: WaveSet): WidgetLook {
        val prefs = Prefs(File.createTempFile("widget", ".json"), CoroutineScope(Dispatchers.Unconfined))
        Language.start(activity, prefs)
        prefs[AppearancePrefs.mode] = mode
        prefs[WavePrefs.waves] = WaveSettings(WaveChoice(set))
        return WidgetLook.of(activity, prefs)
    }

    @OptIn(ExperimentalGlanceRemoteViewsApi::class)
    protected fun smallAgentLinks(mode: ThemeMode, suffix: String) {
        val look = look(mode, WaveSet.Mako)
        val dark = look.day.colors.dark
        val size = DpSize(280.dp, 120.dp)
        for ((name, state) in listOf("single" to busy(dark, 0), "several" to busy(dark, 0, 3))) {
            val plan = AgentsPlan.of(activity, state, size, activity.resources)
            assertEquals("vitacode://home", plan.frame.link)
            val views = runBlocking {
                GlanceRemoteViews().compose(activity, size) { WidgetTheme(look, Stills(now = true)) { Agents(state, runs = false) } }
            }.remoteViews
            val widget = show("widget-$name-$suffix", size) { views.apply(activity, it) }
            val lines = texts(widget).map { it.first }
            val lead = state.lines.first().row
            fun target(line: TextView): String? {
                val hit = generateSequence<View>(line) { it.parent as? View }.first { it.hasOnClickListeners() }
                assertTrue(hit.performClick())
                shadowOf(Looper.getMainLooper()).idle()
                return shadowOf(app).nextStartedActivity?.dataString
            }
            val title = lines.first { it.text.toString() == lead.title }
            assertEquals(dev.mako.vita.code.links.threadLink(lead.environmentId, lead.threadId), target(title))
            assertEquals("vitacode://home", target(lines.first { it !== title }))
        }
    }

    protected fun allAgents(suffix: String, mode: ThemeMode, set: WaveSet = WaveSet.Mako) {
        val look = look(mode, set)
        val stills = Stills(now = true)
        for ((state, now) in agents(look.day.colors.dark)) for ((name, size) in sizes) {
            widget("agents-$state-$name$suffix", size, look, stills, ours = !state.startsWith("one")) { Agents(now) }
        }
    }

    protected fun allUsage(suffix: String, mode: ThemeMode, set: WaveSet = WaveSet.Mako) {
        val look = look(mode, set)
        val stills = Stills(now = true)
        for ((state, brief) in usages) for ((name, size) in sizes) widget("usage-$state-$name$suffix", size, look, stills, ours = true) { Usage(brief, now) }
    }

    /** Every size a launcher could think of. Below what the widgets ask for only nothing may break. */
    protected fun anySize() {
        val look = look(ThemeMode.Dark, WaveSet.Mako)
        val text = activity.resources
        val places = (0..900 step 45).flatMap { width -> (0..900 step 30).map { DpSize(width.dp, it.dp) } }
        fun fits(name: String, size: DpSize, frame: FramePlan) {
            if (size.width >= 150.dp && size.height >= 100.dp) assertTrue("$name at $size has ${frame.tall} dp of words", frame.tall <= size.height.value - 31f)
        }
        for ((state, now) in agents(look.day.colors.dark)) for (size in places) fits(state, size, AgentsPlan.of(activity, now, size, text).frame)
        // What the headline does not count is not "more" of it.
        val small = AgentsPlan.of(activity, busy(look.day.colors.dark, 0, 1, 2, 6), DpSize(230.dp, 170.dp), text)
        assertEquals("three work, and one has just finished", 3, small.rows.size + small.left)
        for ((state, brief) in usages) for (size in places) fits(state, size, UsagePlan.of(activity, brief, now, false, size, text).frame)
    }

    /** Launcher previews on Android 12–14. The XML already fixes the background, so the
     * full-resolution wave can be encoded directly against it, without an extra alpha plane. */
    private fun waves(suffix: String, look: WidgetLook.Side) {
        val folder = System.getenv("VITA_PICTURES") ?: return
        val background = app.getColor(R.color.widget_ground)
        for (asks in listOf(false, true)) {
            val wave = waveStill(look.wave, look.colors.dark, waveEnergy(3), asks, 720, 420, 2.25f)
            try {
                Canvas(wave).drawColor(background, android.graphics.PorterDuff.Mode.DST_OVER)
                wave.setHasAlpha(false)
                val target = File(folder, "widget_wave${if (asks) "_asks" else ""}$suffix.webp")
                target.parentFile!!.mkdirs()
                target.outputStream().use { check(wave.compress(Bitmap.CompressFormat.WEBP_LOSSY, 96, it)) }
            } finally {
                wave.recycle()
            }
        }
    }

    /** What launchers show of a widget before it is placed, on phones before Android 15. */
    protected fun examples(suffix: String) {
        look(ThemeMode.System, WaveSet.Mako).let { waves(suffix, if (suffix.isEmpty()) it.day else it.night) }
        show("example-agents$suffix", DpSize(230.dp, 170.dp)) { LayoutInflater.from(activity).inflate(R.layout.widget_agents_example, it, false) }
        show("example-usage$suffix", DpSize(320.dp, 240.dp)) { LayoutInflater.from(activity).inflate(R.layout.widget_usage_example, it, false) }
    }
}

// A class each, so that they are drawn side by side.

class WidgetTaskTest : WidgetStates() {
    @Test fun dark() = smallAgentLinks(ThemeMode.Dark, "dark")
    @Test fun light() = smallAgentLinks(ThemeMode.Light, "light")
}

class AgentsWidgetPictures : WidgetStates() {
    @Test fun dark() = allAgents("", ThemeMode.Dark)
    @Test fun light() = allAgents("-light", ThemeMode.Light, WaveSet.Dusk)
}

class AgentsWidgetWordsPictures : WidgetStates() {
    @Test @Config(qualifiers = "de-w411dp-h891dp-xhdpi") fun german() = allAgents("-de", ThemeMode.Dark, WaveSet.Aurora)

    @Test fun large() {
        RuntimeEnvironment.setFontScale(2f)
        allAgents("-200", ThemeMode.Dark)
    }
}

class UsageWidgetPictures : WidgetStates() {
    @Test fun dark() = allUsage("", ThemeMode.Dark)
    @Test fun light() = allUsage("-light", ThemeMode.Light, WaveSet.Dusk)

    @Test fun examples() = examples("")
    @Test @Config(qualifiers = "w411dp-h891dp-night-xhdpi") fun examplesDark() = examples("-dark")
}

class WidgetSizesTest : WidgetStates() {
    @Test fun `words fit at any size`() = anySize()

    @Test fun `large words do, too`() {
        RuntimeEnvironment.setFontScale(2f)
        anySize()
    }
}

class UsageWidgetWordsPictures : WidgetStates() {
    @Test @Config(qualifiers = "de-w411dp-h891dp-xhdpi") fun german() = allUsage("-de", ThemeMode.Dark, WaveSet.Aurora)

    @Test fun large() {
        RuntimeEnvironment.setFontScale(2f)
        allUsage("-200", ThemeMode.Dark)
    }
}
