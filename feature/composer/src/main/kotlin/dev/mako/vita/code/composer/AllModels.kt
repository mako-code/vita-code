package dev.mako.vita.code.composer

import dev.mako.vita.code.ui.LocalGraph
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.ui.BestFirst
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Star
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.kit.BarRows
import dev.mako.vita.code.ui.kit.NameRow
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.softEnds
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.CatalogModel
import dev.mako.vita.protocol.CatalogProvider
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.searchModels
import java.io.IOException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Every model of every agent the thread may use. What can be set for the one in use stands on the first level. */
@Composable
internal fun AllModels(
    catalog: ModelCatalog,
    connection: EnvironmentConnection?,
    cwd: String?,
    selection: ModelSelection?,
    /** The account a running thread is bound to, or null when any may take over. */
    boundTo: String?,
    /** Favorites that are not confirmed yet. */
    starred: Map<String, Boolean>,
    onStar: (CatalogModel) -> Unit,
    onBack: () -> Unit,
    onChoose: (CatalogModel) -> Unit,
) {
    val colors = Vita.colors
    val scope = rememberCoroutineScope()
    val offered = remember(catalog, boundTo) { (if (boundTo == null) catalog.providers else catalog.within(boundTo)).filter { !it.off } }
    val current = catalog.model(selection)
    val start = remember { current }
    val models = remember(offered, start) { offered.filter { it.problem == null }.flatMap { it.models }.filter { !it.hidden || it.key == start?.key }.distinctBy { it.key } }
    var asked by rememberSaveable { mutableStateOf<String?>(null) }
    val agent = offered.find { it.instanceId == asked } ?: offered.find { it.instanceId == current?.instanceId } ?: offered.firstOrNull()
    var finding by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var older by rememberSaveable { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val searches = finding && query.isNotBlank()
    // As it was when this was opened, so that no row moves away from under a finger.
    val prefs = LocalGraph.current.prefs
    val used = remember { prefs[ComposerPrefs.recentModels] }

    suspend fun refresh(byHand: Boolean, instance: String? = null) {
        val computer = connection ?: return
        refreshing = byHand
        try {
            if (!byHand && computer.descriptor.value?.has("modelCatalogRefresh") == true) {
                computer.call("server.refreshProviders", buildJsonObject { put("modelCatalogOnly", true) })
            } else if (byHand) {
                computer.call("server.refreshProviders", buildJsonObject { put("refreshModels", true) })
                if (cwd != null && instance != null) computer.call("server.refreshProviders", buildJsonObject { put("instanceId", instance); put("cwd", cwd); put("fresh", true) })
            }
            note = null
        } catch (_: IOException) {
            if (byHand) note = Language.resources.getString(R.string.composer_isnt_connected_so_this_list_may_be, computer.saved.label)
        } catch (error: RpcException) {
            if (byHand) note = Language.resources.getString(R.string.composer_the_models_could_not_be_refreshed, error.message.orEmpty())
        } finally {
            refreshing = false
        }
    }
    LaunchedEffect(Unit) { refresh(byHand = false) }
    fun leaveSearch() {
        finding = false
        query = ""
    }
    BackHandler(finding) { leaveSearch() }

    // Whoever types must not see the card jump with every letter, so it keeps the height it had.
    val held = remember { intArrayOf(0) }
    Column(
        Modifier.fillMaxWidth().layout { measurable, constraints ->
            val placed = measurable.measure(constraints.copy(minHeight = if (finding) held[0].coerceAtMost(constraints.maxHeight) else 0))
            if (!finding) held[0] = placed.height
            layout(placed.width, placed.height) { placed.place(0, 0) }
        },
    ) {
        Head(finding, query, { query = it }, onBack = { if (finding) leaveSearch() else onBack() }, onFind = { if (finding) leaveSearch() else finding = true })
        if (!searches) {
            if (offered.size > 1) Segments(
                offered.map { accountWord(it, offered) ?: it.name }, offered.indexOf(agent), Modifier.padding(horizontal = 12.dp),
                lead = { ModelMark(offered[it].driver, 16.dp) }, scrolls = true,
            ) { asked = offered[it].instanceId; older = false }
            if (agent != null) Limit(agent, current?.takeIf { it.instanceId == agent.instanceId })
        }
        val rows = if (searches) searchModels(models, query) else models.filter { it.instanceId == agent?.instanceId }
        val listed = if (searches || older) rows else rows.filter { !it.legacy || starred[it.key] ?: it.favorite || it.key == current?.key }
        // A computer sends them by name or as the user ordered them, and each backend has one heading.
        val backends = listed.mapNotNull { it.backend }.distinct()
        val recent = if (searches) emptyList() else recentOf(listed, used)
        val shown = if (searches) listed else recent + (listed - recent.toSet()).sortedBy { backends.indexOf(it.backend) }
        val list = remember(agent?.instanceId, searches) { LazyListState() }
        BestFirst(list, query, shown)
        BarRows(Modifier.weight(1f, fill = false).padding(horizontal = 4.dp).softEnds(colors.sheet, list)) {
            LazyColumn(Modifier.fillMaxWidth(), list) {
                if (rows.isEmpty()) item("empty") {
                    val why = if (searches) stringResource(R.string.composer_no_model_matches, query.trim()) else agent?.problem ?: stringResource(R.string.composer_no_models_here_yet)
                    Text(why, Vita.type.body, Modifier.padding(horizontal = 20.dp, vertical = 16.dp), color = colors.muted)
                }
                var backend: String? = null
                shown.forEachIndexed { index, model ->
                    if (recent.isNotEmpty() && index == 0) item("recent", "heading") { Heading(stringResource(R.string.composer_recent_models)) }
                    if (recent.isNotEmpty() && index == recent.size && model.backend == null) item("others", "heading") { Heading(stringResource(R.string.composer_other_models)) }
                    if (!searches && index >= recent.size && model.backend != null && model.backend != backend) {
                        backend = model.backend
                        val name = model.backend.orEmpty()
                        item("backend:$name", "heading") {
                            Heading(name, agent?.backends?.get(name))
                        }
                    }
                    item("model:${model.key}", "model") {
                        ModelRow(model, model.key == current?.key, runsOn(catalog.provider(model.instanceId), connection?.saved?.label), starred[model.key] ?: model.favorite, of = if (searches) accountWord(catalog.provider(model.instanceId)!!, offered) ?: model.provider else null, onStar = { onStar(model) }.takeIf { connection != null }) { onChoose(model) }
                    }
                }
                if (!searches) item("more") {
                    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
                        if (shown.size < rows.size || older) Quiet(if (older) stringResource(R.string.composer_show_fewer_2) else pluralStringResource(R.plurals.composer_show_older_models, rows.size - shown.size, rows.size - shown.size)) { older = !older }
                        if (connection != null) if (refreshing) Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) { Dots() } else Quiet(stringResource(R.string.composer_refresh), stringResource(R.string.composer_refresh_models)) { scope.launch { refresh(byHand = true, instance = agent?.instanceId) } }
                    }
                }
                val said = listOfNotNull(note, agent?.needsUpdate?.filter { name -> rows.none { it.name == name && it.unavailable != null } }?.takeIf { it.isNotEmpty() && connection != null }?.let { stringOf(R.string.composer_update_on_to_use, agent.name, connection!!.saved.label, listed(it)) })
                if (!searches && said.isNotEmpty()) item("notes") {
                    Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { said.forEach { Text(it, Vita.type.small, color = colors.muted) } }
                }
                if (!searches && agent?.sharesPlan == true) item("plan") { PlanRow(agent) }
            }
        }
    }
}

/** The models of [listed] that were [used] last, three at most. One that can't be used now is not among them. */
internal fun recentOf(listed: List<CatalogModel>, used: List<String>): List<CatalogModel> =
    used.mapNotNull { key -> listed.find { it.key == key && it.unavailable == null } }.take(3)

/** Whose account a model runs with, and on which computer. */
internal fun runsOn(provider: CatalogProvider?, machine: String?): String? =
    listOfNotNull(provider?.name, provider?.account, machine).distinct().joinToString(" · ").ifEmpty { null }

@Composable
private fun Heading(name: String, note: String? = null) = Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 4.dp)) {
    Text(name, Vita.type.label, Modifier.semantics { heading() }, color = Vita.colors.muted)
    if (note != null) Text(note, Vita.type.small, color = Vita.colors.amber)
}

private fun stringOf(id: Int, vararg parts: Any): String = Language.resources.getString(id, *parts)

/** Back and the title, or the field that has its place while somebody looks for a model. */
@Composable
private fun Head(finding: Boolean, query: String, onQuery: (String) -> Unit, onBack: () -> Unit, onFind: () -> Unit) {
    val colors = Vita.colors
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val label = stringResource(R.string.composer_find_a_model)
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(Icons.Back, stringResource(R.string.composer_back), onClick = onBack)
        AnimatedContent(finding, Modifier.weight(1f).padding(start = 4.dp), { HandedOver.come.togetherWith(HandedOver.leave).using(null) }, Alignment.CenterStart, label = "head") { field ->
            if (field) {
                LaunchedEffect(Unit) { runCatching { focus.requestFocus() }; keyboard?.show() }
                BasicTextField(
                    query, onQuery, Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = label },
                    textStyle = Vita.type.body.copy(color = colors.ink), cursorBrush = SolidColor(colors.ink), singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) Text(label, Vita.type.body, Modifier.clearAndSetSemantics { }, color = colors.muted, maxLines = 1)
                            inner()
                        }
                    },
                )
            } else {
                Text(stringResource(R.string.composer_all_models), Vita.type.title, Modifier.fillMaxWidth().semantics { heading() }, maxLines = 1)
            }
        }
        IconButton(if (finding) Icons.Close else Icons.Search, if (finding) stringResource(R.string.composer_close) else label, tint = colors.muted, onClick = onFind)
    }
}

/** Says once for all models of the agent what is left of its limit, and until when. */
@Composable
private fun Limit(agent: CatalogProvider, model: CatalogModel?) {
    val about = model ?: agent.models.firstOrNull { it.default } ?: agent.models.firstOrNull() ?: return
    val left = remember(agent, about.slug) { agent.left(about.slug, System.currentTimeMillis()) }
    if (left == null || agent.problem != null) return Box(Modifier.height(6.dp)) { }
    val colors = Vita.colors
    val until = left.resetsAt?.let { until(it) }?.let { stringResource(R.string.composer_until, it) }
    val low = left.left <= LittleLeft
    Layout(
        {
            Text(stringResource(R.string.composer_left, percent(left.left)), Vita.type.small.copy(fontFeatureSettings = "tnum"), color = colors.muted)
            Text(until.orEmpty(), Vita.type.small, color = colors.muted)
            Spacer(Modifier.drawBehind {
                val round = CornerRadius(size.height / 2)
                val full = size.width * left.left
                drawRoundRect(colors.ink, cornerRadius = round, alpha = 0.12f)
                if (full > 0f) drawRoundRect(if (low) colors.amber else colors.ink, Offset(if (layoutDirection == LayoutDirection.Ltr) 0f else size.width - full, 0f), Size(full, size.height), round, alpha = if (low) 1f else 0.8f)
            })
        },
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) { }.padding(horizontal = 24.dp, vertical = 10.dp),
    ) { (much, end, bar), constraints ->
        val loose = constraints.copy(minWidth = 0)
        val one = much.measure(loose)
        val two = end.measure(loose)
        val gap = 10.dp.roundToPx()
        val wide = constraints.maxWidth - one.width - gap - if (two.width > 0) two.width + gap else 0
        // Between large words the bar would only be a point, so there each stands on its own line.
        if (wide < 28.dp.roundToPx()) return@Layout layout(constraints.maxWidth, one.height + two.height) {
            one.placeRelative(0, 0)
            two.placeRelative(0, one.height)
        }
        val line = bar.measure(Constraints.fixed(wide, 3.dp.roundToPx()))
        val high = maxOf(one.height, two.height)
        layout(constraints.maxWidth, high) {
            one.placeRelative(0, (high - one.height) / 2)
            line.placeRelative(one.width + gap, (high - line.height) / 2)
            two.placeRelative(constraints.maxWidth - two.width, (high - two.height) / 2)
        }
    }
}

@Composable
private fun Quiet(words: String, spoken: String = words, onClick: () -> Unit) =
    Text(words, Vita.type.label, Modifier.semantics { role = Role.Button; contentDescription = spoken }.press(onClick = onClick).heightIn(min = 48.dp).wrapContentHeight(), color = Vita.colors.muted)

@Composable
private fun ModelRow(model: CatalogModel, on: Boolean, /** Its account and its computer. */ runs: String?, favorite: Boolean, /** Its agent, where that is not clear. */ of: String?, onStar: (() -> Unit)?, onClick: () -> Unit) {
    val words = listOfNotNull(
        of, if (of != null) model.backend else null, if (model.default) stringResource(R.string.composer_default_2) else null,
        if (model.legacy) stringResource(R.string.composer_older) else null, if (model.hidden) stringResource(R.string.composer_hidden) else null,
    )
    NameRow(
        // The sign beside its agent says who makes it.
        model.name.removePrefix("Claude "), words.joinToString(" · ").ifEmpty { null }, model.unavailable ?: runs, enabled = model.unavailable == null, chosen = on,
        trailing = if (onStar == null) null else ({
            val label = stringResource(if (favorite) R.string.composer_remove_from_favorites else R.string.composer_add_to_favorites, model.name)
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.requiredSize(48.dp).semantics { contentDescription = label; role = Role.Button }.press(onClick = onStar), contentAlignment = Alignment.Center) { Star(favorite, color = if (favorite) Vita.colors.ink else Vita.colors.muted) }
            }
        }),
        onClick = onClick,
    )
}

/** Says whose allowance the work uses, and what comes with that once it is tapped. */
@Composable
private fun PlanRow(provider: CatalogProvider) {
    val links = LocalUriHandler.current
    var open by rememberSaveable(provider.instanceId) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.composer_uses_your_chatgpt_plan), Vita.type.small, Modifier.weight(1f).press { open = !open }.heightIn(min = 48.dp).padding(vertical = 15.dp), color = Vita.colors.muted)
            Text(stringResource(R.string.composer_manage_usage), Vita.type.label, Modifier.semantics { role = Role.Button }.press { runCatching { links.openUri("https://chatgpt.com/#settings/Usage") } }.heightIn(min = 48.dp).padding(vertical = 15.dp))
        }
        androidx.compose.animation.AnimatedVisibility(open) {
            Text(
                listOfNotNull(provider.account, stringResource(R.string.composer_credits_and_limits_are_managed_in_chatgpt)).joinToString("\n"),
                Vita.type.small, Modifier.padding(bottom = 10.dp), color = Vita.colors.muted,
            )
        }
    }
}
