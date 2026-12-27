package dev.mako.vita.code

import android.os.SystemClock
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Spare
import dev.mako.vita.code.review.file.FileReads
import dev.mako.vita.code.review.file.FolderModel
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FileReuseTest {
    @Test fun `touched files are reused briefly only in the same session and discarded on memory pressure`() {
        StandInMac().use { mac ->
            mac.answers["projects.readFile"] = { json("""{"relativePath":"Cart.kt","contents":"class Cart"}""") }
            withTestPhone {
                val host = join(mac)
                fun read(on: EnvironmentConnection = host) = FileReads.start(on, "/shop", "Cart.kt", graph.scope)
                val first = read()
                assertEquals("class Cart", wait { first.await() }.contents)
                assertSame(first, read())
                SystemClock.sleep(5_001)
                val after = read()
                assertNotSame("expire on elapsed time", first, after)
                wait { after.await() }
                val folder = FolderModel.of(host, "/shop")
                assertSame(folder, FolderModel.of(host, "/shop"))
                Spare.drop()
                val afterTrim = FolderModel.of(host, "/shop")
                assertNotSame(folder, afterTrim)
                val next = read()
                assertNotSame(after, next)
                wait { next.await() }
                val newHost = join(mac)
                assertNotSame(afterTrim, FolderModel.of(newHost, "/shop"))
                val replacement = read(newHost)
                assertNotSame("never carry a file into a fresh pairing", next, replacement)
                wait { replacement.await() }
                val ended = Job().also { it.cancel() }
                val cancelled = FileReads.start(newHost, "/shop", "other", CoroutineScope(ended))
                until("cancelled scope ends file read") { cancelled.isCompleted }
                assertTrue("orphaned prefetch", cancelled.isCancelled)
                assertEquals(4, mac.asked("projects.readFile").size)
            }
        }
    }
}
