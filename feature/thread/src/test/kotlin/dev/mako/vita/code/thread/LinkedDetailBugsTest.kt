package dev.mako.vita.code.thread

import org.junit.Assert.assertTrue
import org.junit.Test

internal fun ThreadStage.linkedItem(fields: String): PlayedLine {
    show(Script.shell(), Script.working().state())
    val line = PlayedLine(host.connection)
    over = { LinkedThreadSheet(LinkedTarget(host.environmentId, "remote", "far", "Remote", "Thread"), host.connection) {} }
    turn(500)
    val item = """{"id":"i","threadId":"far","runId":"r","ordinal":1,"status":"completed","updatedAt":"2026-06-20T00:00:00.000Z",$fields}"""
    line.tell(line.asked("peerLinks.subscribeThread").single(), json(
        """{"kind":"snapshot","snapshotSequence":1,"historyCursor":null,"hasMoreHistory":false,"turnItemsOmitLocalVisible":true,
           "projection":{"thread":{"id":"far","title":"Thread"},"messages":[],"turnItems":[],"visibleTurnItems":[
           {"position":1,"visibility":"local","sourceThreadId":"far","sourceItemId":"i","item":$item}]}}""",
    ))
    return line
}

class LinkedDetailBugsTest : GalleryScene() {
    @Test fun `expanded reasoning renders its paragraphs`() = with(stage()) {
        linkedItem(""""type":"reasoning","text":"**Checking**\n\nRead the **notes**."""")
        until { "Checking" in it }
        tap("Checking")
        assertTrue("${words()}", "Read the notes." in words())
    }
}
