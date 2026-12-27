package dev.mako.vita.code.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.dropWhile

/**
 * What differs from [known], which is what is saved already, and everything after that. For whoever saves: `drop(1)`
 * takes a change that comes before it listens for the beginning, and that change is never written.
 */
fun <T> Flow<T>.since(known: T): Flow<T> = dropWhile { it == known }
