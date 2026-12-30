package dev.mako.vita.code.live.terminal

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.allow
import dev.mako.vita.code.data.serversOnLocalhost
import dev.mako.vita.code.data.sharesLocalhost
import dev.mako.vita.code.live.R
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.pageOf
import kotlinx.coroutines.flow.flowOf

/**
 * Leads to the page a terminal has brought up, from the moment its port answers. A script that asks for it gets its page
 * opened once by itself. Whoever has put the row away is not offered the same page again.
 */
@Composable
internal fun PageReady(connection: EnvironmentConnection, threadId: String, terminalId: String, preview: String?, opens: Boolean, onOpen: (String) -> Unit, /** What the bar holds else. The offer stands above it. */ keys: @Composable () -> Unit) {
    val onTop = LocalOnTop.current
    val scopes by connection.scopes.collectAsStateWithLifecycle()
    val config by connection.config.collectAsStateWithLifecycle()
    val shared = remember(config) { connection.sharesLocalhost() } && scopes.allow(Scope.OrchestrationRead)
    // The computer searches its ports only while this terminal is looked at.
    val servers by remember(connection, preview, shared && onTop) { if (shared && onTop) connection.serversOnLocalhost(listOfNotNull(preview)) else flowOf(null) }.collectAsStateWithLifecycle(null)
    val found = servers?.pageOf(threadId, terminalId, preview)
    // Behind another page nothing is known, and then the last word stays.
    val last = remember { arrayOf<String?>(null) }
    if (servers != null) last[0] = found
    val page = found ?: last[0].takeIf { servers == null }
    var hidden by rememberSaveable { mutableStateOf<String?>(null) }
    var opened by rememberSaveable { mutableStateOf(false) }
    val open by rememberUpdatedState(onOpen)
    LaunchedEffect(found, onTop) {
        if (!opens || opened || found == null || !onTop) return@LaunchedEffect
        opened = true
        open(found)
    }
    Column {
        AnimatedVisibility(page != null && page != hidden, enter = expandVertically(Springs.spatial(), Alignment.Bottom) + fadeIn(), exit = shrinkVertically(Springs.spatial(), Alignment.Bottom) + fadeOut()) {
            // It keeps its words while it goes.
            val shown = remember { arrayOf(page) }
            if (page != null) shown[0] = page
            val address = shown[0] ?: return@AnimatedVisibility
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).touchRow(inset = 0.dp) { open(address) }.heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Icon(Icons.Globe, size = 20.dp)
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.live_page_open), Vita.type.label)
                        Text(address.substringAfter("://").trimEnd('/'), Vita.type.small, color = Vita.colors.muted, maxLines = 1)
                    }
                }
                IconButton(Icons.Close, stringResource(R.string.live_page_hide)) { hidden = address }
            }
        }
        keys()
    }
}
