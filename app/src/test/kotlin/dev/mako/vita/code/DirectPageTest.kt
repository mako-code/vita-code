package dev.mako.vita.code

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.SavedRoute
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers

/** The computer's own page says how it is connected, and offers the direct way where Android keeps it shut. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
class DirectPageTest {
    @Test
    fun `one calm line offers the direct way while another one works`() = workday().use { mac ->
        with(Phone()) {
            join(mac, SavedRoute.paired("http://192.0.2.1.lan:3773/".toHttpUrl(), Credential.Bearer("stand-in")))
            go("Settings"); tap("Computers"); turn(400)
            tap(StandInMac.Label)
            until("how it is connected") { sees("Connected to this device itself") }
            assertFalse("Android asks for nothing yet", sees("Allow nearby devices for a direct connection."))
            back()
            // As from Android 17 on, which the test phone is not.
            ReflectionHelpers.setField(graph.environments.localNetwork, "guarded", true)
            tap(StandInMac.Label)
            until("the offer") { sees("Allow nearby devices for a direct connection.") }
            assertTrue(sees("Connected to this device itself"))
            assertFalse("no trouble is shown", words().any { "keeps this app" in it || "out of reach" in it })
            shot("direct-offer")
            end()
        }
    }
}
