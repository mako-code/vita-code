package dev.mako.vita.code.live.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewRefreshTest {
    @Test fun onlyOnceAfterAnObservedSuccess() {
        val refresh = PreviewRefresh()
        assertFalse(refresh.update(null, "old", true))
        assertFalse(refresh.update("one", "old", true))
        assertFalse(refresh.update("one", "one", false))
        assertTrue(refresh.update(null, "one", true))
        assertFalse(refresh.update(null, "one", true))
    }

    @Test fun failedStoppedOrUnrelatedTurnsNeverRefresh() {
        val refresh = PreviewRefresh()
        assertFalse(refresh.update("failed", "failed", false))
        assertFalse(refresh.update(null, "failed", false))
        assertFalse(refresh.update(null, "other", true))
        assertFalse(refresh.update("stopped", "stopped", false))
        assertFalse(refresh.update(null, "stopped", false))
    }
}
