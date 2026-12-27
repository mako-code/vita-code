package dev.mako.vita.code.composer

import dev.mako.vita.protocol.WireJson
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromStream
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Only these four fields outlive a response. Neither a clone URL nor a pagination URL comes from the response. */
@Serializable
internal data class GitHubRepository(
    @SerialName("full_name") val path: String,
    @SerialName("private") val restricted: Boolean = false,
    val fork: Boolean = false,
    val archived: Boolean = false,
)

internal data class RepositoryPage(val repositories: List<GitHubRepository> = emptyList(), val more: Boolean = false, val failure: RepositoryFailure? = null)
internal enum class RepositoryFailure { Access, Limit, Unavailable }

internal fun interface RepositorySource {
    suspend fun list(login: String, token: String?, page: Int): RepositoryPage
}

private val Login = Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,38}")
private val Name = Regex("[A-Za-z0-9_.-]{1,100}")
private const val PerPage = 50
private const val MaxBytes = 2L * 1024 * 1024

/** Never send a self-hosted or unknown host's account to GitHub. */
internal fun githubLogin(kind: String, host: String?, account: String?): String? =
    account?.takeIf { kind == "github" && host.equals("github.com", ignoreCase = true) && Login.matches(it) }

internal fun validGitHubToken(token: String): Boolean = token.isNotEmpty() && token.length <= 1_024 && token.all { it in '!'..'~' }

/** No T3 cookies, credentials, proxy headers, disk cache, automatic retries or redirects. */
internal class GitHubRepositories(http: OkHttpClient = OkHttpClient()) : RepositorySource {
    private val client = http.newBuilder().cache(null).followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(15, TimeUnit.SECONDS).build()

    override suspend fun list(login: String, token: String?, page: Int): RepositoryPage {
        require(Login.matches(login) && page > 0)
        if (token != null && !validGitHubToken(token)) return RepositoryPage(failure = RepositoryFailure.Access)
        val url = "https://api.github.com/".toHttpUrl().newBuilder()
            .addPathSegments(if (token == null) "users/$login/repos" else "user/repos")
            .addQueryParameter("per_page", PerPage.toString()).addQueryParameter("page", page.toString())
            .addQueryParameter("sort", "pushed").addQueryParameter("direction", "desc").build()
        val request = Request.Builder().url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Vita-Code")
            .header("X-GitHub-Api-Version", "2026-03-10")
            .header("Cache-Control", "no-store")
            .apply { if (token != null) header("Authorization", "Bearer $token") }
            .build()
        val call = client.newCall(request)
        return suspendCancellableCoroutine { result ->
            result.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = result.resume(Unavailable)
                override fun onResponse(call: Call, response: Response) {
                    val answer = try {
                        response.use { read(it, login.takeIf { token == null }) }
                    } catch (_: IOException) {
                        Unavailable
                    } catch (_: IllegalArgumentException) {
                        Unavailable
                    }
                    result.resume(answer)
                }
            })
        }
    }

    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    private fun read(response: Response, publicOwner: String?): RepositoryPage {
        if (response.code == 429 || response.code == 403 && (response.header("X-RateLimit-Remaining") == "0" || response.header("Retry-After") != null)) {
            return RepositoryPage(failure = RepositoryFailure.Limit)
        }
        if (response.code == 401 || response.code == 403) return RepositoryPage(failure = RepositoryFailure.Access)
        if (response.code != 200) return Unavailable
        val body = response.body
        if (body.contentLength() > MaxBytes || body.source().request(MaxBytes + 1)) return Unavailable
        val rows = WireJson.decodeFromStream<List<GitHubRepository>>(body.byteStream())
        if (rows.size > PerPage) return Unavailable
        val accepted = rows.filter { row ->
            val owner = row.path.substringBefore('/')
            val name = row.path.substringAfter('/', "")
            Login.matches(owner) && Name.matches(name) && name != "." && name != ".." &&
                (publicOwner == null || !row.restricted && owner.equals(publicOwner, ignoreCase = true))
        }
        if (rows.isNotEmpty() && accepted.isEmpty()) return Unavailable
        return RepositoryPage(accepted.distinctBy { it.path.lowercase() }, response.headers("Link").any { "rel=\"next\"" in it })
    }

    companion object : RepositorySource {
        private val Unavailable = RepositoryPage(failure = RepositoryFailure.Unavailable)
        private val shared by lazy { GitHubRepositories() }

        override suspend fun list(login: String, token: String?, page: Int) = withContext(Dispatchers.IO) { shared.list(login, token, page) }
    }
}
