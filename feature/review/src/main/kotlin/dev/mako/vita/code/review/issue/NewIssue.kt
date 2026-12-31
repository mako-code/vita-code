package dev.mako.vita.code.review.issue

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.IssueAddress
import dev.mako.vita.code.data.IssueDrafts
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.pairing
import dev.mako.vita.code.review.Links
import dev.mako.vita.code.review.Answer
import dev.mako.vita.code.review.QuietAction
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.Trouble
import dev.mako.vita.code.review.WritingField
import dev.mako.vita.code.review.ask
import dev.mako.vita.code.review.confirmed
import dev.mako.vita.code.review.has
import dev.mako.vita.code.review.may
import dev.mako.vita.code.review.oneLine
import dev.mako.vita.code.review.online
import dev.mako.vita.code.review.rememberAnswer
import dev.mako.vita.code.review.rememberSending
import dev.mako.vita.code.review.review
import dev.mako.vita.code.review.say
import dev.mako.vita.code.review.sayList
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.CardRows
import dev.mako.vita.code.ui.HoldSheet
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.ago
import dev.mako.vita.code.ui.kit.ThingRow
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.layoutWider
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.review.CreatedIssue
import dev.mako.vita.protocol.review.IssueCapabilities
import dev.mako.vita.protocol.review.IssueDestination
import dev.mako.vita.protocol.review.IssueDraft
import dev.mako.vita.protocol.review.IssueEntry
import dev.mako.vita.protocol.review.IssueFilters
import dev.mako.vita.protocol.review.IssueListResult
import dev.mako.vita.protocol.review.IssueTemplates
import dev.mako.vita.protocol.review.destinations
import dev.mako.vita.protocol.review.folded
import dev.mako.vita.protocol.review.possibleIssues
import dev.mako.vita.protocol.review.trackerLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

private data class Place(val machine: EnvironmentConnection, val destination: IssueDestination) {
    val address = IssueAddress(machine.saved.pairing, destination.scope)
    val name get() = address.scope.scope
    val detail get() = with(address.scope) {
        listOfNotNull(machine.shell.value.projects[projectId]?.title?.takeUnless { it == scope }, host ?: trackerLabel(tracker), machine.saved.label).joinToString(" · ")
    }
}

@Composable
private fun available(model: IssueListModel): List<Place> {
    val all by LocalGraph.current.environments.connections.collectAsStateWithLifecycle()
    val computers = all.orEmpty().filter { it.online() && it.may(Scope.SourceControlWrite) && it.has("issues") }
    return model.destinations.mapNotNull { (id, site) -> computers.find { it.id == id }?.let { Place(it, site) } }
        .sortedBy { it.name.lowercase() }
}

/** This belongs to the list tools, so an empty project can get its first issue. */
@Composable
internal fun NewIssueAction(model: IssueListModel) {
    val choices = available(model)
    if (choices.isEmpty()) return
    val navigator = LocalNavigator.current
    val drafts = LocalGraph.current.issueDrafts
    val saved by drafts.all.collectAsStateWithLifecycle()
    val resume = choices.singleOrNull()?.let { place -> saved.orEmpty().any { it.address == place.address } } == true
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).touchRow {
            navigator.sheet { close ->
                var place by remember { mutableStateOf(choices.singleOrNull()) }
                val here = place
                if (here == null) ChoosePlace(available(model), drafts) { place = it }
                else key(here.address) { NewIssueSheet(here, drafts, close) { (here.machine.id to here.destination) in model.destinations } }
            }
        }.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (resume) Icons.Draft else Icons.Plus, size = 18.dp)
        Text(say(if (resume) R.string.review_resume_issue else R.string.review_new_issue), Vita.type.label)
    }
}

@Composable
private fun ChoosePlace(places: List<Place>, drafts: IssueDrafts, choose: (Place) -> Unit) {
    var query by remember { mutableStateOf("") }
    val needle = folded(query.trim())
    val saved by drafts.all.collectAsStateWithLifecycle()
    val shown = places.filter { needle in folded(it.name) || needle in folded(it.detail) }
    SheetBody(say(R.string.review_new_issue)) {
        if (places.size > 6 || query.isNotEmpty()) TextBox(query, { query = it }, say(R.string.review_search), leading = Icons.Search)
        if (shown.isEmpty()) Text(say(if (places.isEmpty()) R.string.review_connect_to_change else R.string.review_nothing_matches), Vita.type.body, Modifier.padding(4.dp, 12.dp), color = Vita.colors.muted)
        LazyColumn(Modifier.weight(1f, fill = false).layoutWider(16.dp)) {
            items(shown) { place ->
                val detail = if (saved.orEmpty().none { it.address == place.address }) place.detail else say(R.string.review_draft) + " · " + place.detail
                ThingRow(place.name, detail) { choose(place) }
            }
        }
    }
}

@Composable
fun IssueDraftSheet(address: IssueAddress, close: () -> Unit) {
    val graph = LocalGraph.current
    val machines by graph.environments.connections.collectAsStateWithLifecycle()
    val machine = machines.orEmpty().find { it.saved.pairing == address.pairing }
    if (machine == null) {
        SheetBody(say(R.string.review_new_issue)) { Text(say(R.string.review_connect_to_change), Vita.type.body) }
        return
    }
    // A draft remembers the exact destination, never the permission to write there.
    val input = remember(address) { IssueFilters(projectId = address.scope.projectId).input("", refresh = true) }
    val allowed = machine.online() && machine.may(Scope.SourceControlWrite) && machine.has("issues")
    val answer = key(machine, allowed) { rememberAnswer(machine, "issues.list", input, IssueListResult.serializer(), enabled = allowed, keep = false) }
    val latest by rememberUpdatedState(answer)
    fun current() = answer.value?.takeIf { allowed && answer === latest && answer.confirmed }
        ?.destinations()?.singleOrNull { it.scope == address.scope }
    val site = current() ?: IssueDestination(address.scope, IssueCapabilities())
    NewIssueSheet(Place(machine, site), graph.issueDrafts, close, answer.takeIf { allowed }) { site == current() }
}

@Composable
private fun Place.canWrite(valid: () -> Boolean) = machine.online() && machine.may(Scope.SourceControlWrite) && machine.has("issues") && valid()

@Composable
private fun NewIssueSheet(place: Place, drafts: IssueDrafts, close: () -> Unit, check: Answer<IssueListResult>? = null, valid: () -> Boolean) {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val store = review()
    val editor = rememberCoroutineScope()
    val address = place.address
    val machine = place.machine
    val rights = place.destination.capabilities
    val scope = address.scope
    val sending = rememberSending("new issue $address")
    HoldSheet(sending.busy)
    DisposableEffect(drafts) { onDispose { drafts.finishWriting() } }
    val paired by graph.environments.connections.collectAsStateWithLifecycle()
    if (paired?.none { it === machine && it.saved.pairing == address.pairing } == true) {
        SheetBody(say(R.string.review_new_issue)) { Text(say(R.string.review_connect_to_change), Vita.type.body) }
        return
    }
    val canWrite = place.canWrite(valid)
    val answer = rememberAnswer(machine, "issues.templates", scope.json(), IssueTemplates.serializer(), enabled = canWrite && rights.templates, keep = false)
    val templates = answer.value.takeIf { !answer.loading && answer.error == null }
    val saved by drafts.all.collectAsStateWithLifecycle()
    val loaded = saved != null
    val draft = saved?.find { it.address == address }?.draft ?: IssueDraft()
    val submitted = draft.submittedTitle ?: draft.title.trim()
    fun change(next: IssueDraft) {
        if (sending.busy) return
        sending.problem = null
        // A template can replace the whole form, but not the title that went to the tracker.
        drafts.keep(address, if (next.unconfirmed) next.copy(submittedTitle = submitted) else next)
    }
    fun ready() = graph.environments.connections.value.orEmpty().any { it === machine && it.saved.pairing == address.pairing } &&
        machine.link.value == Link.Online && machine.scopes.value?.contains(Scope.SourceControlWrite.wire) != false &&
        machine.descriptor.value?.has("issues") == true && valid()
    val request = draft.request(place.destination, templates)
    val storage by graph.vault.trouble.collectAsStateWithLifecycle()
    SheetBody(say(R.string.review_new_issue), scrolls = true) {
        Text(place.name, Vita.type.row, Modifier.padding(horizontal = 4.dp))
        Text(place.detail, Vita.type.small, Modifier.padding(horizontal = 4.dp).padding(bottom = 12.dp), color = Vita.colors.muted)
        if (drafts.name in storage.waiting || drafts.name in storage.unsaved) {
            Trouble(say(if (loaded) R.string.review_drafts_unsaved else R.string.review_issue_draft_locked)) { graph.vault.retry() }
            if (!loaded) return@SheetBody
        }
        if (!loaded || sending.busy) {
            Text(say(if (sending.busy) R.string.review_saving else R.string.review_loading), Vita.type.body)
            return@SheetBody
        }
        if (!canWrite) {
            val problem = check?.error ?: check?.value?.errors?.firstOrNull { it.projectId == scope.projectId }?.message
            when {
                check != null && problem != null -> Trouble(problem) { check.refresh() }
                check != null && !check.confirmed -> Text(say(R.string.review_loading), Vita.type.small)
                else -> Text(say(if (check != null || !machine.may(Scope.SourceControlWrite)) R.string.review_issues_read_only else R.string.review_connect_to_change), Vita.type.small, Modifier.padding(4.dp, 8.dp), color = Vita.colors.muted)
            }
        }
        if (rights.templates && canWrite) {
            if (answer.error != null) Trouble(answer.error!!) { answer.refresh() }
            else if (templates == null) Text(say(R.string.review_loading), Vita.type.small, Modifier.padding(4.dp, 8.dp), color = Vita.colors.muted)
            else if (templates.templates.isNotEmpty() || templates.externalTemplates.isNotEmpty() || !templates.blankIssuesEnabled) {
                val selected = templates.templates.find { it.key == draft.template }
                val label = selected?.name ?: say(if (templates.blankIssuesEnabled) R.string.review_blank_issue else R.string.review_choose_template)
                CardRows(Modifier.layoutWider(16.dp)) {
                    ValueRow(say(R.string.review_issue_template), label) {
                        navigator.sheet { done -> ChooseTemplate(templates, draft, scope.tracker, done) { change(it) } }
                    }
                }
                if (!templates.accepts(draft)) {
                    Text(say(if (templates.templates.isEmpty()) R.string.review_issue_no_template else R.string.review_issue_template_required), Vita.type.small, Modifier.padding(4.dp, 8.dp), color = Vita.colors.muted)
                    if (draft == IssueDraft()) return@SheetBody
                }
            }
        }
        if (rights.templates && templates == null && draft == IssueDraft() && canWrite) return@SheetBody
        WritingField(draft.title, { next -> change(drafts[address].copy(title = oneLine(next))) }, say(R.string.review_title), Modifier.padding(top = 8.dp), maxLength = 1024, maxLines = 4)
        WritingField(draft.body, { next -> change(drafts[address].copy(body = next)) }, say(R.string.review_description), Modifier.padding(vertical = 10.dp), minHeight = 120.dp)
        CardRows(Modifier.layoutWider(16.dp)) {
            if (rights.labels || draft.labels.isNotEmpty()) ValueRow(say(R.string.review_labels), sayList(draft.labels).ifBlank { null }) {
                navigator.sheet { done ->
                    IssueChoices(machine, scope, labels = true, draft, done) { change(it) }
                }
            }
            if (rights.assignees || draft.assignees.isNotEmpty()) ValueRow(say(R.string.review_assigned_to), sayList(draft.assignees.map { draft.assigneeNames[it] ?: it }).ifBlank { null }) {
                navigator.sheet { done ->
                    IssueChoices(machine, scope, labels = false, draft, done) { change(it) }
                }
            }
        }
        sending.problem?.let { Text(it, Vita.type.small, Modifier.padding(4.dp, 8.dp), color = Vita.colors.rose) }
        if (draft.unconfirmed) {
            Text(say(R.string.review_issue_check), Vita.type.body, Modifier.padding(4.dp, 8.dp))
            QuietAction(say(R.string.review_find_issues), color = Vita.colors.iris, enabled = canWrite && submitted.isNotBlank()) {
                navigator.sheet { done ->
                    FindIssues(place, valid, submitted) { issue ->
                        done()
                        close()
                        navigator.open(Route.Issue(machine.id, scope.projectId, scope.tracker, scope.scope, issue.key, issue.title, issue.host))
                    }
                }
            }
            QuietAction(say(R.string.review_issue_checked)) { change(draft.copy(unconfirmed = false, submittedTitle = null)) }
        } else {
            Button(say(R.string.review_create_issue), Modifier.fillMaxWidth().padding(top = 12.dp), enabled = canWrite && request != null) {
                if (request != null) sending.send(navigator, {}) {
                    val issue = drafts.create(address, draft, { ready() }) { machine.ask("issues.create", request, CreatedIssue.serializer()) }
                    withContext(Dispatchers.Main.immediate) {
                        store.issueChanges++
                        if (editor.isActive && graph.environments.connections.value.orEmpty().any { it === machine && it.saved.pairing == address.pairing }) {
                            close()
                            navigator.open(Route.Issue(machine.id, scope.projectId, scope.tracker, scope.scope, issue.key, draft.title.trim(), scope.host))
                        }
                    }
                }
            }
        }
        if (draft != IssueDraft()) QuietAction(say(R.string.review_delete_draft), Modifier.align(Alignment.CenterHorizontally), color = Vita.colors.rose) {
            navigator.sheet { done ->
                SheetBody(say(R.string.review_delete_issue_draft), scrolls = true) {
                    Text(draft.title.ifBlank { place.name }, Vita.type.body, Modifier.padding(4.dp, 8.dp))
                    Button(say(R.string.review_delete), Modifier.fillMaxWidth(), Tone.Danger) { change(IssueDraft()); done(); close() }
                }
            }
        }
    }
}

/** A missing receipt is never an invitation to post again. Even opening a match leaves the draft intact. */
@Composable
private fun FindIssues(place: Place, valid: () -> Boolean, title: String, open: (IssueEntry) -> Unit) {
    val scope = place.address.scope
    val enabled = place.canWrite(valid)
    val input = remember(scope) { IssueFilters(state = "all", projectId = scope.projectId, sort = "created").input("", refresh = true) }
    val answer = rememberAnswer(place.machine, "issues.list", input, IssueListResult.serializer(), enabled = enabled, keep = false)
    val page = answer.value
    val problem = answer.error ?: page?.errors?.firstOrNull { it.projectId == scope.projectId }?.message
    SheetBody(say(R.string.review_find_issues)) {
        Text(place.name, Vita.type.row, Modifier.padding(horizontal = 4.dp))
        Text(title, Vita.type.small, Modifier.padding(4.dp, 8.dp), color = Vita.colors.muted, maxLines = 2)
        when {
            !enabled -> Text(say(R.string.review_connection_lost), Vita.type.body)
            answer.loading -> Text(say(R.string.review_loading), Vita.type.body)
            problem != null -> Trouble(problem) { answer.refresh() }
            page != null -> {
                val matches = remember(page, scope, title) { page.possibleIssues(scope, title) }
                if (matches.isEmpty()) Text(say(R.string.review_no_recent_match), Vita.type.body, Modifier.padding(4.dp, 8.dp))
                else LazyColumn(Modifier.weight(1f, fill = false).layoutWider(16.dp)) {
                    items(matches, key = { it.identity }) { issue ->
                        val detail = listOfNotNull(issue.displayKey, issue.author?.login, issue.state.name, ago(issue.createdAt)).joinToString(" · ")
                        ThingRow(issue.title, detail) { open(issue) }
                    }
                }
                QuietAction(say(R.string.review_refresh)) { answer.refresh() }
            }
        }
    }
}

@Composable
private fun ChooseTemplate(choices: IssueTemplates, before: IssueDraft, tracker: String, close: () -> Unit, choose: (IssueDraft) -> Unit) {
    val context = LocalContext.current
    var replacement by remember { mutableStateOf<IssueDraft?>(null) }
    fun pick(next: IssueDraft) {
        if (before == IssueDraft()) { choose(next); close() } else replacement = next
    }
    val pending = replacement
    if (pending != null) return SheetBody(say(R.string.review_replace_issue_draft), scrolls = true) {
        Text(say(R.string.review_issue_replaced), Vita.type.body, Modifier.padding(4.dp, 8.dp))
        Button(say(R.string.review_replace_issue), Modifier.fillMaxWidth()) { choose(pending.copy(unconfirmed = before.unconfirmed)); close() }
        QuietAction(say(R.string.review_cancel)) { replacement = null }
    }
    SheetBody(say(R.string.review_issue_template), scrolls = true) {
        CardRows(Modifier.layoutWider(16.dp)) {
            if (choices.blankIssuesEnabled) ValueRow(say(R.string.review_blank_issue), chosen = before.template == null) { pick(IssueDraft()) }
            choices.templates.forEach { one ->
                ThingRow(one.name, one.about.ifBlank { null }, chosen = before.template == one.key) { pick(one.draft()) }
            }
            choices.externalTemplates.forEach { other ->
                ThingRow(other.name, listOf(other.about, say(R.string.review_opens_on, trackerLabel(tracker))).filter { it.isNotBlank() }.joinToString(" · ")) {
                    Links.browse(context, other.url)
                }
            }
        }
    }
}
