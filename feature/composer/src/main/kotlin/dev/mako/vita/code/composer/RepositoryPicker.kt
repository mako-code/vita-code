package dev.mako.vita.code.composer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.CardPlace
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.cardPart
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ThingRow
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.rememberListCards
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.cloneUrl
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.readRepository
import dev.mako.vita.protocol.str
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Kept only for the lifetime of the picker. Changing access discards every previous result. */
private class Directory(private val token: String? = null) {
    val authenticated get() = token != null
    var rows by mutableStateOf(emptyList<GitHubRepository>())
        private set
    var failure by mutableStateOf<RepositoryFailure?>(null)
        private set
    var loading by mutableStateOf(true)
        private set
    var more by mutableStateOf(false)
        private set
    private var page = 1

    fun request() {
        failure = null
        loading = true
    }

    suspend fun load(source: RepositorySource, login: String) {
        val result = source.list(login, token, page)
        currentCoroutineContext().ensureActive()
        if (result.failure == null) {
            rows = (rows + result.repositories).distinctBy { it.path.lowercase() }
            more = result.more
            page++
        }
        failure = result.failure
        loading = false
    }
}

// SSH and scp commonly have a username (git@host). A password or an HTTP token
// would be copied into clone requests, progress events, or the Git remote.
internal fun containsSignIn(address: String): Boolean {
    val scheme = address.substringBefore("://", "").trim()
    if (scheme.isEmpty()) return false
    val authority = address.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
    if ('@' !in authority) return false
    val login = authority.substringBeforeLast('@')
    return !scheme.equals("ssh", ignoreCase = true) || ':' in login || login.contains("%3a", ignoreCase = true)
}

private val Qualified = Regex("""[^/\s:]+(?:/[^/\s:]+)+""")
private val ScpAddress = Regex("""[\w.-]+@([\w.-]+):/*([^\s:]+)""")
private val SshAddress = Regex("""ssh://(?:[\w.-]+@)?([\w.-]+)(?::\d+)?/+([^\s:]+)""", RegexOption.IGNORE_CASE)

/** Also accept an address copied from the provider, with or without its scheme. Never reinterpret a different host's address as this host's repository. */
internal fun repositoryInput(text: String, host: String?): String? {
    val cleaned = text.trim()
    val ssh = ScpAddress.matchEntire(cleaned) ?: SshAddress.matchEntire(cleaned)
    val path = when {
        ssh != null -> pathOn(host, "https://${ssh.groupValues[1]}/${ssh.groupValues[2]}")
        "://" in cleaned -> readRepository(cleaned)?.takeIf { it.host.equals(host, ignoreCase = true) }?.path
        // A group can have a dot in its name too, so only a host that is known counts as one.
        sameHost(cleaned.substringBefore('/'), host) || readRepository("https://$cleaned") != null -> pathOn(host, "https://$cleaned")
        else -> cleaned
    }
    return path?.takeIf { Qualified.matches(it) && it.split('/').none { part -> part == "." || part == ".." } }
}

private fun sameHost(one: String, host: String?) = host != null && one.lowercase().removePrefix("www.") == host.lowercase().substringBefore(':')

/** The repository at [address], if that is on [host]. The rules for public hosts do not know the ones people run themselves. */
private fun pathOn(host: String?, address: String): String? {
    readRepository(address)?.let { known -> return known.path.takeIf { sameHost(known.host, host) } }
    val rest = address.removePrefix("https://")
    if (!sameHost(rest.substringBefore('/'), host)) return null
    return cloneUrl(address).removePrefix("https://").substringAfter('/', "").trim('/').removeSuffix(".git")
}

@Composable
internal fun RepositoryPicker(
    connection: EnvironmentConnection, from: Forge, source: RepositorySource, blocked: String?,
    query: String, edit: (String) -> Unit, back: () -> Unit, found: (Found) -> Unit,
) {
    val navigator = LocalNavigator.current
    val focus = LocalFocusManager.current
    val front = LocalOnTop.current
    val login = if (LocalGraph.current.examples) null else githubLogin(from.kind, from.host, from.account)
    var directory by remember { mutableStateOf(Directory()) }
    val current = directory
    if (login != null && current.loading && blocked == null && front) {
        LaunchedEffect(login, current) { current.load(source, login) }
    }

    var looking by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    val typed = remember(query, from.host) { repositoryInput(query, from.host) }
    fun lookup(name: String?) {
        if (blocked != null || name == null || looking != null) return
        focus.clearFocus()
        problem = null
        looking = name
    }

    // The effect belongs to this provider and this step. Editing or leaving cancels even a slow lookup.
    val pending = looking
    if (pending != null) LaunchedEffect(pending, blocked, front) {
        if (blocked != null || !front) {
            looking = null
            return@LaunchedEffect
        }
        try {
            val info = connection.call("sourceControl.lookupRepository", buildJsonObject {
                put("provider", from.kind)
                put("repository", pending)
            }).obj()
            currentCoroutineContext().ensureActive()
            if (looking != pending) return@LaunchedEffect
            val whole = info?.get("nameWithOwner").str()?.let { repositoryInput(it, from.host) }
            if (whole == null) problem = Language.resources.getString(R.string.composer_that_repository_was_not_found)
            else {
                val url = info?.get("url").str()?.takeUnless(::containsSignIn).orEmpty()
                found(Found(from.kind, whole.substringAfterLast('/'), whole, url))
            }
        } catch (_: IOException) {
            problem = Language.resources.getString(R.string.composer_isnt_connected, connection.saved.label)
        } catch (error: RpcException) {
            problem = error.message ?: Language.resources.getString(R.string.composer_that_repository_was_not_found)
        }
        if (looking == pending) looking = null
    }

    val matches = remember(current.rows, query, typed) {
        val filter = typed ?: query.trim()
        current.rows.filter { it.path.contains(filter, ignoreCase = true) }
    }
    val keys = remember(matches) { matches.map { it.path } }
    val places = remember(matches.size) { matches.indices.map { CardPlace(it == 0, it == matches.lastIndex) } }
    val cards = rememberListCards(keys, places, corner = 26.dp)
    val action = when {
        pending != null -> stringResource(R.string.composer_looking)
        login == null || typed != null -> stringResource(R.string.composer_continue)
        else -> null
    }
    ProjectForm(from.name, back, blocked ?: problem, action, typed != null && pending == null && blocked == null, { lookup(typed) }, cards, after = {
        if (login == null) return@ProjectForm
        item("access") {
            Rows(Modifier.padding(vertical = 12.dp)) {
                val title = if (current.authenticated) null else stringResource(R.string.composer_public_of, login)
                val change = stringResource(if (current.authenticated) R.string.composer_forget_token else R.string.composer_private_access)
                ValueRow(change, title, enabled = pending == null) {
                    focus.clearFocus()
                    problem = null
                    if (current.authenticated) directory = Directory()
                    else navigator.sheet { close -> RepositoryAccess { token -> directory = Directory(token); close() } }
                }
            }
        }
        items(matches, key = { it.path }, contentType = { "repository" }) { repository ->
            val detail = listOfNotNull(
                if (repository.restricted) stringResource(R.string.composer_private_repository) else null,
                if (repository.fork) stringResource(R.string.composer_fork_label) else null,
                if (repository.archived) stringResource(R.string.composer_archived_label) else null,
            ).joinToString("  ·  ").ifBlank { null }
            ThingRow(repository.path, detail, Modifier.cardPart(cards, repository.path, 32.dp, 32.dp).padding(horizontal = 12.dp),
                enabled = pending == null && blocked == null) { lookup(repository.path) }
        }
        if (blocked == null) item("next") {
            val failure = current.failure
            when {
                current.loading -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { Dots() }
                failure != null -> {
                    val why = when (failure) {
                        RepositoryFailure.Access -> if (current.authenticated) R.string.composer_token_refused else R.string.composer_repos_unavailable
                        RepositoryFailure.Limit -> R.string.composer_repo_limit
                        RepositoryFailure.Unavailable -> R.string.composer_repos_unavailable
                    }
                    val change = failure == RepositoryFailure.Access && current.authenticated
                    StatusLine(stringResource(why), stringResource(if (change) R.string.composer_change_token else R.string.composer_try_again)) {
                        if (change) navigator.sheet { close -> RepositoryAccess { token -> directory = Directory(token); close() } }
                        else current.request()
                    }
                }
                else -> {
                    if (matches.isEmpty() && typed == null) {
                        val why = if (current.rows.isEmpty()) R.string.composer_repos_empty else R.string.composer_repos_no_matches
                        Text(stringResource(why), Vita.type.body, Modifier.padding(horizontal = 24.dp, vertical = 16.dp), color = Vita.colors.muted)
                    }
                    if (current.more) Button(stringResource(R.string.composer_load_more_repos), Modifier.fillMaxWidth().padding(12.dp), Tone.Quiet) { current.request() }
                }
            }
        }
    }) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            TextBox(query, {
                edit(it)
                looking = null
                problem = null
            }, if (login == null) "owner/name" else stringResource(R.string.composer_filter_repos), Modifier.weight(1f),
                leading = if (login == null) null else Icons.Search,
                keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                onDone = { lookup(typed) })
            if (query.isNotEmpty()) IconButton(Icons.Close, stringResource(CoreR.string.core_clear_search)) {
                edit("")
                looking = null
                problem = null
            }
        }
        Text(stringResource(R.string.composer_clones_to, connection.saved.label), Vita.type.small, Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp), color = Vita.colors.muted)
    }
}

@Composable
private fun RepositoryAccess(use: (String) -> Unit) {
    var token by remember { mutableStateOf("") }
    SheetBody(stringResource(R.string.composer_private_access), scrolls = true) {
        Text(stringResource(R.string.composer_token_note), Vita.type.body, Modifier.padding(horizontal = 4.dp).padding(bottom = 16.dp), color = Vita.colors.muted)
        SecretInput(token, { token = it.take(1_025) }, stringResource(R.string.composer_github_token), "github_pat_…")
        Button(stringResource(R.string.composer_load_repos), Modifier.fillMaxWidth().padding(top = 16.dp), enabled = validGitHubToken(token.trim())) {
            use(token.trim())
            token = ""
        }
    }
}
