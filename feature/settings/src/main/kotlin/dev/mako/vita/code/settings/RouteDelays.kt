package dev.mako.vita.code.settings

import android.icu.text.MeasureFormat
import android.icu.util.MeasureUnit
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.ui.LocalTabShown
import dev.mako.vita.code.ui.motion.uncovered
import dev.mako.vita.protocol.SavedRoute
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * The real delay of every way to a computer, by the id of its route, asked again while the page is in front. The
 * way in use is asked often, the others now and then. The middle of the last three answers counts, so that one
 * slow packet doesn't make the line stumble. A present key with a null value means no response.
 */
@Composable
internal fun rememberDelays(connection: EnvironmentConnection, routes: List<SavedRoute>, used: String?): Map<String, Int?> {
    // A changed address can keep its route id. Never show the old address's time for the new one.
    val addresses = remember(routes) { routes.map { it.id to it.address } }
    val delays = remember(connection, addresses) { mutableStateMapOf<String, Int?>() }
    val last = remember(connection, addresses) { HashMap<String, List<Int>>() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val visible = LocalTabShown.current && uncovered()
    LaunchedEffect(connection, addresses, used, lifecycle, visible) {
        if (!visible) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            for (route in routes) launch {
                while (true) {
                    val ms = connection.delayOver(route)
                    ensureActive()
                    if (ms == null) last.remove(route.id) else last[route.id] = (last[route.id].orEmpty() + ms).takeLast(3)
                    delays[route.id] = last[route.id]?.sorted()?.let { it[it.size / 2] }
                    delay(if (route.id == used) 2_500 else 12_000)
                }
            }
        }
    }
    return delays
}

fun milliseconds(ms: Int): String = measured(MeasureFormat.FormatWidth.SHORT, listOf(MeasureUnit.MILLISECOND to ms.toLong()))
