package dev.mako.vita.code.composer

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubRepositoriesTest {
    private val server = MockWebServer().apply { start() }
    private val sent = mutableListOf<Request>()
    private val source = GitHubRepositories(OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        sent += request
        chain.proceed(request.newBuilder().url(server.url(request.url.encodedPath)).build())
    }.build())

    @After fun close() = server.close()

    @Test fun onlyAConfirmedPublicHostCanSupplyALogin() {
        assertEquals("sam", githubLogin("github", "GitHub.com", "sam"))
        for (host in listOf(null, "github.example.org", "github.com.example.org", "https://github.com", "github.com/")) assertNull(githubLogin("github", host, "sam"))
        for (login in listOf(null, "", ".", "a/b", "alice@work", "a?b", "abc\nd")) assertNull(githubLogin("github", "github.com", login))
        assertNull(githubLogin("gitlab", "github.com", "sam"))
    }

    @Test fun publicRepositoriesBelongToTheRequestedAccountAndHaveSafeNames() = runBlocking {
        server.enqueue(MockResponse.Builder().addHeader("Link", """<https://elsewhere.invalid/>; rel="next" """).body("""
            [{"full_name":"Sam/work","fork":true,"description":"Hello"},
             {"full_name":"sam/work"}, {"full_name":"other/work"}, {"full_name":"sam/../repo"},
             {"full_name":"sam/.."}, {"full_name":"sam/secret","private":true}, {"full_name":"sam/old","archived":true}]
        """).build())
        val page = source.list("sam", null, 1)
        assertEquals(listOf(GitHubRepository("Sam/work", fork = true), GitHubRepository("sam/old", archived = true)), page.repositories)
        assertTrue(page.more)
        val request = sent.single()
        assertEquals("https://api.github.com/users/sam/repos?per_page=50&page=1&sort=pushed&direction=desc", request.url.toString())
        assertNull(request.header("Authorization"))
        assertEquals("no-store", request.header("Cache-Control"))
    }

    @Test fun privateAccessIsConfinedToTheExplicitRequest() = runBlocking {
        server.enqueue(MockResponse.Builder().body("""[{"full_name":"team/mobile","private":true}]""").build())
        server.enqueue(MockResponse.Builder().code(302).addHeader("Location", server.url("/other")).build())
        server.enqueue(MockResponse.Builder().body("[]").build())
        val page = source.list("sam", "sample", 2)
        assertEquals(GitHubRepository("team/mobile", restricted = true), page.repositories.single())
        assertFalse(page.more)
        assertEquals("/user/repos", sent.single().url.encodedPath)
        assertEquals("2", sent.single().url.queryParameter("page"))
        assertEquals("Bearer sample", sent.single().header("Authorization"))
        assertEquals(RepositoryFailure.Unavailable, source.list("sam", "sample", 3).failure)
        assertEquals(2, server.requestCount)
        assertEquals(RepositoryPage(), source.list("sam", null, 1))
        assertNull(sent.last().header("Authorization"))
        assertEquals(3, server.requestCount)
    }

    @Test fun errorsAreDistinctFromAnEmptyAccount() = runBlocking {
        for (bad in listOf("", "a b", "a\nX:test", "x".repeat(1_025))) assertEquals(RepositoryFailure.Access, source.list("sam", bad, 1).failure)
        assertTrue(sent.isEmpty())
        fun reply(code: Int, text: String = "") = server.enqueue(MockResponse.Builder().code(code).body(text).build())
        reply(401)
        reply(429)
        server.enqueue(MockResponse.Builder().code(403).addHeader("X-RateLimit-Remaining", "0").build())
        reply(404)
        reply(200, "{bad json")
        reply(200, """[{"full_name":"sam/a","detail":"""" + "x".repeat(2_100_000) + "\"}]")
        assertEquals(RepositoryFailure.Access, source.list("sam", "sample", 1).failure)
        repeat(2) { assertEquals(RepositoryFailure.Limit, source.list("sam", null, 1).failure) }
        repeat(3) { assertEquals(RepositoryFailure.Unavailable, source.list("sam", null, 1).failure) }
    }
}
