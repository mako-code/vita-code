package dev.mako.vita.code.settings

import androidx.compose.foundation.layout.fillMaxWidth
import android.content.Context
import dev.mako.vita.code.data.ShellCache
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.SearchField
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.SingletonImageLoader
import dev.mako.vita.code.data.Crash
import dev.mako.vita.code.data.CrashLog
import dev.mako.vita.code.data.PictureFiles
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Empty
import dev.mako.vita.code.ui.LocalGraph
import androidx.compose.ui.platform.LocalDensity
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.theme.Vita
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AboutPage(onBack: (() -> Unit)?) {
    val navigator = LocalNavigator.current
    val corner = with(LocalDensity.current) { 16.dp.toPx() }
    val context = LocalContext.current
    val open = openSettings()
    val resources = LocalResources.current
    val info = remember { context.packageManager.getPackageInfo(context.packageName, 0) }
    val stored by produceState<String?>(null) { value = withContext(Dispatchers.IO) { runCatching { android.text.format.Formatter.formatShortFileSize(context, savedLists(context).sumOf { it.length() } + savedPictures(context)) }.getOrNull() } }
    val crashes by produceState<Int?>(null) { value = withContext(Dispatchers.IO) { CrashLog.read(context).size } }
    SettingPage(stringResource(R.string.settings_page_about), onBack) {
        item(key = "what") {
            Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.settings_about_what), Vita.type.body)
                Text(stringResource(R.string.settings_about_unofficial), Vita.type.body, color = Vita.colors.muted)
            }
        }
        section("start", resources.getString(R.string.settings_getting_started)) {
            OpenRow(stringResource(R.string.settings_onboarding), null, Modifier.spot(Spot.Onboarding), note = stringResource(R.string.settings_onboarding_detail)) { navigator.open(Route.Onboarding, it, corner) }
            OpenRow(stringResource(R.string.settings_tour), null, Modifier.spot(Spot.Tour), note = stringResource(R.string.settings_tour_detail)) { navigator.open(Route.Examples(tour = true, replay = true), it, corner) }
            OpenRow(stringResource(R.string.settings_film), null, Modifier.spot(Spot.Film), note = stringResource(R.string.settings_film_detail)) { navigator.open(Route.Film, it, corner) }
        }
        section("app") {
            ValueRow(stringResource(R.string.settings_app_version), "${info.versionName} (${info.longVersionCode})", Modifier.spot(Spot.Version))
            OpenRow(stringResource(R.string.settings_storage), stored, Modifier.spot(Spot.Storage)) { open(SettingsPages.Storage, null, it) }
            CarryRows()
            OpenRow(stringResource(R.string.settings_diagnostics), crashes?.let { number(it.toDouble()) }, Modifier.spot(Spot.Crashes)) { open(SettingsPages.Diagnostics, null, it) }
            OpenRow(stringResource(R.string.settings_page_experiments)) { open(SettingsPages.Labs, null, it) }
            OpenRow(stringResource(R.string.settings_licenses), null, Modifier.spot(Spot.Licenses)) { open(SettingsPages.Licenses, null, it) }
        }
        section("privacy", resources.getString(R.string.settings_privacy)) {
            Text(stringResource(R.string.settings_privacy_text), Vita.type.small, Modifier.spot(Spot.Privacy).padding(horizontal = RowEdge, vertical = 10.dp), color = Vita.colors.muted)
        }
    }
}

/** The thread lists kept for reading offline, one for each computer. */
private fun savedLists(context: Context): List<File> = ShellCache.folder(context).listFiles().orEmpty().filter { it.extension == "json" }

/** Pictures of threads and the small copies made of them, in bytes. */
private fun savedPictures(context: Context): Long = (SingletonImageLoader.get(context).diskCache?.size ?: 0L) + PictureFiles.copies(context).walk().filter { it.isFile }.sumOf { it.length() }

private class Cached(val id: String, val label: String, val bytes: Long)

@Composable
fun StoragePage(onBack: (() -> Unit)?) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val work = rememberCoroutineScope()
    val connections by graph.environments.connections.collectAsStateWithLifecycle()
    var reads by remember { mutableIntStateOf(0) }
    val folder = remember { ShellCache.folder(context) }
    val found by produceState<Result<Pair<List<Cached>, Long>>?>(null, reads, connections) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val names = connections.orEmpty().associate { it.id to it.saved.label }
                val lists = savedLists(context)
                    .map { Cached(it.nameWithoutExtension, names[it.nameWithoutExtension] ?: resources.getString(R.string.settings_storage_unknown), it.length()) }.sortedBy { it.label.lowercase() }
                lists to savedPictures(context)
            }
        }
    }
    fun size(bytes: Long) = android.text.format.Formatter.formatShortFileSize(context, bytes)
    fun clear(ids: List<String>, pictures: Boolean) = work.launch {
        withContext(Dispatchers.IO) {
            ids.forEach { File(folder, "$it.json").delete() }
            if (pictures) {
                SingletonImageLoader.get(context).run {
                    diskCache?.clear()
                    memoryCache?.clear()
                }
                PictureFiles.copies(context).deleteRecursively()
            }
        }
        reads++
    }
    SettingPage(stringResource(R.string.settings_storage), onBack) {
        val result = found
        when {
            result == null -> item { Rows { LoadingRows(2) } }
            result.isFailure -> item { Empty(stringResource(R.string.settings_storage_failed), stringResource(R.string.settings_storage_failed_detail), action = stringResource(R.string.settings_pair_retry)) { reads++ } }
            else -> {
                val (lists, pictures) = result.getOrThrow()
                if (lists.isEmpty() && pictures == 0L) {
                    item { Empty(stringResource(R.string.settings_storage_none), stringResource(R.string.settings_storage_none_detail)) }
                    return@SettingPage
                }
                val names = lists.map { it.label }.distinct()
                val history = lists.sumOf { it.bytes }
                if (lists.isNotEmpty()) section("history", resources.getString(R.string.settings_storage_threads)) {
                    lists.forEach { cached ->
                        AskRow(
                            cached.label, stringResource(R.string.settings_storage_clear_title, cached.label), stringResource(R.string.settings_storage_clear), value = size(cached.bytes),
                            detail = stringResource(R.string.audit_history_detail, cached.label), danger = false,
                        ) { clear(listOf(cached.id), false) }
                    }
                    if (lists.size > 1) AskRow(
                        stringResource(R.string.audit_history_clear), stringResource(R.string.audit_history_ask), stringResource(R.string.settings_storage_clear), value = size(history),
                        detail = stringResource(R.string.audit_history_detail, listed(names)), danger = false,
                    ) { clear(lists.map { it.id }, false) }
                }
                if (pictures > 0) section("pictures") {
                    AskRow(
                        stringResource(R.string.settings_storage_pictures), stringResource(R.string.settings_storage_pictures_title), stringResource(R.string.settings_storage_clear), value = size(pictures),
                        detail = stringResource(R.string.audit_pictures_detail, size(pictures)), danger = false,
                    ) { clear(emptyList(), true) }
                }
                // With only one kind there, its own row does the same.
                if (lists.isNotEmpty() && pictures > 0) section("all") {
                    AskRow(
                        stringResource(R.string.settings_storage_clear_all), stringResource(R.string.settings_storage_clear_all_title), stringResource(R.string.settings_storage_clear), value = size(history + pictures),
                        detail = stringResource(R.string.audit_all_detail, size(history + pictures), listed(names)),
                    ) { clear(lists.map { it.id }, true) }
                }
                item(key = "kept") { Note(stringResource(R.string.settings_storage_note)) }
            }
        }
    }
}

/** A frame without its package. The copied report has it whole. */
private fun short(frame: String): String {
    val at = frame.indexOf('(').takeIf { it > 0 } ?: return frame
    return frame.substring(0, at).split('.').takeLast(2).joinToString(".") + frame.substring(at)
}

@Composable
fun DiagnosticsPage(onBack: (() -> Unit)?) {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val version = LocalGraph.current.environments.client.appVersion
    val crashes by produceState<List<Crash>?>(null) { value = withContext(Dispatchers.IO) { CrashLog.read(context) } }
    fun time(at: Long) = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(at))
    SettingPage(stringResource(R.string.settings_diagnostics), onBack) {
        val list = crashes
        when {
            list == null -> item { Rows { LoadingRows(2) } }
            list.isEmpty() -> item { Empty(stringResource(R.string.settings_no_crashes), stringResource(R.string.settings_no_crashes_detail)) }
            else -> {
                item(key = "note") { Note(stringResource(R.string.settings_crashes_note)) }
                list.forEachIndexed { index, crash ->
                    section("crash:$index", time(crash.at)) {
                        Column(Modifier.padding(horizontal = RowEdge, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(summaryOf(crash.message), Vita.type.row, maxLines = 1)
                            Text(listOf(stringResource(R.string.audit_crash_version, crash.version), crash.place).filter { it.isNotEmpty() }.joinToString(" · "), Vita.type.small, color = Vita.colors.muted)
                        }
                        Unfolding(stringResource(R.string.audit_crash_details), null, null) {
                            Column(Modifier.padding(horizontal = RowEdge, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(crash.message, Vita.type.small)
                                // The number at the end says the most, so a long line goes on below, a little further in.
                                crash.frames.forEach { Text(short(it), Vita.type.code.copy(textIndent = TextIndent(restLine = 20.sp)), color = Vita.colors.muted) }
                            }
                        }
                    }
                }
                item(key = "copy") {
                    Button(stringResource(R.string.audit_report_preview), Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp), Tone.Quiet) {
                        val report = "Vita Code $version, Android ${Build.VERSION.RELEASE}, ${Build.MODEL}\n\n" +
                            list.joinToString("\n\n") { "${time(it.at)} (${it.version})\n${it.message}\n${if (it.place.isEmpty()) "" else it.place + "\n"}${it.frames.joinToString("\n") { frame -> "  at $frame" }}" }
                        navigator.sheet { close -> ReportSheet(report, close) }
                    }
                }
            }
        }
    }
}

/** The first line that says something. The rest stands with the frames. */
internal fun summaryOf(message: String): String = message.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()

/** The report word for word before it leaves the app. The crash log has taken out what is secret as it wrote it down. */
@Composable
private fun ReportSheet(report: String, close: () -> Unit) = SettingSheet(stringResource(R.string.audit_report_preview)) {
    val copy = rememberCopy()
    Text(stringResource(R.string.audit_report_about), Vita.type.small, Modifier.padding(horizontal = 24.dp).padding(bottom = 12.dp), color = Vita.colors.muted)
    SelectionContainer(Modifier.weight(1f, fill = false)) {
        Text(report, Vita.type.code, Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp), color = Vita.colors.muted)
    }
    Button(stringResource(R.string.settings_copy_crashes), Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 14.dp)) {
        copy(report)
        close()
    }
}

@Composable
fun LicensesPage(named: String?, onBack: (() -> Unit)?) {
    val navigator = LocalNavigator.current
    var query by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current
    val all by produceState<List<BundledPart>?>(null) { value = withContext(Dispatchers.IO) { BundledPart.read(context.assets.open(BundledPart.ListFile).bufferedReader().use { it.readText() }) } }
    // A link may name one of them. When there is no such part, the list is still the answer.
    var opened by rememberSaveable { mutableStateOf(named == null) }
    LaunchedEffect(all) {
        val parts = all ?: return@LaunchedEffect
        if (opened) return@LaunchedEffect
        opened = true
        parts.find { it.isCalled(named.orEmpty()) }?.let { part -> navigator.sheet { LicenseSheet(part) } }
    }
    val shown = remember(query, all) { all?.filter { it.matches(query) } }
    SettingPage(stringResource(R.string.settings_licenses), onBack) {
        item(key = "search") { SearchField(query, stringResource(R.string.settings_licenses_search), { query = it }, Modifier.padding(horizontal = 12.dp).padding(bottom = 10.dp)) }
        if (shown == null) item(key = "loading") { Rows { LoadingRows(8) } }
        else if (shown.isEmpty()) item(key = "none") { Empty(stringResource(R.string.settings_no_results), stringResource(R.string.settings_licenses_none, query.trim())) }
        else section("list") { shown.forEach { part -> ValueRow(part.name, part.license) { navigator.sheet { LicenseSheet(part) } } } }
    }
}

@Composable
private fun LicenseSheet(part: BundledPart) {
    val context = LocalContext.current
    val openPage = rememberOpenPage()
    val missing = stringResource(R.string.settings_licenses_missing)
    val text by produceState<String?>(null, part) {
        value = withContext(Dispatchers.IO) { runCatching { context.assets.open(part.file).bufferedReader().use { it.readText() } }.getOrDefault(missing) }
    }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        SettingSheet(part.name) {
            Rows { part.version?.let { ValueRow(stringResource(R.string.settings_app_version), it) }; ValueRow(stringResource(R.string.settings_licenses_kind), part.license) }
            Button(stringResource(R.string.settings_source), Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 8.dp, bottom = 14.dp), Tone.Quiet) { openPage(part.source) }
            SelectionContainer {
                Text(listOfNotNull(part.notice, part.modules.joinToString("\n").ifEmpty { null }, text?.let(::unwrapped)).joinToString("\n\n"), Vita.type.small, Modifier.padding(horizontal = 24.dp), color = Vita.colors.muted)
            }
        }
    }
}
