package dev.mako.vita.code.review.file

import android.content.ActivityNotFoundException
import android.graphics.RectF
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.sendOutside
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.attempt
import dev.mako.vita.code.review.grouped
import dev.mako.vita.code.review.say
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.theme.Vita
import java.io.File
import kotlinx.coroutines.launch

/**
 * Where somebody reads in a document. It belongs to the document and not to its download or the size of the screen, so
 * it outlives a transfer that is tried again and a phone that is turned: [part] and [across] are shares of the page.
 */
@Stable
class PdfPlace internal constructor(internal var page: Int, internal var part: Float = 0f, internal var across: Float = 0f, zoom: Float = 1f) {
    internal var zoom by mutableFloatStateOf(zoom)

    internal companion object {
        val Saver = listSaver<PdfPlace, Any>(save = { listOf(it.page, it.part, it.across, it.zoom) }, restore = { PdfPlace(it[0] as Int, it[1] as Float, it[2] as Float, it[3] as Float) })
    }
}

/** The place in [document], which begins at [startPage]. */
@Composable
internal fun rememberPdfPlace(document: Any?, startPage: Int = 0): PdfPlace = rememberSaveable(document, startPage, saver = PdfPlace.Saver) { PdfPlace(startPage) }

/** Words found on a [page], with every stretch of them in shares of its width and height. */
internal class PdfHit(val page: Int, val areas: List<RectF>)

/** Hands a copy of a document to another app. */
@Composable
internal fun rememberOutside(file: File, name: String): () -> Unit {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    return remember(file, name, context, navigator, scope) {
        {
            scope.launch {
                attempt {
                    try {
                        context.sendOutside(if (name.endsWith(".pdf", ignoreCase = true)) name else "$name.pdf", "application/pdf", share = false) { copy -> file.copyTo(copy) }
                    } catch (_: ActivityNotFoundException) {
                        navigator.toast(say(R.string.review_no_app))
                    }
                }?.let { navigator.toast(it) }
            }
        }
    }
}

/** Which page this is, the search, and the way to another app, always in the same line. */
@Composable
internal fun PdfTools(here: Int, count: Int, onFind: (() -> Unit)?, onOutside: () -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 24.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(say(R.string.review_position, grouped(here), grouped(count)), Vita.type.small, Modifier.weight(1f), color = Vita.colors.muted)
        if (onFind != null) IconButton(Icons.Search, say(R.string.review_find_in_document), onClick = onFind)
        IconButton(Icons.OpenIn, say(R.string.review_open_elsewhere), onClick = onOutside)
    }
