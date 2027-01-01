package dev.mako.vita.code.review

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The pages of a conversation that somebody asked for beyond what comes with it, in the order they were read. */
@Stable
internal class MorePages<T> {
    var pages by mutableStateOf<List<List<T>>>(emptyList())
        private set

    /** After a failed refresh the old pages remain readable, but can't be quoted as current. */
    var current by mutableStateOf(false)
        private set

    fun findCurrent(matches: (T) -> Boolean): T? = if (current) pages.firstNotNullOfOrNull { it.find(matches) } else null

    /** Where to read on, or null at the end. */
    var cursor by mutableStateOf<String?>(null)
        private set
    private val turn = Mutex()

    /** Reads one more page. [read] answers with it and with where it goes on. */
    suspend fun more(read: suspend (String) -> Pair<List<T>, String?>) = turn.withLock {
        val (page, next) = read(cursor ?: return@withLock)
        pages = pages.plusElement(page)
        cursor = next
    }

    /** Follow a quote into older replies. Stop at a repeated cursor or after eight automatic
     * fetches. The normal load-more control stays available if the discussion goes on. */
    suspend fun seek(read: suspend (String) -> Pair<List<T>, String?>, matches: (T) -> Boolean) {
        val seen = HashSet<String>()
        while (current && findCurrent(matches) == null && seen.size < 8) {
            val next = cursor ?: break
            if (!seen.add(next)) break
            more(read)
        }
    }

    /**
     * The conversation was read again and goes on at [first]. As many pages as there were are read again too, since somebody may
     * have changed what they say. They stay as they are until all of them are there.
     */
    suspend fun renew(first: String?, read: suspend (String) -> Pair<List<T>, String?>) = turn.withLock {
        current = false
        val fresh = ArrayList<List<T>>()
        var at = first
        while (fresh.size < pages.size) {
            val (page, next) = read(at ?: break)
            fresh.add(page)
            at = next
        }
        pages = fresh
        cursor = at
        current = true
    }
}
