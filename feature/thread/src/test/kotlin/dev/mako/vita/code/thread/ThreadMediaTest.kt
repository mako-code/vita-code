package dev.mako.vita.code.thread

import org.robolectric.annotation.Config
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.junit.runner.RunWith
import org.junit.Before
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import java.io.File
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.fileName
import android.app.Application
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.MdMediaKind
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.TimelineRow
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.parseMarkdown
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ThreadMediaTest {
    @Before fun language() = Language.start(RuntimeEnvironment.getApplication(), Prefs(File(RuntimeEnvironment.getApplication().filesDir, "prefs.json"), CoroutineScope(Dispatchers.Unconfined)))

    @Test
    fun `the time of a picture follows the phone's own clock and not the language`() {
        val at = java.time.LocalDate.now().atTime(15, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        fun clock(hours: Int) = android.provider.Settings.System.putString(RuntimeEnvironment.getApplication().contentResolver, android.provider.Settings.System.TIME_12_24, "$hours")
        clock(24)
        assertEquals("15:00", clockTime(at))
        clock(12)
        assertEquals("3:00 PM", clockTime(at).replace('\u202F', ' '))
    }

    @Test
    fun `pictures of an answer that follow each other become one line`() {
        fun block(id: String, at: Int, block: MdBlock) = Line.Block("$id#$at", id, block, at == 0, false, false)
        fun picture(name: String, link: String? = null) = MdBlock.Media("$name.png", name, MdMediaKind.Image, link)
        val words = parseMarkdown("Words").single()
        val lines = listOf(
            block("a", 0, words), block("a", 1, picture("Before")), block("a", 2, picture("shot-2.png")), block("a", 3, picture("After")), block("a", 4, words),
            block("a", 5, picture("linked", "https://x.test")), block("a", 6, MdBlock.Media("f.mp4", "", MdMediaKind.Video)), block("a", 7, picture("last")), block("b", 0, picture("other")),
        )
        val joined = joinPictures(lines)
        assertEquals(listOf("a#0", "a#1", "a#4", "a#5", "a#6", "a#7", "b#0"), joined.map { it.key })
        assertEquals(3, (joined[1] as Line.Pictures).blocks.size)
        assertEquals("Before · After", (joined[1] as Line.Pictures).words)
        assertTrue(joined[3] is Line.Block)
        assertEquals(1, (joined[5] as Line.Pictures).blocks.size)
        val plain = listOf<Line>(block("a", 0, words))
        assertTrue(joinPictures(plain) === plain)
        val strip = List(300) { block("b", it + 1, picture("sample-$it")) }
        val longer = joinPictures(joined + strip).last() as Line.Pictures
        assertEquals("b#0", longer.key)
        assertEquals(listOf(picture("other")) + strip.map { it.block }, longer.blocks)
        assertEquals(1, (joined.last() as Line.Pictures).blocks.size)
    }

    private fun target(url: String, kind: MdMediaKind = MdMediaKind.Image, workspace: String? = "/work/shop") = mediaTarget(MdBlock.Media(url, "", kind), "env", "t1", workspace)

    @Test
    fun `files of the machine are asked for by their thread`() {
        val relative = target("shots/a%20b.png:12")!!
        assertEquals("""{"_tag":"media-file","threadId":"t1","path":"/work/shop/shots/a b.png","hostOnly":true}""", relative.asset!!.resource.toString())
        assertEquals("a b.png", relative.name)
        val absolute = target("/tmp/film.mp4", MdMediaKind.Video)!!
        assertEquals("""{"_tag":"media-file","threadId":"t1","path":"/tmp/film.mp4"}""", absolute.asset!!.resource.toString())
        assertEquals("video/mp4", absolute.mimeType)
        assertNull(target("~/secret.png"))
        assertNull(target("a.png", workspace = null))
    }

    @Test
    fun `web and inline pictures need no asking`() {
        val web = target("https://x.test/p/one%20two.webp?s=1")!!
        assertNull(web.asset)
        assertEquals("one two.webp", web.name)
        assertEquals("image/webp", web.mimeType)
        val drawing = target("data:image/svg+xml,%3Csvg%20width='10%25'/>é")!!
        assertEquals("image/svg+xml", drawing.mimeType)
        assertEquals("<svg width='10%'/>é", String(Base64.getDecoder().decode(drawing.url!!.substringAfter(";base64,"))))
        assertEquals("data:image/svg+xml;base64,AAAA", plainSvg("data:image/svg+xml;base64,AAAA"))
        assertEquals("a%b", String(percentBytes("a%b")))
        assertEquals("hi", String(dataBytes("data:text/plain;base64,aGk=")!!))
    }

    private fun json(text: String) = Json.parseToJsonElement(text)

    @Test
    fun `a page names the picture that was tapped among its others`() {
        val one = """{"src":"https://x.test/1.png","name":" One "}"""
        val two = """{"src":"data:image/png;base64,AA","name":""}"""
        val read = readImages(json("""{"jsonrpc":"2.0","method":"t3/notifications/open-image","params":{"src":"data:image/png;base64,AA","name":"","images":[{"src":"javascript:x"},$one,$two],"index":2}}"""))!!
        assertEquals(listOf("One", "Image"), read.images.map { it.name })
        assertEquals(1, read.index)
        val alone = readImages(json("""{"jsonrpc":"2.0","method":"t3/notifications/open-image","params":{"src":"https://x.test/9.png","images":[$one],"index":0}}"""))!!
        assertEquals(1, alone.images.size)
        for (src in listOf("file:///etc/hosts", "content://x", "data:text/html,x", "blob:x", "")) {
            assertNull(src, readImages(json("""{"jsonrpc":"2.0","method":"t3/notifications/open-image","params":{"src":"$src"}}""")))
        }
        assertEquals(PageOverflow(x = false, y = true), readOverflow(json("""{"type":"vita-page-overflow","x":false,"y":true}""")))
        assertNull(readOverflow(json("""{"type":"vita-page-overflow","x":1}""")))
    }

    @Test
    fun `sound shapes follow loudness and stay flat in silence`() {
        fun samples(value: Int) = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).apply { repeat(4) { putShort((if (it % 2 == 0) value else -value).toShort()) } }.apply { flip() }
        val shape = SoundShape(4)
        shape.add(samples(1_000), 0f)
        shape.add(samples(16_000), 0.5f)
        shape.add(samples(4_000), 1f)
        val heights = shape.result()
        assertEquals(1f, heights[2], 0.001f)
        assertEquals(0.5f, heights[3], 0.001f)
        assertEquals(0f, heights[1], 0f)
        assertTrue(SoundShape(4).apply { add(samples(10), 0f) }.result().all { it == 0f })
    }

    @Test
    fun `names and sizes read well`() {
        assertEquals("PDF", fileTypeText("contract", "application/pdf"))
        assertEquals("ZIP", fileTypeText("a.b.zip", "application/zip"))
        assertEquals("File", fileTypeText("Makefile", ""))
        assertEquals("1:05", clock(65_400))
        assertEquals("1:00:00", clock(3_600_000))
        assertEquals("a_b", fileName("a/b"))
        assertEquals("file", fileName("..."))
        assertTrue(fileName("x".repeat(300) + ".pdf").let { it.length == 120 && it.endsWith(".pdf") })
    }

    private fun row(id: String, type: String, status: String) = TimelineRow(visibility = "visible", sourceThreadId = "t", sourceItemId = id, item = TurnItem(id = id, type = type, threadId = "t", ordinal = 0, status = status, updatedAt = 0))

    @Test
    fun `files are asked for again after each step that could change them`() {
        assertNull(workspaceMutation(ThreadState(rows = listOf(row("m", "assistant_message", "completed")))))
        val before = workspaceMutation(ThreadState(rows = listOf(row("a", "file_change", "completed"))))
        assertEquals(before, workspaceMutation(ThreadState(rows = listOf(row("a", "file_change", "completed"), row("b", "command_execution", "running")))))
        assertNotEquals(before, workspaceMutation(ThreadState(rows = listOf(row("a", "file_change", "completed"), row("b", "command_execution", "completed")))))
        val late = listOf(row("a", "command_execution", "running"), row("b", "file_change", "completed"))
        assertNotEquals(workspaceMutation(ThreadState(rows = late)), workspaceMutation(ThreadState(rows = listOf(late[0].copy(item = late[0].item.copy(status = "completed")), late[1]))))
        assertFalse(before.isNullOrEmpty())
    }
}
