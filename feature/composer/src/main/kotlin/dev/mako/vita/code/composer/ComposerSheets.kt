package dev.mako.vita.code.composer

import android.content.ClipData
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Draft
import dev.mako.vita.code.data.DraftFile
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.ChatAccess
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.openLink
import dev.mako.vita.code.data.sendOutside
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.ReviewSourceButton
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.ComposerToken
import dev.mako.vita.protocol.ContextWindow
import dev.mako.vita.protocol.MessageMaxChars
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.PastedSecret
import dev.mako.vita.protocol.SecretStore
import dev.mako.vita.protocol.SecretUse
import dev.mako.vita.protocol.Quote
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.contextReferences
import dev.mako.vita.protocol.formatQuote
import dev.mako.vita.protocol.isSecretName
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.parseQuote
import dev.mako.vita.protocol.plainComposerText
import dev.mako.vita.protocol.secretNames
import dev.mako.vita.protocol.secretReference
import dev.mako.vita.protocol.splitAssignment
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.uniqueSecretName
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** The usual body of a composer sheet: text on the screen margin, cards on the card margin. */
@Composable
private fun Body(title: String, detail: String? = null, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(top = 8.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, Vita.type.title)
            if (detail != null) Text(detail, Vita.type.small, color = Vita.colors.muted)
        }
        content()
    }
}

private suspend fun store(connection: EnvironmentConnection, access: ChatAccess?, threadId: String, value: String, source: SecretStore? = null): String {
    val answer = connection.sendSecret(access, SecretUse.Paste, source, buildJsonObject {
        put("threadId", threadId)
        if (source == null) put("value", value) else put("reference", source.reference(value))
    }).obj()
    return answer?.get("file").str() ?: throw IOException("no file")
}

/** Adds a key by hand. Only the name of a private file reaches the message. */
@Composable
internal fun SecretSheet(connection: EnvironmentConnection, threadId: String, draft: Draft, found: PastedSecret?, close: () -> Unit) {
    val colors = Vita.colors
    val answering = rememberAnswering(connection, "secret/$threadId")
    val taken = remember { secretNames(draft.string) }
    var name by remember { mutableStateOf(uniqueSecretName(found?.name.orEmpty(), taken)) }
    val owner by connection.chatAccess.collectAsStateWithLifecycle()
    val access = remember { connection.chatAccess.value }
    val entry = remember { SecretEntry().apply { found?.let { values[""] = it.value } } }
    if (owner == null || access !== owner) {
        androidx.compose.runtime.LaunchedEffect(Unit) { entry.clear(); close() }
        return
    }
    val sources = secretSources(connection, SecretUse.Paste, entry)
    val source = entry.store
    val value = if (source == null) entry.values[""].orEmpty() else entry.path
    val valid = if (source == null) value.isNotBlank() else source in sources && source.accepts(value)
    val busy = answering.busy != null
    Body(stringResource(R.string.composer_add_a_secret), stringResource(R.string.composer_kept_out_of_the_chat_the_agents)) {
        SecretPicker(sources, entry, answering)
        key(source) {
            if (source != null) ReferenceInput(source, entry, busy)
            else SecretInput(value, { typed ->
                if (!busy) {
                    val split = if (value.isEmpty()) splitAssignment(typed) else null
                    if (split != null) name = uniqueSecretName(split.first, taken)
                    entry.values[""] = split?.second ?: typed
                }
            }, stringResource(R.string.composer_value), stringResource(R.string.composer_paste_the_key_or_password))
        }
        TextBox(name, { if (!busy) name = it.trim() }, "NAME")
        val problem = when {
            name.isEmpty() || value.isBlank() -> null
            !isSecretName(name) -> stringResource(R.string.composer_use_letters_digits_and_underscores_for_the)
            name in taken -> stringResource(R.string.composer_this_message_already_has_a_secret_called, name)
            else -> null
        }
        (problem ?: answering.problem)?.let { Text(it, Vita.type.small, Modifier.padding(horizontal = 12.dp), color = colors.rose) }
        Button(if (answering.busy != null) stringResource(R.string.composer_saving) else stringResource(R.string.composer_add_to_message), Modifier.fillMaxWidth(), enabled = valid && name.isNotEmpty() && problem == null && !busy) {
            val label = name
            answering.run("store") {
                val file = store(connection, access, threadId, value.trim(), source)
                entry.clear()
                draft.insert(secretReference(label, file))
                close()
            }
        }
    }
}

/** Something that looks like an API key was pasted. It is already out of the message when this shows. */
@Composable
internal fun KeepPrivateSheet(connection: EnvironmentConnection, threadId: String, draft: Draft, found: List<PastedSecret>, show: () -> Unit, say: (String) -> Unit, close: () -> Unit) {
    val graph = LocalGraph.current
    val access = remember { connection.chatAccess.value }
    var decided by remember { mutableStateOf(false) }
    val many = found.size > 1
    // Closing the sheet any other way is no decision to show the key, so it stays out.
    DisposableEffect(Unit) { onDispose { if (!decided) say(if (many) Language.resources.getString(R.string.composer_the_keys_were_left_out_of_the) else Language.resources.getString(R.string.composer_the_key_was_left_out_of_the)) } }
    Body(
        pluralStringResource(R.plurals.composer_keep_keys_private, found.size, found.size),
        if (many) stringResource(R.string.composer_the_agent_can_still_use_them_from) else stringResource(R.string.composer_the_agent_can_still_use_it_from),
    ) {
        Button(stringResource(R.string.composer_keep_private), Modifier.fillMaxWidth()) {
            decided = true
            close()
            // The computer may answer after the sheet is gone.
            graph.scope.launch(Dispatchers.Main) {
                val taken = secretNames(draft.string).toMutableSet()
                found.forEach { secret ->
                    try {
                        val name = uniqueSecretName(secret.name, taken).also { taken += it }
                        draft.insert(secretReference(name, store(connection, access, threadId, secret.value)))
                    } catch (_: IOException) {
                        say(Language.resources.getString(R.string.composer_was_not_saved_because_isnt_connected_paste, secret.name, connection.saved.label))
                    } catch (error: RpcException) {
                        say(Language.resources.getString(R.string.composer_was_not_saved_paste_it_again, secret.name, error.message.orEmpty()))
                    }
                }
            }
        }
        Button(stringResource(R.string.composer_paste_as_text), Modifier.fillMaxWidth(), Tone.Quiet) {
            decided = true
            show()
            close()
        }
    }
}

@Composable
internal fun ContextSheet(context: ContextWindow, canCompact: Boolean, onCompact: () -> Unit, close: () -> Unit) {
    Body(stringResource(R.string.composer_context_full, percent(context.fraction ?: 0f)), stringResource(R.string.composer_of_tokens_are_used_when_they_run, tokens(context.used), tokens(context.max ?: 0))) {
        if (canCompact) Button(stringResource(R.string.composer_summarize_now), Modifier.fillMaxWidth(), Tone.Quiet) { close(); onCompact() }
    }
}

@Composable
internal fun HistorySheet(history: List<String>, catalog: ModelCatalog, onPick: (String) -> Unit, close: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp)) {
        Text(stringResource(R.string.composer_earlier_messages), Vita.type.title, Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            itemsIndexed(history, key = { index, _ -> index }) { _, text ->
                Text(
                    remember(text) { plainComposerText(text, catalog.mentions) }, Vita.type.body,
                    Modifier.fillMaxWidth().touchRow(label = stringResource(R.string.composer_use_again)) { onPick(text); close() }.padding(horizontal = 24.dp, vertical = 12.dp), maxLines = 3,
                )
            }
        }
    }
}

/** What a chip stands for, and the way to it. */
internal fun chip(
    token: ComposerToken,
    draft: Draft,
    place: ComposerPlace,
    catalog: ModelCatalog,
    navigator: Navigator,
    attacher: Attacher,
    sheet: (@Composable (() -> Unit) -> Unit) -> Unit,
) {
    val environment = place.environmentId
    fun remove() {
        val here = draft.string.indexOf(token.source, (token.start - 1).coerceAtLeast(0)).takeIf { it >= 0 } ?: draft.string.indexOf(token.source)
        if (here >= 0) draft.replace(here, here + token.source.length, "")
    }
    if (token.kind == ComposerToken.Kind.File || token.contextKind == "mention") {
        val path = if (token.kind == ComposerToken.Kind.File) token.value else draft.records.find { it["contextId"].str() == token.contextId }?.get("path").str()
        if (environment != null && place.cwd != null && path != null) navigator.open(Route.File(environment, place.cwd, path, place.threadId))
        return
    }
    if (token.kind == ComposerToken.Kind.Quote) {
        val quote = parseQuote(token.value) ?: return
        sheet { close -> QuoteSheet(quote, draft, token, ::remove, close) }
        return
    }
    val record = draft.records.find { it["contextId"].str() == token.contextId }
    val file = record?.get("attachmentId").str()?.let { id -> draft.files.find { it.id == id } }
    if (file != null) {
        // A document opens on a screen of its own, which can also take it out.
        if (!file.visual && environment != null) return openLocal(navigator, attacher.graph, draft, environment, place.threadId, file)
        sheet { close -> FileChipSheet(file, draft, place, { close(); attacher.remove(file) }, close) }
        return
    }
    sheet { close -> ChipSheet(token, record, catalog, place, { remove(); close() }, close) }
}

@Composable
private fun FileChipSheet(file: DraftFile, draft: Draft, place: ComposerPlace, onRemove: () -> Unit, close: () -> Unit) {
    val navigator = LocalNavigator.current
    val graph = dev.mako.vita.code.ui.LocalGraph.current
    Body(file.name, formatBytes(file.sizeBytes)) {
        Button(stringResource(R.string.composer_open_3), Modifier.fillMaxWidth()) { close(); openLocal(navigator, graph, draft, place.environmentId, place.threadId, file) }
        Button(stringResource(R.string.composer_remove_from_message), Modifier.fillMaxWidth(), Tone.Quiet, onClick = onRemove)
    }
}

/** Shows a file that is still on this phone. Without a computer yet, a document goes to another app. */
internal fun openLocal(navigator: Navigator, graph: Graph, draft: Draft, environmentId: String?, threadId: String?, file: DraftFile) {
    if (file.image) {
        val images = draft.files.filter { it.image }
        navigator.sheet { close -> LocalGallery(images, images.indexOf(file).coerceAtLeast(0), close) }
        return
    }
    if (file.video || file.audio) return navigator.sheet { close -> PlayerSheet(file, close) }
    if (environmentId != null) return navigator.open(Route.Attachment(environmentId, file.id, file.name, file.mimeType, file.sizeBytes, threadId, draft.key))
    sendDraft(graph, file, navigator, share = false)
}

internal fun sendDraft(graph: Graph, file: DraftFile, navigator: Navigator, share: Boolean) {
    graph.scope.launch(Dispatchers.Main) {
        runCatching {
            graph.context.sendOutside(file.name, file.mimeType, share) { graph.drafts.files.of(file).copyTo(it) }
        }.onFailure { navigator.toast(Language.resources.getString(R.string.composer_no_app_on_this_phone_opens, file.name)) }
    }
}

@Composable
private fun ChipSheet(token: ComposerToken, record: JsonObject?, catalog: ModelCatalog, place: ComposerPlace, onRemove: () -> Unit, close: () -> Unit) {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    fun field(name: String) = record?.get(name).str()?.takeIf { it.isNotBlank() }
    val pull = record?.get("pullRequest").obj()
    val skill = if (token.kind == ComposerToken.Kind.Skill) catalog.providers.firstNotNullOfOrNull { provider -> provider.skills.find { it.name == token.value } } else null
    val title = when {
        token.kind == ComposerToken.Kind.Context && record == null -> stringResource(R.string.composer_not_available_here)
        pull != null -> pull["title"].str() ?: token.label
        else -> field("title") ?: token.label
    }
    val detail = when {
        token.kind == ComposerToken.Kind.Model -> catalog.usable.find { it.mention == token.value }?.let { listOfNotNull(it.provider, it.backend, it.slug).joinToString(" · ") + "\n" + stringResource(R.string.composer_the_agent_is_told_about_this_model) }
        token.kind == ComposerToken.Kind.Secret -> stringResource(R.string.composer_saved_in_a_private_file_the_agents)
        skill != null -> skill.description ?: skill.shortDescription
        record == null -> stringResource(R.string.composer_what_this_pointed_at_did_not_come)
        pull != null -> "#${pull["number"]} · ${pullState(pull["state"].str(), pull["isDraft"].bool() == true)}\n" + stringResource(R.string.composer_from_into, pull["headBranch"].str().orEmpty(), pull["baseBranch"].str().orEmpty())
        token.contextKind == "terminal" -> stringResource(R.string.composer_lines_to, field("terminalLabel").orEmpty(), record["lineStart"].long() ?: 0, record["lineEnd"].long() ?: 0)
        token.contextKind == "review-comment" -> "${field("filePath")} · ${field("rangeLabel")}"
        token.contextKind == "preview-annotation" || token.contextKind == "element" -> field("pageUrl")
        token.contextKind == "environment" -> stringResource(R.string.composer_the_agent_can_link_this_computer_or)
        token.contextKind == "thread" -> stringResource(R.string.composer_the_agent_can_read_this_thread_it)
        record["payload"] != null -> stringResource(R.string.composer_this_version_cant_show_it_it_is)
        else -> null
    }
    val selected = field("sectionId")?.let { it.startsWith("pull-request-comment:") || it.startsWith("pull-request-check:") } == true
    val body = when (token.contextKind) {
        "terminal" -> field("text")
        "review-comment" -> listOfNotNull(field("text").takeIf { pull == null || selected }, field("diff")).joinToString("\n\n").ifBlank { null }
        "element" -> listOfNotNull(field("selector"), record?.get("source").obj()?.get("fileName").str(), field("htmlPreview"), field("styles")).joinToString("\n\n").ifBlank { null }
        "preview-annotation" -> listOfNotNull(
            field("comment"), field("targetSummary"), record?.get("styleChanges").arr()?.mapNotNull { it.str() }?.takeIf { it.isNotEmpty() }?.joinToString("\n") { "• $it" },
            record?.get("elements").arr()?.mapNotNull { it.obj() }?.joinToString("\n\n") { listOfNotNull(it["selector"].str(), it["htmlPreview"].str()).joinToString("\n") },
        ).filter { it.isNotBlank() }.joinToString("\n\n").ifBlank { null }
        "response" -> record?.get("citation").obj()?.get("text").str()
        else -> null
    }
    Body(title, detail) {
        if (body != null) SelectionContainer {
            Text(body.take(20_000), Vita.type.code, Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp), color = Vita.colors.muted)
        }
        if (token.contextKind == "thread" && record != null) {
            val environment = field("environmentId")
            val thread = field("threadId")
            if (environment != null && thread != null) Button(stringResource(R.string.composer_open_thread), Modifier.fillMaxWidth()) { close(); navigator.open(Route.Thread(environment, thread, title)) }
        }
        if (skill != null && place.environmentId != null && place.cwd != null && "://" !in skill.path.orEmpty()) {
            Button(stringResource(R.string.composer_view_instructions), Modifier.fillMaxWidth()) { close(); navigator.open(Route.File(place.environmentId.orEmpty(), place.cwd, skill.path.orEmpty(), place.threadId)) }
        }
        if (selected || field("sectionId")?.startsWith("issue:") == true) ReviewSourceButton(place.connection, place.projectId, record, close)
        else if (pull != null) Button(stringResource(R.string.composer_open_pull_request), Modifier.fillMaxWidth()) {
            close()
            val url = pull["url"].str().orEmpty()
            val repository = Regex("https?://[^/]+/(.+?)/(?:-/)?(?:pull|merge_requests)/\\d+").find(url)?.groupValues?.get(1)
            val number = pull["number"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
            if (repository != null && number != null && place.environmentId != null && place.projectId != null) {
                navigator.open(Route.PullRequest(place.environmentId.orEmpty(), place.projectId, repository, number, title))
            } else {
                runCatching { context.openLink(url) }
            }
        }
        Button(stringResource(R.string.composer_remove_from_message), Modifier.fillMaxWidth(), Tone.Quiet, onClick = onRemove)
    }
}

/** A passage of an earlier answer, with room to say something about it. */
@Composable
private fun QuoteSheet(quote: Quote, draft: Draft, token: ComposerToken, onRemove: () -> Unit, close: () -> Unit) {
    val navigator = LocalNavigator.current
    val clipboard = androidx.compose.ui.platform.LocalClipboard.current
    val scope = rememberCoroutineScope()
    val colors = Vita.colors
    var comment by remember { mutableStateOf(quote.comment.orEmpty()) }
    var removed by remember { mutableStateOf(false) }
    val room = MessageMaxChars - (draft.string.length - token.source.length)
    fun next() = formatQuote(quote.copy(comment = comment.trim().ifEmpty { null }))
    DisposableEffect(Unit) {
        onDispose {
            val source = next()
            val at = draft.string.indexOf(token.source)
            if (!removed && at >= 0 && source != token.source && source.length <= room) draft.replace(at, at + token.source.length, source)
        }
    }
    Body(stringResource(R.string.composer_quote)) {
        SelectionContainer {
            androidx.compose.foundation.text.BasicText(
                androidx.compose.ui.text.buildAnnotatedString {
                    pushStyle(androidx.compose.ui.text.SpanStyle(color = colors.faint)); append(quote.prefix); pop()
                    append(quote.text)
                    pushStyle(androidx.compose.ui.text.SpanStyle(color = colors.faint)); append(quote.suffix); pop()
                },
                Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp), style = Vita.type.body.copy(color = colors.ink),
            )
        }
        TextBox(comment, { if (it.length <= 8_000 && formatQuote(quote.copy(comment = it.ifBlank { null })).length <= room) comment = it }, stringResource(R.string.composer_what_about_it), singleLine = false)
        Button(stringResource(R.string.composer_go_to_message), Modifier.fillMaxWidth(), Tone.Quiet) { close(); navigator.open(Route.Thread(quote.environmentId, quote.threadId, itemId = quote.messageId)) }
        Button(stringResource(R.string.composer_copy_quote), Modifier.fillMaxWidth(), Tone.Quiet) { scope.launch { clipboard.setClipEntry(androidx.compose.ui.platform.ClipEntry(ClipData.newPlainText("Quote", quote.text))) }; close() }
        Button(stringResource(R.string.composer_remove_from_message), Modifier.fillMaxWidth(), Tone.Quiet) { removed = true; onRemove(); close() }
    }
}

/** Adds a quote of an answer to the thread's message. False when the message would grow too long. */
fun quoteInComposer(graph: Graph, quote: Quote): Boolean {
    val draft = graph.drafts.open(dev.mako.vita.code.data.Drafts.thread(quote.environmentId, quote.threadId))
    return draft.insertQuote(quote)
}

/** Puts a ready-made prompt under whatever is already written. */
fun templateInComposer(graph: Graph, environmentId: String, threadId: String, prompt: String): Boolean {
    val draft = graph.drafts.open(dev.mako.vita.code.data.Drafts.thread(environmentId, threadId))
    val next = if (draft.string.isBlank()) prompt else "${draft.string.trimEnd()}\n\n$prompt"
    if (next.length > MessageMaxChars) return false
    draft.setText(next)
    draft.focusAsked++
    return true
}

/** Attaches a context record another screen made, such as a review comment or a page annotation. */
fun attachToComposer(graph: Graph, environmentId: String, threadId: String, record: JsonObject): Boolean {
    val draft = graph.drafts.open(dev.mako.vita.code.data.Drafts.thread(environmentId, threadId))
    if (contextReferences(draft.string).any { it.id == record["contextId"].str() }) return true
    return draft.mention(record).also { if (it) draft.focusAsked++ }
}

/** Adds a file another screen is showing to the thread's message. Returns what went wrong, or null. */
suspend fun attachFileToComposer(graph: Graph, environmentId: String, threadId: String, file: java.io.File, name: String, mimeType: String): String? {
    val draft = graph.drafts.open(dev.mako.vita.code.data.Drafts.thread(environmentId, threadId))
    val copy = graph.drafts.files.create(name.substringAfterLast('.', "").take(8))
    return try {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { file.copyTo(copy, overwrite = true) }
        val ready = finish(graph.drafts.files, copy, name, mimeType, null, graph.prefs[dev.mako.vita.code.data.DevicePrefs.resizeImages], graph.environments.find(environmentId).fileLimit())
        if (draft.attach(listOf(ready)) > 0) Language.resources.getString(R.string.composer_this_message_already_holds_as_many) else null.also { draft.focusAsked++ }
    } catch (error: AttachException) {
        error.message
    } catch (_: IOException) {
        Language.resources.getString(R.string.composer_could_not_be_read, name)
    }
}
