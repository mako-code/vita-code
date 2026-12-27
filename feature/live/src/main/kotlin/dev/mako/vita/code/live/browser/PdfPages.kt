package dev.mako.vita.code.live.browser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.live.Notice
import dev.mako.vita.code.live.R
import dev.mako.vita.code.live.Waiting
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.LiveWords
import dev.mako.vita.protocol.readResponse
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** A page, or a part of one that is too long for a single picture. [top] and [height] are pixels of the page at the width it is shown in. */
private class Piece(val page: Int, val top: Int, val height: Int)

/** Android refuses to draw a picture of more than 100 MB, and a graphics chip one that is longer than its textures. */
private const val TallestPicture = 4096

/** An open document. The system can draw only one page of it at a time. Whoever opened it has to close it. */
private class Pdf(private val descriptor: ParcelFileDescriptor, private val renderer: PdfRenderer, val ratios: List<Float>) {
    private val turn = Mutex()
    private var closed = false

    fun pieces(width: Int): List<Piece> = ratios.flatMapIndexed { index, ratio ->
        val tall = (width / ratio).roundToInt().coerceAtLeast(1)
        (0 until tall step TallestPicture).map { Piece(index, it, minOf(TallestPicture, tall - it)) }
    }

    suspend fun draw(piece: Piece, width: Int): Bitmap? = withContext(Dispatchers.IO) {
        turn.withLock {
            if (closed) return@withLock null
            renderer.openPage(piece.page).use { page ->
                val scale = width / page.width.toFloat()
                val place = Matrix().apply { setScale(scale, scale); postTranslate(0f, -piece.top.toFloat()) }
                Bitmap.createBitmap(width, piece.height, Bitmap.Config.ARGB_8888).also {
                    it.eraseColor(android.graphics.Color.WHITE)
                    page.render(it, null, place, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }
    }

    /** A page being drawn finishes first. */
    suspend fun close() = turn.withLock {
        closed = true
        runCatching { renderer.close() }
        runCatching { descriptor.close() }
        Unit
    }

    companion object {
        /** Called off the main thread. */
        suspend fun open(context: Context, http: OkHttpClient, url: String): Pdf {
            val file = File.createTempFile("document", ".pdf", context.cacheDir)
            val descriptor = try {
                http.newCall(Request.Builder().url(url).build()).readResponse { response ->
                    if (!response.isSuccessful) throw IOException(LiveWords.current.answeredError(response.code))
                    file.outputStream().use { response.body.byteStream().copyTo(it) }
                }
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            } finally {
                // An open descriptor keeps the content without the name, so nothing is left behind however this ends.
                file.delete()
            }
            var renderer: PdfRenderer? = null
            try {
                val opened = PdfRenderer(descriptor)
                renderer = opened
                return Pdf(descriptor, opened, List(opened.pageCount) { index -> opened.openPage(index).use { it.width.toFloat() / it.height } })
            } catch (error: Throwable) {
                runCatching { renderer?.close() }
                runCatching { descriptor.close() }
                throw if (error is SecurityException) IOException(context.getString(R.string.live_document_password), error) else error
            }
        }
    }
}

/** A PDF drawn by the phone itself, which stays sharp where a streamed picture of it would not. */
@Composable
internal fun PdfPages(url: String, http: OkHttpClient, bottom: PaddingValues, modifier: Modifier = Modifier, /** Another one fetches the document again. */ round: Int = 0) {
    val context = LocalContext.current
    var attempt by remember { mutableIntStateOf(0) }
    val document by key(url, attempt, round) {
        produceState<Result<Pdf>?>(null) {
            var owned: Pdf? = null
            try {
                // The page can be left after the document was opened but before it gets here.
                val pdf = withContext(Dispatchers.IO) { Pdf.open(context, http, url).also { owned = it } }
                value = Result.success(pdf)
                awaitCancellation()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                value = Result.failure(error)
            } finally {
                owned?.let { withContext(NonCancellable + Dispatchers.IO) { it.close() } }
            }
        }
    }
    val pdf = document?.getOrNull()
    Box(modifier.fillMaxSize().background(Vita.colors.ground)) {
        when {
            pdf != null -> BoxWithConstraints {
                val width = constraints.maxWidth
                val pieces = remember(pdf, width) { pdf.pieces(width) }
                LazyColumn(Modifier.fillMaxSize(), contentPadding = bottom) {
                    items(pieces, key = { "${it.page}:${it.top}" }, contentType = { "page" }) { piece ->
                        val spoken = stringResource(R.string.live_document_page, piece.page + 1, pdf.ratios.size)
                        val picture by produceState<Bitmap?>(null, pdf, width) { value = pdf.draw(piece, width) }
                        // Paper is white in every look.
                        Box(
                            Modifier.padding(top = if (piece.top == 0 && piece.page > 0) 8.dp else 0.dp).fillMaxWidth().aspectRatio(width / piece.height.toFloat())
                                .background(Color.White).semantics { contentDescription = spoken },
                        ) {
                            picture?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize()) }
                        }
                    }
                }
            }
            document == null -> Waiting(stringResource(R.string.live_opening_document))
            else -> Notice(stringResource(R.string.live_cannot_open_document), document?.exceptionOrNull()?.message.orEmpty(), action = stringResource(R.string.live_try_again)) { attempt++ }
        }
    }
}
