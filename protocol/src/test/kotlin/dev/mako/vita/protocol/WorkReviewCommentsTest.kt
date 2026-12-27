package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

class WorkReviewCommentsTest {
    @Test
    fun `reads the block older clients wrote`() {
        val split = splitReviewComments(
            "Please fix\n\n<review_comment sectionId=\"s\" sectionTitle=\"Turn 2\" filePath=\"src/a &amp; b.ts\" rangeLabel=\"L3\">\nToo &lt;long&gt;\n```diff\n+const a = 1\n```\n</review_comment>\n\nThanks", null,
        )
        assertEquals("Please fix\n\n\n\nThanks", split.text)
        val one = split.comments.single()
        assertEquals("src/a & b.ts", one["filePath"].str())
        assertEquals("L3", one["rangeLabel"].str())
        assertEquals("+const a = 1", one["diff"].str())
    }

    @Test
    fun `leaves an open block alone`() {
        val text = "<review_comment filePath=\"a\">\nnever closed"
        assertEquals(text, splitReviewComments(text, null).text)
    }
}
