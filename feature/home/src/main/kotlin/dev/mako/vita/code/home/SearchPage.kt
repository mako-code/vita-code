package dev.mako.vita.code.home

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.Empty
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.IconTile
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalHomeFrame
import dev.mako.vita.code.ui.LocalTabShown
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.WithoutHero
import dev.mako.vita.code.ui.cardGround
import dev.mako.vita.code.ui.cardPlaces
import dev.mako.vita.code.ui.rememberListCards
import dev.mako.vita.code.ui.edgeFade
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.SearchFrame
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.matchesText

/** Things to do that a search finds by name. ">" in front looks only for these. */
private class Command(@param:StringRes val name: Int, val icon: String, val run: () -> Unit)

private fun commands(parts: HomeParts): List<Command> = listOf(
    Command(R.string.home_new_thread, Icons.Plus) { parts.navigator.open(Route.NewThread()) },
    Command(R.string.home_command_project, Icons.Folder) { parts.navigator.open(Route.AddProject()) },
    Command(R.string.home_arrange, HomeIcons.Handle) { parts.navigator.arrange(parts.actions) },
    Command(dev.mako.vita.code.core.R.string.core_gallery, Icons.Pictures) { parts.navigator.open(Route.Pictures()) },
    Command(R.string.home_bookmarks, Icons.Pin) { parts.navigator.open(Route.Bookmarks) },
    Command(R.string.home_archived_threads, Icons.Archive) { parts.navigator.open(Route.Archive()) },
    Command(R.string.home_command_settings, Icons.Gear) { parts.navigator.open(Route.Settings()) },
    Command(R.string.home_add_computer, Icons.Machine) { parts.navigator.open(Route.Pair()) },
    Command(R.string.home_command_issue, Icons.Issue) { parts.actions.triage() },
)

/** Apart from the page, so that one that opens over it composes only this anew. */
@Composable
private fun OnBack(leave: () -> Unit) = BackHandler(LocalTabShown.current && !LocalHomeFrame.current.under, leave)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SearchPage(parts: HomeParts, list: LazyListState, padding: PaddingValues, away: () -> Float = { 0f }) {
    val store = parts.store
    val result by store.search.collectAsStateWithLifecycle()
    val history by store.graph.prefs.state(HomePrefs.searches)
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = WindowInsets.isImeVisible
    var text by remember { mutableStateOf(TextFieldValue(store.query.value, TextRange(0, store.query.value.length))) }
    val top = remember { Place() }
    fun type(next: TextFieldValue) {
        text = next
        store.query.value = next.text
    }
    LaunchedEffect(Unit) {
        if (store.query.value.isEmpty()) focus.requestFocus()
    }
    LaunchedEffect(list) { snapshotFlow { list.isScrollInProgress }.collect { if (it) focusManager.clearFocus() } }
    // This handler is younger than those of the page around it, so what they would close comes first here too.
    OnBack {
        val ui = parts.ui
        if (keyboard) focusManager.clearFocus() else if (ui.selected != null) ui.selected = null else if (ui.openSwipe != null) ui.openSwipe = null else ui.leaveSearch(store)
    }

    // The wave belongs to the headline, and there is none here.
    WithoutHero()
    val resources = LocalResources.current
    val fieldName = stringResource(R.string.home_search_threads)
    val actionsOnly = text.text.trimStart().startsWith(">")
    val wanted = text.text.trim().removePrefix(">").trim()
    val found = if (actionsOnly || wanted.length >= 3) commands(parts).filter { matchesText(wanted, resources.getString(it.name)) } else emptyList()
    Column(Modifier.widthIn(max = 640.dp).fillMaxSize().placed(top).background(Vita.colors.ground).imePadding()) {
        Row(
            Modifier.fillMaxWidth().graphicsLayer {
                // From where its stand-in on the list was touched, and back there.
                val from = parts.ui.searchFrom ?: return@graphicsLayer
                translationY = away() * (from - (top.at?.takeIf { it.isAttached }?.positionInRoot()?.y?.plus(ToolsRoom.toPx()) ?: from))
            }.padding(start = 12.dp, end = 4.dp, top = ToolsRoom, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                text, { type(it) },
                Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = fieldName },
                textStyle = Vita.type.body.copy(color = Vita.colors.ink), cursorBrush = SolidColor(Vita.colors.ink), singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { store.remember(text.text); focusManager.clearFocus() }),
                decorationBox = { field ->
                    SearchFrame {
                        Box(Modifier.weight(1f)) {
                            if (text.text.isEmpty()) Text(result.within?.let { stringResource(R.string.home_search_in, it) } ?: stringResource(R.string.home_search), Vita.type.body, color = Vita.colors.muted, maxLines = 1)
                            field()
                        }
                        if (text.text.isNotEmpty()) IconButton(Icons.Close, stringResource(R.string.home_search_clear), tint = Vita.colors.muted) {
                            store.remember(text.text)
                            type(TextFieldValue(""))
                            focus.requestFocus()
                        }
                    }
                },
            )
            Box(Modifier.touchRow(label = stringResource(R.string.home_search_close), inset = 0.dp, onClick = { parts.ui.leaveSearch(store) }).heightIn(min = 48.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.home_cancel), Vita.type.label, color = Vita.colors.ink)
            }
        }
        val hits = if (text.text.isBlank() || actionsOnly) emptyList() else result.items
        val places = remember(hits) { cardPlaces(hits) { it.inCard } }
        val cards = rememberListCards(remember(hits, found) { hits.map { it.key } + "actions" + found.map { "command:${it.name}" } }, remember(places, found) { places + null + found.indices.map { place(it, found.size) } }, CardRound)
        LazyColumn(Modifier.weight(1f).fillMaxWidth().edgeFade(Vita.colors.ground, bottom = 32.dp).cardGround(cards), state = list, contentPadding = PaddingValues(bottom = padding.calculateBottomPadding())) {
            if (text.text.isBlank()) {
                if (history.isNotEmpty()) item(key = "recent") {
                    Rows(Modifier.padding(top = 8.dp), stringResource(R.string.home_search_recent)) {
                        history.forEach { past -> ValueRow(past) { type(TextFieldValue(past, TextRange(past.length))); focusManager.clearFocus() } }
                        ValueRow(stringResource(R.string.home_search_forget), danger = true) { store.graph.prefs[HomePrefs.searches] = emptyList() }
                    }
                }
                return@LazyColumn
            }
            if (!actionsOnly) {
                if (result.query == text.text && !result.searching && result.missing.isNotEmpty()) item(key = "missing") {
                    val total = result.missing.size + result.searched
                    val missed = sayCount(R.plurals.home_archive_missing, result.missing.size, sayList(result.missing))
                    val summary = if (total == 1) missed else stringResource(R.string.home_search_coverage, result.searched, total) + " " + missed
                    Row(Modifier.fillMaxWidth().padding(horizontal = Margin), verticalAlignment = Alignment.CenterVertically) {
                        Text(summary, Vita.type.small, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, color = Vita.colors.muted)
                        Button(stringResource(R.string.home_search_retry), tone = Tone.Quiet) { store.messages.retry() }
                    }
                }
                itemsIndexed(hits, key = { _, item -> item.key }, contentType = { _, item -> item::class }) { index, item ->
                    val at = places[index]
                    val card = Modifier.settling(this, fades = false)
                    when (item) {
                        is HomeItem.Label -> {
                            val selected = parts.ui.selected
                            if (selected == null) SectionLabel(item.text, card) else {
                                val group = hits.drop(index + 1).takeWhile { it !is HomeItem.Label }.mapNotNull { (it as? HomeItem.Row)?.row?.takeUnless { row -> row.launching }?.key }
                                if (group.isEmpty()) SectionLabel(item.text, card)
                                else SectionHead(item.text, dev.mako.vita.protocol.SectionCount(group.size), true, card, GroupChoice.of(group, selected)) { parts.ui.chooseGroup(group) }
                            }
                        }
                        is HomeItem.Row -> ThreadItem(item.row, parts, card.onCard(cards, item.key, at, item.row.tiled(parts.layout, selecting = false, bare())), at) { store.remember(text.text) }
                        is HomeItem.Unsent -> UnsentItem(item.row, parts, card.onCard(cards, item.key, at), at)
                        else -> Unit
                    }
                }
            }
            if (found.isNotEmpty()) item(key = "actions") { SectionLabel(stringResource(R.string.home_search_actions), Modifier.settling(this, fades = false)) }
            itemsIndexed(found, key = { _, command -> "command:${command.name}" }) { index, command ->
                val at = place(index, found.size)
                Beat(Modifier.settling(this, fades = false).onCard(cards, "command:${command.name}", at).touchRow { focusManager.clearFocus(); command.run() }.cardEnds(at), tile = { IconTile(command.icon, MarkSize) }) {
                    Text(stringResource(command.name), Vita.type.row, it, maxLines = 2)
                }
            }
            if (actionsOnly) return@LazyColumn
            val state = when {
                result.query != text.text -> null
                result.missing.isNotEmpty() && result.searched == 0 && !result.searching -> null
                result.searching && result.items.isEmpty() -> R.string.home_search_running
                result.items.isEmpty() && found.isEmpty() -> R.string.home_nothing_found
                else -> null
            }
            if (state == R.string.home_nothing_found) item(key = "nothing") {
                Empty(
                    stringResource(state), stringResource(R.string.home_search_none, text.text.trim()),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite }, action = stringResource(R.string.home_archive_search),
                ) {
                    focusManager.clearFocus()
                    store.remember(text.text)
                    parts.navigator.open(Route.Archive(store.graph.prefs[HomePrefs.filter].environmentId, text.text.trim()))
                }
            }
            else if (state != null) item(key = "state") {
                Text(stringResource(state), Vita.type.body.copy(textAlign = TextAlign.Center), Modifier.semantics { liveRegion = LiveRegionMode.Polite }.fillMaxWidth().padding(horizontal = 28.dp, vertical = 36.dp), color = Vita.colors.muted)
            }
        }
    }
}
