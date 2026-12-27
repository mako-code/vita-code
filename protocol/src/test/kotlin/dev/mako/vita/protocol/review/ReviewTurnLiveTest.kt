package dev.mako.vita.protocol.review

import dev.mako.vita.protocol.ClientIdentity
import dev.mako.vita.protocol.EnvironmentApi
import dev.mako.vita.protocol.SoftwareDpopKey
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.contextOf
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.reduce
import dev.mako.vita.protocol.reference
import dev.mako.vita.protocol.str
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** A message with a comment and files on it, and a turn that changes two repositories. */
class ReviewTurnLiveTest {
    @Test
    fun `sends a comment with files and reads a turn over two repositories`() = runBlocking<Unit> {
        val url = System.getenv("VITA_TEST_URL")
        val code = System.getenv("VITA_TEST_CODE")
        val folder = System.getenv("VITA_TEST_LAB")
        assumeTrue(url != null && code != null && folder != null)
        val name = UUID.randomUUID().toString().take(8)
        val lab = File(folder!!, "turn-lab-$name").apply { mkdirs() }
        val part = File(folder, "turn-part-$name").apply { mkdirs() }
        fun git(at: File, vararg args: String) = ProcessBuilder("git", "-c", "user.name=lab", "-c", "user.email=lab@example.com", "-c", "protocol.file.allow=always", *args).directory(at).redirectErrorStream(true).start().let { val said = it.inputStream.readBytes().decodeToString(); check(it.waitFor() == 0) { "${args.toList()} $said" } }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            git(part, "init", "-q", "-b", "main"); File(part, "lib.txt").writeText("one\n"); git(part, "add", "-A"); git(part, "commit", "-qm", "start")
            git(lab, "init", "-q", "-b", "main"); File(lab, "app.txt").writeText("one\ntwo\nthree\n"); git(lab, "submodule", "add", "-q", part.path, "lib"); git(lab, "add", "-A"); git(lab, "commit", "-qm", "start")
            File(lab, "app.txt").writeText("one\n2\nthree\n")

            val http = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
            val client = ClientIdentity("Vita turn test", "0.0.1", false)
            val api = EnvironmentApi(http, url!!.toHttpUrl(), SoftwareDpopKey.generate())
            withTimeout(150_000) {
                val descriptor = api.descriptor()
                val socket = api.openSocket(http, api.redeem(code!!, client, true), scope, descriptor.ackWindow)
                socket.awaitOpen()
                val projectId = UUID.randomUUID().toString()
                socket.call("projects.mutate", buildJsonObject { put("type", "project.create"); put("commandId", UUID.randomUUID().toString()); put("projectId", projectId); put("title", "Turn lab"); put("workspaceRoot", lab.path) })
                try {
                    val long = "0123456789abcde\n".repeat(80_000).toByteArray()
                    val zip = ByteArrayOutputStream().also { out -> ZipOutputStream(out).use { it.putNextEntry(ZipEntry("src/a.txt")); it.write("words".toByteArray()); it.closeEntry() } }.toByteArray()
                    suspend fun upload(file: String, type: String, bytes: ByteArray): JsonObject {
                        val target = socket.call("attachments.createUploadUrl", buildJsonObject { put("type", "file"); put("name", file); put("mimeType", type); put("sizeBytes", bytes.size) }).obj()!!
                        http.newCall(Request.Builder().url(url.toHttpUrl().resolve(target["relativeUrl"].str()!!)!!).post(bytes.toRequestBody(type.toMediaType())).build()).execute().use { check(it.isSuccessful) { "upload ${it.code}" } }
                        return buildJsonObject { put("type", "file"); put("id", target["attachmentId"].str()); put("name", file); put("mimeType", type); put("sizeBytes", bytes.size) }
                    }
                    val files = listOf(upload("long.txt", "text/plain", long), upload("sample.zip", "application/zip", zip))

                    val work = socket.call("review.getDiffPreview", previewInput(lab.path, "working-tree")).let { WireJson.decodeFromJsonElement(WorkPreview.serializer(), it) }.sources.single { it.kind == "working-tree" }
                    val changed = parsePatch(work.diff).files.single { it.path == "app.txt" }
                    val at = changed.lines.indexOfFirst { it.change == Change.Add }
                    val record = reviewCommentRecord(LineSelection("working-tree", "Not committed", changed.path, changed.lines, at, at), "Spell the number out", UUID.randomUUID().toString())

                    val threadId = UUID.randomUUID().toString()
                    socket.call("orchestration.launchThread", buildJsonObject {
                        put("commandId", UUID.randomUUID().toString()); put("creationSource", "mobile"); put("threadId", threadId); put("projectId", projectId); put("title", "Turn lab")
                        put("modelSelection", buildJsonObject { put("instanceId", "devReplay"); put("model", "showcase") })
                        put("runtimeMode", "full-access"); put("interactionMode", "default"); put("workspaceStrategy", buildJsonObject { put("type", "root") })
                        put("initialMessage", buildJsonObject { put("text", "Please look at ${record.reference()}"); put("attachments", JsonArray(files)); put("context", contextOf(listOf(record))) })
                    })
                    var state = ThreadState()
                    var written = false
                    socket.stream("orchestration.subscribeThread", buildJsonObject { put("threadId", threadId); put("requestCompletionMarker", true); put("acceptBoundedSnapshot", true) }).map { state = state.reduce(it.obj()!!); state }.first { now ->
                        if (!written && now.items.any { it.type == "assistant_message" || it.type == "command_execution" }) {
                            written = true
                            delay(2_000)
                            File(lab, "app.txt").appendText("four\n"); File(lab, "lib/lib.txt").appendText("two\n")
                        }
                        turns(now.checkpoints, now.checkpointScopes).firstOrNull()?.repositories?.isNotEmpty() == true
                    }
                    val told = state.messages.first { it.role == "user" }
                    val back = (told.context!!["records"] as JsonArray).single().obj()!!
                    println("comment came back: ${back["filePath"]} ${back["rangeLabel"]} ${back["text"]}")
                    assertEquals(record["diff"], back["diff"])
                    assertEquals("Spell the number out", back["text"].str())
                    assertEquals(listOf("long.txt", "sample.zip"), told.attachments.map { it.name })

                    val turn = turns(state.checkpoints, state.checkpointScopes).first()
                    println("turn files=${turn.files} repositories=${turn.repositories.map { listOf(it.name, it.relativePath, it.files, it.unknown) }}")
                    val diff = WireJson.decodeFromJsonElement(TurnDiff.serializer(), socket.call("orchestration.getFullThreadDiff", buildJsonObject { put("threadId", threadId); put("toTurnCount", turn.number); put("ignoreWhitespace", false) })).parsed()
                    println("patch=${diff.files.map { it.path }}")
                    assertTrue(diff.files.any { it.path == "lib/lib.txt" } && diff.files.any { it.path == "app.txt" })
                    assertEquals("lib/lib.txt", turnThatChanged(listOf(turn), "lib/lib.txt")!!.second)

                    suspend fun link(file: JsonObject) = url.toHttpUrl().resolve(socket.call("assets.createUrl", buildJsonObject {
                        put("resource", buildJsonObject { put("_tag", "attachment"); put("attachmentId", file["id"].str()); put("fileName", file["name"].str()); put("mimeType", file["mimeType"].str()); put("disposition", "inline") })
                    }).obj()!!["relativeUrl"].str()!!)!!
                    http.newCall(Request.Builder().url(link(files[0])).header("Range", "bytes=0-1048576").build()).execute().use {
                        val start = it.body.bytes()
                        println("range answered ${it.code} with ${start.size}")
                        assertArrayEquals(long.copyOf(1_048_576), start.copyOf(1_048_576))
                    }
                    http.newCall(Request.Builder().url(link(files[1])).build()).execute().use {
                        ZipInputStream(ByteArrayInputStream(it.body.bytes())).use { archive -> assertEquals("src/a.txt", archive.nextEntry.name); assertEquals("words", archive.readBytes().decodeToString()) }
                    }
                } finally {
                    withContext(NonCancellable) { socket.call("projects.mutate", buildJsonObject { put("type", "project.delete"); put("commandId", UUID.randomUUID().toString()); put("projectId", projectId); put("force", true) }) }
                    socket.close()
                }
            }
        } finally {
            scope.cancel()
            lab.deleteRecursively()
            part.deleteRecursively()
        }
    }
}
