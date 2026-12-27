package dev.mako.vita.code.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListPrefetchScope
import androidx.compose.foundation.lazy.LazyListPrefetchStrategy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.layout.NestedPrefetchScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable

/**
 * Home and conversation rows can change while Compose 1.13.1 has a paused precomposition
 * for the same key. Compose those rows on demand until measurement can safely take over
 * a pending composition. This leaves history loading and other lists' prefetch intact.
 */
@Suppress("DEPRECATION")
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rememberVisibleListState(): LazyListState = rememberLazyListState(prefetchStrategy = NothingAhead)

/** Prepares no row ahead. */
@Suppress("DEPRECATION")
@OptIn(ExperimentalFoundationApi::class)
private object NothingAhead : LazyListPrefetchStrategy {
    override fun LazyListPrefetchScope.onScroll(delta: Float, layoutInfo: LazyListLayoutInfo) = Unit
    override fun LazyListPrefetchScope.onVisibleItemsUpdated(layoutInfo: LazyListLayoutInfo) = Unit
    override fun NestedPrefetchScope.onNestedPrefetch(firstVisibleItemIndex: Int) = Unit
}
