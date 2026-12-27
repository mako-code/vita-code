package dev.mako.vita.code.thread

import android.app.Application
import dev.mako.vita.code.data.ThreadPhase
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Reading along in a thread of a computer this phone is not paired with. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LinkedSheetTest {
    private fun ThreadStage.subscription(line: PlayedLine): PlayedLine.Asked {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
        while (line.asked("peerLinks.subscribeThread").isEmpty()) {
            check(System.nanoTime() < deadline) { "No subscription on ${words()}" }
            turn(16)
        }
        return line.asked("peerLinks.subscribeThread").single()
    }

    private val time = "2026-06-20T00:00:00.000Z"

    private fun said(sequence: Int, many: Int) = json(
        """{"kind":"snapshot","snapshotSequence":$sequence,"historyCursor":null,"hasMoreHistory":false,"turnItemsOmitLocalVisible":true,
           "projection":{"thread":{"id":"far","title":"Far away"},"messages":[],"turnItems":[],"visibleTurnItems":[${(1..many).joinToString { at ->
            """{"position":$at,"visibility":"local","sourceThreadId":"far","sourceItemId":"i$at","item":{"id":"i$at","type":"assistant_message","threadId":"far","runId":"r","ordinal":$at,"status":"completed","updatedAt":"$time","messageId":"m$at","text":"Said $at","streaming":false}}"""
        }}]}}""",
    )

    @Test
    fun `a linked preview closes on unpair and a new connection starts without its words`() {
        val stage = ThreadStage()
        val target = LinkedTarget("via", "far-mac", "far", "Attic Mac", "Far away")
        var closed = false
        fun open(): PlayedLine {
            stage.begin(Script.shell(), Script.working().state(), ThreadPhase.Live, computerId = target.viaEnvironmentId)
            val host = stage.host.connection
            val line = PlayedLine(host)
            stage.over = { LinkedThreadSheet(target, host) { closed = true } }
            return line
        }
        try {
            val first = open()
            first.tell(stage.subscription(first), said(1, 1))
            assertTrue(stage.sees("Said 1"))
            runBlocking { stage.graph.environments.remove(target.viaEnvironmentId) }
            stage.turn(500)
            assertTrue("the old preview must close", closed)
            stage.over = null
            stage.turn(100)
            val second = open()
            val stream = stage.subscription(second)
            assertTrue("nothing from the first pairing", stage.words().none { it == "Said 1" })
            second.tell(stream, said(1, 2))
            assertTrue(stage.sees("Said 2"))
        } finally {
            stage.end()
        }
    }

    @Test
    fun `whoever is at the end sees what comes next, and whoever reads further up is left alone`() {
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script.working().state())
            val line = PlayedLine(stage.host.connection)
            stage.over = { LinkedThreadSheet(LinkedTarget(stage.host.environmentId, "far-mac", "far", "Attic Mac", "Far away"), stage.host.connection) { } }
            val stream = stage.subscription(line)
            line.tell(stream, said(1, 40))
            assertTrue(stage.sees("Said 40"))
            for (many in listOf(41, 42, 60)) {
                line.tell(stream, said(many, many))
                stage.turn(600)
                assertTrue("what was said last is in sight: ${stage.words()}", stage.places("Said $many").isNotEmpty())
            }
            stage.scroll(900f)
            val read = stage.words().filter { it.startsWith("Said ") }.let { it[it.size / 2] }
            val place = stage.places(read).single()
            assertTrue("further up: $read", read != "Said 60" && stage.places("Said 60").isEmpty())
            line.tell(stream, said(61, 61))
            stage.turn(600)
            assertEquals("nothing moves for a reader elsewhere", place, stage.places(read).singleOrNull())
        } finally {
            stage.end()
        }
    }
}
