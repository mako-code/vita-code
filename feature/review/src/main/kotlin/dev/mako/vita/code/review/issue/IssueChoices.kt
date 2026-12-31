package dev.mako.vita.code.review.issue

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.review.Avatar
import dev.mako.vita.code.review.PickItem
import dev.mako.vita.code.review.PickSheet
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.labelColor
import dev.mako.vita.code.review.rememberAnswer
import dev.mako.vita.code.review.say
import dev.mako.vita.code.ui.Dot
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.review.Actor
import dev.mako.vita.protocol.review.AssigneeCandidate
import dev.mako.vita.protocol.review.ForgeLabel
import dev.mako.vita.protocol.review.IssueCandidates
import dev.mako.vita.protocol.review.IssueDraft
import dev.mako.vita.protocol.review.IssueScope
import dev.mako.vita.protocol.review.folded

/** Picks for a draft stay local. Keep a template's defaults removable even when the host no longer lists them. */
@Composable
internal fun IssueChoices(machine: EnvironmentConnection, scope: IssueScope, labels: Boolean, draft: IssueDraft, close: () -> Unit, onPick: (IssueDraft) -> Unit) {
    val answer = rememberAnswer(machine, "issues.candidates", scope.json(), IssueCandidates.serializer(), keep = false)
    var query by remember { mutableStateOf("") }
    val initial = if (labels) draft.labels else draft.assignees
    var selected by remember { mutableStateOf(initial) }
    var names by remember { mutableStateOf(draft.assigneeNames) }
    val needle = folded(query.trim())
    val found = searchAssignees(machine, scope, query, !labels && answer.value?.assigneeSearch == true)
    val limit = if (labels) 50 else 25
    val options = if (labels) {
        (initial.map { ForgeLabel(it) } + answer.value?.labels.orEmpty()).distinctBy { it.name.lowercase() }
            .filter { needle in folded(it.name) }
            .map { label -> PickItem(label.name, label.name, label.description, label.name in selected) { Dot(labelColor(label.color) ?: Vita.colors.faint) } }
    } else {
        val people = answer.value?.assignees.orEmpty() + found?.assignees.orEmpty()
        val matches = found?.assignees.orEmpty().mapTo(HashSet()) { it.id }
        (people + selected.map { AssigneeCandidate(it, names[it] ?: it) }).distinctBy { it.id }
            .filter { it.id in matches || needle in folded(it.login) || needle in folded(it.name.orEmpty()) }
            .map { person -> PickItem(person.id, person.name ?: person.login, if (person.name != null) person.login else null, person.id in selected) { Avatar(Actor(person.login, person.name, person.avatarUrl), 28.dp) } }
    }
    val empty = if (labels) {
        if (query.isBlank()) R.string.review_no_labels else R.string.review_no_label_named
    } else if (query.isBlank()) R.string.review_nobody_assignable else R.string.review_nobody_named
    val cut = answer.value?.truncated == true && (labels || answer.value?.assigneeSearch != true)
    PickSheet(
        say(if (labels) R.string.review_labels else R.string.review_assigned_to),
        say(if (labels) R.string.review_search_labels else R.string.review_search_people), query, { query = it }, options,
        enabled = true, waiting = answer.loading, note = "${selected.size} / $limit", empty = say(empty), error = answer.error,
        footnote = if (cut) say(if (labels) R.string.review_labels_cut else R.string.review_people_cut) else null,
        onRetry = answer::refresh, onDone = close,
    ) {
        if (it.on || selected.size < limit) {
            selected = if (it.on) selected - it.key else selected + it.key
            if (labels) onPick(draft.copy(labels = selected)) else {
                names = if (it.on) names - it.key else names + (it.key to (it.detail ?: it.name))
                onPick(draft.copy(assignees = selected, assigneeNames = names))
            }
        }
    }
}
