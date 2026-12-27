package dev.mako.vita.code.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withStarted
import coil3.Image as Loaded
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.memory.MemoryCache
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.crossfade
import dev.mako.vita.code.data.AssetRef
import dev.mako.vita.code.data.AssetUrl
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import kotlinx.coroutines.flow.first

private class FailedImage(val link: AssetUrl, val retried: Boolean)

/**
 * An image a server holds. Its signed link changes on every request, so the cache goes by the file. What this phone has of
 * it [atHand] is there until the server names another revision. [soft] says that a picture that comes later fades in.
 * [onShown] tells whether there is something to see, for whoever has a stand-in. [onPicture] gets the picture
 * itself, with pixels that can be read, and the revision of its file.
 */
@Composable
fun AssetImage(ref: AssetRef, description: String?, modifier: Modifier = Modifier, scale: ContentScale = ContentScale.Crop, onPicture: ((String, Loaded) -> Unit)? = null, atHand: Pair<String, ImageBitmap>? = null, soft: Boolean = true, onShown: (Boolean) -> Unit = {}) {
    val graph = LocalGraph.current
    val assets = graph.assets
    val tell by rememberUpdatedState(onShown)
    val give by rememberUpdatedState(onPicture)
    val owner = LocalLifecycleOwner.current
    val machine = graph.environments.find(ref.environmentId)
    if (machine != null && !ref.readable(machine.scopes.collectAsStateWithLifecycle().value)) return
    var failure by remember(machine, ref) { mutableStateOf<FailedImage?>(null) }
    val rejected = failure
    val ready by key(machine, ref, rejected) {
        produceState(if (rejected == null) assets.cached(ref) else null, owner) {
            if (value != null) return@produceState
            suspend fun ask() {
                val link = assets.link(ref, rejected?.link)
                owner.lifecycle.withStarted { value = link }
            }
            // Renew once on a failed transfer or decode. After that only a new
            // connection gets another attempt, even if the server reuses the URL.
            if (machine == null) {
                if (rejected?.retried != true) ask()
            } else {
                var skip = rejected?.retried == true
                machine.link.first { state ->
                    if (state == Link.Online && !skip && value == null) ask()
                    skip = false
                    value != null
                }
            }
        }
    }
    val address = ready
    val same = atHand != null && (address == null || address.cacheRevision == atHand.first)
    Box(modifier) {
        if (same) Image(atHand!!.second, description, Modifier.matchParentSize(), contentScale = scale)
        else if (address != null) key(rejected) {
            AsyncImage(
                ImageRequest.Builder(LocalContext.current).signedAsset(ref, address, refresh = rejected != null).crossfade(if (soft) 180 else 0).allowHardware(onPicture == null).build(),
                description, Modifier.matchParentSize(), contentScale = scale,
                onSuccess = { give?.invoke(address.cacheRevision, it.result.image); tell(true) }, onError = {
                    failure = FailedImage(address, retried = rejected != null)
                    tell(false)
                },
            )
        }
    }
}

/** A filename or a media URL can be shared by unrelated files. The temporary server signature
 * is only a way to fetch the bytes. Cache them under the resource, pairing and file revision. */
fun ImageRequest.Builder.signedAsset(ref: AssetRef, address: AssetUrl, refresh: Boolean = false): ImageRequest.Builder {
    val key = imageKey(ref, address.cacheRevision)
    return picture(address.url, key, refresh)
}

/** A transfer can succeed with bytes the decoder rejects. A retry replaces that disk entry
 * without invalidating good copies in memory or changing the key for subsequent readers. */
fun ImageRequest.Builder.picture(model: Any, key: String?, refresh: Boolean = false): ImageRequest.Builder {
    if (refresh) diskCachePolicy(CachePolicy.WRITE_ONLY)
    return data(model).memoryCacheKey(key).diskCacheKey(key)
}

fun imageKey(ref: AssetRef, revision: String?) = ref.toString() + revision.orEmpty()

/** The revision of the picture that can be drawn in this very frame, because it is in memory. Null when it has to be read first. */
internal fun Graph.pictureAtHand(ref: AssetRef): String? {
    val revision = (assets.cached(ref) ?: return null).cacheRevision
    return revision.takeIf { SingletonImageLoader.get(context).memoryCache?.get(MemoryCache.Key(imageKey(ref, it))) != null }
}
