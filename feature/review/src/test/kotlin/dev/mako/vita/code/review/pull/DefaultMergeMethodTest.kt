package dev.mako.vita.code.review.pull

import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.obj
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DefaultMergeMethodTest {
    private val settings = WireJson.parseToJsonElement(
        """{"pullRequestMergeMethod":"rebase","projectSettingsOverrides":{"own":{"pullRequestMergeMethod":"squash"},"last":{"pullRequestMergeMethod":null},"other":{"defaultAutoPull":true}}}""",
    ).obj()!!

    @Test
    fun `a project's own method comes first, and its null means the one used last`() {
        assertEquals("squash", defaultMergeMethod(settings, "own"))
        assertNull(defaultMergeMethod(settings, "last"))
        assertEquals("rebase", defaultMergeMethod(settings, "other"))
        assertEquals("rebase", defaultMergeMethod(settings, null))
    }
}
