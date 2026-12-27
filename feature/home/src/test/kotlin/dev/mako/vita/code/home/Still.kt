package dev.mako.vita.code.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/** The page as [state] says it, with nothing on its way. */
@Composable
internal fun HomeList(parts: HomeParts, state: HomeState, list: LazyListState, padding: PaddingValues) = HomeList(parts, HomePage.of(state), remember { Flights() }, list, padding)
