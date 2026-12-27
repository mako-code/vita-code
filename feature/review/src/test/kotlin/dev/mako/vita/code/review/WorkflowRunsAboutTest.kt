package dev.mako.vita.code.review

import dev.mako.vita.code.review.pull.runsAbout
import dev.mako.vita.protocol.WireJson
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class WorkflowRunsAboutTest {
    private fun answer(run: String) = WireJson.parseToJsonElement("""{"runs":[{"runId":"$run","workflow":"w","version":1,"title":"T","status":"waiting","detail":null,"parentRunId":null,"startedAt":"2026-12-01T00:00:00Z","updatedAt":"2026-12-01T00:00:00Z","endedAt":null}],"questions":[]}""")

    @Test
    fun `a failed refresh is different from a successful empty result`() = runBlocking {
        assertEquals(listOf("a"), runsAbout { answer("a") }?.map { it.run.runId })
        assertEquals(0, runsAbout { WireJson.parseToJsonElement("""{"runs":[],"questions":[]}""") }?.size)
        assertEquals(null, runsAbout { throw IOException("gone") })
        assertEquals(null, runsAbout { WireJson.parseToJsonElement("""{"runs":false}""") })
    }
}
