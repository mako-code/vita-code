package dev.mako.vita.code.update

import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.MdContainer
import dev.mako.vita.protocol.parseMarkdown
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Markdown itself is synchronous. Bound each call as well as the entire job. Only inert text is cached. */
internal suspend fun releaseNotes(body: String, budgetMs: Long = 250): List<String> = withContext(Dispatchers.Default) {
    withTimeoutOrNull(budgetMs) {
        val lines = mutableListOf<String>()
        try {
            for (line in body.take(4096).lineSequence()) {
                for (part in line.chunked(256)) {
                    currentCoroutineContext().ensureActive()
                    for (block in parseMarkdown(part)) {
                        if (lines.size == 64) return@withTimeoutOrNull lines
                        val marker = when {
                            block is MdBlock.Heading -> "# "
                            block.place.containers.any { it is MdContainer.Item && it.marker != null } -> "•  "
                            else -> ""
                        }
                        if (block.plainText.isNotBlank()) lines.add(marker + block.plainText)
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            lines
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
    }.orEmpty()
}
