package dev.mako.vita.code.trial

import android.app.ActivityManager
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.code.data.ExampleWorld
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.first.ExampleComputer
import dev.mako.vita.code.links.Incoming
import dev.mako.vita.code.ui.App
import dev.mako.vita.code.ui.keepWindowFocus
import dev.mako.vita.code.ui.motion.Beat
import dev.mako.vita.code.ui.motion.Below
import dev.mako.vita.code.ui.motion.LocalBelow
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.code.vita
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * Shows a [Trial] in the whole app, over the examples and never over what this phone has kept. `vitatrial://first` puts
 * this build back to its first start. An app can take away only its own data, so the released one beside it stays as it is.
 */
class TrialActivity : ComponentActivity() {
    private class Shown(val graph: Graph, val scope: CoroutineScope, trial: Trial) { var incoming: Incoming? by mutableStateOf(Incoming.Follow(trial.target)) }

    private var shown by mutableStateOf<Shown?>(null)
    private var below: Below? = null

    /** For tests, which look at what the pet does. */
    internal val graph: Graph? get() = shown?.graph

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        // Whatever was open belonged to examples that are gone.
        super.onCreate(null)
        keepWindowFocus()
        val below = Below.of(this).also { below = it }
        fast()
        show(intent)
        setContent {
            shown?.let { now -> key(now) { VitaTheme(now.graph.prefs) { CompositionLocalProvider(LocalBelow provides below) { App(now.graph, vita.watch, now.incoming) { now.incoming = null } } } } }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        show(intent)
    }

    private fun show(intent: Intent) {
        val address = intent.data ?: return finish()
        if (address.host == "first") {
            getSystemService(ActivityManager::class.java).clearApplicationUserData()
            return
        }
        val trial = Trial.of(address) ?: return finish().also { Log.w("Vita", "No such trial: $address") }
        shown?.scope?.cancel()
        ExampleWorld.clear(this)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val graph = Graph.examples(vita.graph, scope, ExampleComputer(resources, scope).world)
        trial.prepare(graph)
        shown = Shown(graph, scope, trial)
    }

    /** As the app itself does, or the film of it would show another pace. */
    private fun fast() {
        val display = runCatching { display }.getOrNull() ?: return
        val best = display.supportedModes.filter { it.physicalWidth == display.mode.physicalWidth }.maxByOrNull { it.refreshRate } ?: return
        Beat.of.most = best.refreshRate
        Beat.of.hertz = best.refreshRate
        window.attributes = window.attributes.apply {
            preferredDisplayModeId = best.modeId
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        Beat.of.touch()
        below?.touch()
        return super.dispatchTouchEvent(event)
    }

    override fun onDestroy() {
        shown?.scope?.cancel()
        below?.end()
        super.onDestroy()
    }
}
