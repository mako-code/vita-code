package dev.mako.vita.code.composer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.mako.vita.code.data.DraftFile
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.theme.Vita

/** Pictures that are still only on this phone, one swipe apart. */
@Composable
internal fun LocalGallery(images: List<DraftFile>, start: Int, close: () -> Unit) {
    val graph = LocalGraph.current
    val pager = rememberPagerState(start) { images.size }
    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        HorizontalPager(pager, Modifier.fillMaxWidth().aspectRatio(0.8f), key = { images[it].id }) { index ->
            Box(Modifier.fillMaxSize().padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                AsyncImage(graph.drafts.files.of(images[index]), images[index].name, Modifier.clip(Shapes.image), contentScale = ContentScale.Fit)
            }
        }
        val shown = images.getOrNull(pager.currentPage) ?: return@Column close()
        Text(shown.name, Vita.type.label, Modifier.padding(top = 12.dp, start = 24.dp, end = 24.dp), maxLines = 1)
        Text(if (images.size > 1) stringResource(R.string.composer_of, formatBytes(shown.sizeBytes), pager.currentPage + 1, images.size) else formatBytes(shown.sizeBytes), Vita.type.small, color = Vita.colors.muted)
    }
}
