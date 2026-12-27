package dev.mako.vita.code.thread

import dev.mako.vita.code.ui.isFileName
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.MdMediaKind


private fun MdBlock.standsAlone(): MdBlock.Media? = (this as? MdBlock.Media)?.takeIf { it.kind == MdMediaKind.Image && it.link == null && it.place.containers.isEmpty() }

/** Joins neighbouring pictures of one answer into one line, so that they can stand beside each other. */
internal fun joinPictures(lines: List<Line>): List<Line> {
    if (lines.none { it is Line.Block && it.block.standsAlone() != null }) return lines
    val joined = ArrayList<Line>(lines.size)
    for (line in lines) {
        val picture = (line as? Line.Block)?.block?.standsAlone()
        if (picture == null) {
            joined += line
            continue
        }
        val before = joined.lastOrNull() as? Line.Pictures
        if (before != null && before.messageId == line.messageId) joined[joined.lastIndex] = before.copy(blocks = before.blocks + picture)
        else joined += Line.Pictures(line.key, line.messageId, listOf(picture), line.sizes)
    }
    return joined
}

/** What the pictures are called, without names of files. */
internal val Line.Pictures.words: String get() = blocks.map { it.alt.trim() }.filter { it.isNotEmpty() && !isFileName(it) }.distinct().joinToString(" · ")
