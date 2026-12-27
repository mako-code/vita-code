package dev.mako.vita.code.review.pull

import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.text
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.review.Avatar
import dev.mako.vita.code.review.PathText
import dev.mako.vita.code.review.PickCommit
import dev.mako.vita.code.review.PickItem
import dev.mako.vita.code.review.PickSheet
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.ReviewStore
import dev.mako.vita.code.review.Suggestions
import dev.mako.vita.code.review.WritingField
import dev.mako.vita.code.review.ask
import dev.mako.vita.code.review.attempt
import dev.mako.vita.code.review.changes
import dev.mako.vita.code.review.connection
import dev.mako.vita.code.review.file.Quiet
import dev.mako.vita.code.review.labelColor
import dev.mako.vita.code.review.may
import dev.mako.vita.code.review.oneLine
import dev.mako.vita.code.review.online
import dev.mako.vita.code.review.rememberAnswer
import dev.mako.vita.code.review.rememberSending
import dev.mako.vita.code.review.request
import dev.mako.vita.code.review.review
import dev.mako.vita.code.review.say
import dev.mako.vita.code.review.sayCount
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Dot
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.kind
import dev.mako.vita.protocol.label
import dev.mako.vita.protocol.line
import dev.mako.vita.protocol.pull
import dev.mako.vita.protocol.review.Actor
import dev.mako.vita.protocol.review.LabelCandidates
import dev.mako.vita.protocol.review.LinePosition
import dev.mako.vita.protocol.review.PullDetail
import dev.mako.vita.protocol.review.PullRef
import dev.mako.vita.protocol.review.ReviewDraft
import dev.mako.vita.protocol.review.ReviewerCandidate
import dev.mako.vita.protocol.review.ReviewerCandidates
import dev.mako.vita.protocol.review.folded
import dev.mako.vita.protocol.review.verdicts
import dev.mako.vita.protocol.summary
import dev.mako.vita.protocol.take
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val Batch = 25

@Composable
internal fun LabelsSheet(model: PullModel, close: () -> Unit) {
    val machine = model.connection ?: return
    val navigator = LocalNavigator.current
    val answer = rememberAnswer(machine, "pullRequests.labelCandidates", remember { model.ref.json() }, LabelCandidates.serializer(), keep = false)
    var picks by remember { mutableStateOf(emptyMap<String, Boolean>()) }
    var query by remember { mutableStateOf("") }
    val all = answer.value?.candidates.orEmpty()
    val (added, removed) = all.filter { picks[it.name] != null && picks[it.name] != it.isApplied }.map { it.name }.partition { picks[it] == true }
    val sending = rememberSending("labels ${model.draftKey}")
    fun send() = sending.send(navigator, close) {
        try {
            // Adding first, so the row is never empty in between.
            for ((names, applied) in listOf(added to true, removed to false)) for (batch in names.chunked(Batch)) {
                machine.request("pullRequests.setLabels", model.ref.json("labels" to JsonArray(batch.map(::JsonPrimitive)), "applied" to JsonPrimitive(applied)))
            }
        } finally {
            model.reread()
            answer.refresh()
        }
    }
    val needle = folded(query.trim())
    PickSheet(
        say(R.string.review_labels), say(R.string.review_search_labels), query, { query = it },
        all.filter { needle in folded(it.name) }.map { label -> PickItem(label.name, label.name, label.description, picks[label.name] ?: label.isApplied) { Dot(labelColor(label.color) ?: Vita.colors.faint) } },
        enabled = model.labels, waiting = answer.loading,
        note = when {
            model.labels -> null
            !model.online -> say(R.string.review_connect_to_label)
            model.pull?.capabilities?.labels != true -> say(R.string.review_labels_unsupported, model.forge.label)
            else -> say(R.string.review_labels_no_access)
        },
        empty = if (query.isBlank()) say(R.string.review_repository_no_labels) else say(R.string.review_no_label_named), error = answer.error,
        footnote = if (answer.value?.truncated == true) say(R.string.review_labels_cut_host, model.forge.label) else null, onRetry = answer::refresh,
        commit = PickCommit(say(R.string.review_save), changes(R.string.review_will_add, added, R.string.review_will_remove, removed), sending) { send() },
    ) { picks = picks + (it.key to !it.on) }
}

@Composable
internal fun ReviewersSheet(machine: EnvironmentConnection, ref: PullRef, pull: PullDetail, close: () -> Unit, onChanged: () -> Unit) {
    val navigator = LocalNavigator.current
    val ability = pull.capabilities.reviewers
    val online = machine.online()
    val allowed = online && machine.may(Scope.SourceControlWrite) && pull.state == "open" && ability.request && pull.viewerPermissions.requestReviewers
    suspend fun send(people: List<Pair<String, String>>, requested: Boolean) {
        machine.request("pullRequests.requestReviewers", ref.json(
            "reviewers" to JsonArray(people.map { (kind, id) -> buildJsonObject { put("id", id); put("kind", kind) } }), "requested" to JsonPrimitive(requested),
        ))
    }
    if (!ability.listCandidates) return ReviewerByName(allowed, { people, requested -> attempt { send(people, requested) } }, onChanged)
    val loaded = rememberAnswer(machine, "pullRequests.reviewerCandidates", remember { ref.json() }, ReviewerCandidates.serializer(), keep = false)
    var picks by remember { mutableStateOf(emptyMap<String, Pair<ReviewerCandidate, Boolean>>()) }
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<Pair<String, ReviewerCandidates?>?>(null) }
    val searchable = ability.searchCandidates == true
    val partial = loaded.value?.truncated == true
    LaunchedEffect(query, partial) {
        found = null
        if (!searchable || !partial || query.isBlank()) return@LaunchedEffect
        delay(250)
        found = query to try {
            machine.ask("pullRequests.reviewerCandidates", ref.json("query" to JsonPrimitive(query.trim().take(100))), ReviewerCandidates.serializer())
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }
    val (added, removed) = picks.values.filter { (person, on) -> person.isRequested != on }.partition { it.second }.let { (on, off) -> on.map { it.first } to off.map { it.first } }
    val sending = rememberSending("reviewers ${ReviewStore.key(machine.id, ref)}")
    fun commit() = sending.send(navigator, close) {
        try {
            for ((some, requested) in listOf(removed to false, added to true)) for (batch in some.chunked(Batch)) send(batch.map { it.kind to it.id }, requested)
        } finally {
            onChanged()
            loaded.refresh()
        }
    }
    val needle = folded(query.trim())
    val known = loaded.value?.candidates.orEmpty()
    val keys = known.mapTo(HashSet()) { "${it.kind}:${it.id}" }
    val searched = found?.second?.candidates.orEmpty()
    val people = (known.filter { person -> searched.any { it.id == person.id } || needle in folded(person.login) || needle in folded(person.name.orEmpty()) } + searched.filter { "${it.kind}:${it.id}" !in keys })
        .sortedWith(compareByDescending<ReviewerCandidate> { it.isRequested }.thenBy { it.login.lowercase() })
    PickSheet(
        say(R.string.review_request_review), say(R.string.review_search_people_teams), query, { query = it },
        people.map { person ->
            val key = "${person.kind}:${person.id}"
            PickItem(key, person.login, person.name ?: if (person.kind == "team") say(R.string.review_team) else null, picks[key]?.second ?: person.isRequested) { Avatar(Actor(person.login, person.name, person.avatarUrl), 28.dp) }
        },
        enabled = allowed, waiting = loaded.loading || (searchable && partial && query.isNotBlank() && found == null),
        note = if (allowed) null else if (!online) say(R.string.review_connect_to_ask) else say(R.string.review_no_ask_allowed),
        empty = if (query.isBlank()) say(R.string.review_nobody_to_ask) else say(R.string.review_nobody_named), error = loaded.error,
        footnote = when {
            !partial -> null
            !searchable -> say(R.string.review_reviewers_cut)
            query.isBlank() -> say(R.string.review_type_to_search)
            found?.first == query && found?.second == null -> say(R.string.review_search_partial)
            found?.second?.truncated == true -> say(R.string.review_search_more)
            else -> null
        },
        onRetry = loaded::refresh,
        commit = PickCommit(
            say(if (added.isEmpty() && removed.isNotEmpty()) R.string.review_take_back_request else R.string.review_request_review),
            changes(R.string.review_will_ask, added.map { it.login }, R.string.review_will_unask, removed.map { it.login }), sending, { commit() },
        ),
    ) { item ->
        val person = people.first { "${it.kind}:${it.id}" == item.key }
        picks = picks + (item.key to (person to !item.on))
    }
}

/** For hosts that can't list who may review. */
@Composable
internal fun ReviewerByName(allowed: Boolean, send: suspend (List<Pair<String, String>>, Boolean) -> String?, onChanged: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    fun go(requested: Boolean) {
        busy = true
        scope.launch {
            problem = send(listOf("user" to name.trim()), requested)
            busy = false
            if (problem == null) { name = ""; onChanged() }
        }
    }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        SheetBody(say(R.string.review_request_review)) {
            TextBox(name, { name = it; problem = null }, say(R.string.review_user_name))
            problem?.let { Text(it, Vita.type.small, Modifier.padding(4.dp, 8.dp), color = Vita.colors.rose) }
            Button(say(R.string.review_request_review), Modifier.fillMaxWidth().padding(top = 16.dp), enabled = allowed && !busy && name.isNotBlank()) { go(true) }
            Button(say(R.string.review_take_back_request), Modifier.fillMaxWidth().padding(top = 8.dp), Tone.Quiet, enabled = allowed && !busy && name.isNotBlank()) { go(false) }
        }
    }
}

@Composable
internal fun PullModel.suggestions(): Suggestions? = pull?.let { detail -> connection?.takeIf { online }?.let { Suggestions(it, ref.projectId, detail.capabilities) } }

private val verdictNames get() = listOf("comment" to say(R.string.review_verdict_comment), "approve" to say(R.string.review_approve), "request-changes" to say(R.string.review_request_changes))

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReviewSheet(model: PullModel, close: () -> Unit) {
    val store = review()
    val navigator = LocalNavigator.current
    val graph = LocalGraph.current
    val draft by remember { store.draft(model.draftKey) }.collectAsStateWithLifecycle(ReviewDraft())
    val saveError by store.draftError.collectAsStateWithLifecycle()
    // The head may move while this is open, so it is read again here.
    val detail = rememberAnswer(model.connection, "pullRequests.detail", remember { model.ref.json() }, PullDetail.serializer(), keep = false)
    val pull = detail.value ?: model.pull ?: return
    val offered = verdictNames.filter { it.first in model.verdicts }
    var verdict by remember { mutableStateOf(offered.firstOrNull()?.first ?: "comment") }
    val sending = rememberSending("review ${model.draftKey}")
    // The version that was in front of the reader when they began.
    val begun = remember { model.pull?.headSha }
    val stale = draft.comments.any { it.headSha != pull.headSha }
    val needsSummary = verdict in model.forge.needsSummaryFor
    val ready = !stale && offered.isNotEmpty() && (draft.comments.isEmpty() || model.commentsOnLines) &&
        if (needsSummary) draft.summary.isNotBlank() else verdict == "approve" || draft.summary.isNotBlank() || draft.comments.isNotEmpty()
    SheetBody(say(R.string.review_review_title)) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (offered.size > 1) Segments(offered.map { (id, name) -> if (id == "request-changes") say(R.string.review_needs_work) else name }, offered.indexOfFirst { it.first == verdict }) { verdict = offered[it].first }
            WritingField(draft.summary, { text -> store.editDraft(model.draftKey) { it.copy(summary = text) } }, if (needsSummary) say(R.string.review_summary_needed) else say(R.string.review_summary), suggestions = model.suggestions(), minHeight = 128.dp)
            if (draft.comments.isNotEmpty()) Text(sayCount(R.plurals.review_line_comments, draft.comments.size), Vita.type.label, Modifier.padding(start = 4.dp, top = 4.dp), color = Vita.colors.muted)
            draft.comments.forEach { comment ->
                val old = comment.headSha != pull.headSha
                Column(
                    Modifier.fillMaxWidth().touchRow(inset = 0.dp) {
                        close()
                        navigator.open(model.diff(comment.path, line = comment.position.line, oldSide = comment.position.old))
                    }.padding(horizontal = 4.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(comment.body, Vita.type.body, maxLines = 3)
                    PathText("${comment.path.substringAfterLast('/')}  ·  ${positionLabel(comment.position)}")
                    if (old) Text(say(R.string.review_draft_moved), Vita.type.small, color = Vita.colors.amber)
                }
            }
            if (draft.comments.isNotEmpty() && !model.commentsOnLines && model.online) Text(say(R.string.review_drafts_unsendable), Vita.type.small, Modifier.padding(start = 4.dp), color = Vita.colors.rose)
            (sending.problem ?: saveError?.let { say(it) })?.let { Text(it, Vita.type.small, Modifier.padding(start = 4.dp), color = Vita.colors.rose) }
            if (begun != null && pull.headSha != null && begun != pull.headSha) Text(say(R.string.review_branch_moved), Vita.type.small, Modifier.padding(start = 4.dp), color = Vita.colors.amber)
            pull.headSha?.let { Text(say(R.string.review_for_version, it.take(7)), Vita.type.small, Modifier.padding(start = 4.dp), color = Vita.colors.faint) }
        }
        Button(if (sending.busy) say(R.string.review_sending) else when (verdict) { "approve" -> say(R.string.review_approve); "request-changes" -> say(R.string.review_request_changes); else -> say(R.string.review_send_review) }, Modifier.fillMaxWidth().padding(top = 16.dp), enabled = ready && !sending.busy && model.online) {
            val sent = draft
            sending.send(navigator, { model.reread(); navigator.toast(say(R.string.review_review_sent)); close() }) {
                    model.connection!!.request("pullRequests.submitReview", model.ref.json(
                        "expectedHeadSha" to pull.headSha?.let(::JsonPrimitive), "verdict" to JsonPrimitive(verdict), "body" to JsonPrimitive(sent.summary),
                        "comments" to JsonArray(sent.comments.map { comment ->
                            buildJsonObject {
                                put("path", comment.path)
                                comment.oldPath?.let { put("oldPath", it) }
                                put("position", WireJson.encodeToJsonElement(LinePosition.serializer(), comment.position))
                                put("body", comment.body)
                            }
                        }),
                    ))
                    store.editDraft(model.draftKey) { it.without(sent) }
            }
        }
    }
}

internal fun positionLabel(position: LinePosition): String = if (position.old) say(R.string.review_position_old, position.line) else say(R.string.review_position_new, position.line)

@Composable
internal fun CommentSheet(model: PullModel, close: () -> Unit) {
    val store = review()
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val draft by remember { store.draft(model.draftKey) }.collectAsStateWithLifecycle(ReviewDraft())
    val sending = rememberSending("comment ${model.draftKey}")
    SheetBody(say(R.string.review_verdict_comment)) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            WritingField(draft.comment, { text -> store.editDraft(model.draftKey) { it.copy(comment = text) } }, say(R.string.review_write_comment), Modifier, model.suggestions(), minHeight = 128.dp, focused = true)
            sending.problem?.let { Text(it, Vita.type.small, Modifier.padding(4.dp, 8.dp), color = Vita.colors.rose) }
        }
        Button(if (sending.busy) say(R.string.review_posting) else say(R.string.review_post_comment), Modifier.fillMaxWidth().padding(top = 16.dp), enabled = model.comments && !sending.busy && draft.comment.isNotBlank()) {
            val sent = draft.comment
            sending.send(navigator, { model.reread(); navigator.toast(say(R.string.review_comment_posted)); close() }) {
                model.connection!!.request("pullRequests.comment", model.ref.json("body" to JsonPrimitive(sent)))
                store.editDraft(model.draftKey) { it.copy(comment = if (it.comment == sent) "" else it.comment) }
            }
        }
    }
}

internal sealed interface EditWhat {
    data object Title : EditWhat
    data object Body : EditWhat
    data class Comment(val id: String, val kind: String, val body: String) : EditWhat
}

@Composable
internal fun EditSheet(model: PullModel, what: EditWhat, close: () -> Unit) {
    val pull = model.pull ?: return
    val before = remember { when (what) { EditWhat.Title -> pull.title; EditWhat.Body -> pull.body; is EditWhat.Comment -> what.body } }
    val store = review()
    val key = "${model.draftKey} ${when (what) { EditWhat.Title -> "title"; EditWhat.Body -> "body"; is EditWhat.Comment -> what.id }}"
    // What was changed is still there when the sheet was put away before it was saved.
    val text = store.edits[key] ?: before
    val navigator = LocalNavigator.current
    val sending = rememberSending("edit $key")
    val label = when (what) { EditWhat.Title -> say(R.string.review_title); EditWhat.Body -> say(R.string.review_description); is EditWhat.Comment -> say(R.string.review_verdict_comment) }
    val block = if (!model.online) say(R.string.review_connect_to_save) else if (what !is EditWhat.Comment && !model.edits) say(R.string.review_no_change_allowed) else null
    SheetBody(when (what) { EditWhat.Title -> say(R.string.review_edit_title); EditWhat.Body -> say(R.string.review_edit_description); is EditWhat.Comment -> say(R.string.review_edit_comment) }) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            WritingField(text, { store.edit(key, if (what == EditWhat.Title) oneLine(it) else it, before) }, label, Modifier, if (what == EditWhat.Title) null else model.suggestions(), minHeight = if (what == EditWhat.Title) 52.dp else 200.dp, maxLines = if (what == EditWhat.Title) 5 else 18, maxLength = if (what == EditWhat.Title) 1024 else 65_536, focused = true)
            (sending.problem ?: block)?.let { Text(it, Vita.type.small, Modifier.padding(4.dp, 8.dp), color = if (sending.problem != null) Vita.colors.rose else Vita.colors.muted) }
        }
        Button(if (sending.busy) say(R.string.review_saving) else say(R.string.review_save), Modifier.fillMaxWidth().padding(top = 16.dp), enabled = block == null && !sending.busy && text != before && (what == EditWhat.Body || text.isNotBlank())) {
            sending.send(navigator, { model.reread(); close() }) {
                    when (what) {
                        EditWhat.Title -> model.connection!!.request("pullRequests.update", model.ref.json("title" to JsonPrimitive(text.trim())))
                        EditWhat.Body -> model.connection!!.request("pullRequests.update", model.ref.json("body" to JsonPrimitive(text)))
                        is EditWhat.Comment -> model.connection!!.request("pullRequests.updateComment", model.ref.json("commentId" to JsonPrimitive(what.id), "kind" to JsonPrimitive(what.kind), "body" to JsonPrimitive(text)))
                    }
                    store.edits.remove(key)
            }
        }
    }
}
