package dev.mako.vita.code

import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.review.ReviewPrefs
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.review.PullListControls
import dev.mako.vita.protocol.review.RepositoryChoice
import dev.mako.vita.protocol.str
import java.io.File
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Somebody works on a fork of a busy project, and wants to see the pull requests of their own repositories. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RepositoriesPageTest {
    private val repositories = listOf("p" to "sam/shop", "q" to "sam/site", "w" to "acme/app", "f" to "upstream/tool")

    private fun mac() = StandInMac("""{"pullRequests":true,"issues":true}""").apply {
        projects = repositories.map { (id, name) ->
            val origin = if (id == "f") ""","origin":{"canonicalKey":"github.com/sam/tool","displayName":"sam/tool"}""" else ""
            """{"id":"$id","title":"${name.substringAfter('/')}","workspaceRoot":"/Users/sam/$id","createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}","repositoryIdentity":{"canonicalKey":"github.com/$name","displayName":"$name","provider":"github","owner":"${name.substringBefore('/')}","name":"${name.substringAfter('/')}"$origin}}"""
        }
        val now = System.currentTimeMillis()
        answers["pullRequests.list"] = { asked ->
            // As the real one does: only the projects it was asked about.
            val only = asked["projectIds"].arr()?.map { it.str() }
            val rows = repositories.filter { only == null || it.first in only }.flatMapIndexed { at, (id, name) ->
                (1..if (id == "f") 3 else 1).map { number -> """{"provider":"github","host":"github.com","projectId":"$id","projectTitle":"$id","repository":"$name","number":$number,"title":"Change $number of ${name.substringAfter('/')}","url":"https://github.com/$name/pull/$number","author":{"login":"ivy"},"state":"open","createdAt":"${Instant.ofEpochMilli(now - 900_000)}","updatedAt":"${Instant.ofEpochMilli(now - 60_000L * (at * 5 + number))}"}""" }
            }
            json("""{"viewers":{"github.com":"sam"},"providers":[{"host":"github.com","kind":"github","searchesOnHost":true,"projectCount":4,"configured":true}],"entries":[${rows.joinToString()}],"errors":[]}""")
        }
        answers["issues.list"] = { asked ->
            val without = asked["excludeProjectIds"].arr().orEmpty().map { it.str() }
            fun issue(id: String, tracker: String, host: String, scope: String, key: String) = """{"projectId":"$id","projectTitle":"$id","tracker":"$tracker","host":"$host","scope":"$scope","key":"$key","displayKey":"${if (tracker == "github") "#$key" else key}","title":"Trouble with ${scope.substringAfter('/')}","url":"https://$host/$scope/issues/$key","state":{"category":"open","name":"Open"},"createdAt":"${Instant.ofEpochMilli(now - 900_000)}","updatedAt":"${Instant.ofEpochMilli(now - 60_000)}"}"""
            val rows = repositories.filter { it.first !in without }.map { (id, name) -> issue(id, "github", "github.com", name, "7") } + if ("w" in without) emptyList() else listOf(issue("w", "linear", "linear.app", "OPS", "OPS-3"))
            json("""{"viewers":{"github.com":"sam"},"trackers":[{"tracker":"github","host":"github.com","configured":true},{"tracker":"linear","host":"linear.app","configured":true}],"entries":[${rows.joinToString()}]}""")
        }
        answers["issueTrackers.list"] = { json("""{"trackers":[],"bindings":{"w":{"tracker":"linear","scope":"OPS"}}}""") }
        answers["pullRequests.listStats"] = { json("""{"stats":[]}""") }
        answers["pullRequests.invalidate"] = { json("{}") }
    }

    /** What the next start of the app would read. The settings of this one stay in memory for as long as the test runs. */
    private fun Phone.savedChoice(): RepositoryChoice {
        val once = CoroutineScope(Job())
        return try { Prefs(File(app.filesDir, "prefs.json"), once)[ReviewPrefs.repositories] } finally { once.cancel() }
    }

    private fun Phone.open() { tap("Filter", 700); tap("Repositories", 700) }

    @Test @Config(sdk = [35])
    fun `one that only its pull requests tell of can be left out, and chosen again`() = mac().use { mac ->
        mac.projects = listOf("""{"id":"p","title":"shop","workspaceRoot":"/Users/sam/p","createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}","trackedFolders":[{"path":"/Users/sam/tool"}],"repositoryIdentity":{"canonicalKey":"github.com/sam/shop","displayName":"sam/shop","provider":"github"}}""")
        val at = Instant.now().minusSeconds(60)
        fun row(repository: String, number: Int) = """{"provider":"github","host":"github.com","projectId":"p","projectTitle":"p","repository":"$repository","number":$number,"title":"Change $number of ${repository.substringAfter('/')}","url":"https://github.com/$repository/pull/$number","author":{"login":"ivy"},"state":"open","createdAt":"$at","updatedAt":"$at"}"""
        mac.answers["pullRequests.list"] = {
            json("""{"viewers":{"github.com":"sam"},"providers":[{"host":"github.com","kind":"github","searchesOnHost":true,"projectCount":1,"configured":true}],"entries":[${(1..20).map { row("upstream/tool", it) }.joinToString()},${row("sam/shop", 1)}],"errors":[],"truncated":true,"nextCursors":{"github.com upstream/tool":"2"}}""")
        }
        with(Phone()) {
            join(mac)
            go("Pull requests"); until("both") { sees("21+ open") }; turn(500)
            open(); tap("upstream/tool", 900); assertTrue("still there to be chosen: ${words()}", sees("upstream/tool")); back(700); if (sees("Labels")) back(700)
            until("one, and no more to come") { sees("1 open") && !sees("1+ open") }
            turn(1_500)
            assertEquals("nobody reads on in it", 0, mac.asked("pullRequests.list").takeLast(2).count { "cursors" in it })
            tap("1 repository is not shown", 900); tap("upstream/tool", 900); back(900)
            until("both again") { sees("21+ open") }
            end()
        }
    }

    @Test
    fun `whoever is left out is not even asked about, and the list says so`() = mac().use { mac ->
        with(Phone()) {
            join(mac)
            go("Pull requests"); until("all of them") { sees("6 open") }; turn(600); shot("repositories-all")
            assertFalse("nothing is left out", words().any { "not shown" in it })

            open(); shot("repositories-pick")
            assertTrue("a fork names the own copy: ${words()}", sees("upstream/tool") && sees("Your copy: sam/tool"))
            tap("upstream/tool", 900); shot("repositories-less")
            back(700); if (sees("Reset filters") || sees("Labels")) back(700)
            until("only the own ones") { sees("3 open") && !sees("Change 1 of tool") }
            assertEquals("the others are not asked about", listOf("p", "q", "w"), mac.asked("pullRequests.list").last()["projectIds"].arr()?.map { it.str() })
            assertTrue("said where the list ends: ${words()}", sees("1 repository is not shown"))
            shot("repositories-own")

            // One owner at once, from the line at the end.
            tap("1 repository is not shown", 900); tap("sam", 900); shot("repositories-owner"); back(900)
            until("the company's") { sees("1 open") && sees("Change 1 of app") }
            assertEquals(listOf("w"), mac.asked("pullRequests.list").last()["projectIds"].arr()?.map { it.str() })

            tap("3 repositories are not shown", 900); tap("acme/app", 900); back(900)
            until("nothing is chosen") { sees("No repository is chosen") }; shot("repositories-none")
            tap("Choose repositories", 900); tap("sam", 900); back(900)
            until("the own ones again") { sees("2 open") }

            // Issues have the same choice. A tracker without repositories stays, whatever is chosen.
            go("Issues"); until("the own ones, and the team's") { sees("Trouble with shop") && sees("Trouble with OPS") }; turn(500); shot("repositories-issues")
            assertFalse("${words()}", sees("Trouble with tool") || sees("Trouble with app"))
            assertEquals("the one with a tracker of its own is still read", listOf("f"), mac.asked("issues.list").last()["excludeProjectIds"].arr()?.map { it.str() })
            assertTrue("${words()}", sees("2 repositories are not shown"))
            tap("Filter", 700); shot("repositories-issues-menu"); tap("Repositories", 700); tap("acme/app", 900); back(700); if (sees("Labels")) back(700)
            until("the company's, too") { sees("Trouble with app") && !sees("Trouble with tool") }
            go("Pull requests"); until("also here") { sees("3 open") }

            // The next start of the app finds it.
            val chosen = graph.prefs[ReviewPrefs.repositories]
            assertEquals(listOf("upstream/tool"), repositories.map { it.second }.filterNot { chosen.shows("github.com/$it") })
            until("it is saved") { savedChoice() == chosen }
            // Screens that begin anew show the same.
            recreate(); go("Pull requests"); until("still the same ones") { sees("3 open") }

            // Filters that are reset leave it alone.
            fun controls() = graph.prefs[ReviewPrefs.pullControls].values
            tap("Filter", 700); tap("Order", 700); tap("Newest created", 900)
            until("something to reset") { controls().any { it.sort == "created" } }
            tap("Filter", 700); tap("Reset filters", 900)
            until("nothing is filtered") { controls().all { it == PullListControls() } }; turn(700)
            assertEquals(chosen, graph.prefs[ReviewPrefs.repositories])
            assertTrue("${words()}", sees("3 open") && sees("1 repository is not shown") && !sees("Change 1 of tool"))
            assertEquals(listOf("p", "q", "w"), mac.asked("pullRequests.list").last()["projectIds"].arr()?.map { it.str() })
            end()
        }
    }
}
