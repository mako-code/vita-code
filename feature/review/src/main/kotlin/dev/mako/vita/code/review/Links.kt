package dev.mako.vita.code.review

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.TransactionTooLargeException
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.UriHandler
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.openLink
import dev.mako.vita.code.review.issue.issueKey
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.review.DiffLine
import dev.mako.vita.protocol.review.IssueLink
import dev.mako.vita.protocol.review.IssueRef
import dev.mako.vita.protocol.review.PullRef
import dev.mako.vita.protocol.review.codeLines
import dev.mako.vita.protocol.review.codeOf
import dev.mako.vita.protocol.review.parseIssueLink
import dev.mako.vita.protocol.review.parsePullLink
import dev.mako.vita.protocol.review.plainLink
import dev.mako.vita.protocol.review.projectNear
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

object Links {
    fun browse(context: Context, url: String) {
        val uri = Uri.parse(plainLink(url))
        if (uri.scheme != "https" && uri.scheme != "http" && uri.scheme != "mailto") return
        try {
            context.openLink(uri.toString())
        } catch (_: ActivityNotFoundException) {
            copy(context, url)
        }
    }

    fun share(context: Context, text: String) = context.startActivity(
        Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )

    fun copy(context: Context, text: String) = context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))

    /** Copies a whole file and says so. Android takes about a megabyte at most, and refuses what is longer. */
    fun copyContents(context: Context, navigator: Navigator, text: String, done: String = say(R.string.review_contents_copied)) = try {
        copy(context, text)
        navigator.toast(done)
    } catch (refused: RuntimeException) {
        if (refused.cause !is TransactionTooLargeException) throw refused
        navigator.toast(say(R.string.review_too_long_to_copy))
    }

    /** Copies picked lines as code and says how many. */
    fun copyLines(context: Context, navigator: Navigator, picked: List<DiffLine>) =
        codeLines(picked).let { copyContents(context, navigator, codeOf(it), sayCount(R.plurals.review_lines_copied, it.size)) }

    private fun List<EnvironmentConnection>.places() = map { it.id to it.shell.value.projects.values }

    /** Opens a pull request link inside the app when some machine has a project on its host. [near] is the computer and project whose text it stood in. */
    fun openPull(url: String, connections: List<EnvironmentConnection>, navigator: Navigator, near: Pair<String, String>? = null): Boolean {
        val link = parsePullLink(url) ?: return false
        val (id, project) = projectNear(link.host, link.repository, connections.places(), near) ?: return false
        navigator.open(Route.PullRequest(id, project.id, link.repository, link.number, host = link.host, url = plainLink(url)))
        return true
    }

    fun openIssue(url: String, connections: List<EnvironmentConnection>, navigator: Navigator, context: Context, scope: CoroutineScope, near: Pair<String, String>? = null): Boolean {
        val link = parseIssueLink(url) ?: return false
        if (link.tracker == "linear" || link.tracker == "jira") {
            scope.launch { if (!openBound(link, connections, navigator)) browse(context, url) }
            return true
        }
        val (id, project) = projectNear(link.host, link.scope, connections.places(), near) ?: return false
        val connection = connections.first { it.id == id }
        scope.launch {
            // Hosts number issues and pull requests together, and either address leads to both.
            val pull = PullRef(project.id, link.host, link.scope, link.key.toIntOrNull() ?: 0)
            val isPull = pull.number > 0 && try {
                connection.request("pullRequests.preview", pull.json())
                true
            } catch (gone: CancellationException) {
                throw gone
            } catch (lost: Exception) {
                if (lost is RpcException) {
                    val error = lost.error.obj()
                    // Older hosts omit reason. A permissions or sign-in error does not identify an issue.
                    val missing = error?.get("reason").str() == "not-found" ||
                        lost.errorTag == "PullRequestOperationError" && lost.message.equals("Not found", ignoreCase = true)
                    if (!missing) return@launch navigator.toast(lost.said())
                    false
                } else {
                    // Nobody has said which of both it is. A page that was open before is known all the same.
                    val store = ReviewStore.current
                    val key = IssueRef(project.id, link.tracker, link.host, link.scope, link.key)
                    when {
                        store?.pulls?.get(ReviewStore.key(id, pull)) != null -> true
                        store?.issues?.get(issueKey(id, key)) != null -> false
                        else -> return@launch navigator.toast(lost.said())
                    }
                }
            }
            if (isPull) navigator.open(Route.PullRequest(id, project.id, link.scope, pull.number, host = link.host))
            else navigator.open(Route.Issue(id, project.id, link.tracker, link.scope, link.key, host = link.host))
        }
        return true
    }

    /** Linear and Jira issues belong to whichever project was bound to their team in settings. */
    private suspend fun openBound(link: IssueLink, connections: List<EnvironmentConnection>, navigator: Navigator): Boolean {
        for (connection in connections) {
            val answer = attemptOr(null) { connection.call("issueTrackers.list") } as? kotlinx.serialization.json.JsonObject ?: continue
            val bindings = (answer["bindings"] as? kotlinx.serialization.json.JsonObject).orEmpty() + (answer["accountBindings"] as? kotlinx.serialization.json.JsonObject).orEmpty()
            val project = bindings.entries.firstOrNull { (_, value) ->
                val binding = value as? kotlinx.serialization.json.JsonObject ?: return@firstOrNull false
                val scopes = listOf(binding["scope"]) + (binding["additionalScopes"] as? kotlinx.serialization.json.JsonArray).orEmpty()
                (binding["tracker"] as? kotlinx.serialization.json.JsonPrimitive)?.content == link.tracker &&
                    scopes.any { (it as? kotlinx.serialization.json.JsonPrimitive)?.content.equals(link.scope, true) }
            }?.key ?: continue
            navigator.open(Route.Issue(connection.id, project, link.tracker, link.scope, link.key, host = link.host))
            return true
        }
        return false
    }
}

/** Links to pull requests and issues stay in the app. Everything else goes to the browser. */
@Composable
fun rememberForgeLinks(scope: CoroutineScope, near: Pair<String, String>? = null, onOwn: (String) -> Boolean = { false }): UriHandler {
    val connections by LocalGraph.current.environments.connections.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    return remember(connections, navigator, context, near, onOwn) {
        object : UriHandler {
            override fun openUri(uri: String) = open(plainLink(uri))

            private fun open(uri: String) {
                val all = connections.orEmpty()
                if (onOwn(uri) || Links.openPull(uri, all, navigator, near) || Links.openIssue(uri, all, navigator, context, scope, near)) return
                Links.browse(context, uri)
            }
        }
    }
}
