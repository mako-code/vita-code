package dev.mako.vita.code.composer

import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.ButtonPair
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.matchingFolders
import dev.mako.vita.protocol.once
import dev.mako.vita.protocol.splitTypedPath
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

private val windowsRoot = Regex("^[A-Za-z]:\\\\|^\\\\\\\\")
private val escapedInPath = Regex("\\\\(.)")

/** Paths copied from a terminal or a chat bring quotes and escapes along. */
internal fun cleanPath(text: String): String {
    val line = text.trim().lineSequence().firstOrNull().orEmpty().trim()
    val bare = if (line.length > 1 && line.first() == line.last() && line.first() in "'\"`") line.drop(1).dropLast(1) else line
    return if (windowsRoot.containsMatchIn(bare)) bare else bare.removePrefix("file://").replace(escapedInPath, "$1")
}

internal data class Folder(val name: String, val path: String)

private val windowsStart = Regex("^[A-Za-z]:|^\\\\\\\\")

/** Keep the root separator on a drive. A bare drive letter means its last working directory. */
internal fun projectFolder(path: String): String {
    val trimmed = path.trim().trimEnd('/', '\\')
    return when {
        trimmed.isEmpty() -> "/"
        trimmed.length == 2 && trimmed[1] == ':' && trimmed[0].isLetter() -> trimmed + '\\'
        else -> trimmed
    }
}

internal fun childFolder(base: String, relative: String = ""): String {
    val separator = if (windowsStart.containsMatchIn(base)) '\\' else '/'
    return base.trimEnd('/', '\\') + separator + relative.replace('/', separator)
}

/** The whole [path] as the computer writes it, once it has said which folder [directory] is that [typed] names. */
internal fun wholePath(path: String, typed: String, directory: String?): String {
    val at = directory?.takeIf { it.startsWith('/') || windowsStart.containsMatchIn(it) } ?: return path.trim()
    val rest = path.trim().removePrefix(typed).trim('/', '\\')
    return if (rest.isEmpty()) projectFolder(at) else childFolder(at, rest)
}

private class FolderListing(
    val rows: List<Folder> = emptyList(),
    val directory: String? = null,
    val failed: Boolean = false,
    val missing: Boolean = false,
)

/** A drive or share root must not take the user to a different drive. */
internal fun parentFolder(directory: String, separator: Char): String? {
    val at = directory.trimEnd(separator)
    if (at.isEmpty() || at == "~") return null
    if (separator == '\\' && at.startsWith("\\\\") && at.drop(2).count { it == separator } <= 1) return null
    val cut = at.lastIndexOf(separator)
    return if (cut < 0) null else at.substring(0, cut + 1)
}

/** Folders of a computer, one level at a time. [tail] is a name that stays at the end while browsing. */
@Composable
internal fun FolderBrowser(connection: EnvironmentConnection, path: String, onPath: (String) -> Unit, modifier: Modifier = Modifier, tail: String? = null, label: String = stringResource(R.string.composer_folder_2)) {
    val colors = Vita.colors
    val separator = if (windowsStart.containsMatchIn(path)) '\\' else '/'
    val looked = if (tail != null && path.trimEnd('/', '\\').endsWith(separator + tail)) path.trimEnd('/', '\\').removeSuffix(tail) else path
    val (directory, typed) = remember(looked) { splitTypedPath(looked) }
    val link by connection.link.collectAsStateWithLifecycle()
    var retry by remember { mutableIntStateOf(0) }
    // A changed directory must immediately lose the old rows, including the old parent.
    var listing by remember(connection, directory, link, retry) { mutableStateOf<FolderListing?>(null) }
    LaunchedEffect(connection, directory, link, retry) {
        if (link != Link.Online) return@LaunchedEffect
        delay(150)
        listing = try {
            val answer = connection.call("filesystem.browse", buildJsonObject { put("partialPath", directory.ifBlank { "~/" }) }).obj() ?: throw IOException()
            val entries = answer["entries"].arr() ?: throw IOException()
            val rows = entries.mapNotNull { item ->
                val row = item.obj() ?: return@mapNotNull null
                val name = row["name"].str()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val full = row["fullPath"].str()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                Folder(name, full)
            }.once("folders") { it.path }
            FolderListing(rows, answer["parentPath"].str())
        } catch (error: CancellationException) {
            throw error
        } catch (error: RpcException) {
            FolderListing(missing = error.error.obj()?.get("pathMissing").bool() == true, failed = true)
        } catch (_: IOException) {
            FolderListing(failed = true)
        }
    }
    val folders = listing?.rows
    val shown = remember(folders, typed) { matchingFolders(folders.orEmpty(), typed) { it.name } }
    fun open(folder: String) = onPath(childFolder(folder, tail.orEmpty()))
    Column(modifier) {
        TextBox(path, { onPath(if (it.length > path.length + 3) cleanPath(it) else it) }, label, Modifier.padding(horizontal = 12.dp), style = Vita.type.code.copy(fontSize = Vita.type.body.fontSize, lineHeight = Vita.type.body.lineHeight))
        // Folders are called alike on many computers and in many places. This stays in sight while the list goes on.
        Text(
            stringResource(R.string.composer_path_on, connection.saved.label, wholePath(path, directory, listing?.directory)),
            Vita.type.small, Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 8.dp), color = Vita.colors.muted, maxLines = 3,
        )
        val note = when {
            link != Link.Online -> stringResource(R.string.composer_isnt_connected, connection.saved.label)
            listing == null -> null
            listing?.missing == true -> stringResource(if (tail != null) R.string.composer_that_folder_doesnt_exist_yet_cloning_creates else R.string.composer_there_is_no_folder_with_that_name)
            listing?.failed == true -> stringResource(R.string.composer_folders_unavailable)
            shown.isEmpty() -> stringResource(if (typed.isBlank()) R.string.composer_folder_no_children else R.string.composer_folder_no_match)
            else -> null
        }
        val again = listing?.failed == true && listing?.missing == false
        val up = listing?.directory?.let { parentFolder(it, separator) }
        LazyColumn(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            if (note != null) item { StatusLine(note, action = if (again) stringResource(R.string.composer_try_again) else null) { retry++ } }
            if (up != null) item { FolderRow("..", stringResource(R.string.composer_up_one_folder)) { open(up) } }
            items(shown, key = { it.path }) { folder -> FolderRow(folder.name, null) { open(folder.path) } }
        }
    }
}

@Composable
private fun FolderRow(name: String, spoken: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().touchRow(label = spoken, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Folder, size = 19.dp, color = Vita.colors.muted)
        Text(name, Vita.type.row)
    }
}

/** Any folder of a computer, to work in. */
@Composable
internal fun FolderSheet(connection: EnvironmentConnection, start: String, onPick: (String) -> Unit) {
    var path by rememberSaveable { mutableStateOf(start) }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp)) {
        Text(stringResource(R.string.composer_where_should_it_work), Vita.type.title, Modifier.padding(start = 24.dp, end = 24.dp, bottom = 12.dp))
        FolderBrowser(connection, path, { path = it }, Modifier.weight(1f, fill = false).heightIn(max = 420.dp))
        Button(stringResource(R.string.composer_use_this_folder), Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), enabled = path.isNotBlank()) { onPick(path.trimEnd('/').ifEmpty { "/" }) }
    }
}

/** Whether the folder a thread works in is gone from its computer. */
internal class WorkspaceCheck(private val missing: () -> Boolean, private val again: () -> Unit) {
    val value: Boolean get() = missing()
    fun check() = again()
}

@Composable
internal fun rememberWorkspaceMissing(connection: EnvironmentConnection, cwd: String?, online: Boolean, failed: Boolean): WorkspaceCheck {
    var round by remember(cwd) { mutableIntStateOf(0) }
    var missing by remember(cwd) { mutableStateOf(false) }
    LaunchedEffect(cwd, online, failed, round) {
        if (cwd == null || !online) return@LaunchedEffect
        try {
            val answer = connection.call("filesystem.getMetadata", buildJsonObject { put("paths", buildJsonArray { add(JsonPrimitive(cwd)) }) }).obj()?.get("entries").arr()
            missing = answer != null && answer.size == 1 && answer.first() is JsonNull
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Not knowing is no reason to stand in the way.
            missing = false
        }
    }
    return remember(cwd) { WorkspaceCheck({ missing }, { round++ }) }
}

/** The thread's folder was moved or deleted. Nothing can run until it has one again. */
@Composable
internal fun MissingFolderCard(connection: EnvironmentConnection, threadId: String, cwd: String, enabled: Boolean, onCheck: () -> Unit) {
    val navigator = LocalNavigator.current
    val answering = rememberAnswering(connection, "folder/$threadId")
    fun move(key: String, build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) = answering.run(key) {
        connection.call("threads.moveWorkspace", buildJsonObject { put("threadId", threadId); putJsonObject("target", build) })
        onCheck()
    }
    RequestSurface(Modifier.leavesRoom().verticalScroll(rememberScrollState())) {
        Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.composer_this_threads_folder_is_gone), Vita.type.title)
            Text(cwd, Vita.type.code, color = Vita.colors.muted)
            answering.problem?.let { Text(it, Vita.type.small, color = Vita.colors.rose) }
        }
        val ready = enabled && answering.busy == null
        Button(stringResource(R.string.composer_choose_another_folder), Modifier.fillMaxWidth(), enabled = ready) {
            navigator.sheet { close ->
                FolderSheet(connection, cwd.substringBeforeLast('/') + "/") { path ->
                    close()
                    move("folder") { put("type", "directory"); put("path", path) }
                }
            }
        }
        ButtonPair(
            back = { place ->
                Button(stringResource(R.string.composer_work_without_one), place, Tone.Quiet, ready) { move("scratch") { put("type", "scratch") } }
            },
            ahead = { place ->
                Button(stringResource(R.string.composer_check_again), place, Tone.Quiet, ready, onClick = onCheck)
            },
        )
    }
}
