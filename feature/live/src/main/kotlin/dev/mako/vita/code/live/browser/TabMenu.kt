package dev.mako.vita.code.live.browser

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.sharesLocalhost
import dev.mako.vita.code.live.R
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.NumberDial
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.kit.Mark
import dev.mako.vita.code.ui.kit.Scale
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Ask
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Page
import dev.mako.vita.code.ui.menu.Panel
import dev.mako.vita.protocol.PreviewTab
import dev.mako.vita.protocol.PreviewZoomLevels
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.hostOf
import dev.mako.vita.protocol.loopbackAddress
import java.io.IOException
import java.text.NumberFormat
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Whether the page is shown light or dark. */
private enum class Shade(val wire: String, val label: Int) {
    System("system", R.string.live_appearance_system), Light("light", R.string.live_appearance_light), Dark("dark", R.string.live_appearance_dark)
}

/** A page size to look at a site in. */
private enum class Viewport(val label: Int, val width: Int, val height: Int, val preset: String?) {
    Fit(R.string.live_viewport_fit, 0, 0, null),
    Phone(R.string.live_viewport_phone, 375, 667, "iphone-se"),
    Tablet(R.string.live_viewport_tablet, 768, 1024, "ipad-mini"),
    Desktop(R.string.live_viewport_desktop, 1440, 900, null);

    fun isOf(tab: PreviewTab): Boolean = tab.viewport.let { now ->
        when (this) {
            Fit -> now == null || now._tag == "fill"
            Desktop -> now?._tag == "freeform" && now.width == width && now.height == height
            else -> now?.presetId == preset
        }
    }
}

/** Changes one tab of the computer's browser. They go on after the screen is closed. */
internal class TabActions(val connection: EnvironmentConnection, val navigator: Navigator, val text: Resources, private val scope: CoroutineScope, val threadId: String, private val tabId: String) {
    fun change(method: String, failure: Int, build: JsonObjectBuilder.() -> Unit) = scope.launch {
        val payload = buildJsonObject {
            put("threadId", threadId)
            put("tabId", tabId)
            build()
        }
        try {
            connection.call(method, payload)
        } catch (_: IOException) {
            navigator.toast(text.getString(failure))
        } catch (_: RpcException) {
            navigator.toast(text.getString(failure))
        }
    }

    fun adjust(build: JsonObjectBuilder.() -> Unit) = change("preview.adjust", R.string.live_cannot_change_tab, build)
}

/** Everything to do with [tab]. Before there is a picture only what needs none is offered. */
internal fun tabMenu(actions: TabActions, tab: PreviewTab, live: Boolean, canOperate: Boolean, onPaste: (() -> Unit)?, onRelease: (() -> Unit)?, onReload: () -> Unit = {}, onShow: (() -> Unit)? = null): Menu {
    val text = actions.text
    val local = loopbackAddress(tab.url)?.takeIf { actions.connection.sharesLocalhost() }
    val shade = Shade.entries.find { it.wire == tab.colorScheme } ?: Shade.System
    val viewport = Viewport.entries.find { it.isOf(tab) }
    val zoom = tab.zoomFactor ?: 1.0
    return Menu(
        MenuHead(tab.title, hostOf(tab.url).ifEmpty { null }),
        strip = if (!live) emptyList() else listOfNotNull(
            onShow?.let { Act(text.getString(R.string.live_show_agent), icon = Icons.AddToMessage, run = it) },
            onPaste?.let { Act(text.getString(R.string.live_paste), icon = Icons.Paste, run = it) },
            Act(text.getString(R.string.live_hard_reload), icon = Icons.Refresh) { onReload(); actions.adjust { put("hardReload", true) } }.takeIf { canOperate },
            onRelease?.let { Act(text.getString(R.string.live_release_control), icon = Icons.StopControl, run = it) },
        ),
        groups = listOf(
            listOfNotNull(local?.let { Act(text.getString(R.string.live_open_here), hostOf(it), Icons.Phone) { actions.navigator.open(Route.LocalPreview(actions.connection.id, it, actions.threadId)) } }),
            if (!live || !canOperate) emptyList() else listOf(
                Page(text.getString(R.string.live_appearance), text.getString(shade.label), Icons.Theme) {
                    listOf(Shade.entries.map { one -> Act(text.getString(one.label), chosen = one == shade) { actions.adjust { put("colorScheme", one.wire) } } })
                },
                Page(text.getString(R.string.live_viewport), viewport?.let { text.getString(it.label) }, Icons.Viewport) {
                    listOf(Viewport.entries.map { one -> Act(text.getString(one.label), if (one == Viewport.Fit) null else "${one.width} × ${one.height}", chosen = one == viewport) { actions.resize(one) } })
                },
                Panel(text.getString(R.string.live_zoom), percent(zoom), Icons.Zoom) { Zoom(zoom) { actions.adjust { put("zoomFactor", it) } } },
            ),
            if (!live || !canOperate) emptyList() else listOf("cookies" to R.string.live_clear_cookies, "cache" to R.string.live_clear_cache).map { (what, name) ->
                Ask(text.getString(name), text.getString(if (what == "cookies") R.string.live_clear_cookies_question else R.string.live_clear_cache_question), text.getString(R.string.live_clear), danger = false, icon = if (what == "cookies") Icons.Cookies else Icons.Data) { actions.adjust { put("clear", what) } }
            },
            if (!canOperate) emptyList() else listOf(Ask(text.getString(R.string.live_close_tab), text.getString(R.string.live_close_tab_question), text.getString(R.string.live_close), icon = Icons.Close) { actions.change("preview.close", R.string.live_cannot_close_tab) {} }),
        ).filter { it.isNotEmpty() },
    )
}

private fun TabActions.resize(to: Viewport) = change("preview.resize", R.string.live_cannot_change_viewport) {
    putJsonObject("viewport") {
        put("_tag", if (to == Viewport.Fit) "fill" else if (to.preset != null) "preset" else "freeform")
        if (to.preset != null) put("presetId", to.preset)
        if (to != Viewport.Fit) {
            put("width", to.width)
            put("height", to.height)
        }
    }
}

private fun percent(share: Double): String = NumberFormat.getPercentInstance().format(share)

/** The steps a tab can be zoomed to, on a ruler. The page follows once the ruler rests. */
@Composable
internal fun Zoom(now: Double, onZoom: (Double) -> Unit) {
    var at by remember { mutableIntStateOf(nearest(now)) }
    var settled by remember { mutableIntStateOf(at) }
    LaunchedEffect(at) {
        if (at == settled) return@LaunchedEffect
        delay(280)
        settled = at
        onZoom(PreviewZoomLevels[settled])
    }
    val scale = remember { Scale(PreviewZoomLevels.size, { PreviewZoomLevels[it] }, { if (PreviewZoomLevels[it] % 1.0 == 0.0) Mark.Whole else Mark.Quarter }) { index -> PreviewZoomLevels[index].takeIf { it == 0.25 || it == 1.0 || it == 2.0 || it == 5.0 }?.let(::percent) } }
    NumberDial(
        stringResource(R.string.live_zoom), scale, at, percent(PreviewZoomLevels[at]), describe = ::percent, onType = { at = nearest(it / 100) },
    ) { at = it }
}

private fun nearest(zoom: Double): Int = PreviewZoomLevels.indices.minBy { abs(PreviewZoomLevels[it] - zoom) }
