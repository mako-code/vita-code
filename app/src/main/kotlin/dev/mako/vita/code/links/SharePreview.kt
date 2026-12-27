package dev.mako.vita.code.links

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.R
import dev.mako.vita.code.ui.IconTile
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.theme.Vita
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/** What the first file looks like, and the names of the first few. Any app can share anything, so nothing here has to be there. */
private class SharedFiles(val names: List<String>, val picture: Bitmap? = null)

/** So many names are enough to know them by. */
private const val Named = 3

/** The beginning of a text is enough, too, however long a page somebody shares. */
private const val Beginning = 280

/** What another app shares, small: the beginning of its words, and its files by name with the first picture. */
@Composable
internal fun SharePreview(share: Incoming.Share, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val files by produceState(SharedFiles(share.files.take(Named).map(Uri::plainName)), share.files) {
        if (share.files.isEmpty()) return@produceState
        val names = withContext(Dispatchers.IO) { share.files.take(Named).map { nameOf(context, it) } }
        value = SharedFiles(names)
        value = SharedFiles(names, runInterruptible(Dispatchers.IO) { pictureOf(context, share.files.first()) })
    }
    Row(
        modifier.fillMaxWidth().background(Vita.colors.lifted, Shapes.tile).semantics(mergeDescendants = true) { }.padding(12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val picture = files.picture
        if (picture != null) Image(picture.asImageBitmap(), null, Modifier.size(40.dp).clip(Shapes.mark), contentScale = ContentScale.Crop)
        else IconTile(if (share.files.isEmpty()) Icons.Paste else Icons.File, 40.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (share.text.isNotEmpty()) Text(share.text.take(Beginning), Vita.type.value, maxLines = 2)
            if (share.files.isNotEmpty()) {
                val more = share.files.size - files.names.size
                val names = files.names.joinToString()
                Text(
                    if (more > 0) pluralStringResource(R.plurals.app_share_more, more, names, more) else names,
                    if (share.text.isEmpty()) Vita.type.value else Vita.type.small, color = if (share.text.isEmpty()) Vita.colors.ink else Vita.colors.muted, maxLines = 2,
                )
            }
        }
    }
}

private fun Uri.plainName(): String = lastPathSegment?.substringAfterLast('/').orEmpty().ifBlank { toString() }

private fun nameOf(context: Context, file: Uri): String = runCatching {
    context.contentResolver.query(file, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
}.getOrNull()?.trim()?.ifEmpty { null } ?: file.plainName()

/** Null for what is no picture, or can't be read. Putting it into the message says why then. */
private fun pictureOf(context: Context, file: Uri): Bitmap? = runCatching {
    if (context.contentResolver.getType(file)?.startsWith("image/") == true) context.contentResolver.loadThumbnail(file, Size(160, 160), null) else null
}.getOrNull()
