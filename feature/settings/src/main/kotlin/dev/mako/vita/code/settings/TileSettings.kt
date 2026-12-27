package dev.mako.vita.code.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.RowItem
import dev.mako.vita.code.data.RowLine
import dev.mako.vita.code.data.RowToken
import dev.mako.vita.code.data.ThreadRowLayout
import dev.mako.vita.code.ui.FactLine
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.ThreadTile
import dev.mako.vita.code.ui.TileThread
import dev.mako.vita.code.ui.ago
import dev.mako.vita.code.ui.cardRow
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ThingRow
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.sign.TileProject
import dev.mako.vita.code.ui.sign.TilePrefs
import dev.mako.vita.code.ui.sign.TileShow
import dev.mako.vita.code.ui.sign.tile
import dev.mako.vita.code.ui.strand.asks
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.ThreadStatus

internal val TileShow.title: Int
    get() = when (this) {
        TileShow.SignProgress -> R.string.settings_tile_sign_progress
        TileShow.Sign -> R.string.settings_tile_sign
        TileShow.State -> R.string.settings_tile_state
        TileShow.Agent -> R.string.settings_tile_agent
        TileShow.Emoji -> R.string.settings_tile_emoji
        TileShow.Letter -> R.string.settings_tile_letter
        TileShow.Nothing -> R.string.settings_tile_nothing
    }

/** Everything a tile can show, each with what the first example would look like. */
@Composable
internal fun TileChoices() {
    val graph = LocalGraph.current
    val show = graph.tiles.look.show
    val example = remember(graph) { graph.sampleProjects().first().tile }
    // Colors chosen for this one project would hide what an emoji or a letter looks like.
    val plain = example.copy(key = "")
    TileShow.entries.forEach { one ->
        ThingRow(
            stringResource(one.title), modifier = Modifier.semantics { role = Role.RadioButton }, chosen = one == show,
            lead = { if (one == TileShow.Nothing) Spacer(Modifier.size(30.dp)) else ThreadTile(if (one == TileShow.Emoji || one == TileShow.Letter) plain else example, SampleState.Works.thread, 30.dp, show = one) },
        ) { graph.prefs[TilePrefs.show] = one }
    }
}

/** What the three examples are about, so that every kind of tile has something to tell. */
private enum class SampleState(val thread: TileThread) {
    Works(TileThread(ThreadStatus.Working, "claudeAgent", "1")),
    Asks(TileThread(ThreadStatus.Approval, "codex")),
    Rests(TileThread(ThreadStatus.Ready, "claudeAgent")),
}

/** The project of an example: one of the user's own, or a made-up one. */
@Immutable
private class SampleProject(val tile: TileProject, val name: String)

private fun Graph.sampleProjects(): List<SampleProject> {
    val own = environments.connections.value.orEmpty().flatMap { machine -> machine.shell.value.projects.values.filter { it.archivedAt == null }.map { machine.id to it } }
        .sortedByDescending { it.second.updatedAt }.mapNotNull { (id, project) -> project.tile(id)?.let { SampleProject(it, project.title) } }.distinctBy { it.name }
    val made = SampleRows.map { it.project }.distinct().map { SampleProject(TileProject("sample/$it", it, null, null), it) }
    return (own + made.filter { one -> own.none { it.name == one.name } }).take(SampleState.entries.size)
}

private class Sample(val title: Int, val project: String, val machine: String, val branch: String, val pull: String?, val issue: String?, val agent: String, val helpers: Int, val minutes: Long)

private val SampleRows = listOf(
    Sample(R.string.settings_sample_1, "shop", "Studio", "checkout-v2", "#128", "SHOP-41", "Codex", 0, 180),
    Sample(R.string.settings_sample_2, "search", "Laptop", "main", null, null, "Claude", 2, 12),
    Sample(R.string.settings_sample_3, "mailer", "Studio", "email-dark", "#64", null, "OpenCode", 0, 2880),
    Sample(R.string.settings_sample_4, "shop", "Server", "db-driver", null, "SHOP-57", "Codex", 1, 0),
    Sample(R.string.settings_sample_5, "docs", "Laptop", "notes", "#9", null, "Claude", 0, 300),
)

/** Made-up threads in the user's own projects, as the list would show them now. A tap brings other ones. */
@Composable
internal fun Samples(layout: ThreadRowLayout, own: Boolean) {
    val graph = LocalGraph.current
    val bare = graph.tiles.look.show == TileShow.Nothing
    var from by rememberSaveable { mutableIntStateOf(0) }
    val projects = remember(graph) { graph.sampleProjects() }
    Box(Modifier.padding(bottom = 12.dp).press(label = stringResource(R.string.settings_samples_other)) { from++ }) {
        Rows {
            SampleState.entries.forEachIndexed { index, state ->
                val sample = SampleRows[(from + index) % SampleRows.size]
                val project = projects[index % projects.size]
                val tiled = !bare && (!own || layout[RowLine.Top].firstOrNull()?.item == RowItem.ProjectIcon)
                Row(Modifier.cardRow(if (tiled) RowEdge + SampleTile + 12.dp else RowEdge).fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = RowEdge, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (tiled) ThreadTile(project.tile, state.thread, SampleTile)
                    Box(Modifier.weight(1f).padding(start = if (tiled) 12.dp else 0.dp)) { if (own) OwnLines(sample, project, state, layout, tiled) else Beat(sample, project, state) }
                }
            }
        }
    }
}

private val SampleTile = 36.dp

/** The rhythm of a list nobody has changed: a name, a time, and one line of words. */
@Composable
private fun Beat(sample: Sample, project: SampleProject, state: SampleState) = Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    val large = largeText()
    val time = @Composable {
        val minutes = if (state == SampleState.Works) 2 else if (state == SampleState.Asks) 1 else sample.minutes
        Text(ago(0, minutes * 60_000), Vita.type.value, color = if (state == SampleState.Works) Vita.colors.iris else Vita.colors.muted, maxLines = 1)
    }
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(sample.title), Vita.type.row, Modifier.weight(1f), maxLines = if (large) 2 else 1)
        if (!large) time()
    }
    if (large) time()
    val words = when (state) {
        SampleState.Works -> stringResource(R.string.settings_tile_works)
        SampleState.Asks -> stringResource(R.string.settings_tile_asks)
        SampleState.Rests -> sample.branch
    }
    if (state == SampleState.Asks) Text(words, Vita.type.small, color = Vita.asks, maxLines = 1) else Text("${project.name} · $words", Vita.type.small, color = Vita.colors.muted, maxLines = 1)
}

private fun Sample.has(token: RowToken): Boolean = when (token.item) {
    RowItem.PullRequest -> pull != null
    RowItem.Issues -> issue != null
    RowItem.Subagents -> helpers > 0
    RowItem.Terminals -> false
    else -> true
}

/** The lines somebody has put together. */
@Composable
private fun OwnLines(sample: Sample, project: SampleProject, state: SampleState, layout: ThreadRowLayout, tiled: Boolean) {
    val bare = LocalGraph.current.tiles.look.show == TileShow.Nothing
    val titleLine = layout.find(RowItem.Title.wire)?.first ?: RowLine.Top
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        listOf(RowLine.Top, RowLine.Middle, RowLine.Bottom).forEach { line ->
            val tokens = layout[line].let { if (tiled && line == RowLine.Top) it.drop(1) else it }.filter { !bare || it.item != RowItem.ProjectIcon }
            // A line with nothing to say for a thread folds away, unless every row should be as tall.
            val says = tokens.any { it.item != RowItem.Provider && it.item != RowItem.Spacer && sample.has(it) }
            if (tokens.isEmpty() || (!says && line != RowLine.Top && line != titleLine && !layout.sameHeight)) return@forEach
            val shown = tokens.filter(sample::has)
            if (shown.none { it.item == RowItem.Title }) return@forEach FactLine(shown.map { it.item }) {
                shown.forEach { if (it.item == RowItem.Spacer) Spacer(Modifier) else if (it.item == RowItem.ProjectIcon) ThreadTile(project.tile, state.thread, 18.dp) else SampleFact(sample, project, it) }
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                shown.forEach { token ->
                    when (token.item) {
                        RowItem.Spacer -> Spacer(Modifier.weight(1f))
                        RowItem.Title -> Text(stringResource(sample.title), Vita.type.row, Modifier.weight(1f), maxLines = if (token.form == "wrap") 2 else 1)
                        RowItem.ProjectIcon -> ThreadTile(project.tile, state.thread, 18.dp)
                        else -> SampleFact(sample, project, token)
                    }
                }
            }
        }
    }
}

@Composable
private fun SampleFact(sample: Sample, project: SampleProject, token: RowToken) {
    val icon = when (token.item) {
        RowItem.Environment -> Icons.Machine
        RowItem.Branch -> Icons.Branch
        RowItem.PullRequest -> Icons.PullRequest
        RowItem.Issues -> Icons.Issue
        else -> null
    }
    val text = when (token.item) {
        RowItem.ProjectName -> project.name
        RowItem.Environment -> sample.machine.takeIf { token.form != "compact" }
        RowItem.Branch -> sample.branch.takeIf { token.form != "compact" }
        RowItem.PullRequest -> sample.pull
        RowItem.Issues -> sample.issue
        RowItem.Provider -> sample.agent
        RowItem.Subagents -> "+${sample.helpers}"
        RowItem.Time -> ago(0, sample.minutes * 60_000)
        else -> null
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (icon != null) Icon(icon, size = 14.dp, color = Vita.colors.muted)
        if (text != null) Text(text, Vita.type.small, color = Vita.colors.muted, maxLines = 1)
    }
}
