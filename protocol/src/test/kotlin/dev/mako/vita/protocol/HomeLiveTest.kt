package dev.mako.vita.protocol

import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Every change the thread list makes, against a real server when VITA_TEST_URL and VITA_TEST_CODE are set. */
class HomeLiveTest {
    @Test
    fun `changes land as the list predicts them`() = runBlocking {
        val url = System.getenv("VITA_TEST_URL")
        val code = System.getenv("VITA_TEST_CODE")
        assumeTrue(url != null && code != null)
        val http = OkHttpClient.Builder().readTimeout(20, TimeUnit.SECONDS).build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val client = ClientIdentity("Vita list test", "0.0.1", false)
        val api = EnvironmentApi(http, url.toHttpUrl(), SoftwareDpopKey.generate())
        withTimeout(120_000) {
            val descriptor = api.descriptor()
            val credential = api.redeem(code, client, descriptor.has("accessTokenRenewal"))
            val socket = api.openSocket(http, credential, scope, descriptor.ackWindow)
            socket.awaitOpen()
            val reducer = ShellReducer()
            val shells = MutableStateFlow(reducer.shell)
            scope.launch {
                socket.stream("orchestration.subscribeShell", buildJsonObject {
                    put("requestCompletionMarker", true)
                    put("acceptShellDeltas", true)
                    put("omitIdleSubagents", true)
                    put("omitOlderSettled", true)
                }).collect { reducer.apply(it.obj()!!); shells.value = reducer.shell }
            }
            shells.first { it.live }
            println("older settled: ${shells.value.olderSettled}")
            val project = shells.value.projects.values.first { it.title.contains("demo", ignoreCase = true) }

            val id = UUID.randomUUID().toString()
            val word = "zebra${id.take(6)}"
            socket.call("orchestration.launchThread", buildJsonObject {
                put("commandId", UUID.randomUUID().toString())
                put("creationSource", "mobile")
                put("threadId", id)
                put("projectId", project.id)
                put("title", "List check $word")
                putJsonObject("modelSelection") { put("instanceId", "devReplay"); put("model", "multi-turn") }
                put("runtimeMode", "full-access")
                put("interactionMode", "default")
                putJsonObject("workspaceStrategy") { put("type", "root") }
                putJsonObject("initialMessage") { put("text", "Say something about $word"); put("attachments", JsonArray(emptyList())) }
            })
            suspend fun row(until: (ThreadShell) -> Boolean = { true }) = shells.first { shell -> shell.threads[id]?.let(until) == true }.threads.getValue(id)
            row { it.canArchive && it.latestRunCompletedAt != null }

            /** Sends a change and checks that the server's row ends up like the one the list showed meanwhile. */
            suspend fun send(change: ThreadChange, vararg same: (ThreadShell) -> Any?): ThreadShell {
                val expected = change.apply(row(), System.currentTimeMillis())
                val answer = socket.call("orchestration.dispatchCommand", JsonObject(
                    mapOf("type" to JsonPrimitive(change.type), "commandId" to JsonPrimitive(UUID.randomUUID().toString()), "threadId" to JsonPrimitive(id)) + change.fields,
                )).obj()
                val sequence = answer?.get("sequence").long()
                assertNotNull("$change has no sequence", sequence)
                shells.first { it.sequence >= sequence!! }
                val now = shells.value.threads.getValue(id)
                same.forEach { field -> assertEquals("$change", field(expected), field(now)) }
                return now
            }

            val until = System.currentTimeMillis() / 1000 * 1000 + 3_600_000
            send(ThreadChange.Visit(System.currentTimeMillis()))
            send(ThreadChange.ReorderActive("hn"), { it.activeOrderKey })
            send(ThreadChange.Pin("cn"), { it.pinOrderKey }, { it.pinnedAt != null })
            send(ThreadChange.ReorderPin("dn"), { it.pinOrderKey })
            send(ThreadChange.Snooze(until), { it.snoozedUntil }, { it.pinOrderKey }, { it.isSnoozed(System.currentTimeMillis()) })

            val before = row()
            val settled = send(ThreadChange.Settle, { it.settledOverride }, { it.pinnedAt }, { it.pinOrderKey }, { it.activeOrderKey }, { it.snoozedUntil })
            assertEquals(ThreadSection.Settled, settled.section(System.currentTimeMillis()))
            undoPlan(Undoable.Settle, before, System.currentTimeMillis()).forEach { send(it) }
            val restored = row()
            assertEquals(
                listOf(before.activeOrderKey, before.pinOrderKey, before.snoozedUntil, before.unsettledAt),
                listOf(restored.activeOrderKey, restored.pinOrderKey, restored.snoozedUntil, restored.unsettledAt),
            )

            send(ThreadChange.Unsnooze, { it.snoozedUntil })
            send(ThreadChange.Unpin, { it.pinnedAt }, { it.pinOrderKey })
            send(ThreadChange.MarkUnread, { it.lastVisitedAt })
            send(ThreadChange.AutoSettle(false), { it.autoSettleDisabledAt != null })
            send(ThreadChange.AutoSettle(true), { it.autoSettleDisabledAt })
            send(ThreadChange.Rename("Renamed $word"), { it.title })
            val group = ThreadGroup(UUID.randomUUID().toString(), "Check", ProjectIcon("monogram", text = "C", color = "blue"))
            // A server with Thread groups switched off refuses this only after it has understood it.
            val grouped = runCatching { send(ThreadChange.SetGroup(group, null), { it.group }) }
            if (grouped.isSuccess) {
                send(ThreadChange.SetGroup(null, group), { it.group })
                assertTrue(runCatching { send(ThreadChange.SetGroup(null, group)) }.exceptionOrNull() is RpcException)
            } else {
                assertTrue(grouped.exceptionOrNull()?.message.orEmpty(), "groups is off" in grouped.exceptionOrNull()?.message.orEmpty())
            }

            val found = socket.call("orchestration.searchThreads", buildJsonObject { put("query", word); shells.value.olderSettled?.let { put("olderSettledBefore", it.before) } }).obj()
            val matches = found?.get("matches").arr().orEmpty().mapNotNull { MessageMatch.of("a", it.obj()!!) }
            println("search: $matches")
            assertTrue(matches.any { it.threadId == id })

            send(ThreadChange.Settle)
            assertNull(row().snoozedUntil)
            val page = socket.call("orchestration.getOlderSettledThreads", buildJsonObject {
                putJsonObject("before") { put("settledAt", wireTime(System.currentTimeMillis() + 60_000)) }
                put("limit", 25)
            }).obj()
            println("older page: ${page?.get("threads").arr()?.size} threads, ${OlderSettled.countsOf(page!!)}")
            assertTrue(page["threads"].arr().orEmpty().map { WireJson.decodeFromJsonElement(ThreadShell.serializer(), it) }.any { it.id == id })

            val archive = socket.call("orchestration.dispatchCommand", buildJsonObject { put("type", "thread.archive"); put("commandId", UUID.randomUUID().toString()); put("threadId", id) })
            assertNotNull(archive.obj()?.get("sequence").long())
            shells.first { id !in it.threads }
            val archived = socket.call("orchestration.getArchivedShellSnapshot", JsonObject(emptyMap())).obj()
            val rows = archived?.get("threads").arr().orEmpty().map { WireJson.decodeFromJsonElement(ThreadShell.serializer(), it) }
            assertNotNull(rows.find { it.id == id }?.archivedAt)
            println("handoff: ${runCatching { socket.call("threadHandoff.options", buildJsonObject { put("threadId", id) }) }}")
            println("pressure: ${HostPressure.of(buildJsonObject { put("memory", "none") })}")
            println("scratch: ${runCatching { socket.call("projects.ensureScratch", JsonObject(emptyMap())) }}")
            socket.call("orchestration.dispatchCommand", buildJsonObject { put("type", "thread.unarchive"); put("commandId", UUID.randomUUID().toString()); put("threadId", id) })
            shells.first { id in it.threads }
            socket.call("orchestration.dispatchCommand", buildJsonObject { put("type", "thread.delete"); put("commandId", UUID.randomUUID().toString()); put("threadId", id) })
            shells.first { id !in it.threads }
            socket.close()
        }
        scope.cancel()
    }
}
