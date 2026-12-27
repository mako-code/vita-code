package dev.mako.vita.code.thread

import dev.mako.vita.code.data.DraftFile
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.OutgoingMessage
import dev.mako.vita.protocol.Attachment
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SentCopiesTest : GalleryScene() {
    private val file = DraftFile(
        id = "phone", name = "frame.png", mimeType = "image/png", sizeBytes = 4,
        file = "frame", image = true, uploadedTo = "other", uploadedId = "shared",
    )
    private val image = Attachment("image", "shared", file.name, file.mimeType, file.sizeBytes)

    @Test fun `a sent file cannot use an unrelated draft with an identical attachment id`() = with(stage()) {
        show(shells(), checkout().state())
        graph.drafts.files.of(file).writeText("data")
        graph.drafts.open(Drafts.thread("other", "t")).adopt(listOf(file))
        val copies = SentCopies(host)
        assertNull(copies.of(image))
        assertNull(copies.of(image.copy(id = "phone")))
    }

    @Test fun `matching the name and size alone cannot identify a file from a different message`() = with(stage()) {
        show(shells(), checkout().state())
        val local = graph.drafts.files.of(file).also { it.writeText("data") }
        val message = OutgoingMessage(messageId = "my-message", text = "Screenshot", files = listOf(file.copy(uploadedTo = host.environmentId)))
        runBlocking { graph.outbox.send(host.environmentId, host.threadId, message, held = true) }
        val copies = SentCopies(host)
        assertEquals(local, copies.of(image.copy(id = file.id)))
        assertEquals(local, copies.of(image))
        val another = image.copy(id = "unrelated")
        assertNull(copies.of(another))
        assertNull(copies.of(another, "other-message", 0))
        assertNull(copies.of(another, message.messageId, 1))
        assertEquals(local, copies.of(another, message.messageId, 0))
        assertNull(copies.of(image, "other-message", 0))
    }
}
