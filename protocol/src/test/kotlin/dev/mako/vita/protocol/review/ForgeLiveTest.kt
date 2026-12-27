package dev.mako.vita.protocol.review

import dev.mako.vita.protocol.ClientIdentity
import dev.mako.vita.protocol.EnvironmentApi
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.RpcSocket
import dev.mako.vita.protocol.SoftwareDpopKey
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.WorkflowSnapshot
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.builtins.nullable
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

/**
 * Reads a public repository through the server, with whatever sign-in that machine already has. It
 * calls nothing that could change anything there. VITA_TEST_FORGE names the repository.
 */
class ForgeLiveTest {
    private lateinit var socket: RpcSocket
    private suspend fun <T> read(method: String, payload: JsonObject, into: DeserializationStrategy<T>): T? =
        named(method) { WireJson.decodeFromJsonElement(into, socket.call(method, payload)) }

    // Some hosts don't offer every optional operation. Never log the payload, response or server error.
    private suspend fun <T> named(name: String, block: suspend () -> T): T? = try {
        block()
    } catch (_: RpcException) {
        println("Unavailable operation $name")
        null
    }

    @Test
    fun `reads a public repository`() = runBlocking<Unit> {
        val url = System.getenv("VITA_TEST_URL")
        val code = System.getenv("VITA_TEST_CODE")
        val folder = System.getenv("VITA_TEST_LAB")
        val repository = System.getenv("VITA_TEST_FORGE")
        assumeTrue(url != null && code != null && folder != null && repository != null)
        require(Regex("[A-Za-z0-9-]+/[A-Za-z0-9_.-]+").matches(repository!!))
        val lab = java.nio.file.Files.createTempDirectory(File(folder!!).toPath(), "forge-lab-").toFile()
        fun git(vararg args: String) = ProcessBuilder("git", "-c", "user.name=lab", "-c", "user.email=lab@example.com", *args).directory(lab).redirectErrorStream(true).start().let { it.inputStream.readBytes(); check(it.waitFor() == 0) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val projectId = UUID.randomUUID().toString()
        try {
            git("init", "-q", "-b", "main"); File(lab, "readme.md").writeText("lab\n"); git("add", "-A"); git("commit", "-qm", "start")
            // Nothing is ever pushed. The address is what tells the server which repository is meant.
            git("remote", "add", "origin", "https://github.com/$repository.git")
            val http = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
            val client = ClientIdentity("Vita forge test", "0.0.1", false)
            val api = EnvironmentApi(http, url!!.toHttpUrl(), SoftwareDpopKey.generate())
            withTimeout(240_000) {
                val descriptor = api.descriptor()
                val credential = api.redeem(code!!, client, true)
                socket = api.openSocket(http, credential, scope, descriptor.ackWindow)
                socket.awaitOpen()
                try {
                    socket.call("projects.mutate", buildJsonObject { put("type", "project.create"); put("commandId", UUID.randomUUID().toString()); put("projectId", projectId); put("title", "Forge lab"); put("workspaceRoot", lab.path) })
                    val input = pullListInput(PullListControls(state = "merged", projectId = projectId), "")
                    val list = checkNotNull(read("pullRequests.list", input, PullListResult.serializer()))
                    check(list.entries.all { it.projectId == projectId })
                    val entries = list.entries
                    assumeTrue("The test repository needs a visible merged pull request", entries.isNotEmpty())
                    // Small test repositories may fit on one page. Exercise the cursor whenever one is offered.
                    PullPages(list).next(input)?.let { more ->
                        val page = checkNotNull(read("pullRequests.list", more, PullListResult.serializer()))
                        check(page.entries.all { it.projectId == projectId })
                        assertTrue(page.entries.any { next -> entries.none { it.key == next.key } })
                    }
                    val refs = buildJsonObject { put("refs", JsonArray(entries.take(3).map { it.ref.json() })) }
                    val stats = checkNotNull(read("pullRequests.listStats", refs, PullStats.serializer()))
                    check(stats.stats.all { it.projectId == projectId })
                    val all = PullListControls(state = "all", projectId = projectId)
                    val discussed = pullListInput(all, "comments:>15 review:changes_requested")
                    val query = JsonObject(discussed + ("query" to JsonPrimitive("comments:>15")))
                    val busy = checkNotNull(read("pullRequests.list", query, PullListResult.serializer())).entries
                    check(busy.all { it.projectId == projectId })
                    val entry = busy.firstOrNull() ?: entries.first()
                    val payload = entry.ref.json()
                    val detail = checkNotNull(read("pullRequests.detail", payload, PullDetail.serializer()))
                    assertEquals(projectId, detail.projectId)
                    assertEquals(entry.number, detail.number)
                    val activity = read("pullRequests.activity", payload, PullActivity.serializer())
                    check(standing(detail, activity).text.isNotBlank())
                    check("text" in pullStartRecord(detail, "id"))
                    read("pullRequests.checks", payload, PullChecks.serializer().nullable)
                    read("pullRequests.stack", payload, PullStack.serializer().nullable)
                    read("pullRequests.changeBreakdown", payload, ChangeBreakdown.serializer().nullable)
                    read("pullRequests.filesViewed", payload, FilesViewed.serializer())
                    read("pullRequests.linkedThreads", payload, LinkedThreads.serializer())
                    read("pullRequests.artifacts", entry.ref.json("page" to JsonPrimitive(1), "headSha" to detail.headSha?.let(::JsonPrimitive)), Artifacts.serializer())
                    read("pullRequests.reviewGuide", payload, GuideResult.serializer())
                    read("pullRequests.labelCandidates", payload, LabelCandidates.serializer())
                    read("pullRequests.reviewerCandidates", payload, ReviewerCandidates.serializer())
                    for (kind in listOf("labels", "authors", "references")) read("pullRequests.filterOptions", buildJsonObject { put("projectId", projectId); put("kind", kind); put("query", "a") }, FilterOptions.serializer())
                    named("routing") { socket.call("pullRequests.routing", payload) as JsonObject }
                    named("appAccess") { socket.call("sourceControl.appAccess", buildJsonObject { put("provider", "github"); put("host", "github.com"); put("repository", repository) }) }
                    named("preview") { socket.call("pullRequests.preview", payload) }

                    val answer = api.post("/api/pull-requests/diff", credential, payload)
                    val diff = WireJson.decodeFromJsonElement(DiffPage.serializer(), answer)
                    val patch = parsePatch(diff.patch)
                    assertTrue(patch.raw == null && patch.files.isNotEmpty())
                    if (diff.nextCursor == null) assertEquals(detail.additions to detail.deletions, patch.files.sumOf { it.additions } to patch.files.sumOf { it.deletions })
                    activity?.commits?.firstOrNull()?.let { commit ->
                        val ref = entry.ref.json("commit" to JsonPrimitive(commit.oid))
                        val response = api.post("/api/pull-requests/diff", credential, ref)
                        parsePatch(WireJson.decodeFromJsonElement(DiffPage.serializer(), response).patch)
                    }

                    val media = Regex("https://(?:github\\.com/user-attachments/assets/[\\w-]+|user-images\\.githubusercontent\\.com/[^)\"\\s]+)")
                    val description = detail.body + activity?.comments.orEmpty().joinToString { it.body }
                    var picture = media.find(description)?.value
                    for (other in entries.take(12)) {
                        if (picture != null) break
                        if (other.key == entry.key) continue
                        val another = read("pullRequests.detail", other.ref.json(), PullDetail.serializer()) ?: continue
                        picture = media.find(another.body)?.value
                    }
                    picture?.let { image ->
                        val made = named("github-media") { socket.call("assets.createUrl", buildJsonObject { put("resource", buildJsonObject { put("_tag", "github-media"); put("cwd", lab.path); put("url", image); put("repository", repository) }) }) } as? JsonObject
                        val address = (made?.get("relativeUrl") as? JsonPrimitive)?.content
                        if (address != null) {
                            val endpoint = url.toHttpUrl()
                            val resolved = checkNotNull(endpoint.resolve(address))
                            check(resolved.host == endpoint.host && resolved.port == endpoint.port && resolved.scheme == endpoint.scheme)
                            val request = okhttp3.Request.Builder().url(resolved).build()
                            http.newCall(request).execute().use { if (it.isSuccessful) check(!it.body.source().exhausted()) }
                        }
                    }
                    checkNotNull(read("issues.list", IssueFilters(state = "closed", projectId = projectId).input(""), IssueListResult.serializer()))
                    val issues = read("issues.list", IssueFilters(state = "all", projectId = projectId).input(""), IssueListResult.serializer())
                    val issue = issues?.entries?.firstOrNull { it.projectId == projectId }
                    if (issue != null) {
                        val open = checkNotNull(read("issues.detail", issue.ref.json(), IssueDetail.serializer()))
                        check("text" in issueStartRecord(open.asEntry(), open.body, "id"))
                        open.commentsCursor?.let { read("issues.comments", issue.ref.json("cursor" to JsonPrimitive(it)), IssueCommentsPage.serializer()) }
                        read("issues.candidates", IssueScope(projectId, issue.tracker, issue.host, issue.scope).json(), IssueCandidates.serializer())
                        read("issues.linkedThreads", buildJsonObject { put("tracker", issue.tracker); put("host", open.host); put("scope", issue.scope); put("key", issue.key) }, LinkedThreads.serializer())
                    }
                    read("workflows.about", buildJsonObject { put("subject", entry.url); put("pullRequest", payload) }, WorkflowSnapshot.serializer())
                } finally {
                    try {
                        withContext(NonCancellable) {
                            socket.call("projects.mutate", buildJsonObject {
                                put("type", "project.delete")
                                put("commandId", UUID.randomUUID().toString())
                                put("projectId", projectId)
                                put("force", true)
                            })
                        }
                    } finally {
                        socket.close()
                    }
                }
            }
        } finally {
            scope.cancel()
            lab.deleteRecursively()
        }
    }
}
