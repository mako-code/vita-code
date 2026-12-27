package dev.mako.vita.code

import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.testing.Crowd
import dev.mako.vita.code.testing.Memory
import dev.mako.vita.protocol.Shell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What the app keeps and what it makes and throws away, on a computer with much work. A phone ran out of memory
 * over it: patterns made for every update held native memory faster than Android gave it back, and pages kept old
 * configurations.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MemoryTest {
    @Test
    fun `five thousand updates leave nothing behind and make no pattern`() = Crowd().use { crowd ->
        with(Phone()) {
            val host = join(crowd.mac)
            until("Home") { on("Home") && seen(graph, host) >= 0 }
            fun say(count: Int, each: () -> Unit = {}) {
                repeat(count) {
                    val sequence = crowd.next(plain = true)
                    within("update $it is taken") { host.shell.value.sequence >= sequence }
                    each()
                }
            }
            say(600); turn(3_000)
            val before = Memory.retained()
            say(5_000) { }
            turn(3_000)
            val after = Memory.retained()
            println("retained: ${mb(before)} before, ${mb(after)} after")

            // One after another, each until Home has it. Only so none is passed over, and what it costs is its own.
            fun step(count: Int) = repeat(count) {
                val sequence = crowd.next(plain = true)
                within("Home has update $it") { seen(graph, host) >= sequence }
            }
            Memory.profile("updates") { step(120) }
            var spent = 0L
            var steps = 0
            val made = HashMap<String, Long>()
            // In a reused worker less of the heap may be free between two collections.
            // Keep the sample floor and per-update bounds even when batches must shrink.
            var batch = 6
            for (attempt in 1..40) {
                val ran = Memory.collections()
                val old = Memory.count(Pattern, Matcher, dead = true)
                assertTrue("the histogram includes the existing patterns", old.getValue(Pattern) > 0)
                val start = Memory.allocated()
                step(batch)
                val end = Memory.allocated()
                val now = Memory.count(Pattern, Matcher, dead = true)
                // What was collected in between can't be counted any more.
                if (Memory.collections() != ran) {
                    if (steps < 30 && attempt % 4 == 0) batch = (batch / 2).coerceAtLeast(1)
                    continue
                }
                steps += batch
                spent += end - start
                now.forEach { (name, count) -> made.merge(name, count - old.getValue(name), Long::plus) }
                if (steps >= 60) break
            }
            if (System.getenv("VITA_PROFILE") != null) { Memory.retained(); step(12); Memory.dump("matchers", dead = true) }
            println("per update: ${spent / steps.coerceAtLeast(1) / 1_000} KB over $steps updates, made: $made")

            // Out of sight, the watch goes on and the pages don't.
            leave(); elapsed(6_500)
            val last = seen(graph, host)
            val start = Memory.allocated()
            say(200)
            val unseen = (Memory.allocated() - start) / 200_000
            println("out of sight: $unseen KB per update")
            assertEquals("Home is not built while nobody sees it", last, seen(graph, host))
            end()
            assertTrue("$steps updates counted", steps >= 30)
            assertTrue("${mb(before)} before, ${mb(after)} after", after - before < 10_000_000)
            assertEquals("patterns made", 0L, made[Pattern])
            // It takes about 900 KB, and 200 out of sight, with what the stand-in needs to say it. One more pass that
            // writes a text for each of the 2,300 threads or 80 projects adds up to 1,000, which has to be noticed.
            assertTrue("${spent / steps / 1_000} KB per update", spent / steps < 1_500_000)
            assertTrue("$unseen KB per update out of sight", unseen < 500)
        }
    }
}

/** Exercise retention across repeated visits to every section of the app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GivesBackTest {
    @Test
    fun `every place gives back what it took`() = Crowd().use { crowd ->
        with(Phone()) {
            // The stand-in lives in the same machine and keeps what it says as JSON.
            val said = Memory.count(Literal).getValue(Literal)
            val host = join(crowd.mac)
            until("Home") { on("Home") && seen(graph, host) >= 0 }
            turn(1_000)
            var version = 0
            fun news() { crowd.checkAgents(++version); crowd.press(version); turn(300) }
            fun tour() {
                for (link in listOf("threads", "pull-requests", "issues", "settings/usage", "settings", "new", "home")) {
                    follow("vitacode://$link"); turn(500); news()
                }
                follow("vitacode://threads/${host.id}/t3"); turn(700); news()
                repeat(6) { if (!on("Home")) back() }
                follow("vitacode://home"); turn(6_000)
            }
            fun now(name: String) = (Memory.retained() to Memory.count(Literal).getValue(Literal) - said).also { println("$name: ${mb(it.first)}, ${it.second} JSON literals") }
            now("at first")
            tour(); val once = now("after one tour")
            tour(); val twice = now("after two")
            end()
            assertTrue("the conversation is included in the live histogram", twice.second > 0)
            assertTrue("${mb(once.first)} after one tour, ${mb(twice.first)} after two", twice.first - once.first < 10_000_000)
            assertTrue("${twice.second} JSON literals are kept", twice.second < 20_000)
        }
    }
}

private const val Pattern = "java.util.regex.Pattern"
private const val Matcher = "java.util.regex.Matcher"
private const val Literal = "kotlinx.serialization.json.JsonLiteral"

private fun mb(bytes: Long) = "%.1f MB".format(bytes / 1e6)

private fun within(what: String, ready: () -> Boolean) {
    val end = System.nanoTime() + 20_000_000_000
    while (!ready()) { if (System.nanoTime() > end) throw AssertionError("Never happened: $what"); Thread.sleep(0, 200_000) }
}

/** The update Home was last built from. */
private fun seen(graph: Graph, host: EnvironmentConnection): Long {
    val snapshot = store(graph).let { it.javaClass.getMethod("getSnapshot").invoke(it) }
    val machine = (snapshot.javaClass.getMethod("getMachines").invoke(snapshot) as Map<*, *>)[host.id] ?: return -1
    return (machine.javaClass.getMethod("getShell").apply { isAccessible = true }.invoke(machine) as Shell).sequence
}

private fun store(graph: Graph): Any {
    val type = Class.forName("dev.mako.vita.code.home.HomeStore")
    val companion = type.getField("Companion").get(null)
    return companion.javaClass.getMethod("of", Graph::class.java).invoke(companion, graph)
}
