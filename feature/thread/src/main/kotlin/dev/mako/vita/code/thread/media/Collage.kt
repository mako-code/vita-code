package dev.mako.vita.code.thread

import dev.mako.vita.code.ui.isFileName
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.MdMediaKind


private fun MdBlock.standsAlone(): MdBlock.Media? = (this as? MdBlock.Media)?.takeIf { it.kind == MdMediaKind.Image && it.link == null && it.place.containers.isEmpty() }

/** Joins neighbouring pictures of one answer into one line, so that they can stand beside each other. */
internal fun joinPictures(lines: List<Line>): List<Line> {
    if (lines.none { it is Line.Block && it.block.standsAlone() != null }) return lines
    val joined = ArrayList<Line>(lines.size)
    var at = 0
    while (at < lines.size) {
        val line = lines[at++]
        val picture = (line as? Line.Block)?.block?.standsAlone()
        if (picture == null) {
            joined += line
            continue
        }
        // Build a strip in one pass. Appending with + copies every earlier picture at each step.
        val strip = ArrayList<MdBlock.Media>()
        strip += picture
        while (at < lines.size) {
            val next = lines[at] as? Line.Block ?: break
            if (next.messageId != line.messageId) break
            strip += next.block.standsAlone() ?: break
            at++
        }
        val before = joined.lastOrNull() as? Line.Pictures
        if (before != null && before.messageId == line.messageId) joined[joined.lastIndex] = before.copy(blocks = before.blocks + strip)
        else joined += Line.Pictures(line.key, line.messageId, strip, line.sizes)
    }
    return joined
}

/** What the pictures are called, without names of files. */
internal val Line.Pictures.words: String get() = blocks.map { it.alt.trim() }.filter { it.isNotEmpty() && !isFileName(it) }.distinct().joinToString(" · ")
