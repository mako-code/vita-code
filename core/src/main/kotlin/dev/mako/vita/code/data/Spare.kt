package dev.mako.vita.code.data

import android.util.LruCache
import dev.mako.vita.protocol.clearSearchCache
import java.util.concurrent.CopyOnWriteArrayList

/** What the app keeps only to be quick, and lets go when Android wants memory back. All of it can be made again. */
object Spare {
    private val all = CopyOnWriteArrayList<() -> Unit>()

    /** [drop] is called from the main thread, for as long as the app lives. */
    fun add(drop: () -> Unit) {
        all += drop
    }

    fun <C : LruCache<*, *>> of(cache: C): C = cache.also { add(it::evictAll) }

    private val chats = CopyOnWriteArrayList<Chats<*>>()

    internal fun forget(connection: EnvironmentConnection, threadId: String? = null) {
        chats.forEach { it.forget(connection.memory, threadId) }
    }

    /** A process-wide limit, but each pairing owns its entries. Never retain the connection or session. */
    class Chats<V : Any>(limit: Int, weight: (V) -> Int = { 1 }) {
        private data class Key(val owner: Any, val threadId: String)
        private val entries = of(object : LruCache<Key, V>(limit) {
            override fun sizeOf(key: Key, value: V) = weight(value).coerceIn(1, limit)
        })

        init { chats += this }

        operator fun get(session: ThreadSession): V? = synchronized(entries) {
            if (session.source.current()) entries[Key(session.connection.memory, session.threadId)] else null
        }

        operator fun set(session: ThreadSession, value: V?) {
            // A closing screen can finish building rows after the machine has removed the chat.
            synchronized(entries) {
                if (!session.source.current()) return
                val key = Key(session.connection.memory, session.threadId)
                if (value == null) entries.remove(key) else entries.put(key, value)
            }
        }

        internal fun forget(owner: Any, threadId: String?) {
            synchronized(entries) {
                if (threadId != null) entries.remove(Key(owner, threadId))
                else entries.snapshot().keys.filter { it.owner === owner }.forEach(entries::remove)
            }
        }
    }

    fun drop() {
        clearSearchCache()
        all.forEach { runCatching(it) }
    }

    /**
     * The static preview caches share at most one eighth of the process heap limit, up to 32 MiB.
     * Each gets its own share so a large diagram cannot flush the small icons on every thread.
     * Weight depends only on immutable data. An unusually large picture can still be displayed
     * without evicting every reusable picture behind it.
     */
    enum class Pictures(private val share: Int, private val count: Int) {
        Diagrams(16, 96), Video(10, 48), Icons(6, 160);

        internal fun bytes(heap: Long) = (minOf(heap / 8, 32L * 1024 * 1024) * share / 32).toInt().coerceAtLeast(1)

        fun <K : Any, V : Any> cache(weight: (K, V) -> Long): Cache<K, V> =
            Cache(bytes(Runtime.getRuntime().maxMemory()), count, weight)
    }

    class Cache<K : Any, V : Any> internal constructor(bytes: Int, count: Int, private val weight: (K, V) -> Long) {
        private val minimum = (bytes + count - 1) / count
        private val items = of(object : LruCache<K, V>(bytes) {
            override fun sizeOf(key: K, value: V) = maxOf(minimum, weight(key, value).toInt())
        })

        operator fun get(key: K): V? = items[key]

        fun put(key: K, value: V) {
            if (weight(key, value) <= items.maxSize()) items.put(key, value)
        }
    }
}
