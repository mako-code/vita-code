package dev.mako.vita.code.thread

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.BitmapImage
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.fetch.SourceFetchResult
import coil3.network.HttpException
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.Options
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.request.crossfade
import coil3.size.Dimension
import coil3.size.Size
import dev.mako.vita.code.data.AssetUrl
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.PictureFiles
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.data.ThreadRead
import dev.mako.vita.code.ui.PictureMemory
import dev.mako.vita.code.ui.learn
import dev.mako.vita.code.ui.picture
import dev.mako.vita.protocol.MediaSize
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.SeenPicture
import dev.mako.vita.protocol.WallShapes
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okio.Path.Companion.toOkioPath

/** Its computer was asked and no longer has it. */
internal class PictureGone : IOException()

private const val CopyWidth = 720
private const val CopyHeight = 1_080
private const val MostBytes = 96L * 1024 * 1024
private const val PruneTo = 72L * 1024 * 1024

/**
 * A picture as small as the wall shows it. No computer makes small ones, so the whole picture is loaded
 * once and a copy kept on this phone. After that it is there at once, also without the computer.
 */
internal class PictureCopy(graph: Graph, val key: ThreadKey, val picture: SeenPicture) {
    val target: MediaTarget = picture.target(key.environmentId)
    val read = graph.environments.find(key.environmentId)?.let { ThreadRead(it, key.threadId) }

    /** Two conversations can use the same entry and attachment ids. */
    val name = copyName(key, picture.id, read?.cacheTag)
    val file by lazy(LazyThreadSafetyMode.PUBLICATION) { PictureFiles.copy(graph.context, key, picture.id) }

    fun current(scopes: Set<String>? = read?.connection?.scopes?.value): Boolean =
        read != null && read.current() && target.asset?.readable(scopes) != false

    @Composable
    fun available(): Boolean = current(read?.connection?.scopes?.collectAsStateWithLifecycle()?.value)

    fun request(context: Context, graph: Graph): ImageRequest =
        ImageRequest.Builder(context).data(this).fetcherFactory(CopyFetcher.Factory(graph)).memoryCacheKey(name).diskCachePolicy(CachePolicy.DISABLED).crossfade(140).build()

    override fun equals(other: Any?) = other is PictureCopy && other.name == name
    override fun hashCode() = name.hashCode()
}

internal fun copyName(key: ThreadKey, picture: String, tag: String?) =
    "$tag:${key.environmentId.length}:${key.environmentId}${key.threadId.length}:${key.threadId}$picture"

internal class CopyFetcher(private val copy: PictureCopy, private val options: Options, private val loader: ImageLoader, private val graph: Graph) : Fetcher {
    private fun checkAccess() {
        if (!copy.current()) throw IOException("Picture access changed")
    }

    override suspend fun fetch(): FetchResult = withContext(Dispatchers.IO) {
        val read = copy.read ?: throw PictureGone()
        checkAccess()
        // A truncated RIFF header cannot contain a WebP image. Replace it atomically, even
        // when no gallery tile is listening for a decoder error (for example during prefetch).
        fun hasHeader() = copy.file.length() >= 12L
        if (!graph.environments.pictures.hasCopy(read, copy.file) || !hasHeader()) {
            val shelf = PictureShelf.of(graph)
            if (shelf.isLost(copy.key, copy.picture.id)) throw PictureGone()
            // What a fling only passes by is not loaded.
            delay(90)
            val made = try {
                Making.withPermit {
                    checkAccess()
                    if (hasHeader()) null else make()
                }
            } catch (gone: PictureGone) {
                checkAccess()
                shelf.lost(read, copy.picture.id, true)
                throw gone
            }
            checkAccess()
            shelf.lost(read, copy.picture.id, false)
            if (made != null && !write(made)) {
                checkAccess()
                return@withContext ImageFetchResult(made.asImage(), true, DataSource.NETWORK)
            }
        } else copy.file.setLastModified(System.currentTimeMillis())
        checkAccess()
        SourceFetchResult(ImageSource(copy.file.toOkioPath(), options.fileSystem), "image/webp", DataSource.DISK)
    }

    private suspend fun make(): Bitmap {
        val target = copy.target
        val asset = target.asset ?: return load(target.url ?: throw PictureGone(), target.key).first
        var link = signed(renew = false)
        val (picture, size) = try {
            load(link.url, assetKey(asset, link))
        } catch (_: IOException) {
            // A transfer can fail even when the signed URL is still valid.
            checkAccess()
            link = signed(renew = true)
            load(link.url, assetKey(asset, link), refresh = true)
        }
        checkAccess()
        val own = link.size ?: size
        if (!copy.picture.film && copy.picture.size == null) copy.read?.let { PictureShelf.of(graph).learned(it, copy.picture.id, own) }
        PictureMemory.of(options.context).learn(copy.name, picture.asImage(), IntSize(own.width, own.height))
        return picture
    }

    /** Makes the copy from the [whole] picture, which was loaded already. */
    suspend fun keep(whole: File) {
        checkAccess()
        val (picture, size) = load(whole, whole.path)
        checkAccess()
        PictureMemory.of(options.context).learn(copy.name, picture.asImage(), IntSize(size.width, size.height))
        write(picture)
    }

    private suspend fun signed(renew: Boolean): AssetUrl = try {
        graph.assets.url(copy.target.asset!!, renew)
    } catch (error: RpcException) {
        throw if (error.saysGone) PictureGone() else IOException(error)
    }

    private suspend fun load(from: Any, key: String, refresh: Boolean = false): Pair<Bitmap, MediaSize> {
        if (copy.picture.film && from is String) {
            val poster = Posters.load(key, from) ?: throw IOException("No picture of the film")
            checkAccess()
            copy.read?.let { PictureShelf.of(graph).learned(it, copy.picture.id, poster.size) }
            return poster.image to poster.size
        }
        val known = copy.picture.size
        val tall = known != null && known.width.toFloat() / known.height < WallShapes.start
        val whole = decode(from, key, if (tall) Size(Dimension(CopyWidth), Dimension.Undefined) else Size(CopyWidth, CopyHeight), refresh)
        val shape = whole.width.toFloat() / whole.height
        val size = known ?: MediaSize(whole.width, whole.height)
        if (shape >= WallShapes.start) return whole to size
        // Of a very long page the wall shows the beginning, wide enough to be recognized.
        val wide = if (tall || whole.width >= CopyWidth / 2) whole else decode(from, key, Size(Dimension(CopyWidth), Dimension.Undefined))
        val height = (wide.width / WallShapes.start).toInt().coerceIn(1, wide.height)
        return Bitmap.createBitmap(wide, 0, 0, wide.width, height) to size
    }

    private suspend fun decode(from: Any, key: String, size: Size, refresh: Boolean = false): Bitmap {
        val request = ImageRequest.Builder(options.context).picture(from, key, refresh).memoryCachePolicy(CachePolicy.DISABLED).allowHardware(false).size(size).build()
        return when (val result = loader.execute(request)) {
            is SuccessResult -> (result.image as? BitmapImage)?.bitmap ?: result.image.let { image -> Bitmap.createBitmap(image.width.coerceAtLeast(1), image.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888).also { image.draw(android.graphics.Canvas(it)) } }
            is ErrorResult -> {
                val error = result.throwable
                // Only the signing RPC can confirm that a file is gone. A signed URL
                // can itself be stale or temporarily unavailable.
                if (copy.target.asset == null && error is HttpException && error.response.code in listOf(404, 410)) throw PictureGone()
                throw error as? IOException ?: IOException(error)
            }
        }
    }

    /** False when there is no room for it, and then it is only shown. */
    private suspend fun write(picture: Bitmap): Boolean = runCatching {
        val folder = copy.file.parentFile!!.also { it.mkdirs() }
        val unfinished = File.createTempFile("copy", null, folder)
        try {
            if (!unfinished.outputStream().use { picture.compress(Bitmap.CompressFormat.WEBP_LOSSY, 84, it) }) return false
            val read = copy.read ?: return false
            if (!copy.current() || !graph.environments.pictures.finishCopy(read, unfinished, copy.file)) return false
            if (Written.incrementAndGet() % 40 == 1) prune(PictureFiles.copies(options.context))
            true
        } finally {
            unfinished.delete()
        }
    }.getOrDefault(false)

    class Factory(private val graph: Graph) : Fetcher.Factory<PictureCopy> {
        override fun create(data: PictureCopy, options: Options, imageLoader: ImageLoader): Fetcher = CopyFetcher(data, options, imageLoader, graph)
    }

    companion object {
        /** Whole pictures are large while they are being made small. */
        private val Making = Semaphore(3)
        private val Written = AtomicInteger()

        internal fun prune(folder: File, most: Long = MostBytes, to: Long = PruneTo) {
            val all = folder.walkTopDown().filter { it.isFile }.map { Triple(it, it.length(), it.lastModified()) }.toList()
            var left = all.sumOf { it.second }
            if (left <= most) return
            for ((file, size) in all.sortedBy { it.third }) {
                if (left <= to) return
                if (file.delete()) left -= size
            }
        }
    }
}
