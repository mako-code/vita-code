package dev.mako.vita.code.thread

import dev.mako.vita.code.ui.pageTheme
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.RpcException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Tells the machine which colors the conversation has while it is on screen, so the agent previews
 * its pages in the same ones. It also shows what the conversation raises over the whole screen:
 * pictures, videos and pages. Call it once, anywhere in the open conversation.
 */
@Composable
fun ReportTheme(host: ThreadHost) {
    val parts = host.mediaParts
    val colors = Vita.colors
    val theme = remember(colors) { pageTheme(colors) }
    val onTop = LocalOnTop.current
    SideEffect { parts.onTop = onTop }
    LaunchedEffect(onTop) { if (!onTop) parts.playback.pause() }
    val descriptor by host.connection.descriptor.collectAsStateWithLifecycle()
    var resumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(host) {
        resumed = true
        onPauseOrDispose {
            resumed = false
            parts.playback.pause()
        }
    }
    val reports = onTop && resumed && descriptor?.has("htmlPreviewTheme") == true
    LaunchedEffect(host, theme, reports) {
        if (!reports) return@LaunchedEffect
        try {
            // It counts for as long as the stream is open, and the server says nothing back.
            host.connection.follow("subscribeHtmlPreviewTheme", buildJsonObject {
                put("threadId", host.threadId)
                put("theme", theme.preview)
            }).collect { }
        } catch (_: RpcException) {
            // Previews then keep the server's own colors.
        }
    }
    var waiting by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        waiting?.complete(granted.values.all { it })
        waiting = null
    }
    DisposableEffect(parts, launcher) {
        parts.permissions = { wanted, answer ->
            waiting?.complete(false)
            waiting = answer
            launcher.launch(wanted.toTypedArray())
        }
        onDispose {
            parts.permissions = null
            waiting?.complete(false)
        }
    }
    parts.gallery?.let { key(it) { GalleryView(host, it) } }
    parts.film?.let { key(it) { FilmView(host, it) } }
    parts.page?.let { key(it) { FullPage(host, it) } }
}
