package dev.mako.vita.protocol

import java.util.Collections

/** A map for as long as the app lives. Beyond [most] entries, what was used least recently goes. Safe from several threads. */
fun <K, V> lately(most: Int): MutableMap<K, V> = Collections.synchronizedMap(object : LinkedHashMap<K, V>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>) = size > most
})

fun <T : Any> latelySeen(most: Int): MutableSet<T> = Collections.newSetFromMap(lately<T, Boolean>(most))
