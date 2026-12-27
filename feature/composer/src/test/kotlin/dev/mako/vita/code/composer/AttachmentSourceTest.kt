package dev.mako.vita.code.composer

import dev.mako.vita.code.data.DraftFile
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.testing.StandInMac
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

internal class AttachmentSourceTest : StandInTest() {
    @Test fun `pasting the same server id from two computers keeps each local copy with its own computer`() = with(stage) {
        val storage = graph.drafts.files
        val foreign = DraftFile(
            id = "other-draft", name = "report.txt", mimeType = "text/plain", sizeBytes = 7,
            file = "other", uploadedId = "report", uploadedTo = "elsewhere",
        )
        storage.of(foreign).writeText("private")
        graph.drafts.open(Drafts.thread("elsewhere", "t")).adopt(listOf(foreign))
        mac.stored["report"] = StandInMac.Stored("report.txt", "correct".toByteArray())
        val copy = Attacher(graph, draft(), { host.id }) {}
        fun paste(computer: String, id: String) = storage.of(wait {
            copy.copyFrom(computer, id, foreign.name, foreign.mimeType, false)
        }).readText()

        assertEquals("correct", paste(host.id, "report"))
        assertEquals("private", paste("elsewhere", "other-draft"))
        assertEquals("private", paste("elsewhere", "report"))
    }
}

internal class AttachmentLimitTest : StandInTest(make = {
    StandInMac("""{"attachmentUploads":true,"fileAttachments":{"maxUploadBytes":8}}""")
}) {
    @Test fun `copying a remote attachment observes the upload limit and cleans failed copies`() = with(stage) {
        mac.stored["oversized"] = StandInMac.Stored("example.txt", "too many bytes".toByteArray())
        mac.stored["fits"] = StandInMac.Stored("example.txt", "accepted".toByteArray())
        val copy = Attacher(graph, draft(), { host.id }) {}
        val storage = graph.drafts.files
        val directory = storage.create("txt").parentFile!!
        val before = directory.listFiles()!!.toSet()
        assertEquals(8L, host.fileLimit()?.bytes)
        val problem = wait {
            runCatching { copy.copyFrom(host.id, "oversized", "example.txt", "text/plain", false) }.exceptionOrNull()
        }
        assertTrue("oversize attachment was accepted", problem is AttachException)
        assertEquals(before, directory.listFiles()!!.toSet())
        val accepted = wait { copy.copyFrom(host.id, "fits", "example.txt", "text/plain", false) }
        assertEquals("accepted", storage.of(accepted).readText())
    }
}
