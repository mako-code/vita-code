package dev.mako.vita.code.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.progressSemantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withResumed
import dev.mako.vita.code.data.pref
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Page
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.dock.DockAct
import dev.mako.vita.code.ui.dock.DockForm
import dev.mako.vita.code.ui.dock.DockRoom
import dev.mako.vita.code.ui.dock.PageDock
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.strand.PullRefresh
import dev.mako.vita.code.ui.theme.Vita
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

@Serializable
enum class UpdateMode { Wifi, Notify, Off }

val AppUpdateMode = pref("appUpdates", UpdateMode.Notify)

enum class UpdateProblem(val words: Int) {
    Missing(R.string.vita_missing), Offline(R.string.settings_check_failed), Limit(R.string.vita_limit),
    Source(R.string.vita_source), Size(R.string.vita_size), Checksum(R.string.vita_checksum),
    Package(R.string.vita_package), Version(R.string.vita_version), Signer(R.string.vita_signer),
    Asset(R.string.vita_asset), Install(R.string.vita_failed), Storage(R.string.vita_storage),
    Interrupted(R.string.vita_interrupted), Recording(R.string.vita_recording),
}

enum class UpdateStage { Idle, Checking, Downloading, Ready, Permission, Installing }

data class AppUpdateState(
    val installed: String,
    val available: String? = null,
    val size: Long = 0,
    val bytes: Long = 0,
    val stage: UpdateStage = UpdateStage.Idle,
    val problem: UpdateProblem? = null,
    val notes: List<String> = emptyList(),
    val updated: Boolean = false,
    val checked: Boolean = false,
    val refusedVersion: String? = null,
    val lastSuccess: Long? = null,
    val stale: Boolean = false,
    val confirmation: Intent? = null,
)

interface AppUpdates {
    val state: StateFlow<AppUpdateState>
    fun check()
    fun download()
    fun install()
    fun confirmed(intent: Intent, launched: Boolean)
    fun seen()
}

val LocalUpdates = staticCompositionLocalOf<AppUpdates?> { null }

@Composable
internal fun UpdatesRow(chosen: Boolean) {
    val updates = LocalUpdates.current ?: return
    val current by updates.state.collectAsStateWithLifecycle()
    val open = openSettings()
    val value = when {
        current.available != null -> stringResource(R.string.vita_available)
        current.updated -> stringResource(R.string.vita_updated, current.installed)
        current.checked && !current.stale && current.problem == null -> stringResource(R.string.settings_update_none)
        else -> current.installed
    }
    OpenRow(stringResource(R.string.vita_updates), value, chosen = chosen) {
        open(SettingsPages.Updates, null, it)
        if (current.updated) updates.seen()
    }
}

@Composable
internal fun UpdateChoice() {
    val prefs = LocalGraph.current.prefs
    val mode by prefs.state(AppUpdateMode)
    PickRow(stringResource(R.string.vita_updates), listOf(
        Choice(UpdateMode.Wifi, stringResource(R.string.vita_wifi)),
        Choice(UpdateMode.Notify, stringResource(R.string.vita_notify)),
        Choice(UpdateMode.Off, stringResource(R.string.settings_off)),
    ), mode, open = false) { prefs[AppUpdateMode] = it }
}

@Composable
internal fun UpdatesPage(onBack: (() -> Unit)?) {
    val updates = LocalUpdates.current ?: return AboutPage(onBack)
    val state by updates.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val owner = LocalLifecycleOwner.current
    val front = LocalOnTop.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (context.packageManager.canRequestPackageInstalls()) updates.install()
    }
    LaunchedEffect(front, state.confirmation) {
        if (front) owner.withResumed {
            state.confirmation?.let { updates.confirmed(it, runCatching { context.startActivity(it) }.isSuccess) }
        }
    }
    // A notification or a link opens this page without its row.
    LaunchedEffect(front, state.updated) {
        if (front && state.updated) owner.withResumed { updates.seen() }
    }
    val stage = state.stage
    val permissionNeeded = stage == UpdateStage.Permission
    val refused = when (state.problem) {
        UpdateProblem.Asset, UpdateProblem.Source, UpdateProblem.Size, UpdateProblem.Checksum,
        UpdateProblem.Package, UpdateProblem.Version, UpdateProblem.Signer -> true
        else -> false
    }
    val title = stringResource(R.string.vita_updates)
    val status = when {
        refused -> R.string.vita_refused
        stage == UpdateStage.Downloading -> R.string.settings_update_downloading
        stage == UpdateStage.Installing -> R.string.settings_update_installing
        permissionNeeded -> R.string.vita_permission
        stage == UpdateStage.Ready -> R.string.vita_ready
        state.available != null -> R.string.vita_available
        state.checked && !state.stale && state.problem == null -> R.string.settings_update_none
        else -> R.string.vita_updates
    }
    val button = when (stage) {
        UpdateStage.Checking -> R.string.settings_checking
        UpdateStage.Downloading -> R.string.settings_update_downloading
        UpdateStage.Installing -> R.string.settings_update_installing
        UpdateStage.Permission -> R.string.settings_open_settings
        UpdateStage.Ready -> R.string.vita_install
        UpdateStage.Idle -> if (state.available != null && !refused) R.string.settings_download else R.string.vita_check
    }
    val actionable = stage == UpdateStage.Ready || permissionNeeded || stage == UpdateStage.Idle
    val label = when {
        stage != UpdateStage.Downloading || state.size <= 0 -> stringResource(button)
        state.bytes == state.size -> stringResource(R.string.settings_verifying)
        else -> percent((100 * state.bytes / state.size) / 100.0)
    }
    val act by rememberUpdatedState<() -> Unit> {
        when {
            permissionNeeded -> {
                val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                runCatching { permission.launch(intent) }.onFailure {
                    navigator.toast(context.getString(R.string.settings_open_failed))
                }
            }
            stage == UpdateStage.Ready -> updates.install()
            state.available != null && !refused -> updates.download()
            else -> updates.check()
        }
    }
    PullRefresh(stage == UpdateStage.Checking, stringResource(R.string.vita_check), { if (actionable) updates.check() }, Modifier.fillMaxSize()) {
        Page(title, onBack, headline = stringResource(status), footer = {
            PageDock(remember(label, actionable) { DockForm.Actions(null, null, DockAct(label, actionable) { act() }) })
            DockRoom()
        }) {
            // Beside the headline it explains, where it is seen above the button however little height there is.
            if (permissionNeeded || state.problem != null) item(key = "reason") {
                Text(stringResource(if (permissionNeeded) R.string.vita_permission_detail else checkNotNull(state.problem).words),
                    Vita.type.body, Modifier.padding(horizontal = 24.dp).padding(bottom = 16.dp), color = Vita.colors.muted)
            }
            if (state.stale) item(key = "stale") {
                Text(stringResource(R.string.vita_stale), Vita.type.body, Modifier.padding(horizontal = 24.dp).padding(bottom = 16.dp), color = Vita.colors.muted)
            }
            updateSection("versions") {
                ValueRow(stringResource(R.string.vita_installed), state.installed)
                ValueRow(stringResource(R.string.vita_last_checked), state.lastSuccess?.let {
                    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it))
                } ?: stringResource(R.string.vita_not_checked))
                state.refusedVersion?.let { ValueRow(stringResource(R.string.vita_new), it) }
                state.available?.let { version ->
                    ValueRow(stringResource(R.string.vita_new), version)
                    val total = Formatter.formatShortFileSize(context, state.size)
                    val showing = state.size > 0 && (stage == UpdateStage.Downloading || state.bytes in 1 until state.size)
                    ValueRow(stringResource(R.string.vita_download_size), if (showing) "${Formatter.formatShortFileSize(context, state.bytes)} / $total" else total)
                    if (showing) DownloadProgress(state.bytes.toFloat() / state.size)
                }
            }
            if (state.problem == UpdateProblem.Missing && stage == UpdateStage.Idle) {
                updateSection("releases") {
                    OpenRow(stringResource(R.string.vita_releases)) {
                        // Only the known project URL. Never follow links from a failed response.
                        val link = Uri.parse("https://github.com/mako-code/vita-code/releases")
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, link)) }
                            .onFailure { navigator.toast(context.getString(R.string.settings_open_failed)) }
                    }
                }
            }
            updateSection("choice") { UpdateChoice() }
            if (state.notes.isNotEmpty()) item(key = "notes") {
                Text(stringResource(R.string.vita_notes), Vita.type.title, Modifier.padding(horizontal = 24.dp, vertical = 12.dp))
            }
            // Only words and list markers. No URI handler, HTML view, image loader or executable diagram.
            items(state.notes.size, key = { "line$it" }, contentType = { "note" }) { index ->
                val block = state.notes[index]
                Text(block.removePrefix("# "), if (block.startsWith("# ")) Vita.type.row else Vita.type.body,
                    Modifier.padding(horizontal = 24.dp).padding(bottom = 10.dp))
            }
        }
    }
}

// Keep the cards in the same scroll layer as the plain release notes. An independent
// placement animation would carry a departing card across the notes on a scroll jump.
private fun LazyListScope.updateSection(key: String, content: @Composable () -> Unit) {
    item(key = key, contentType = "section") { Section(content = content) }
}

@Composable
private fun DownloadProgress(fraction: Float) {
    val progress = animateFloatAsState(fraction, Springs.settle(), label = "download")
    val colors = Vita.colors
    Box(Modifier.padding(horizontal = RowEdge).padding(bottom = 16.dp).fillMaxWidth().height(3.dp).progressSemantics(fraction).drawBehind {
        drawRect(colors.muted, alpha = 0.18f)
        drawRect(colors.ink, size = Size(size.width * progress.value.coerceIn(0f, fraction), size.height))
    })
}
