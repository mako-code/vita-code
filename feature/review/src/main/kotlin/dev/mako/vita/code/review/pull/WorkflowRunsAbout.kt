package dev.mako.vita.code.review.pull

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.settings
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.SectionName
import dev.mako.vita.code.review.attemptOr
import dev.mako.vita.code.review.online
import dev.mako.vita.code.review.placeOf
import dev.mako.vita.code.review.say
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.listCard
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.WorkflowNode
import dev.mako.vita.protocol.WorkflowSnapshot
import dev.mako.vita.protocol.WorkflowTone
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.groups
import dev.mako.vita.protocol.review.IssueRef
import dev.mako.vita.protocol.review.PullRef
import dev.mako.vita.protocol.standing
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put

/**
 * Runs of the user's workflows that are about a pull request or an issue. They are kept under the
 * thing itself and not under a project, so any computer may have some.
 */
@Composable
fun WorkflowRuns(pull: PullRef? = null, issue: IssueRef? = null, url: String) {
    val connections by LocalGraph.current.environments.connections.collectAsStateWithLifecycle()
    val subject = remember(url, pull, issue) {
        buildJsonObject {
            put("subject", url)
            pull?.let { put("pullRequest", it.json()) }
            issue?.let { put("issue", it.json()) }
        }
    }
    val rows = connections.orEmpty().flatMap { connection ->
        key(connection, subject) {
            val config by connection.config.collectAsStateWithLifecycle()
            val access by connection.chatAccess.collectAsStateWithLifecycle()
            if (access == null || config.settings()["workflowsEnabled"].bool() != true) emptyList()
            else key(access) {
                // Keep this computer's answer offline. A different session starts empty.
                val online = connection.online()
                val runs by produceState(emptyList<WorkflowNode>(), online) {
                    if (online) runsAbout { connection.call("workflows.about", subject) }?.let { value = it }
                }
                runs.map { connection to it }
            }
        }
    }
    if (rows.isEmpty()) return
    val several = rows.distinctBy { it.first.id }.size > 1
    val navigator = LocalNavigator.current
    SectionName(say(R.string.review_workflow_runs))
    Column {
        rows.forEachIndexed { index, (connection, node) ->
            val standing = node.standing()
            Row(
                Modifier.fillMaxWidth().listCard(placeOf(index, rows.size), 32.dp, end = 32.dp).touchRow { navigator.open(Route.WorkflowRun(connection.id, node.run.runId)) }.semantics(mergeDescendants = true) { }.heightIn(min = 52.dp).padding(horizontal = 32.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(node.run.title.ifBlank { node.run.workflow }, Vita.type.body, maxLines = 2)
                    val under = listOfNotNull(node.questions.firstOrNull()?.view?.title, if (several) connection.saved.label else null)
                    if (under.isNotEmpty()) Text(under.joinToString("  ·  "), Vita.type.small, color = Vita.colors.muted, maxLines = 1)
                }
                Text(
                    standing.word, Vita.type.small,
                    color = when (standing.tone) {
                        WorkflowTone.Input -> Vita.colors.teal
                        WorkflowTone.Failed -> Vita.colors.rose
                        WorkflowTone.Working -> Vita.colors.iris
                        WorkflowTone.Done -> Vita.colors.mint
                        WorkflowTone.Quiet -> Vita.colors.muted
                    },
                )
            }
        }
    }
}

/** A temporary failure on one computer leaves any previously shown answer in place. */
internal suspend fun runsAbout(ask: suspend () -> JsonElement): List<WorkflowNode>? = attemptOr(null) {
    WireJson.decodeFromJsonElement(WorkflowSnapshot.serializer(), ask()).groups().all()
}
