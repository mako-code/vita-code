package dev.mako.vita.code.composer

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonObject

/** One scenario against a [StandInMac]. */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
internal abstract class StandInTest(private val smart: dev.mako.vita.code.data.Smart? = null, private val make: () -> StandInMac = ::StandInMac, private val look: String? = null) {
    protected lateinit var stage: Stage
    protected lateinit var mac: StandInMac
    protected lateinit var host: dev.mako.vita.code.data.EnvironmentConnection
    protected val folder: java.io.File = java.nio.file.Files.createTempDirectory("vita").toFile()

    /** What a test needs to make sense at all. It is asked before a computer and a window are made for it. */
    protected open fun wanted() = Unit

    @org.junit.Before fun begin() {
        wanted()
        mac = make()
        mac.thread("t", parts = "{${StandInMac.Finished}}")
        stage = Stage(smart, look)
        host = stage.connect(mac)
        stage.until("rights") { host.scopes.value != null }
    }

    @org.junit.After fun end() {
        if (::stage.isInitialized) {
            println("toasts ${stage.toasts}\nasked ${mac.calls.map { it.method }}")
            stage.end()
        }
        if (::mac.isInitialized) mac.close()
        folder.deleteRecursively()
    }

    protected fun draft(thread: String = "t") = stage.graph.drafts.open(dev.mako.vita.code.data.Drafts.thread(host.id, thread))

    protected fun attach(name: String, to: dev.mako.vita.code.data.Draft = draft(), bytes: ByteArray = name.toByteArray()) = stage.wait {
        importShared(stage.graph, to, host.id, listOf(android.net.Uri.fromFile(java.io.File(folder, name).also { it.writeBytes(bytes) })))
    }

    /** The next file stays on its way until this is counted down, however long a slow machine takes for what comes before. */
    protected fun holdUpload(): java.util.concurrent.CountDownLatch {
        val goes = java.util.concurrent.CountDownLatch(1)
        val offer = "attachments.createUploadUrl"
        mac.answers[offer] = { asked ->
            mac.answers.remove(offer)
            val name = asked["name"].str().orEmpty()
            mac.pages["/api/attachments/upload/held"] = { request ->
                goes.await(20, java.util.concurrent.TimeUnit.SECONDS)
                mac.uploadTries.incrementAndGet()
                mac.stored["held"] = StandInMac.Stored(name, request.body?.toByteArray() ?: ByteArray(0))
                mockwebserver3.MockResponse.Builder().code(200).body("{}").build()
            }
            json("""{"attachmentId":"held","relativeUrl":"/api/attachments/upload/held"}""")
        }
        return goes
    }

    protected fun state(file: dev.mako.vita.code.data.DraftFile) = stage.graph.uploads.states.value["${host.id}/${file.id}"]

    protected fun attachmentsOf(message: JsonObject) = message["attachments"].arr().orEmpty().mapNotNull { it.obj() }
}
