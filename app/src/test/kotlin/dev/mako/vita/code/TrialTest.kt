package dev.mako.vita.code

import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.trial.Trial
import dev.mako.vita.code.trial.TrialActivity
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.code.ui.play.care.CarePrefs
import dev.mako.vita.code.ui.play.grow.SeenForms
import dev.mako.vita.code.ui.play.grow.of
import dev.mako.vita.protocol.play.Growth
import java.io.File
import java.security.Security
import java.time.Duration
import java.time.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer

/** The addresses of the trial build show what they say, and touch nothing that this phone has kept. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-night-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TrialTest {
    private val app = RuntimeEnvironment.getApplication() as VitaApp
    private var controller: ActivityController<TrialActivity>? = null
    private val activity: TrialActivity get() = controller!!.get()
    private val graph: Graph get() = activity.graph!!

    private fun views(view: View): List<View> = listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { views(view.getChildAt(it)) } else emptyList()
    private fun roots() = views(activity.window.decorView).filterIsInstance<RootForTest>()
    private fun nodes(): List<SemanticsNode> = roots().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }
    private fun words() = nodes().flatMap { node -> (node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()).map { it.replace('\u00a0', ' ') } }

    private fun until(what: String, ms: Long = 40_000, ready: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ready()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Never happened: $what\nOn screen: ${words()}")
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            roots().forEach { it.measureAndLayoutForTest() }
            Thread.sleep(4)
        }
    }

    private fun shot(name: String) {
        val folder = System.getenv("VITA_PICTURES")?.let(::File) ?: return
        val root = activity.window.decorView
        val picture = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(picture))
        File(folder.apply { mkdirs() }, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun open(address: String) {
        Security.addProvider(PhoneKeys)
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, TrialActivity::class.java))
        controller = Robolectric.buildActivity(TrialActivity::class.java, Intent(Intent.ACTION_VIEW, Uri.parse(address))).setup()
    }

    /** A pet always waits for the next picture. Unless that comes, Compose waits for it all through the next test. */
    @After fun close() {
        controller?.pause()?.stop()?.destroy()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
    }

    @Test
    fun `an address says which pet, and a wrong one shows none`() {
        fun of(address: String) = Trial.of(Uri.parse(address))
        of("vitatrial://room?pet=nook&level=25&short")!!.run { assertTrue(room && short); assertEquals(Pet.Nook, pet); assertEquals(25, level); assertNull(find) }
        of("vitatrial://chat")!!.run { assertFalse(room || short); assertEquals(10, level) }
        assertEquals("seaglass", of("vitatrial://chat?find")!!.find!!.key)
        for (wrong in listOf("vitatrial://home", "vitatrial://room?pet=dragon", "vitatrial://room?level=51", "vitatrial://room?level=x", "vitatrial://chat?find=gold")) assertNull(wrong, of(wrong))
    }

    @Test
    fun `in a chat the pet comes home with its find, grows, and tells its level`() {
        open("vitatrial://chat?pet=soot&level=10&find")
        until("it has come home") { graph.prefs[CarePrefs.walked] == LocalDate.now().toEpochDay() }
        until("it grows") { graph.prefs[CarePrefs.forms]["soot"] == 1 }
        until("it tells of it") { graph.prefs[CarePrefs.told]["soot"] == 10 }
        until("in words") { words().any { "Level 10" in it } }
        shot("trial-chat")
    }

    @Test
    fun `in its room one stroke brings the level, and nothing of it is kept by the app itself`() {
        open("vitatrial://room?pet=soot&level=10&short")
        until("its room") { words().any { "Soot · Level 9" in it } }
        val pet = nodes().first { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Tap" }
        pet.config[SemanticsActions.CustomActions].single { it.label == "Pet" }.action()
        until("the level") { words().any { "Soot · Level 10" in it } }
        until("its new form") { graph.prefs[SeenForms]["soot"] == 1 }
        shot("trial-room")
        assertEquals(10, graph.growth.growth.value.of(Pet.Soot).level)
        assertNull(app.graph.prefs[PlayPrefs.pet])
        assertEquals(Growth(), app.graph.growth.growth.value)
        assertFalse(File(app.filesDir, "growth.json").exists())
    }
}
