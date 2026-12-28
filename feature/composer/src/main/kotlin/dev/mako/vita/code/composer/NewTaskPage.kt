package dev.mako.vita.code.composer

import dev.mako.vita.protocol.homePath
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.recentPrompts
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.namedPress
import dev.mako.vita.code.ui.softEnds
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.GitStatus
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.time.Instant
import kotlinx.serialization.json.JsonObject
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/** One choice of a new thread and what it is set to. [brief] is the same in fewer words. */
internal class SetupRow(val name: String, val value: String, val brief: String = value, val lead: (@Composable () -> Unit)? = null, val onClick: () -> Unit)

private val RowText = 20.dp

/** Where all choices together lead, as "~/shop · new worktree from main · Studio". Null while there is no project. */
internal fun destinationOf(project: ProjectShell?, place: TaskPlace?, isGit: Boolean, checkedOut: String?, defaultBranch: String?, machine: String): String? {
    if (project == null || place == null) return null
    if (project.isScratch) return Language.resources.getString(R.string.composer_no_project) + " · " + machine
    val branch = when {
        place.newWorktree && !isGit -> Language.resources.getString(R.string.composer_new_worktree)
        place.pullRequest != null || isGit && (place.worktreePath == null || place.branch != null) -> placeWords(place, checkedOut, defaultBranch)
        else -> null
    }
    return listOfNotNull(homePath(place.worktreePath ?: project.workspaceRoot), branch, machine).joinToString(" · ")
}

/** One line, cut in its middle, so that neither the folder nor the computer is lost. */
@Composable
private fun Destination(words: String) = BasicText(
    stringResource(R.string.composer_destination, words), Modifier.fillMaxWidth().padding(start = RowText, end = RowText, top = 2.dp, bottom = 10.dp),
    Vita.type.small.copy(color = Vita.colors.muted), maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis,
)

/** What a new thread will use, each with its value of now. Touching one opens its choices. Above the last one, the start, stands the [destination]. */
@Composable
internal fun SetupRows(rows: List<SetupRow>, enabled: Boolean, destination: String? = null) {
    val colors = Vita.colors
    Column(Modifier.fillMaxWidth()) {
        rows.forEachIndexed { index, row ->
            if (index == rows.lastIndex && destination != null) Destination(destination)
            Row(
                Modifier.fillMaxWidth().drawBehind {
                    if (index > 0) drawRect(colors.ink, Offset(RowText.toPx(), 0f), Size(this.size.width - RowText.toPx() * 2, 1.dp.toPx()), alpha = 0.06f)
                }.touchRow(enabled, inset = 8.dp) { row.onClick() }.clearAndSetSemantics { contentDescription = "${row.name}: ${row.value}"; role = Role.Button; if (enabled) onClick { row.onClick(); true } else disabled() }
                    .heightIn(min = 48.dp).padding(horizontal = RowText),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(row.name, Vita.type.row, color = if (enabled) colors.ink else colors.faint, maxLines = 1)
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                    row.lead?.invoke()
                    Text(row.value, Vita.type.value, Modifier.weight(1f, fill = false), color = if (enabled) colors.muted else colors.faint, maxLines = 1)
                }
            }
        }
    }
}

/** What the folder row says: where the agent works, and what that means for the files. */
internal class FolderWords(val value: String, val fact: String?, val path: Boolean = false, val short: String)

@Composable
internal fun folderWords(place: TaskPlace?, project: ProjectShell?, isGit: Boolean, status: GitStatus?, defaultBranch: String?): FolderWords {
    val root = project?.workspaceRoot
    val branch = place?.branch ?: defaultBranch ?: "…"
    val path = place?.worktreePath
    val pull = place?.pullRequest
    val short = if (place != null && isGit && (path == null || place.branch != null)) placeWords(place, status?.branch, defaultBranch) else path?.trimEnd('/', '\\')?.substringAfterLast('/')?.substringAfterLast('\\')
    return when {
        pull != null -> FolderWords(stringResource(R.string.composer_worktree_of_pull, pullLabel(pull)), stringResource(R.string.composer_its_own_copy), short = short.orEmpty())
        place?.newWorktree == true -> FolderWords(stringResource(if (place.fromRemote) R.string.composer_new_worktree_from_the_remote else R.string.composer_new_worktree_from, branch), stringResource(R.string.composer_its_own_copy), short = short.orEmpty())
        path != null -> FolderWords(if (place.branch != null) stringResource(R.string.composer_worktree_called, place.branch.orEmpty()) else short.orEmpty(), path, path = true, short = short.orEmpty())
        place?.switchTo != null -> FolderWords(stringResource(R.string.composer_the_project_folder_to, place.switchTo.orEmpty()), root, path = true, short = short ?: place.switchTo.orEmpty())
        else -> {
            val here = place?.branch ?: status?.branch
            FolderWords(
                if (isGit && here != null) stringResource(R.string.composer_the_project_folder_on, here) else stringResource(R.string.composer_the_project_folder),
                root, path = true, short = short ?: stringResource(R.string.composer_the_project_folder),
            )
        }
    }
}

internal fun pullLabel(reference: String): String = reference.substringAfterLast('/').let { if (it.isNotEmpty() && it.all(Char::isDigit)) "#$it" else it }

/** The limit that runs out first, as "38% left until 3:00 PM". Null when the account reports none. */
@Composable
internal fun limitWords(usage: JsonObject?): String? {
    val now = System.currentTimeMillis()
    val tightest = usage?.get("windows").arr().orEmpty().mapNotNull { it.obj() }.mapNotNull { window ->
        val reset = window["resetsAt"].str()
        val at = reset?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
        val used = (window["usedPercent"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
        if (at != null && at <= now) null else (100 - used.coerceIn(0.0, 100.0)) to reset
    }.minByOrNull { it.first } ?: return null
    val left = percent((tightest.first / 100).toFloat())
    val until = moment(tightest.second)
    return if (until == null) stringResource(R.string.composer_left, left) else stringResource(R.string.composer_left_until, left, until)
}

/** Something to begin with instead of an empty field. With a [sign] it begins a word that opens a menu. */
internal class Start(val label: String, val icon: String, val sign: String? = null, val onClick: () -> Unit = {})

/** The same choices on one line, for where the keyboard or large text leaves no room for rows. */
@Composable
internal fun SetupLine(rows: List<SetupRow>, enabled: Boolean) {
    val colors = Vita.colors
    val scroll = rememberScrollState()
    Row(Modifier.fillMaxWidth().softEnds(colors.sheet, scroll, across = true).horizontalScroll(scroll).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        rows.forEachIndexed { index, row ->
            if (index > 0) Text("·", Vita.type.label, Modifier.clearAndSetSemantics { }, color = colors.faint)
            Row(
                Modifier.namedPress("${row.name}: ${row.value}", enabled) { row.onClick() }.heightIn(min = 48.dp).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) { Text(row.brief, Vita.type.label, color = if (index == 0 && enabled) colors.ink else colors.muted, maxLines = 1) }
        }
    }
}

/** Tasks and messages written before, here or on any computer that has this project, the newest first. */
@Composable
internal fun PromptSheet(sent: List<SentPrompt>, place: TaskPlace?, onPick: (String) -> Unit, close: () -> Unit) {
    val graph = LocalGraph.current
    val here = place?.let { "${it.environmentId}/${it.projectId}" }
    val written by produceState<List<String>?>(null, here) {
        value = if (place == null) emptyList() else runCatching { graph.environments.recentPrompts(place.environmentId, place.projectId).map { it.text } }.getOrDefault(emptyList())
    }
    val rows = remember(sent, written) { (sent.filter { it.project == here }.map { it.text } + written.orEmpty() + sent.filter { it.project != here }.map { it.text }).map { it.trim() }.filter { it.isNotEmpty() }.distinct() }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp)) {
        Text(stringResource(R.string.composer_earlier_prompts), Vita.type.title, Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        LazyColumn(Modifier.heightIn(max = 480.dp)) {
            items(rows, key = { it }) { text ->
                Text(text, Vita.type.body, Modifier.animateItem().fillMaxWidth().touchRow(label = Language.resources.getString(R.string.composer_use_again)) { onPick(text); close() }.padding(horizontal = 24.dp, vertical = 12.dp), maxLines = 4)
            }
            if (rows.isEmpty()) item {
                if (written == null) Box(Modifier.padding(24.dp)) { Dots() }
                else Text(stringResource(R.string.composer_no_prompts_yet), Vita.type.body, Modifier.padding(horizontal = 24.dp, vertical = 20.dp), color = Vita.colors.muted)
            }
        }
    }
}
