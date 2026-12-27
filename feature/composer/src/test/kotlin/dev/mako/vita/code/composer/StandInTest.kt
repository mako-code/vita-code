package dev.mako.vita.code.composer

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.obj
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

    @org.junit.Before fun begin() {
        mac = make()
        mac.thread("t", parts = "{${StandInMac.Finished}}")
        stage = Stage(smart, look)
        host = stage.connect(mac)
        stage.until("rights") { host.scopes.value != null }
    }

    @org.junit.After fun end() {
        println("toasts ${stage.toasts}\nasked ${mac.calls.map { it.method }}")
        stage.end()
        mac.close()
        folder.deleteRecursively()
    }

    protected fun draft(thread: String = "t") = stage.graph.drafts.open(dev.mako.vita.code.data.Drafts.thread(host.id, thread))

    protected fun attach(name: String, to: dev.mako.vita.code.data.Draft = draft(), bytes: ByteArray = name.toByteArray()) = stage.wait {
        importShared(stage.graph, to, host.id, listOf(android.net.Uri.fromFile(java.io.File(folder, name).also { it.writeBytes(bytes) })))
    }

    protected fun state(file: dev.mako.vita.code.data.DraftFile) = stage.graph.uploads.states.value["${host.id}/${file.id}"]

    protected fun attachmentsOf(message: JsonObject) = message["attachments"].arr().orEmpty().mapNotNull { it.obj() }
}
