package dev.mako.vita.code.review

import dev.mako.vita.code.review.file.anchorOf
import dev.mako.vita.code.review.file.headingAnchors
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.parseMarkdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class HeadingAnchorsTest {
    @Test
    fun `section links find their headings, and unknown ones find none`() {
        val blocks = parseMarkdown("# Shop\n\n[Setup](#setup)\n\n## Setup\n\nFirst.\n\n## What\u2019s `new`, really?\n\n## Setup\n\n## \u00dcber uns\n")
        val anchors = headingAnchors(blocks)
        fun at(link: String) = anchors[anchorOf(link)]?.let { (blocks[it] as MdBlock.Heading).plainText }
        assertEquals("Setup", at("#setup"))
        assertEquals("Setup", at("#Setup"))
        assertEquals("the second of the same name", blocks.indexOfLast { it is MdBlock.Heading && it.plainText == "Setup" }, anchors[anchorOf("#setup-1")])
        assertEquals("What\u2019s new, really?", at("#whats-new-really"))
        assertEquals("\u00dcber uns", at("#%C3%BCber-uns"))
        assertFalse(anchorOf("#nowhere") in anchors)
        assertFalse("a broken escape is no reason to fail", anchorOf("#100%") in anchors)
    }
}
