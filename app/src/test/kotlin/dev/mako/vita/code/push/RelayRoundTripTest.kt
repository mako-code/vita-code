package dev.mako.vita.code.push

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import com.google.firebase.messaging.RemoteMessage
import dev.mako.vita.code.asking
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.data.Alertness
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.withTestPhone
import dev.mako.vita.protocol.WireJson
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The Android app and Node relay use real HTTP. The computer and Firebase are test doubles. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RelayRoundTripTest {
    @Test fun `a sealed webhook wakes the correct sleeping phone without sharing the prompt`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        withTestPhone {
            mac.asking("a", null)
            shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            graph.prefs[AlertPrefs.alerts] = true
            graph.prefs[AlertPrefs.push] = true
            graph.prefs[AlertPrefs.ongoing] = false
            app.watch.asleepMs = 100
            val host = joinPrivately(mac)
            assertNull(wait { app.push.use(Address, "test-password") })
            until("Firebase is asked") { app.push.book.value.named != null }
            app.push.registered("cH3kZs8wQ0aB1cD2eF3gH4")
            until("the webhook is active") { events.told("thread.needs_input") != null && app.push.book.value.reaching(System.currentTimeMillis()).isNotEmpty() }
            val lease = events.leases.first { it.news == "thread.needs_input" }
            leave()
            until("the phone sleeps") { graph.environments.alertness == Alertness.Asleep && !host.shell.value.live }
            val prompt = "Check the orchard inventory?"
            mac.asking("a", "q1", mapOf("q1" to prompt))
            val notices = app.getSystemService(NotificationManager::class.java)
            fun question() = notices.activeNotifications.firstOrNull { it.tag == "${mac.id}/a" }
                ?.notification?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            assertNull(question())
            val message = wait { deliver(lease, prompt) }
            val word = app.push.book.value.computers.getValue(mac.id).word
            assertEquals(setOf("fid", "data", "android"), message.keys)
            assertEquals("HIGH", message.getValue("android").jsonObject.getValue("priority").jsonPrimitive.content)
            assertEquals(mapOf("look" to word), message.getValue("data").jsonObject.mapValues { it.value.jsonPrimitive.content })
            assertFalse(message.toString().contains("thread-9"))
            assertFalse(message.toString().contains(prompt))
            val incoming = RemoteMessage.Builder("test").setData(message.getValue("data").jsonObject.mapValues { it.value.jsonPrimitive.content }).build()
            val service = Robolectric.buildService(PushMessages::class.java).create()
            try {
                wait { service.get().onMessageReceived(incoming) }
                assertTrue("the receiver scheduled a refresh", app.push.newsSince(mac.id) != null)
                wait { app.push.look { app.watch.finishTelling() } }
            } finally {
                service.destroy()
            }
            until("the question was read from the computer") { question()?.endsWith(prompt) == true }
            until("the temporary connection closes") { graph.environments.alertness == Alertness.Asleep && !host.shell.value.live }
        }
    }

    private fun deliver(lease: StandInEvents.Lease, prompt: String): JsonObject {
        val body = """{"name":"thread.needs_input","data":{"type":"thread.needs_input","projectId":"shop","threadId":"thread-9","prompt":"$prompt"}}"""
        val time = System.currentTimeMillis() / 1000
        val signature = Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(Base64.getDecoder().decode(lease.secret.removePrefix("whsec_")), algorithm))
            Base64.getEncoder().encodeToString(doFinal("evt_1.$time.$body".toByteArray()))
        }
        val post = Request.Builder().url(lease.url).post(body.toRequestBody())
            .header("webhook-id", "evt_1").header("webhook-timestamp", time.toString()).header("webhook-signature", "v1,$signature").build()
        client.newCall(post).execute().use { assertEquals(200, it.code) }
        return client.newCall(Request.Builder().url("$Address/inbox").build()).execute().use {
            assertEquals(200, it.code)
            WireJson.parseToJsonElement(it.body.string()).jsonArray.single().jsonObject
        }
    }

    companion object {
        private const val Address = "https://relay.example"
        private val usual = Push.make
        private lateinit var client: OkHttpClient
        private lateinit var relay: Process

        @BeforeClass @JvmStatic fun start() {
            relay = ProcessBuilder("node", "../relay/test/android.js").redirectError(ProcessBuilder.Redirect.INHERIT).start()
            val port = CompletableFuture.supplyAsync {
                checkNotNull(relay.inputStream.bufferedReader().readLine()) { "Test relay failed to start" }.toInt()
            }.get(15, TimeUnit.SECONDS)
            client = OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).addInterceptor { chain ->
                val request = chain.request()
                require(request.url.host == "relay.example")
                val local = request.url.newBuilder().host("127.0.0.1").port(port).scheme("http").build()
                chain.proceed(request.newBuilder().url(local).build())
            }.build()
            val door = RelayDoor(client, "dev.mako.vita.code")
            Push.make = { app -> Push(app, app.graph, app.scope, StandInMessenger(), door::ask, System::currentTimeMillis, lookMs = 5_000, tryLater = { }) {} }
        }

        @AfterClass @JvmStatic fun stop() {
            Push.make = usual
            if (::relay.isInitialized) {
                relay.destroy()
                if (!relay.waitFor(5, TimeUnit.SECONDS)) relay.destroyForcibly().waitFor(5, TimeUnit.SECONDS)
            }
        }
    }
}
