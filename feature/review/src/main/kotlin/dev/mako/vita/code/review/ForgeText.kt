package dev.mako.vita.code.review

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.mako.vita.code.data.AssetRef
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.PictureHosts
import dev.mako.vita.code.data.media
import dev.mako.vita.code.review.pull.place
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalMarkdown
import dev.mako.vita.code.ui.MarkdownBlock
import dev.mako.vita.code.ui.MarkdownHost
import dev.mako.vita.code.ui.PictureFrom
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.loadFrom
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.picture
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.signedAsset
import dev.mako.vita.code.ui.theme.OnPicture
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.MdContainer
import dev.mako.vita.protocol.MdMarker
import dev.mako.vita.protocol.MdMediaKind
import dev.mako.vita.protocol.MdOptions
import dev.mako.vita.protocol.MdSpan
import dev.mako.vita.protocol.kind
import dev.mako.vita.protocol.label
import dev.mako.vita.protocol.parseMarkdown
import dev.mako.vita.protocol.review.Forge
import dev.mako.vita.protocol.review.Table
import dev.mako.vita.protocol.review.forForge
import dev.mako.vita.protocol.review.isBotBadge
import dev.mako.vita.protocol.review.mediaUrl
import dev.mako.vita.protocol.review.parsePullLink
import dev.mako.vita.protocol.review.pictures
import dev.mako.vita.protocol.review.plainTables
import dev.mako.vita.protocol.strangerHost
import dev.mako.vita.protocol.take
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Where a text comes from, which decides what its links and pictures mean. */
@Immutable
data class ForgePlace(val environmentId: String, val forge: Forge, val url: String, val workspaceRoot: String?, val repository: String?, val repositoryUrl: String? = parsePullLink(url)?.repositoryUrl, /** The project it is read through. */ val projectId: String? = null) {
    val near: Pair<String, String>? get() = projectId?.let { environmentId to it }
}

data class ForgeMedia(val url: String, val alt: String, val video: Boolean)

class ForgeDocument(val blocks: List<MdBlock>, val media: List<ForgeMedia>, /** Where a character of the shown text stands in what was written. */ val original: (Int) -> Int = { it })

fun forgeDocument(source: String, place: ForgePlace): ForgeDocument {
    val options = MdOptions(math = false, keepBreaks = place.forge.hardBreaks, files = false, frontmatter = false)
    val plain = plainTables(source)
    val blocks = parseMarkdown(plain.text, options).map { it.forForge(place.forge, place.repositoryUrl) }
    val media = blocks.flatMap { block ->
        when (block) {
            is MdBlock.Media -> listOf(ForgeMedia(mediaUrl(block.url, place.forge, place.url), block.alt, block.kind == MdMediaKind.Video))
            is MdBlock.Paragraph -> block.text.mapNotNull { span -> span.image?.let { ForgeMedia(mediaUrl(it, place.forge, place.url), span.text, false) } }
            is MdBlock.Table -> block.rows.flatten().flatten().mapNotNull { span -> span.image?.let { ForgeMedia(mediaUrl(it, place.forge, place.url), span.text, false) } }
            else -> emptyList()
        }
    }.filterNot { isBotBadge(it.url) }.distinctBy { it.url }
    return ForgeDocument(blocks, media, plain::original)
}

/**
 * The web host a picture of this page would be fetched from, when that is neither the code host itself nor one of
 * its picture stores. Such a host learns who reads the page, so it is asked only after a tap.
 */
internal fun strangerOf(url: String, place: ForgePlace): String? = strangerHost(url, listOfNotNull(place.url.toHttpUrlOrNull()?.host))

/** Those of [media] that may be fetched: the code host's own, and what comes from a host somebody has tapped. */
@Composable
internal fun rememberFetched(media: List<ForgeMedia>, place: ForgePlace): List<ForgeMedia> {
    val shown by PictureHosts.of(LocalContext.current).shown.collectAsStateWithLifecycle()
    return remember(media, place, shown) { media.filter { strangerOf(it.url, place)?.let { host -> host in shown } != false } }
}

@Composable
fun rememberForgeDocument(source: String, place: ForgePlace): ForgeDocument? {
    val document by produceState<ForgeDocument?>(null, source, place) { value = withContext(Dispatchers.Default) { forgeDocument(source, place) } }
    return document
}

/** A description or comment as its host shows it. Links to pull requests and issues stay in the app. */
@Composable
fun ForgeText(document: ForgeDocument, place: ForgePlace, modifier: Modifier = Modifier, onTask: ((at: Int, checked: Boolean, from: Origin) -> Unit)? = null) {
    var gallery by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val links = rememberForgeLinks(scope, place.near)
    val pictures = rememberFetched(document.media.filter { !it.video }, place)
    val fetched by rememberUpdatedState(pictures)
    val host = remember(links, document, place) {
        object : MarkdownHost {
            override fun opens(link: String) = super.opens(mediaUrl(link, place.forge, place.url))

            override fun onLink(link: String): Boolean {
                val address = mediaUrl(link, place.forge, place.url)
                if (fetched.any { it.url == address }) gallery = address else links.openUri(address)
                return true
            }

            override val media: @Composable (MdBlock.Media, Modifier) -> Unit = { block, slot ->
                val url = mediaUrl(block.url, place.forge, place.url)
                if (!isBotBadge(block.url)) MediaView(ForgeMedia(url, block.alt, block.kind == MdMediaKind.Video), place, slot.fillMaxWidth()) {
                    if (block.link != null) links.openUri(mediaUrl(block.link!!, place.forge, place.url)) else gallery = url
                }
            }
        }
    }
    CompositionLocalProvider(LocalMarkdown provides host) {
        Column(modifier) {
            for (block in document.blocks) {
                val task = (block.place.containers.lastOrNull() as? MdContainer.Item)?.marker as? MdMarker.Task
                val pictures = (block as? MdBlock.Table)?.pictures()
                if (pictures != null) PictureTable(block.header.map { cell -> cell.joinToString("") { it.text } }, pictures, place) { gallery = it }
                else if (task == null || onTask == null) MarkdownBlock(block)
                else {
                    val origin = rememberOrigin(16.dp, 0.dp)
                    Box(Modifier.fillMaxWidth().touchRow(inset = 0.dp, label = if (task.checked) say(R.string.review_untick) else say(R.string.review_tick)) { onTask(document.original(task.at), !task.checked, origin) }.menuOrigin(origin)
                        .semantics(mergeDescendants = true) { contentDescription = (block as? MdBlock.Paragraph)?.text.orEmpty().joinToString("") { it.text }; stateDescription = say(if (task.checked) R.string.review_ticked else R.string.review_unticked) }) { MarkdownBlock(block) }
                }
            }
        }
    }
    gallery?.takeIf { pictures.isNotEmpty() }?.let { at ->
        Gallery(pictures.map { GalleryItem(it.alt.ifEmpty { say(R.string.review_image) }, rememberForgeAsset(it.url, place)) }, pictures.indexOfFirst { it.url == at }.coerceAtLeast(0)) { gallery = null }
    }
}

/** Pictures that were put next to each other to be compared stay next to each other. */
@Composable
private fun PictureTable(names: List<String>, rows: List<List<MdSpan?>>, place: ForgePlace, onOpen: (String) -> Unit) {
    val columns = rows.maxOf { it.size }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (names.any { it.isNotBlank() }) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { repeat(columns) { Text(names.getOrNull(it).orEmpty(), Vita.type.label, Modifier.weight(1f), color = Vita.colors.muted, maxLines = 2) } }
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(columns) { at ->
                    Box(Modifier.weight(1f)) {
                        row.getOrNull(at)?.let { span ->
                            val url = mediaUrl(span.image!!, place.forge, place.url)
                            MediaView(ForgeMedia(url, span.text, false), place, Modifier.fillMaxWidth()) { onOpen(url) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ForgeText(source: String, place: ForgePlace, modifier: Modifier = Modifier) {
    val document = rememberForgeDocument(source, place)
    if (document == null) Text(source, Vita.type.body, modifier, maxLines = 12) else ForgeText(document, place, modifier)
}

/**
 * The address to load a picture from. Private repositories hand out pictures only to someone signed
 * in, so the computer fetches them. If it can't, the plain address is tried.
 */
@Composable
fun rememberForgeAsset(url: String, place: ForgePlace): ImageRequest? = rememberForgeAsset(url, place, 0)?.request

/** [away] says that the computer was not there to sign it, so that the plain address had to do. */
private class ForgeAsset(val request: ImageRequest, val away: Boolean)

/** Each [round] after the first asks for a new link, and for the bytes behind it instead of those on this phone. */
@Composable
private fun rememberForgeAsset(url: String, place: ForgePlace, round: Int): ForgeAsset? {
    val context = LocalContext.current
    val assets = LocalGraph.current.assets
    val hosted = remember(place, url) { place.signs(url) }
    val machine = if (hosted) connection(place.environmentId) else null
    val access = machine?.chatAccess?.collectAsStateWithLifecycle()?.value
    if (machine != null && access == null) return null
    // A public image and a signed one at the same address need separate cache entries.
    fun direct() = ImageRequest.Builder(context).picture(url, null, refresh = round > 0).crossfade(150).build()
    if (!hosted) return remember(context, url) { ForgeAsset(direct(), away = false) }
    val found by key(machine, access, url, place, round, context) {
        produceState<ForgeAsset?>(null) {
            val away = machine != null && machine.link.value != Link.Online
            val ref = AssetRef.sourceControlMedia(place.environmentId, place.workspaceRoot!!, url, place.repository)
            value = try {
                ForgeAsset(ImageRequest.Builder(context).signedAsset(ref, assets.url(ref, round > 0), refresh = round > 0).crossfade(150).build(), away = false)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                ForgeAsset(direct(), away)
            }
        }
    }
    return found
}

/** Only ask the computer to sign media for its code host. A path or query mentioning it isn't enough. */
internal fun ForgePlace.signs(url: String): Boolean {
    if (workspaceRoot == null) return false
    val media = url.toHttpUrlOrNull() ?: return false
    val origin = this.url.toHttpUrlOrNull() ?: return false
    if (media.host == origin.host && media.port == origin.port && media.scheme == origin.scheme) return true
    if (!media.isHttps || media.port != 443) return false
    return media.host == "github.com" || media.host == "gitlab.com" ||
        media.host == "githubusercontent.com" || media.host.endsWith(".githubusercontent.com") ||
        media.host == "githubassets.com" || media.host.endsWith(".githubassets.com")
}

@Composable
fun MediaView(media: ForgeMedia, place: ForgePlace, modifier: Modifier = Modifier, maxHeight: Dp = 420.dp, onClick: () -> Unit) {
    val hosts = PictureHosts.of(LocalContext.current)
    val shown by hosts.shown.collectAsStateWithLifecycle()
    val from = remember(media.url, place) { strangerOf(media.url, place) }?.takeIf { it !in shown }
    if (from != null) {
        // Neither the phone nor its computer asks a stranger for anything before a tap.
        PictureFrom(from, modifier.aspectRatio(16f / 9f).clip(Shapes.tile).touchRow(label = loadFrom(from), inset = 0.dp, covered = true) { hosts.show(from) })
        return
    }
    // The first failure may only mean that the link had run out, so it is signed again once.
    var renewed by remember(media, place) { mutableStateOf(false) }
    var round by remember(media, place) { mutableIntStateOf(0) }
    val asset = rememberForgeAsset(media.url, place, round)
    val request = asset?.request
    val url = request?.data as? String
    val machine = if (remember(media, place) { place.signs(media.url) }) connection(place.environmentId) else null
    val online = machine.online()
    var failed by remember(media, place) { mutableStateOf(false) }
    // Hosts keep attachments under plain ids. What is no picture may still be a film.
    val untyped = remember(media) { !media.video && '.' !in media.url.substringBefore('?').substringBefore('#').substringAfterLast('/') }
    var film by remember(media, place) { mutableStateOf(media.video) }
    var playing by remember(media, place) { mutableStateOf(false) }
    // Taken for a film while the computer was away, which may have been the only thing wrong with the picture.
    var guessed by remember(media, place) { mutableStateOf(false) }
    fun broke() {
        if (url == null) return
        val away = machine != null && machine.link.value != Link.Online
        when {
            // The computer came back while the plain address was tried, and has not been asked yet.
            asset?.away == true && !away -> round++
            !renewed && place.signs(media.url) -> { renewed = true; round++ }
            untyped && !film -> { film = true; guessed = away }
            else -> failed = true
        }
    }
    LaunchedEffect(online) {
        if (!online || !failed && !(guessed && !playing)) return@LaunchedEffect
        failed = false
        renewed = false
        guessed = false
        playing = false
        film = media.video
        round++
    }
    val context = LocalContext.current
    if (film && !failed) {
        // How far it was played outlives the player, which is made anew with a new address.
        val played = remember(media, place) { mutableIntStateOf(0) }
        if (playing && url != null) VideoPlayer(url, modifier.aspectRatio(16f / 9f).clip(Shapes.tile), played = played) { broke() }
        else Box(modifier.aspectRatio(16f / 9f).clip(Shapes.tile).background(OnPicture.ground).semantics { contentDescription = if (media.alt.isEmpty()) say(R.string.review_play_video) else say(R.string.review_play_named, media.alt) }.press { playing = true }, contentAlignment = Alignment.Center) { Icon(Glyphs.Play, size = 40.dp, color = OnPicture.ink) }
        return
    }
    if (failed) {
        Text(media.alt.ifEmpty { if (film) say(R.string.review_video_failed) else say(R.string.review_picture_failed) }, Vita.type.small, modifier.press { Links.browse(context, media.url) }.padding(vertical = 12.dp), color = Vita.colors.iris)
        return
    }
    AsyncImage(
        request, media.alt.ifEmpty { say(R.string.review_image) },
        modifier.heightIn(min = 48.dp, max = maxHeight).clip(Shapes.tile).press(onClick = onClick), contentScale = ContentScale.Fit, alignment = Alignment.CenterStart,
        onError = { broke() },
    )
}
