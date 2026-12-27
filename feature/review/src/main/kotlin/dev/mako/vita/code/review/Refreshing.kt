package dev.mako.vita.code.review

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.mako.vita.code.ui.strand.PullRefresh

/** Pulling a list down past its top reads it again. */
@Composable
fun Refreshing(active: Boolean, onRefresh: () -> Unit, modifier: Modifier = Modifier, wave: Boolean = false, content: @Composable () -> Unit) =
    PullRefresh(active, say(R.string.review_refresh), onRefresh, modifier.fillMaxSize(), wave = wave, content = content)
