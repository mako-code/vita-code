package dev.mako.vita.code.benchmark

import android.graphics.Rect
import android.os.SystemClock
import android.os.Trace
import android.view.InputDevice
import android.view.MotionEvent
import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMacrobenchmarkApi
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.MemoryUsageMetric
import androidx.benchmark.macro.Metric
import androidx.benchmark.macro.PowerCategory
import androidx.benchmark.macro.PowerCategoryDisplayLevel
import androidx.benchmark.macro.PowerMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.util.regex.Pattern
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Frame timing against the installed release. Use an English phone layout with default tabs and
 * a paired test server. Put a long, finished conversation at the top of a list that can scroll.
 * The instrumentation argument threadTitle selects it independently of the project and computer.
 */
@RunWith(AndroidJUnit4::class)
class FrameTiming {
    @get:Rule val rule = MacrobenchmarkRule()

    private val arguments = InstrumentationRegistry.getArguments()
    // Trial is minified like the release and keeps disposable benchmark pairings in its own sandbox.
    private val app = when (arguments.getString("vitaVariant", "release")) {
        "release" -> "dev.mako.vita.code"
        "trial" -> "dev.mako.vita.code.trial"
        else -> error("vitaVariant must be release or trial")
    }
    private val threadTitle = arguments.getString("threadTitle")
        ?.trim()?.takeIf { it.isNotEmpty() } ?: "A long investigation"
    // Folded rows expose one accessible button. Recent rows also expose their title as text.
    private val threadLabel = Pattern.compile(Pattern.quote(threadTitle) + "(?:, .*)?", Pattern.DOTALL)

    // Keep the historical workload by default. A long run can use slower drags with
    // less time at rest, without changing how we collect or count frames.
    private val scrolls = count("scrolls", 6, 1..120)
    private val swipeSteps = count("swipeSteps", 12, 1..160)
    private val touchHz = count("touchHz", 0, 0..240).also { require(it == 0 || it >= 30) { "touchHz must be 0 or 30–240" } }
    private val pauseMs = count("pauseMs", 700, 0..3_000).toLong()
    private val runs = count("runs", 4, 1..20)

    private fun count(name: String, default: Int, limits: IntRange): Int {
        val raw = arguments.getString(name) ?: return default
        return requireNotNull(raw.toIntOrNull()?.takeIf { it in limits }) { "$name must be in $limits" }
    }

    // A decorative animation can continue while every control is ready.
    @Before fun neverWaitForStillness() { Configurator.getInstance().waitForIdleTimeout = 0 }

    /** The first interaction after installing over an existing trial pairing.
     * The update case leaves ART and both caches as the installer left them. AndroidX's
     * COLD preset deliberately drops shader and kernel caches for a separate experiment. */
    @OptIn(ExperimentalMetricApi::class, ExperimentalMacrobenchmarkApi::class)
    @Test fun firstUse() {
        assumeTrue("First-use measurements require the isolated trial", app.endsWith(".trial"))
        val compilation = when (arguments.getString("vitaCompilation", "installed")) {
            "installed" -> CompilationMode.Ignore()
            "none" -> CompilationMode.None()
            "profile" -> CompilationMode.Partial(BaselineProfileMode.Require, warmupIterations = 0)
            "full" -> CompilationMode.Full()
            else -> error("vitaCompilation must be installed, none, profile or full")
        }
        val samples = count("runs", 1, 1..20)
        val homeDelay = count("vitaHomeDelayMs", 0, 0..10_000).toLong()
        val resetLatest = arguments.getString("vitaResetLatest", "false").toBooleanStrict()
        val start = arguments.getString("vitaStart", "cold")
        val reopen = start == "reopen"
        val mode = when (start) {
            "reopen" -> null
            "update" -> {
                require(samples == 1 && compilation is CompilationMode.Ignore) {
                    "Run one update measurement per installation with vitaCompilation installed"
                }
                null
            }
            "cold" -> StartupMode.COLD
            "warm" -> StartupMode.WARM
            else -> error("vitaStart must be update, cold, warm or reopen")
        }
        rule.measureRepeated(
            packageName = app,
            metrics = metrics() + buildList {
                if (!reopen) add(StartupTimingMetric())
                add(TraceSectionMetric("vitaOpenThread", TraceSectionMetric.Mode.First, "openThread", false))
            },
            compilationMode = compilation,
            startupMode = mode,
            iterations = samples,
            setupBlock = {
                pressHome()
                // An update receiver may already have started the process.
                if (start == "update") killProcess()
                if (reopen) {
                    // A chat in the same activity can already have its last rendered feed.
                    startActivityAndWait()
                    waitForHome()
                    openThread()
                    waitFor(By.pkg(app).scrollable(true), "the conversation")
                    Thread.sleep(800)
                    device.pressBack()
                    waitForHome()
                }
            },
        ) {
            if (!reopen) {
                startActivityAndWait()
                waitForHome()
            }
            if (homeDelay > 0) Thread.sleep(homeDelay)
            val row = threadRow()
            phase("vitaOpenThread") {
                row.click()
                waitFor(By.pkg(app).desc("Back"), "the thread header")
                waitFor(By.pkg(app).scrollable(true), "the conversation")
            }
            Thread.sleep(800)
            phase("vitaFirstScroll") { scroll(up = true) }
            // A warm start can restore the top activity. Leave the same Home screen for
            // the next sample. Keep this reset outside the thread and gesture markers.
            phase("vitaResetHome") {
                // A saved reading position changes which rows the next launch must build.
                // For a latest-reply run, reset it after the drags, outside both measured phases.
                if (resetLatest) {
                    val jump = By.pkg(app).desc("Jump to latest")
                    device.findObject(jump)?.let {
                        it.click()
                        check(device.wait(Until.gone(jump), 5_000)) { "Conversation did not return to the latest reply" }
                    }
                }
                device.pressBack()
                waitForHome()
            }
        }
    }

    private inline fun phase(name: String, action: () -> Unit) {
        Trace.beginSection(name)
        try { action() } finally { Trace.endSection() }
    }

    @Test fun scrollThreads() = measure({
        waitFor(By.pkg(app).scrollable(true), "a scrollable thread list")
    }) { scroll() }

    @Test fun scrollConversation() = measure({
        openThread()
        waitFor(By.pkg(app).scrollable(true), "a scrollable conversation")
        Thread.sleep(800)
    }) { scroll(up = true) }

    @Test fun openAndCloseThread() = measure {
        repeat(3) {
            openThread()
            Thread.sleep(500)
            device.pressBack()
            waitFor(dock("Home"), "the Home menu after closing the conversation")
            Thread.sleep(500)
        }
    }

    @Test fun switchTabs() = measure {
        var current = "Home"
        for (next in listOf("Pull requests", "Issues", "Usage", "Settings", "Home")) {
            waitFor(dock(current), "the $current menu").click()
            // The tab choices animate out from the button before they can receive a tap.
            Thread.sleep(450)
            val option = By.pkg(app).desc(next).clickable(true)
            waitFor(option, "the $next tab from $current").click()
            waitFor(dock(next), "the $next menu")
            Thread.sleep(450)
            current = next
        }
    }

    private fun dock(name: String) = By.pkg(app).clazz("android.widget.Button").desc(name)

    private fun MacrobenchmarkScope.waitFor(selector: BySelector, what: String): UiObject2 =
        checkNotNull(device.wait(Until.findObject(selector), 5_000)) {
            "Could not find $what. Use an English phone layout and check the benchmark fixtures."
        }

    // A warm launch can expose the dock to accessibility before its window finishes moving.
    // Wait only in setup. Each measured gesture still gets exactly one attempt.
    private fun MacrobenchmarkScope.waitForHome() {
        val selector = dock("Home").clickable(true).enabled(true)
        val deadline = SystemClock.uptimeMillis() + 5_000
        var last: Rect? = null
        var since = 0L
        while (SystemClock.uptimeMillis() < deadline) {
            val bounds = try {
                device.findObject(selector)?.visibleBounds
            } catch (_: StaleObjectException) {
                null // The starting window was replaced.
            }
            val now = SystemClock.uptimeMillis()
            if (bounds != last) {
                last = bounds
                since = now
            } else if (bounds != null && !bounds.isEmpty && now - since >= 300) {
                return
            }
            Thread.sleep(50)
        }
        error("The Home button did not settle. Check the phone layout, animation scale and benchmark fixtures.")
    }

    private fun MacrobenchmarkScope.threadRow(): UiObject2 {
        val button = By.pkg(app).clazz("android.widget.Button").desc(threadLabel)
        val titled = By.pkg(app).clickable(true).hasDescendant(By.text(threadTitle))
        val until = SystemClock.uptimeMillis() + 5_000
        do {
            device.findObject(button)?.let { return it }
            device.findObject(titled)?.let { return it }
            Thread.sleep(50)
        } while (SystemClock.uptimeMillis() < until)
        error("Could not find a visible thread named “$threadTitle”. Check the benchmark fixtures.")
    }

    private fun MacrobenchmarkScope.openThread() {
        threadRow().click()
        waitFor(By.pkg(app).desc("Back"), "the thread header")
    }

    private fun MacrobenchmarkScope.scroll(up: Boolean = false) {
        val x = device.displayWidth / 2
        val low = device.displayHeight * 7 / 10
        val high = device.displayHeight * 3 / 10
        repeat(scrolls) { turn ->
            val towardsEnd = (turn % 2 == 0) != up
            val start = if (towardsEnd) low else high
            val end = if (towardsEnd) high else low
            phase("vitaDrag") {
                if (touchHz != 0) pacedSwipe(x, start, end)
                else check(device.swipe(x, start, x, end, swipeSteps)) { "Scroll gesture ${turn + 1} was not delivered" }
            }
            Thread.sleep(pauseMs)
        }
    }

    /**
     * UiDevice.swipe can deliver only one MOVE every 16 ms, even on a 120 Hz screen.
     * Schedule from one origin, so the cost of submitting an event never accumulates.
     * Perfetto's dispatchInputEvent timestamps show the actual cadence for each run.
     */
    private fun pacedSwipe(x: Int, from: Int, to: Int) {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val down = SystemClock.uptimeMillis()
        fun deliver(action: Int, y: Float, sync: Boolean = false) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x.toFloat(), y, 0)
            try {
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                check(automation.injectInputEvent(event, sync)) { "Could not deliver touch event $action" }
            } finally {
                event.recycle()
            }
        }
        deliver(MotionEvent.ACTION_DOWN, from.toFloat())
        for (step in 1 until swipeSteps) {
            val left = down + (step * 1000L + touchHz / 2) / touchHz - SystemClock.uptimeMillis()
            if (left > 0) SystemClock.sleep(left)
            deliver(MotionEvent.ACTION_MOVE, from + (to - from) * step.toFloat() / swipeSteps)
        }
        val left = down + (swipeSteps * 1000L + touchHz / 2) / touchHz - SystemClock.uptimeMillis()
        if (left > 0) SystemClock.sleep(left)
        deliver(MotionEvent.ACTION_UP, to.toFloat(), sync = true)
    }

    @OptIn(ExperimentalMetricApi::class)
    private fun metrics(): List<Metric> = buildList {
        add(FrameTimingMetric())
        if (arguments.getString("vitaMemory", "false").toBooleanStrict()) {
            add(MemoryUsageMetric(MemoryUsageMetric.Mode.Max))
        }
        // A short trace may not have two samples on every rail. Collect power separately
        // on long runs. The counters cover the whole phone.
        if (arguments.getString("vitaEnergy", "false").toBooleanStrict()) {
            check(PowerMetric.deviceSupportsHighPrecisionTracking()) { "Power rails unavailable on this device" }
            val categories = PowerCategory.entries.associateWith { PowerCategoryDisplayLevel.TOTAL }
            add(PowerMetric(PowerMetric.Energy(categories)))
        }
    }

    private fun measure(prepare: MacrobenchmarkScope.() -> Unit = {}, block: MacrobenchmarkScope.() -> Unit) =
        rule.measureRepeated(
            packageName = app,
            metrics = metrics(),
            compilationMode = CompilationMode.Full(),
            startupMode = StartupMode.WARM,
            iterations = runs,
            setupBlock = {
                pressHome()
                startActivityAndWait()
                // Warm startup can restore the conversation or the tab from an earlier iteration.
                for (step in 1..3) {
                    if (device.wait(Until.hasObject(dock("Home")), 700)) break
                    device.pressBack()
                }
                waitForHome()
                prepare()
            },
            measureBlock = block,
        )
}
