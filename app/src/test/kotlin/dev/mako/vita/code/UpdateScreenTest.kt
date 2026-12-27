package dev.mako.vita.code

import android.graphics.Bitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.settings.AppUpdateMode
import dev.mako.vita.code.settings.AppUpdateState
import dev.mako.vita.code.settings.R
import dev.mako.vita.code.settings.UpdateMode
import dev.mako.vita.code.settings.UpdateProblem
import dev.mako.vita.code.settings.UpdateStage
import dev.mako.vita.code.update.GitHub
import dev.mako.vita.code.update.Updater
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers

/** Debug installations normally replace Updates with About. Exercise the release page inside its real dock. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UpdateScreenTest {
    @Test
    fun `Updates owns the dock and leaves the final note in reach even with large text`() = workday().use { mac ->
        val app = RuntimeEnvironment.getApplication() as VitaApp
        app.graph.prefs[AppUpdateMode] = UpdateMode.Off
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(code = 404))
            val github = GitHub(OkHttpClient.Builder().addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().url(server.url("/latest")).build())
            }.build())
            val updates = Updater(app, github)
            ReflectionHelpers.setField(app, "updates", updates)
            withTestPhone {
                join(mac)
                until("home with a navigation dock") { on("Home") && hears("New thread") }
                follow("vitacode://settings/updates")
                val check = word(R.string.vita_check)
                until("check action") { stops().any { it.clicks && it.says() == check } }
                turn(600)
                shot("updates-on-phone")
                val button = stops().single { it.clicks && it.says() == check }
                assertFalse("a second bar would intercept the tap", hears("New thread"))
                Hand(this).tap(button.boundsInRoot.center)
                until("unavailable feed") { updates.state.value.problem == UpdateProblem.Missing && sees(word(R.string.vita_missing)) }
                until("manual download for private releases") { stops().any { it.clicks && it.says().contains(word(R.string.vita_releases)) } }
                assertFalse(sees(word(R.string.settings_update_none)))
                assertTrue(server.requestCount == 1)
                fold("w320dp-h480dp-xhdpi")
                text(2f)
                val unavailable = updates.state.value
                checkStages(updates)
                updates.state.value = unavailable
                back()
                until("returned home") { on("Home") }
                text()
                fold("w411dp-h891dp-420dpi")
                checkSettingsList()
            }
        }
    }

    private fun Phone.checkSettingsList() {
        go("Settings")
        val title = word(R.string.vita_updates)
        until("settings rows") { on("Settings") && hears("Computers") }
        fun list() = stops().first { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null }
        fun dock() = checkNotNull(capsuleTop()) { "the Settings dock is missing" }
        fun checkClearance(stage: String) {
            val bottom = list().boundsInRoot.bottom
            val top = dock()
            assertTrue("$stage list ends at $bottom below the dock at $top", bottom <= top)
        }
        checkClearance("initial")
        shot("settings-list-default")
        fold("w320dp-h480dp-xhdpi")
        text(2f)
        checkClearance("large text")
        val scrolled = list().config[SemanticsActions.ScrollBy].action!!.invoke(0f, 20_000f)
        assertTrue(scrolled)
        until("updates above the dock") { stops().any { it.clicks && it.says() == title && it.boundsInRoot.height > 0 && it.boundsInRoot.bottom <= dock() } }
        turn(850)
        shot("settings-list-short")
        Hand(this).tap(stops().first { it.clicks && it.says() == title }.boundsInRoot.center)
        until("the tap opens the actual updater") { sees(word(R.string.vita_check)) }
        back(550)
        checkClearance("after returning")
        assertTrue(list().config[SemanticsActions.ScrollBy].action!!.invoke(0f, -20_000f))
        turn(250)
        type("updates")
        turn(300)
        until("updates in search") { stops().any { it.clicks && it.says() == title } }
        checkClearance("search results")
        shot("settings-list-search")
    }

    private fun Phone.checkStages(updates: Updater) {
        val next = AppUpdateState("1.0.0", "1.1.0", 10_000, notes = List(12) { "Release note $it" })
        val stages = mapOf(
            UpdateStage.Idle to R.string.settings_download,
            UpdateStage.Checking to R.string.settings_checking,
            UpdateStage.Downloading to R.string.settings_update_downloading,
            UpdateStage.Ready to R.string.vita_install,
            UpdateStage.Permission to R.string.settings_open_settings,
            UpdateStage.Installing to R.string.settings_update_installing,
        )
        for ((stage, label) in stages) {
            updates.state.value = next.copy(stage = stage, size = if (stage == UpdateStage.Downloading) 0 else next.size)
            val title = word(label)
            until("expected action $title") { stops().any { it.says() == title } }
            turn(280)
            val button = stops().single { it.says() == title && it.config.getOrNull(SemanticsActions.OnClick) != null }
            assertFalse("only the update action belongs at the bottom", hears("New thread"))
            assertTrue("$title is clipped", button.boundsInRoot.height >= 48 * activity.resources.displayMetrics.density)
            assertTrue("$title is below the screen", button.boundsInRoot.bottom <= activity.window.decorView.height)
            val list = stops().first { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null }
            assertTrue(list.config[SemanticsActions.ScrollBy].action!!.invoke(0f, 20_000f))
            until("final note above $title") {
                stops().any { it.says() == next.notes.last() && it.boundsInRoot.bottom <= button.boundsInRoot.top }
            }
            if (stage == UpdateStage.Idle) {
                // A jump can leave a moving card over the notes even when semantics have scrolled.
                val note = stops().single { it.says() == next.notes[next.notes.lastIndex - 1] }.boundsInRoot
                fun visibleNote() = Bitmap.createBitmap(seen(), note.left.toInt(), note.top.toInt(),
                    note.width.toInt(), note.height.toInt())
                val immediately = visibleNote()
                turn(32)
                val moving = visibleNote()
                turn(480)
                val settled = visibleNote()
                assertTrue("the version card must not cross a release note",
                    immediately.sameAs(settled) && moving.sameAs(settled))
            }
            shot("updates-large-$stage")
        }
    }
}
