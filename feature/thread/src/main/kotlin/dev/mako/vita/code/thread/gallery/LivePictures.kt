package dev.mako.vita.code.thread

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import coil3.SingletonImageLoader
import coil3.request.Options
import dev.mako.vita.code.data.AssetRef
import dev.mako.vita.code.data.AssetUrl
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.PictureFiles
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.data.ThreadPhase
import dev.mako.vita.code.data.canReadChats
import dev.mako.vita.protocol.PictureSource
import dev.mako.vita.protocol.SeenPicture
import dev.mako.vita.protocol.str
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

// A tool can look at a temporary screenshot and then delete it before the end of the run.
// Keep only the usual private Gallery copy. Never follow links or download the chat's history.
private const val RecentFiles = 12
private const val MaxRequests = 48
private const val MaxBytes = 24L * 1024 * 1024

internal fun recentFiles(pictures: List<SeenPicture>, thread: String, run: String) =
    pictures.asReversed().asSequence().filter {
        val file = it.source as? PictureSource.File
        file?.threadId == thread && it.run == run && !it.shown && !it.guess && !it.film
    }.take(RecentFiles)

@Composable
internal fun ThreadPictures(host: ThreadHost, run: String?) {
    val seen = host.mediaParts.seen
    if (run == null) {
        // The menu still needs the count as soon as it opens.
        seen.collectAsStateWithLifecycle()
        return
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val previews = remember(host, run) { RunPreviews(host, run) }
    LaunchedEffect(previews, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            withContext(Dispatchers.IO) {
                // A StateFlow conflates bursts while one download is in progress.
                combine(seen, host.session.phase, host.connection.link) { pictures, phase, link ->
                    pictures.takeIf { phase == ThreadPhase.Live && link == Link.Online }
                }.collect { pictures -> if (pictures != null) previews.keep(pictures) }
            }
        }
    }
}

/** Keep the same limits through pause and resume. Only the foreground collector writes here. */
private class RunPreviews(private val host: ThreadHost, private val run: String) {
    private val key = ThreadKey(host.environmentId, host.threadId)
    private val tried = HashSet<String>()
    private val budget = PreviewBudget(MaxBytes)

    suspend fun keep(pictures: List<SeenPicture>) {
        val graph = host.graph
        for (picture in recentFiles(pictures, host.threadId, run)) {
            currentCoroutineContext().ensureActive()
            if (tried.size >= MaxRequests || budget.remaining == 0L || !host.session.source.current()) break
            if (picture.id in tried) continue
            val copy = PictureCopy(graph, key, picture)
            if (!copy.current() || host.connection.link.value != Link.Online || host.session.phase.value != ThreadPhase.Live) break
            if (!copy.saved(graph)) {
                if (!mayLoadUnasked(graph.context)) break
                try {
                    loadPreview(graph, copy, budget) {}
                } catch (_: IOException) {
                    // A speculative load must never mark a picture missing or block a later tap.
                }
            }
            tried.add(picture.id)
        }
    }
}

private suspend fun PictureCopy.saved(graph: Graph): Boolean =
    read != null && graph.environments.pictures.hasCopy(read, file) && PictureFiles.hasHeader(file)

/** Reuse the same private copy from chat and Gallery. Never guess by filename, send
 * another request or show a copy from an earlier pairing of this computer. */
@Composable
internal fun ThreadHost.savedPreview(ref: AssetRef?, known: PictureCopy? = null): PictureCopy? {
    if (known == null && ref == null) return null
    val scopes by connection.scopes.collectAsStateWithLifecycle()
    if (!session.source.current() || !scopes.canReadChats() || ref?.readable(scopes) == false) return null
    var preview by remember(this, ref, known) { mutableStateOf<PictureCopy?>(null) }
    LaunchedEffect(this, ref, known) {
        preview = withContext(Dispatchers.IO) {
            val copy = known ?: run {
                val picture = mediaParts.seen.displayedPicture(ref ?: return@withContext null)
                PictureCopy(graph, ThreadKey(environmentId, threadId), picture)
            }
            copy.takeIf {
                it.target.asset == ref && it.read?.cacheTag == session.source.cacheTag && it.current() && it.saved(graph)
            }
        }
    }
    return preview?.takeIf { it.current(scopes) }
}

private suspend fun StateFlow<List<SeenPicture>>.displayedPicture(ref: AssetRef): SeenPicture {
    val resource = ref.resource
    val tag = resource["_tag"].str()
    // The visible row owns this wait. A cold offline index can take several seconds,
    // and leaving the row cancels the lookup. Compare the full ref before using a copy.
    return mapNotNull { pictures ->
        pictures.lastOrNull { picture ->
            !picture.film && when (val from = picture.source) {
                is PictureSource.File -> tag == "media-file" && from.path == resource["path"].str()
                is PictureSource.Sent -> tag == "attachment" && from.id == resource["attachmentId"].str()
                is PictureSource.Output -> tag == "tool-output-image" && from.itemId == resource["itemId"].str()
                is PictureSource.Web -> false
            } && picture.target(ref.environmentId).asset == ref
        }
    }.first()
}

/** An image can finish drawing before the conversation index catches up, especially from
 * memory. Some inline images never belong to Gallery, so don't keep a collector for those. */
internal suspend fun StateFlow<List<SeenPicture>>.displayedFile(thread: String, path: String): SeenPicture? =
    withTimeoutOrNull(1_500) {
        mapNotNull { pictures ->
            pictures.lastOrNull {
                val file = it.source as? PictureSource.File
                file?.threadId == thread && file.path == path && !it.film
            }
        }.first()
    }

/** Inline pictures already paid for their bytes, even on a metered network. Take a copy from
 * that exact signed revision while it is still in Coil, without making another request. */
internal fun ThreadHost.keepDisplayed(target: MediaTarget, url: AssetUrl?) {
    val path = target.path ?: return
    if (url == null || url.cacheTag != session.source.cacheTag || !session.source.current()) return
    val ref = target.asset ?: return
    val pictures = mediaParts.seen
    scope.launch(Dispatchers.IO) {
        val picture = pictures.displayedFile(threadId, path) ?: return@launch
        val copy = PictureCopy(graph, ThreadKey(environmentId, threadId), picture)
        if (copy.target.asset != ref || copy.read?.cacheTag != url.cacheTag || !copy.current() || copy.saved(graph)) return@launch
        val loader = SingletonImageLoader.get(graph.context)
        try {
            loader.diskCache?.openSnapshot(assetKey(ref, url))?.use {
                CopyFetcher(copy, Options(graph.context), loader, graph).keep(it.data.toFile())
            }
        } catch (_: IOException) {
            // Eviction or a failed copy never disturbs the image that is on screen.
        }
    }
}
