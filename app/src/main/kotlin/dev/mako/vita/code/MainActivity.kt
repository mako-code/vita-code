package dev.mako.vita.code

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.drawable.ColorDrawable
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.Menu
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.window.SplashScreenView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.lifecycle.lifecycleScope
import dev.mako.vita.code.data.CrashLog
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.openLink
import dev.mako.vita.code.home.warmHome
import dev.mako.vita.code.links.Incoming
import dev.mako.vita.code.links.takeIncoming
import dev.mako.vita.code.ui.App
import dev.mako.vita.code.ui.Keys
import dev.mako.vita.code.ui.keepWindowFocus
import dev.mako.vita.code.ui.motion.Beat
import dev.mako.vita.code.ui.motion.Below
import dev.mako.vita.code.ui.motion.LocalBelow
import dev.mako.vita.code.ui.motion.PageTrail
import dev.mako.vita.code.ui.opening.LocalOpening
import dev.mako.vita.code.ui.opening.LocalWaits
import dev.mako.vita.code.ui.opening.Opening
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.code.ui.theme.WavePrefs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val links = object : UriHandler {
        override fun openUri(uri: String) = openLink(uri)
    }

    private val incoming = mutableStateOf<Incoming?>(null)
    private var below: Below? = null

    /** Null where Android lets its splash screen go by itself. */
    internal var splash: SplashLeaves? = null
        private set

    /** Null where nothing unfolds: only a cold start has it, and no phone that saves power or shows no animations. */
    internal var opening: Opening? = null
        private set

    override fun attachBaseContext(base: Context) = super.attachBaseContext(Language.wrap(base, base.vita.graph.prefs[DevicePrefs.language]))

    override fun onCreate(savedInstanceState: Bundle?) {
        // What another version of the app has kept may name things this one does not know, and can't be read then.
        val kept = savedInstanceState?.takeIf { runCatching { it.getInt(KeptBy) }.getOrNull() == BuildConfig.VERSION_CODE }
        enableEdgeToEdge()
        super.onCreate(kept)
        turnWithRoom()
        Language.onChange = { runOnUiThread(::recreate) }
        val below = Below.of(this).also { below = it }
        below?.onRest = ::rest
        CrashLog.reopen = reopen
        preferFastestDisplayMode()
        if (savedInstanceState == null) incoming.value = intent.takeIncoming()
        val startOver = startsOver
        startsOver = false
        if (savedInstanceState != null) PageTrail.say("come back: ${if (shown) "the screen was made anew" else "the app had ended, ${ended()}"}${if (kept == null) ", with what another version had kept" else ""}")
        Beat.of.most = runCatching { display }.getOrNull()?.let { it.supportedModes.filter { mode -> mode.physicalWidth == it.mode.physicalWidth }.maxOfOrNull { mode -> mode.refreshRate } } ?: 0f
        lifecycleScope.launch { vita.graph.prefs.flow(WavePrefs.rate).collect { seeRate() } }
        if (opens(savedInstanceState)) opening = Opening().also { lifecycleScope.launch(Dispatchers.Default) { it.prepare() } }
        if (savedInstanceState == null) splash = SplashLeaves(::markOn, { opening?.pass() }, ::unfolds).also { leaves -> splashScreen.setOnExitAnimationListener { leaves.over(it, it::remove) } }
        shown = true
        // Home is put together off the main thread, so that can begin before there is a page to ask for it.
        lifecycleScope.launch(Dispatchers.Default) { warmHome(vita.graph) }
        keepWindowFocus()
        setContent {
            VitaTheme(vita.graph.prefs) {
                CompositionLocalProvider(LocalUriHandler provides links, LocalBelow provides below, LocalOpening provides opening, LocalWaits provides splash?.waits) {
                    App(vita.graph, vita.watch, incoming.value, startOver, onPage = { reportFullyDrawn(); splash?.page() }) { incoming.value = null }
                }
            }
        }
        lifecycleScope.launch(Dispatchers.IO) { vita.graph.prefs.flow(AppearancePrefs.mode).collect(::dressSplash) }
    }

    /** Why Android says the app ended last. */
    private fun ended(): String = runCatching { getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 1).firstOrNull() }.getOrNull()?.let { "reason ${it.reason}, status ${it.status}" } ?: "reason unknown"

    /** The first time since the app runs that somebody opens it, from its icon, a notification or a link. A screen that is made anew, or comes back after the app has ended or failed, brings its pages with it and opens nothing. */
    private fun opens(kept: Bundle?) = !shown && kept == null && !getSystemService(PowerManager::class.java).isPowerSaveMode &&
        Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f

    /** From the mark that the splash screen shows. Without one on it, as on an older phone after a notification, there is nothing to go on from. */
    private fun markOn(splash: View): View? = (splash as? SplashScreenView)?.iconView ?: splash.findViewWithTag(Mark)

    private fun unfolds(splash: View, lifts: (Float) -> Unit): Boolean {
        val icon = markOn(splash) ?: return false
        if (icon.width == 0) return false
        val at = IntArray(2).also(icon::getLocationInWindow)
        val ground = (splash.background as? ColorDrawable)?.color ?: return false
        return opening?.begin(Offset(at[0] + icon.width / 2f, at[1] + icon.height / 2f), Color(ground), lifts) == true
    }

    /** Android shows the splash screen before the app runs, and knows only its own light and dark. So it is told now what the next one is to be. */
    private fun dressSplash(mode: ThemeMode) = splashScreen.setSplashScreenTheme(
        when (mode) {
            ThemeMode.System -> Resources.ID_NULL
            ThemeMode.Light -> R.style.Theme_Vita_Light
            ThemeMode.Dark -> R.style.Theme_Vita_Dark
        },
    )

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KeptBy, BuildConfig.VERSION_CODE)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.takeIncoming()?.let { incoming.value = it }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        touched()
        return Keys.handle(event) || super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        touched()
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        touched()
        return super.dispatchGenericMotionEvent(event)
    }

    private fun touched() {
        Beat.of.touch()
        below?.touch()
        opening?.touched()
    }

    /** The screen can change its pace at any time, as when the battery runs low. */
    private val pace = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) = Unit
        override fun onDisplayRemoved(id: Int) = Unit
        override fun onDisplayChanged(id: Int) = seePace()
    }

    private fun seePace() {
        Beat.of.hertz = runCatching { display }.getOrNull()?.refreshRate ?: 0f
    }

    /** Fewer frames while the phone saves power, unless somebody chose how many. */
    private fun seeRate() = Beat.of.choose(vita.graph.prefs[WavePrefs.rate], getSystemService(PowerManager::class.java).isPowerSaveMode)

    private val saver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = seeRate()
    }

    override fun onStart() {
        super.onStart()
        seePace()
        seeRate()
        registerReceiver(saver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), RECEIVER_NOT_EXPORTED)
        getSystemService(DisplayManager::class.java).registerDisplayListener(pace, null)
    }

    // Also covers the Activity Result launchers for documents, the camera and settings.
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        super.startActivityForResult(intent, requestCode, options)
        vita.outside = true
    }

    override fun onResume() {
        super.onResume()
        Beat.of.resume()
        vita.outside = false
        // Whoever comes for something else has not seen the chat that was open last.
        if (incoming.value == null) vita.watch.seen()
    }

    override fun onStop() {
        unregisterReceiver(saver)
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(pace)
        super.onStop()
    }

    override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>, menu: Menu?, deviceId: Int) {
        super.onProvideKeyboardShortcuts(data, menu, deviceId)
        data += Keys.help(resources)
    }

    /**
     * Compose can't go on after a screen failed, so all of them are made anew, and whoever was in a chat is in it again. A page
     * that fails once more soon after would only repeat that, so then the app opens on its lists. If those fail, too, it ends.
     */
    private val reopen: () -> Boolean = {
        val now = SystemClock.elapsedRealtime()
        failures = if (reopenedAt == 0L || now - reopenedAt > 30_000) 1 else failures + 1
        val again = !isFinishing && !isDestroyed && failures <= 2
        if (again) {
            reopenedAt = now
            startsOver = failures == 2
            window.decorView.post(::recreate)
        }
        again
    }

    /** The app itself asks for a new screen, as after another language was chosen or a page that failed. */
    private var asked = false

    override fun recreate() {
        asked = true
        super.recreate()
    }

    override fun onDestroy() {
        if (isChangingConfigurations && !asked) CrashLog.madeAnew(changingConfigurations)
        if (CrashLog.reopen === reopen) CrashLog.reopen = null
        Language.onChange = {}
        below?.end()
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        turnWithRoom()
    }

    /** Phones stay upright. Anything wider turns with the hand, unless rotation is locked. Folding decides anew. */
    private fun turnWithRoom() {
        requestedOrientation =
            if (resources.configuration.smallestScreenWidthDp >= 600) ActivityInfo.SCREEN_ORIENTATION_FULL_USER else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }

    private val fast = Runnable(::preferFastestDisplayMode)

    /**
     * While only the wave moves the screen needs to be no faster than the wave, and saves more by that than the wave costs.
     * The slowest one that shows the wave evenly will do.
     */
    private fun rest(rests: Boolean) {
        window.decorView.removeCallbacks(fast)
        // A touch arrives before the first animation frame. Give the display that extra
        // frame to switch back. A layer removed during layout must wait for layout to end.
        if (!rests) {
            if (window.decorView.isInLayout) window.decorView.postOnAnimation(fast) else preferFastestDisplayMode()
            return
        }
        val current = runCatching { display }.getOrNull() ?: return
        val rate = Beat.shown(Beat.of.most, Beat.of.displayRest)
        if (rate <= 0) return
        val slow = current.supportedModes.filter { it.physicalWidth == current.mode.physicalWidth && it.refreshRate.roundToInt() % rate == 0 }.minByOrNull { it.refreshRate } ?: return
        if (window.attributes.preferredDisplayModeId != slow.modeId) {
            window.attributes = window.attributes.apply { preferredDisplayModeId = slow.modeId }
        }
    }

    /** Some phones hold apps at 60 Hz until they ask for more. */
    private fun preferFastestDisplayMode() {
        val current = runCatching { display }.getOrNull() ?: return
        val best = current.supportedModes
            .filter { it.physicalWidth == current.mode.physicalWidth }
            .maxByOrNull { it.refreshRate } ?: return
        if (window.attributes.preferredDisplayModeId == best.modeId &&
            window.attributes.layoutInDisplayCutoutMode == WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS) return
        window.attributes = window.attributes.apply {
            preferredDisplayModeId = best.modeId
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
    }

    internal companion object {
        private var reopenedAt = 0L

        /** How many screens have failed one soon after the other. */
        private var failures = 0
        private var startsOver = false

        /** There has been a screen since the app runs. */
        var shown = false

        /** As in a new process, for a test that starts another app in this one. */
        fun forget() {
            reopenedAt = 0L
            failures = 0
            startsOver = false
            shown = false
        }

        /** On the mark of what a test lays over the page in place of Android's own splash screen, which only Android can make. */
        const val Mark = "mark"

        /** Which version of the app has kept the state of the screen. */
        private const val KeptBy = "keptBy"
    }
}
