package dev.mako.vita.protocol.review

import dev.mako.vita.protocol.ClientIdentity
import dev.mako.vita.protocol.EnvironmentApi
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.RpcSocket
import dev.mako.vita.protocol.SoftwareDpopKey
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.reduce
import dev.mako.vita.protocol.str
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Working-tree, file and list calls against a real server. VITA_TEST_LAB is an empty folder the server may read. */
class ReviewLiveTest {
    private suspend fun <T> RpcSocket.ask(method: String, payload: JsonObject, into: DeserializationStrategy<T>): T = try {
        WireJson.decodeFromJsonElement(into, call(method, payload))
    } catch (error: RpcException) {
        throw AssertionError("$method: ${error.error}", error)
    }

    @Test
    fun `reads changes and files`() = runBlocking {
        val url = System.getenv("VITA_TEST_URL")
        val code = System.getenv("VITA_TEST_CODE")
        val folder = System.getenv("VITA_TEST_LAB")
        assumeTrue(url != null && code != null && folder != null)
        val lab = File(folder!!, "review-lab-${UUID.randomUUID().toString().take(8)}").apply { mkdirs() }
        fun git(vararg args: String) = ProcessBuilder("git", "-c", "user.name=lab", "-c", "user.email=lab@example.com", *args).directory(lab).redirectErrorStream(true).start().let { it.inputStream.readBytes(); check(it.waitFor() == 0) { args.joinToString(" ") } }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            git("init", "-q", "-b", "main")
            File(lab, "src").mkdirs()
            File(lab, "src/app.ts").writeText((1..80).joinToString("\n") { "export const value$it = $it;" } + "\n")
            File(lab, "old name.txt").writeText((1..9).joinToString("\n") { "line $it" } + "\n")
            File(lab, ".gitignore").writeText("secret.txt\n")
            git("add", "-A"); git("commit", "-qm", "start"); git("checkout", "-qb", "work")
            File(lab, "src/app.ts").writeText((1..80).joinToString("\n") { if (it == 40) "export const value40 = 41;" else "export const value$it = $it;" } + "\n")
            git("mv", "old name.txt", "new name.txt")
            git("commit", "-qam", "change")
            File(lab, "src/app.ts").appendText("// not committed\n")
            File(lab, "untracked.md").writeText("# New\n")
            File(lab, "secret.txt").writeText("x")

            val http = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
            val client = ClientIdentity("Vita review test", "0.0.1", false)
            val api = EnvironmentApi(http, url!!.toHttpUrl(), SoftwareDpopKey.generate())
            withTimeout(90_000) {
                val descriptor = api.descriptor()
                println("pullRequests=${descriptor.has("pullRequests")} issues=${descriptor.has("issues")} groups=${descriptor.has("reviewFileGroups")} link=${descriptor.capability("threadPullRequestLinkMode")}")
                val socket = api.openSocket(http, api.redeem(code!!, client, true), scope, descriptor.ackWindow)
                socket.awaitOpen()
                val cwd = lab.path
                // Only folders of a project may be compared, so the lab becomes one for a moment.
                val projectId = UUID.randomUUID().toString()
                socket.call("projects.mutate", buildJsonObject { put("type", "project.create"); put("commandId", UUID.randomUUID().toString()); put("projectId", projectId); put("title", "Review lab"); put("workspaceRoot", cwd) })
                try {
                // Two steps for what is not committed: tracked files, then the new ones.
                val tracked = socket.ask("review.getDiffPreview", previewInput(cwd, "working-tree", "trackedOnly" to JsonPrimitive(true)), WorkPreview.serializer())
                println("tracked: incomplete=${tracked.incomplete} token=${tracked.completionToken != null} files=${tracked.sources.map { source -> source.files?.map { it.path } }}")
                val whole = if (!tracked.incomplete) tracked else tracked.completedBy(socket.ask("review.getDiffPreview", previewInput(cwd, "working-tree", "completionToken" to JsonPrimitive(tracked.completionToken!!), "completionDelta" to JsonPrimitive(true)), WorkPreview.serializer()))
                val work = whole.sources.single { it.kind == "working-tree" }
                val files = parsePatch(work.diff).files
                assertEquals(setOf("src/app.ts", "untracked.md"), files.map { it.path }.toSet())
                assertEquals(work.files!!.map { it.path }.toSet(), files.map { it.path }.toSet())
                assertEquals("// not committed", files.first { it.path == "src/app.ts" }.lines.last { it.change == Change.Add }.text)

                val branch = socket.ask("review.getDiffPreview", previewInput(cwd, "branch-range"), WorkPreview.serializer()).sources.single { it.kind == "branch-range" }
                println("branch: base=${branch.baseRef} title=${branch.title} mergeBase=${branch.mergeBase} files=${branch.files}")
                assertTrue(parsePatch(branch.diff).files.any { it.change == FileChange.Renamed && it.previousPath == "old name.txt" })
                val group = socket.ask("review.getDiffPreview", patchInput(cwd, branch, branch.files!!.filter { it.previousPath == null }, true), WorkPreview.serializer())
                assertTrue(group.sources.all { it.kind == "branch-range" && parsePatch(it.diff).files.isNotEmpty() })
                val one = socket.ask("review.getDiffPreview", patchInput(cwd, branch, branch.files!!.filter { it.previousPath != null }, false), WorkPreview.serializer())
                println("one: ${one.sources.map { it.kind to it.diff.take(120) }}")

                val top = socket.ask("projects.listEntries", buildJsonObject { put("cwd", cwd); put("directoryPath", "") }, FolderListing.serializer())
                println("top: ${top.entries}")
                assertEquals(listOf("src", ".gitignore", "new name.txt", "secret.txt", "untracked.md"), top.entries.filter { it.name != ".git" }.sortedWith(EntryOrder).map { it.path })
                assertEquals(true, top.entries.first { it.path == "secret.txt" }.ignored)
                val inside = socket.ask("projects.listEntries", buildJsonObject { put("cwd", cwd); put("directoryPath", "src") }, FolderListing.serializer())
                assertEquals(listOf("src/app.ts"), inside.entries.map { it.path })
                val found = socket.ask("projects.searchEntries", buildJsonObject { put("cwd", cwd); put("query", "app"); put("limit", 200) }, FolderListing.serializer())
                assertEquals(listOf("src", "src/app.ts"), foundRows(found.entries.filter { !it.folder }).map { it.entry.path }.take(2))
                val text = socket.ask("projects.readFile", buildJsonObject { put("cwd", cwd); put("relativePath", "src/app.ts") }, FileText.serializer())
                assertEquals(81, sourceFile(text.relativePath, text.contents).lines.size)
                val info = socket.ask("filesystem.getMetadata", buildJsonObject { put("paths", JsonArray(listOf(JsonPrimitive("$cwd/src"), JsonPrimitive("$cwd/src/app.ts"), JsonPrimitive("$cwd/none")))) }, PathInfos.serializer())
                assertEquals(listOf("directory", "file", null), info.entries.map { it?.kind })
                File(lab, "gbk.txt").writeBytes("你好，这是一个测试文件".toByteArray(charset("GBK")))
                val refused = runCatching { socket.call("projects.readFile", buildJsonObject { put("cwd", cwd); put("relativePath", "gbk.txt") }) }.exceptionOrNull() as? RpcException
                println("gbk: ${refused?.errorTag} ${refused?.error.obj()?.get("failure").str()} ${refused?.message}")
                assertEquals("你好，这是一个测试文件", decodeText(File(lab, "gbk.txt").readBytes()))
                val status = socket.stream("subscribeVcsStatus", buildJsonObject { put("cwd", cwd) }).first()
                println("status keys: ${status.obj()?.keys} ${status.obj()?.get("local").obj()?.keys}")
                assertTrue(status.obj()?.get("local") != null)
                val draft = runCatching { socket.call("assets.createUrl", buildJsonObject { put("resource", buildJsonObject { put("_tag", "draft-workspace-file"); put("cwd", cwd); put("path", "untracked.md"); put("disposition", "attachment") }) }) }
                println("draft asset: ${draft.getOrNull()} ${draft.exceptionOrNull()?.message}")

                val pulls = socket.ask("pullRequests.list", pullListInput(PullListControls(), "is:draft"), PullListResult.serializer())
                println("pulls: providers=${pulls.providers} errors=${pulls.errors} entries=${pulls.entries.size}")
                val issues = socket.ask("issues.list", IssueFilters().input(""), IssueListResult.serializer())
                println("issues: trackers=${issues.trackers} errors=${issues.errors} scopes=${issues.scopes}")
                socket.stream("pullRequests.subscribeRefreshes", buildJsonObject { put("scoped", true) }).first().let { println("refresh: $it") }

                // A turn: whatever changes in the folder while the agent runs belongs to it.
                val threadId = UUID.randomUUID().toString()
                socket.call("orchestration.launchThread", buildJsonObject {
                    put("commandId", UUID.randomUUID().toString()); put("creationSource", "mobile"); put("threadId", threadId); put("projectId", projectId); put("title", "Review lab")
                    put("modelSelection", buildJsonObject { put("instanceId", "devReplay"); put("model", "showcase") })
                    put("runtimeMode", "full-access"); put("interactionMode", "default"); put("workspaceStrategy", buildJsonObject { put("type", "root") })
                    put("initialMessage", buildJsonObject { put("text", "Go"); put("attachments", JsonArray(emptyList())) })
                })
                var state = ThreadState()
                var written = false
                socket.stream("orchestration.subscribeThread", buildJsonObject { put("threadId", threadId); put("requestCompletionMarker", true); put("acceptBoundedSnapshot", true) }).map { state = state.reduce(it.obj()!!); state }.first { now ->
                    if (!written && now.items.any { it.type == "assistant_message" || it.type == "command_execution" }) {
                        written = true
                        // The snapshot before the turn is taken a moment after the run says it began.
                        delay(2_000)
                        File(lab, "src/turn.ts").writeText("export const turn = 1;\n")
                    }
                    turns(now.checkpoints, now.checkpointScopes).isNotEmpty()
                }
                val turn = turns(state.checkpoints, state.checkpointScopes).first()
                val answer = socket.call("orchestration.getFullThreadDiff", buildJsonObject { put("threadId", threadId); put("toTurnCount", turn.number); put("ignoreWhitespace", false) })
                val patch = WireJson.decodeFromJsonElement(TurnDiff.serializer(), answer).parsed()
                println("turn ${turn.number}: listed=${turn.files} patch=${patch.files.map { it.path }}")
                assertEquals(listOf("src/turn.ts"), turn.files)
                assertEquals(turn.files, patch.files.map { it.path })
                assertEquals("src/turn.ts", turnThatChanged(listOf(turn), "turn.ts")!!.second)

                // Longer files come cut from the call and whole from a signed address.
                File(lab, "long.txt").writeText("0123456789abcde\n".repeat(100_000))
                File(lab, "page.html").writeText("<p>page</p>")
                val start = socket.ask("projects.readFile", buildJsonObject { put("cwd", cwd); put("relativePath", "long.txt") }, FileText.serializer())
                assertTrue(start.truncated && start.byteLength == 1_600_000L)
                suspend fun fetch(vararg fields: Pair<String, String>): String {
                    val made = socket.call("assets.createUrl", buildJsonObject { put("resource", JsonObject(fields.associate { it.first to JsonPrimitive(it.second) })) }) as JsonObject
                    return java.net.URI(url.trimEnd('/') + (made["relativeUrl"] as JsonPrimitive).content).toURL().readText()
                }
                assertEquals(1_600_000, fetch("_tag" to "draft-workspace-file", "cwd" to cwd, "path" to "long.txt", "disposition" to "attachment").length)
                assertEquals(1_600_000, fetch("_tag" to "media-file", "threadId" to threadId, "path" to "$cwd/long.txt", "disposition" to "attachment").length)
                assertTrue(fetch("_tag" to "workspace-file", "threadId" to threadId, "path" to "$cwd/page.html").startsWith("<p>page</p>"))
                } finally {
                    withContext(NonCancellable) { socket.call("projects.mutate", buildJsonObject { put("type", "project.delete"); put("commandId", UUID.randomUUID().toString()); put("projectId", projectId); put("force", true) }) }
                    socket.close()
                }
            }
        } finally {
            scope.cancel()
            lab.deleteRecursively()
        }
    }
}
