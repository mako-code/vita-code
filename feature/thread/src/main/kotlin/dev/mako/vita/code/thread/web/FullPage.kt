package dev.mako.vita.code.thread

import dev.mako.vita.code.ui.pageTheme
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.Vita
import kotlinx.coroutines.launch

/** Who made a page, and the computer it comes from. */
internal fun sourceOf(session: PageSession, machine: String): String =
    if (session is McpSession) say(R.string.thread_detail_source_app, oneLine(session.app.server), machine) else say(R.string.thread_detail_source_page, machine)

/** A page of the conversation over the whole screen. The page itself moves here, so it keeps its state. */
@Composable
internal fun FullPage(host: ThreadHost, session: PageSession) {
    val parts = host.mediaParts
    val colors = Vita.colors
    val theme = remember(colors) { pageTheme(colors) }
    val scope = rememberCoroutineScope()
    val open = remember { Animatable(0f) }
    var leaving by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { open.animateTo(1f, Springs.spatial()) }
    fun leave() {
        if (leaving) return
        leaving = true
        scope.launch {
            open.animateTo(0f, Springs.settle())
            if (parts.page === session) parts.page = null
        }
    }
    if (session is McpSession) {
        // The thread list knows first when the agent asks for something, and that must not stay hidden here.
        val shell by host.connection.shell.collectAsStateWithLifecycle()
        val waits = remember(shell) { host.awaitsUser() }
        LaunchedEffect(waits) { if (waits) leave() }
    }
    DisposableEffect(session) {
        session.placed(full = true)
        onDispose { session.placed(full = false) }
    }
    Cover(host, darkBars = colors.dark, { leave() }) {
        Column(
            Modifier.fillMaxSize().graphicsLayer {
                val t = open.value
                translationY = size.height * 0.05f * (1f - t)
                alpha = (t * 1.6f).coerceIn(0f, 1f)
            }.background(colors.ground).windowInsetsPadding(WindowInsets.displayCutout),
        ) {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 6.dp, vertical = 4.dp).heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(Icons.Back, say(R.string.thread_detail_back_to_chat), onClick = { leave() })
                Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    Text(session.title, Vita.type.title, maxLines = 2)
                    // What is below can look like a part of this app, so its bar says whose it is.
                    Text(sourceOf(session, host.machine), Vita.type.small, color = colors.muted, maxLines = 1)
                }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding().imePadding()) {
                val frame = McpFrame(maxWidth.value.toInt(), maxHeight.value.toInt(), true)
                SideEffect { if (session is McpSession) session.surroundings(theme, frame) else if (session is HtmlSession) session.theme = theme }
                PageSlot(session, parts.shelf, Modifier.fillMaxSize().semantics { contentDescription = session.title })
            }
        }
    }
}
