package dev.mako.vita.code.review

import dev.mako.vita.code.review.pull.GuideModel
import dev.mako.vita.protocol.review.GuideResult
import dev.mako.vita.protocol.review.GuideStop
import dev.mako.vita.protocol.review.ReviewGuide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PullGuideBugsTest {
    @Test
    fun `a tour can start only when there is a first stop`() {
        val answer = Answer<GuideResult>()
        val model = GuideModel(true, answer, true, false, null) {}
        val empty = ReviewGuide("head", 0)
        answer.value = GuideResult(empty)
        assertNull(model.guide)
        val ready = empty.copy(stops = listOf(GuideStop("Changes")))
        answer.value = GuideResult(ready)
        assertEquals(ready, model.guide)
    }
}
