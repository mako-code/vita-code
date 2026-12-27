package dev.mako.vita.code.review.pull

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.media
import dev.mako.vita.code.data.settings
import dev.mako.vita.code.review.ForgePlace
import dev.mako.vita.code.review.ForgeText
import dev.mako.vita.code.review.Gallery
import dev.mako.vita.code.review.GalleryItem
import dev.mako.vita.code.review.MediaView
import dev.mako.vita.code.review.QuietAction
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.Sure
import dev.mako.vita.code.review.ask
import dev.mako.vita.code.review.attempt
import dev.mako.vita.code.review.connection
import dev.mako.vita.code.review.online
import dev.mako.vita.code.review.rememberForgeAsset
import dev.mako.vita.code.review.rememberFetched
import dev.mako.vita.code.review.rememberForgeDocument
import dev.mako.vita.code.review.say
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.kind
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.review.PullDetail
import dev.mako.vita.protocol.review.PullStack
import dev.mako.vita.protocol.review.StackLayer
import dev.mako.vita.protocol.review.withTask
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal val PullModel.place: ForgePlace get() = ForgePlace(target.environmentId, forge, url.orEmpty(), pull?.workspaceRoot?.ifEmpty { null }, ref.repository, projectId = ref.projectId)

/** The author's own words, cut after a few lines until the reader wants the rest. */
@Composable
internal fun Description(model: PullModel, pull: PullDetail) {
    // Ticks show at once. A failed save puts the words back as they were.
    var written by remember(pull.url) { mutableStateOf<String?>(null) }
    val body = written ?: pull.body
    if (written != null && written == pull.body) written = null
    val place = model.place
    val menus = LocalMenus.current
    var open by rememberSaveable { mutableStateOf(false) }
    var tall by remember { mutableStateOf(false) }
    var gallery by remember { mutableStateOf<Int?>(null) }
    val document = rememberForgeDocument(body, place)
    Column {
        if (body.isBlank()) {
            Text(say(R.string.review_no_description), Vita.type.body, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = Vita.colors.faint)
        } else if (document != null) {
            val ground = Vita.colors.ground
            Box(
                Modifier.fillMaxWidth().clipToBounds().layout { measurable, constraints ->
                    val placed = measurable.measure(constraints.copy(maxHeight = androidx.compose.ui.unit.Constraints.Infinity))
                    val limit = 240.dp.roundToPx()
                    tall = placed.height > limit * 5 / 4
                    layout(placed.width, if (open || !tall) placed.height else limit) { placed.place(0, 0) }
                }.drawWithContent {
                    drawContent()
                    if (tall && !open) {
                        val fade = 56.dp.toPx()
                        drawRect(Brush.verticalGradient(listOf(ground.copy(alpha = 0f), ground), size.height - fade, size.height), Offset(0f, size.height - fade), Size(size.width, fade))
                    }
                },
            ) {
                ForgeText(document, place, Modifier.padding(horizontal = 24.dp), onTask = if (!model.edits) null else { at, checked, from ->
                    val next = withTask(body, at, checked)
                    // Everybody reads the description, and a finger that reads on may touch a line.
                    if (next != body) menus.ask(Sure(say(if (checked) R.string.review_tick_ask else R.string.review_untick_ask), say(R.string.review_tick_detail), say(if (checked) R.string.review_tick else R.string.review_untick)), from) {
                        written = next
                        model.change("description", "pullRequests.update", model.ref.json("body" to JsonPrimitive(next)), waits = true) { saved -> if (!saved && written == next) written = null }
                    }
                })
            }
            if (tall) QuietAction(if (open) say(R.string.review_show_less) else say(R.string.review_show_more), Modifier.padding(start = 12.dp), Vita.colors.muted) { open = !open }
            val media = document.media
            if (tall && !open && media.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    media.forEachIndexed { index, item -> MediaView(item, place, Modifier.height(120.dp).width(if (item.video) 200.dp else 150.dp), 120.dp) { gallery = index } }
                }
            }
        }
        if (pull.body.isNotBlank() || model.reacts("issue-comment")) Reactions(model, null, model.activity.value?.reactions, "issue-comment", Modifier.padding(horizontal = 24.dp))
    }
    val pictures = rememberFetched(document?.media.orEmpty().filter { !it.video }, place)
    gallery?.takeIf { pictures.isNotEmpty() }?.let { at -> Gallery(pictures.map { GalleryItem(it.alt.ifEmpty { say(R.string.review_image) }, rememberForgeAsset(it.url, place)) }, pictures.indexOf(document?.media?.getOrNull(at)).coerceAtLeast(0)) { gallery = null } }
}

/** What saved links say about a stack, to move around in it offline. It never decides a merge. */
@Composable
internal fun rememberSavedStack(model: PullModel): PullStack? {
    val shell = model.connection?.shell?.collectAsStateWithLifecycle()?.value ?: return null
    return remember(shell, model.ref) {
        val links = shell.threads.values.flatMap { it.pullRequests.orEmpty() }.filter { it.repository.equals(model.ref.repository, true) }
        val known = links.associateBy { it.number }
        links.firstNotNullOfOrNull { link ->
            val stack = link.stack ?: return@firstNotNullOfOrNull null
            val layers = stack.layers.map { StackLayer(it.number, known[it.number]?.snapshot?.title, known[it.number]?.snapshot?.isDraft, null, it.headBranch, it.state) }
            if (layers.none { it.number == model.ref.number }) null else PullStack(stack.id, stack.number, layers = layers)
        }
    }
}

/** Whether the machine signs in through its GitHub app, which this repository's owner has not installed. */
@Composable
internal fun rememberAppMissing(model: PullModel): Boolean {
    val connection = model.connection ?: return false
    val config by connection.config.collectAsStateWithLifecycle()
    val host = model.host
    val signedIn = model.forge.kind == "github" && host == "github.com" && config.settings().let { settings ->
        !settings["sourceControlHosts"].obj()?.get("github").obj()?.get("signIns").obj()?.get(host).str().isNullOrEmpty()
    }
    val online = connection.online()
    val missing by produceState(false, signedIn, online, model.ref.repository) {
        if (!signedIn || !online) return@produceState
        attempt {
            value = connection.call("sourceControl.appAccess", buildJsonObject { put("provider", "github"); put("host", host); put("repository", model.ref.repository) }).obj()?.get("status").str() == "not-covered"
        }
    }
    return missing
}
