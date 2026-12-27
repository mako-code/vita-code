package dev.mako.vita.code.thread

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.composer.exactText
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.LocalRoute
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.pageTheme
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.McpAppReference
import dev.mako.vita.protocol.TurnItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay

/** Something an app wants, in words for the user. [detail] is what exactly would happen. */
internal class McpQuestion(val title: String, val detail: String, val action: String, val code: Boolean = false)

/** The most a sheet shows. A longer detail is not asked about, since a yes would cover what nobody could read. */
internal const val MostDetail = 20_000

/** Asks in a sheet. However the sheet goes away, that is a no unless the action was tapped. */
internal suspend fun Navigator.ask(question: McpQuestion): Boolean {
    if (question.detail.length > MostDetail) throw McpRefusal("The request is too long to show.")
    val answer = CompletableDeferred<Boolean>()
    sheet { close ->
        DisposableEffect(Unit) { onDispose { answer.complete(false) } }
        // An app chooses when this appears, so a tap that was meant for the app must not land here.
        var armed by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            delay(600)
            armed = true
        }
        val colors = Vita.colors
        SheetBody(question.title) {
            Box(
                Modifier.fillMaxWidth().heightIn(max = 280.dp).background(if (question.code) colors.lifted else colors.raised, Shapes.tile)
                    .verticalScroll(rememberScrollState()).padding(if (question.code) 14.dp else 4.dp),
            ) {
                val detail = remember(question, colors) { exactText(question.detail, colors, MostDetail) }
                BasicText(detail, style = (if (question.code) Vita.type.code else Vita.type.body).copy(color = colors.muted))
            }
            Button(question.action, Modifier.fillMaxWidth().padding(top = 20.dp), enabled = armed) {
                answer.complete(true)
                close()
            }
            Button(say(R.string.thread_cancel), Modifier.fillMaxWidth().padding(top = 10.dp), tone = Tone.Quiet, onClick = close)
        }
    }
    return answer.await()
}

/** The interactive view of an MCP tool call, below its row. */
@Composable
fun McpApp(host: ThreadHost, item: TurnItem, ownerThreadId: String, reference: McpAppReference, modifier: Modifier) {
    val parts = host.mediaParts
    val context = LocalContext.current
    val colors = Vita.colors
    val session = remember(host, ownerThreadId, item.id, reference.attachmentId, reference.server, reference.tool, reference.resourceUri) {
        parts.shelf.of("app:$ownerThreadId:${item.id}:${reference.attachmentId}:${reference.server}:${reference.tool}:${reference.resourceUri}") { McpSession(host, reference, ownerThreadId, item) }
    }
    val theme = remember(colors) { pageTheme(colors) }
    val link by host.connection.link.collectAsStateWithLifecycle()
    val stage = session.stage
    val inFull = parts.page === session
    LaunchedEffect(session, item) { session.follow(item) }
    val held by LocalRoute.held.collectAsStateWithLifecycle()
    LaunchedEffect(session, link == Link.Online, session.view == null, stage == McpSession.Stage.Loading, held) { session.wake(context) }
    val framed = reference.prefersBorder == true
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val width = maxWidth.value.toInt() - if (framed) 2 else 0
        SideEffect { if (!inFull) session.surroundings(theme, McpFrame(maxOf(width, 0), McpAppInlineMaxHeight, false)) }
        val shape = Shapes.image
        val bare = inFull || stage in setOf(McpSession.Stage.Closed, McpSession.Stage.Left, McpSession.Stage.OldServer, McpSession.Stage.OldWebView, McpSession.Stage.Failed)
        val outline = if (framed || bare) Modifier.border(1.dp, colors.line, shape) else Modifier
        // What stands in for the app is as tall as the app was, so nothing below it moves.
        val tall = (session.height + if (framed) 2 else 0).dp
        val space = if (bare) Modifier.heightIn(min = tall) else Modifier.height(tall)
        Column {
        Box(Modifier.fillMaxWidth().then(space).then(outline).padding(if (framed) 1.dp else 0.dp).clip(shape), contentAlignment = Alignment.Center) {
            val name = reference.server
            when {
                inFull -> AppNote(say(R.string.thread_the_app_is_open_full_screen, name))
                stage == McpSession.Stage.Closed -> AppNote(say(R.string.thread_the_app_was_closed, name), say(R.string.thread_show_app)) { session.restart(context) }
                stage == McpSession.Stage.Left -> AppNote(say(R.string.thread_the_app_left_its_page_and, name), say(R.string.thread_show_app)) { session.restart(context) }
                stage == McpSession.Stage.OldServer -> AppNote(say(R.string.thread_the_app_needs_a_newer_t3, name, host.machine))
                stage == McpSession.Stage.OldWebView -> AppNote(say(R.string.thread_the_app_needs_a_newer_android, name))
                stage == McpSession.Stage.Failed -> AppNote(say(R.string.thread_unable_to_load_the_app, name), say(R.string.thread_try_again)) { session.restart(context) }
                stage == McpSession.Stage.Offline -> AppNote(say(R.string.thread_the_app_loads_once_is_connected, name, host.machine))
                else -> {
                    PageSlot(session, parts.shelf, Modifier.fillMaxSize().semantics { contentDescription = say(R.string.thread_app, name) })
                    if (stage == McpSession.Stage.Loading) PageNote(say(R.string.thread_loading_3, name))
                }
            }
        }
        // Nobody is asked before an app does this, so it is said.
        AnimatedVisibility(session.told, enter = expandVertically(Springs.settle(), Alignment.Top) + fadeIn(Springs.settle()), exit = ExitTransition.None) {
            Text(say(R.string.thread_the_app_adds_to_what_the_agent_reads, reference.server), Vita.type.small, Modifier.padding(top = 8.dp), color = colors.muted)
        }
        }
    }
}

@Composable
private fun AppNote(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(text, Vita.type.small.copy(textAlign = TextAlign.Center), color = Vita.colors.muted)
        if (action != null) Button(action, tone = Tone.Quiet, onClick = onAction)
    }
}
