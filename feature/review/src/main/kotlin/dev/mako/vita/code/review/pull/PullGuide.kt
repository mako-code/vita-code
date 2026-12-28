package dev.mako.vita.code.review.pull

import android.annotation.SuppressLint
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.settings
import dev.mako.vita.code.review.Answer
import dev.mako.vita.code.review.ForgePlace
import dev.mako.vita.code.review.ForgeText
import dev.mako.vita.code.review.Glyphs
import dev.mako.vita.code.review.Links
import dev.mako.vita.code.review.PathText
import dev.mako.vita.code.review.QuietAction
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.Trouble
import dev.mako.vita.code.review.attempt
import dev.mako.vita.code.review.code.CodeExcerpt
import dev.mako.vita.code.review.connection
import dev.mako.vita.code.review.file.Quiet
import dev.mako.vita.code.review.grouped
import dev.mako.vita.code.review.may
import dev.mako.vita.code.review.online
import dev.mako.vita.code.review.placeOf
import dev.mako.vita.code.review.rememberAnswer
import dev.mako.vita.code.review.request
import dev.mako.vita.code.review.say
import dev.mako.vita.code.review.sayCount
import dev.mako.vita.code.review.toggle
import dev.mako.vita.code.review.work.notes
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.OffTheLocalRoute
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.WhileSeen
import dev.mako.vita.code.ui.agoInWords
import dev.mako.vita.code.ui.cardPlaces
import dev.mako.vita.code.ui.dock.DockAct
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.listCard
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.answer
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.kind
import dev.mako.vita.protocol.label
import dev.mako.vita.protocol.line
import dev.mako.vita.protocol.pull
import dev.mako.vita.protocol.review.Artifact
import dev.mako.vita.protocol.review.Artifacts
import dev.mako.vita.protocol.review.GuideResult
import dev.mako.vita.protocol.review.GuideStop
import dev.mako.vita.protocol.review.ReviewGuide
import dev.mako.vita.protocol.review.verdicts
import dev.mako.vita.protocol.summary
import dev.mako.vita.protocol.take
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A tour of the change that an agent on the machine wrote. */
@Stable
class GuideModel(val enabled: Boolean, val answer: Answer<GuideResult>, val mayWrite: Boolean, val starting: Boolean, val startError: String?, val write: () -> Unit) {
    val guide: ReviewGuide? get() = answer.value?.guide?.takeIf { it.stops.isNotEmpty() }
    val running: Boolean get() = starting || (answer.error == null && answer.value?.run?.tag == "Running")
    val stale: Boolean get() = guide != null && answer.value?.currentHeadSha != null && guide?.headSha != answer.value?.currentHeadSha
    val failure: String? get() = startError ?: answer.value?.run?.takeIf { it.tag == "Failed" && it.headSha == answer.value?.currentHeadSha }?.detail
    fun refresh() = answer.refresh()
}

@Composable
internal fun rememberGuide(model: PullModel, visible: Boolean): GuideModel {
    val config = model.connection?.config?.collectAsStateWithLifecycle()?.value
    val enabled = config.settings()["reviewGuidesEnabled"].bool() == true
    val answer = rememberAnswer(model.connection, "pullRequests.reviewGuide", remember(model.target) { model.ref.json() }, GuideResult.serializer(), enabled = enabled)
    val scope = rememberCoroutineScope()
    var starting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val guide = GuideModel(enabled, answer, model.online && model.connection.may(Scope.OrchestrationOperate), starting, error) {
        starting = true
        error = null
        scope.launch {
            error = attempt { model.connection!!.request("pullRequests.generateReviewGuide", model.ref.json()) }
            starting = false
            answer.refresh()
        }
    }
    if (enabled && visible && guide.running) WhileSeen {
        while (true) {
            delay(5_000)
            if (!answer.loading) answer.refresh()
        }
    }
    return guide
}

internal fun LazyListScope.guide(model: PullModel, guide: GuideModel) {
    val tour = guide.guide
    item(key = "guide-state") {
        val since = guide.answer.value?.run?.startedAt
        val (title, text) = when {
            guide.running -> (if (tour != null) say(R.string.review_guide_rewriting) else say(R.string.review_guide_writing)) to
                listOfNotNull(if (tour != null) say(R.string.review_guide_working_old) else say(R.string.review_guide_working), since?.let { say(R.string.review_guide_since, agoInWords(it)) }).joinToString("\n")
            guide.failure != null -> say(R.string.review_guide_failed) to guide.failure!!
            guide.answer.error != null -> say(R.string.review_guide_stale_failed) to guide.answer.error!!
            guide.answer.value == null -> say(R.string.review_guide_looking) to ""
            guide.stale -> say(R.string.review_guide_old) to say(R.string.review_guide_old_detail)
            tour != null -> null to tour.stops.firstOrNull()?.summary.orEmpty()
            else -> say(R.string.review_guide_none) to say(R.string.review_guide_none_detail)
        }
        Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (title != null) Text(title, Vita.type.title)
            if (title == null) ForgeText(text, model.place) else if (text.isNotEmpty()) Text(text, Vita.type.body, color = Vita.colors.muted)
        }
        // Beginning is what the bar offers. Here is only what may be wanted besides.
        if (!guide.running && guide.answer.value != null) {
            if (tour != null && guide.mayWrite) QuietAction(say(R.string.review_guide_again), Modifier.padding(start = 12.dp), Vita.colors.muted, onClick = guide.write)
            else if (tour == null && !guide.mayWrite) Text(say(R.string.review_no_agents), Vita.type.small, Modifier.padding(horizontal = 24.dp, vertical = 12.dp), color = Vita.colors.muted)
        }
    }
    if (tour != null) itemsIndexed(tour.stops, key = { index, _ -> "stop:$index" }) { index, stop ->
        val navigator = LocalNavigator.current
        Row(Modifier.fillMaxWidth().listCard(placeOf(index, tour.stops.size), 64.dp, end = 32.dp).touchRow { navigator.stop(model, guide, index) }.heightIn(min = 56.dp).padding(horizontal = 32.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("${index + 1}", Vita.type.row, Modifier.widthIn(min = 20.dp), color = Vita.colors.faint)
            Column(Modifier.weight(1f)) {
                Text(stop.title, Vita.type.row, maxLines = 2)
                val paths = stop.paths
                Text(if (paths.isEmpty()) say(R.string.review_stop_context) else paths.singleOrNull()?.substringAfterLast('/') ?: sayCount(R.plurals.review_files, paths.size), Vita.type.small, color = Vita.colors.muted, maxLines = 1)
            }
            if (stop.attention != null) Icon(Glyphs.Eye, Modifier.semantics { contentDescription = say(R.string.review_look_closely) }, 18.dp, Vita.colors.amber)
        }
    }
}

/** What a guide is there for next: to be written, or to be followed. */
internal fun guideAct(model: PullModel, guide: GuideModel, navigator: Navigator): DockAct? = when {
    guide.guide != null -> DockAct(say(R.string.review_tour_start)) { navigator.stop(model, guide, 0) }
    guide.running -> DockAct(say(R.string.review_working), enabled = false) { }
    guide.answer.value == null || !guide.mayWrite -> null
    else -> DockAct(if (guide.failure != null) say(R.string.review_try_again) else say(R.string.review_guide_write), run = guide.write)
}

private val GuideStop.paths: List<String> get() = (excerpts.map { it.path } + files.map { it.path }).distinct()

internal fun Navigator.stop(model: PullModel, guide: GuideModel, at: Int) = sheet { close -> GuideSheet(model, guide, at, close) }

@Composable
private fun GuideSheet(model: PullModel, guide: GuideModel, first: Int, close: () -> Unit) {
    val opened = remember { guide.guide }
    val tour = guide.guide
    var at by remember { mutableIntStateOf(first) }
    val navigator = LocalNavigator.current
    if (tour == null || tour.generatedAt != opened?.generatedAt) {
        SheetBody(say(R.string.review_guide)) { Text(say(R.string.review_guide_replaced), Vita.type.body, Modifier.padding(4.dp), color = Vita.colors.muted) }
        return
    }
    val stop = tour.stops.getOrNull(at) ?: return
    val files = rememberPullFiles(model, null)
    // The code of a stop may be on a later page of the diff.
    LaunchedEffect(stop, files.all.size, files.loading) { if (!guide.stale && files.more && stop.excerpts.any { part -> files.all.none { it.path == part.path } }) files.loadMore() }
    val last = at == tour.stops.lastIndex
    SheetBody(null) {
        LazyColumn(Modifier.weight(1f, fill = false)) {
            item(key = "head:$at") {
                Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(say(R.string.review_position, grouped(at + 1), grouped(tour.stops.size)), Vita.type.small, color = Vita.colors.faint)
                    Text(stop.title, Vita.type.title)
                    ForgeText(stop.summary, model.place)
                    stop.attention?.let { attention ->
                        Text(when (attention.kind) { "tradeoff" -> say(R.string.review_attention_tradeoff); "contract" -> say(R.string.review_attention_contract); "product" -> say(R.string.review_attention_product); "risk" -> say(R.string.review_attention_risk); "accessibility" -> say(R.string.review_attention_accessibility); else -> say(R.string.review_look_closely) }, Vita.type.label, color = Vita.colors.amber)
                        ForgeText(attention.note, model.place)
                    }
                }
            }
            if (!guide.stale) items(stop.excerpts, key = { "code:$at:${it.path}:${it.side}:${it.start}" }) { part ->
                val file = files.all.find { it.path == part.path || it.previousPath == part.path }
                val lines = file?.lines?.indices?.filter { index -> file.lines[index].let { line -> (if (part.side == "old") line.old else line.new)?.let { it in part.start..part.end } == true } }.orEmpty()
                Column(Modifier.padding(vertical = 12.dp)) {
                    PathText(part.path, Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
                    if (file != null && lines.isNotEmpty()) CodeExcerpt(file, lines = lines.first()..lines.last()) { close(); navigator.open(model.diff(part.path, line = part.start, oldSide = part.side == "old")) }
                    if (part.caption.isNotBlank()) Text(part.caption, Vita.type.small, Modifier.padding(horizontal = 4.dp, vertical = 4.dp), color = Vita.colors.muted)
                }
            }
            itemsIndexed(stop.notes, key = { index, _ -> "note:$at:$index" }) { index, note ->
                Row(Modifier.fillMaxWidth().touchRow(inset = 0.dp) { close(); navigator.open(model.diff(note.path, line = note.line)) }.heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(if (index < 26) ('A' + index).toString() else "${index + 1}", Vita.type.label, color = Vita.colors.faint)
                    Column {
                        Text(note.title, Vita.type.label)
                        if (note.body.isNotBlank()) ForgeText(note.body, model.place)
                    }
                }
            }
            if (stop.files.isNotEmpty()) item(key = "files:$at") {
                Column(Modifier.padding(top = 12.dp)) {
                    stop.files.forEach { file ->
                        Column(Modifier.fillMaxWidth().touchRow(inset = 0.dp) { close(); navigator.open(model.diff(file.path)) }.heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 8.dp)) {
                            PathText(file.path)
                            file.note?.let { Text(it, Vita.type.small) }
                        }
                    }
                }
            }
            if (stop.questions.isNotEmpty()) item(key = "questions:$at") {
                Column(Modifier.padding(horizontal = 4.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(say(R.string.review_worth_asking), Vita.type.label, color = Vita.colors.muted)
                    stop.questions.forEach { Text(it, Vita.type.body) }
                }
            }
        }
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (at > 0) Button(say(R.string.review_previous_stop), Modifier.weight(1f), Tone.Quiet) { at-- }
            Button(if (!last) say(R.string.review_next) else if (model.verdicts.isNotEmpty()) say(R.string.review_write_review_step) else say(R.string.review_done), Modifier.weight(1f)) {
                if (!last) at++ else {
                    close()
                    if (model.verdicts.isNotEmpty()) navigator.sheet { done -> ReviewSheet(model, done) }
                }
            }
        }
    }
}

// Artifacts

@Stable
internal class ArtifactPage(val answer: Answer<Artifacts>, val page: Int, val open: Int?, val go: (Int) -> Unit, val toggle: (Int) -> Unit)

@Composable
internal fun rememberArtifacts(model: PullModel, enabled: Boolean): ArtifactPage {
    val head = model.pull?.headSha
    var page by remember(head) { mutableIntStateOf(1) }
    var open by remember(head, page) { mutableStateOf<Int?>(null) }
    val answer = rememberAnswer(model.connection, "pullRequests.artifacts", remember(model.target, page, head) { model.ref.json("page" to JsonPrimitive(page), "headSha" to head?.let(::JsonPrimitive)) }, Artifacts.serializer(), enabled = enabled && head != null)
    return ArtifactPage(answer, page, open, { page = it }, { open = if (open == it) null else it })
}

internal fun LazyListScope.artifacts(model: PullModel, state: ArtifactPage) {
    val found = state.answer.value
    if (state.answer.error != null) item(key = "artifacts-error") { Trouble(state.answer.error!!) { state.answer.refresh() } }
    else if (found == null) item(key = "artifacts-loading") { PullSkeletons(3) }
    else if (found.items.isEmpty()) item(key = "artifacts-empty") { Text(say(R.string.review_artifacts_none), Vita.type.body, Modifier.padding(horizontal = 24.dp, vertical = 16.dp), color = Vita.colors.muted) }
    val listed = found?.items.orEmpty()
    // An opened one is read on the ground, and parts the card.
    val places = cardPlaces(listed) { it.number != state.open }
    itemsIndexed(listed, key = { _, artifact -> "artifact:${artifact.number}" }) { index, artifact ->
        val context = LocalContext.current
        val address = "${model.url?.trimEnd('/')}/artifacts/${artifact.number}"
        val opens = artifact.markdown != null || artifact.htmlUpdatedAt != null
        val open = opens && state.open == artifact.number
        Column(Modifier.listCard(places[index], 32.dp, end = 32.dp)) {
            Column(Modifier.fillMaxWidth().touchRow { if (opens) state.toggle(artifact.number) else Links.browse(context, address) }.heightIn(min = 56.dp).padding(horizontal = 32.dp, vertical = 10.dp)) {
                Text(artifact.name, Vita.type.row, maxLines = 2)
                Text(listOfNotNull(artifact.author, artifact.commitSha?.take(7), if (opens) null else say(R.string.review_opens_on, model.forge.label)).joinToString("  ·  "), Vita.type.small, color = Vita.colors.muted)
            }
            if (open) {
                if (artifact.markdown != null) ForgeText(artifact.markdown!!, ForgePlace(model.target.environmentId, model.forge, address, null, model.ref.repository, null, model.ref.projectId), Modifier.padding(horizontal = 24.dp))
                else HtmlArtifact(model, state.page, artifact)
                QuietAction(say(R.string.review_open_on, model.forge.label), Modifier.padding(start = 12.dp), Vita.colors.muted) { Links.browse(context, address) }
            }
        }
    }
    if (state.page > 1 || found?.hasNextPage == true) item(key = "artifacts-pages") {
        Row(Modifier.padding(horizontal = 12.dp)) {
            QuietAction(say(R.string.review_previous), enabled = state.page > 1) { state.go(state.page - 1) }
            QuietAction(say(R.string.review_next), enabled = found?.hasNextPage == true) { state.go(state.page + 1) }
        }
    }
}

/** Shown as source first. Running it takes a decision, and it runs cut off from everything else. */
@Composable
private fun HtmlArtifact(model: PullModel, page: Int, artifact: Artifact) {
    val head = model.pull?.headSha
    val answer = rememberAnswer(model.connection, "pullRequests.artifacts", remember(artifact, head) {
        model.ref.json("page" to JsonPrimitive(page), "headSha" to head?.let(::JsonPrimitive), "html" to buildJsonObject { put("number", artifact.number); put("updatedAt", artifact.htmlUpdatedAt!!) })
    }, Artifacts.serializer(), keep = false)
    val html = answer.value?.html
    if (html == null) return if (answer.error != null) Trouble(answer.error!!) { answer.refresh() } else PullSkeletons(2)
    // Leaving the exact text that was looked at also leaves the preview.
    var approved by remember(html) { mutableStateOf(false) }
    Segments(listOf(say(R.string.review_source), say(R.string.review_preview)), if (approved) 1 else 0, Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) { approved = it == 1 }
    if (approved) SealedHtml(html, Modifier.fillMaxWidth().height(420.dp).padding(horizontal = 24.dp))
    else Column(Modifier.padding(horizontal = 24.dp)) { Text(html.take(20_000), Vita.type.code, maxLines = 60) }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SealedHtml(html: String, modifier: Modifier = Modifier) = Box(modifier) { key(html) {
    var lost by remember { mutableStateOf(false) }
    val page = remember { arrayOfNulls<WebView>(1) }
    fun release(view: WebView) {
        if (page[0] !== view) return
        page[0] = null
        view.destroy()
    }
    if (lost) Trouble(say(R.string.review_page_failed)) { lost = false }
    // What a stranger wrote runs here. It may not, while a preview has a way into a computer's localhost.
    else OffTheLocalRoute(end = { page[0]?.let { release(it) } }) { AndroidView(
        factory = { context ->
            WebView(context).also { page[0] = it }.apply {
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.domStorageEnabled = false
                settings.cacheMode = WebSettings.LOAD_NO_CACHE
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

                    // Unhandled, Android ends the whole app with the page.
                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                        if (page[0] !== view) return true
                        release(view)
                        lost = true
                        return true
                    }
                }
            }
        },
        modifier = Modifier.fillMaxSize(),
        update = { if (it.tag != html) { it.tag = html; it.loadDataWithBaseURL(null, html, "text/html", "utf-8", null) } },
        onRelease = { release(it) },
    ) }
} }
