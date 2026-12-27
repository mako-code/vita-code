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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What asking one way brought: a delay in milliseconds, or null when nothing came back. */
class Delay(val ms: Int?)

/**
 * The real delay of every way to a computer, by the id of its route, asked again while the page is in front. The
 * way in use is asked often, the others now and then. The middle of the last three answers counts, so that one
 * slow packet doesn't make the line stumble.
 */
@Composable
fun rememberDelays(connection: EnvironmentConnection, routes: List<String>, used: String?): Map<String, Delay> {
    val delays = remember(connection) { mutableStateMapOf<String, Delay>() }
    val last = remember(connection) { HashMap<String, List<Int>>() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(connection, routes, used, lifecycle) {
        delays.keys.retainAll(routes.toSet())
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            for (route in connection.saved.routes) launch {
                while (true) {
                    val ms = connection.delayOver(route)
                    if (ms == null) last.remove(route.id) else last[route.id] = (last[route.id].orEmpty() + ms).takeLast(3)
                    delays[route.id] = Delay(last[route.id]?.sorted()?.let { it[it.size / 2] })
                    delay(if (route.id == used) 2_500 else 12_000)
                }
            }
        }
    }
    return delays
}

fun milliseconds(ms: Int): String = measured(MeasureFormat.FormatWidth.SHORT, listOf(MeasureUnit.MILLISECOND to ms.toLong()))
