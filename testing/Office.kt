package dev.mako.vita.code.testing

import java.time.Instant
import kotlin.math.abs
import kotlin.random.Random

/** Two computers full of agents that begin, ask, go on, end and fail all the time, the same way in every run. */
class Office(seed: Int, count: Int = 30) : AutoCloseable {
    val macs = listOf(StandInMac(), StandInMac(id = "second", label = "Attic Mac"))
    private val chance = Random(seed)
    private enum class Does { Works, Asks, Rests, Failed }
    private class Agent(val id: String, val title: String, val mac: StandInMac, var does: Does, var run: Int = 1, var since: Long, var ended: Long)

    private val began = System.currentTimeMillis()
    private val agents = List(count) {
        val does = if (it % 5 == 0) Does.Asks else if (it % 5 < 3) Does.Works else Does.Rests
        Agent("t%02d".format(it), "Task %02d".format(it), macs[it % 2], if (it > 10) Does.Rests else does, since = began - (count - it) * 61_000L, ended = began - it * 300_000L)
    }

    init { agents.forEach(::tell) }

    fun state(id: Int) = agents[id].does.name
    fun ends(id: Int) = turn(agents[id], Does.Rests)
    fun works(id: Int) = turn(agents[id], Does.Works)
    fun asks(id: Int) = turn(agents[id], Does.Asks)

    private fun turn(agent: Agent, does: Does) {
        val now = System.currentTimeMillis()
        if (agent.does != Does.Asks && agent.does != Does.Works) { agent.run++; agent.since = now }
        if (does == Does.Rests || does == Does.Failed) agent.ended = now
        agent.does = does
        tell(agent)
    }

    /** One of them does something else. Answers what. */
    fun next(): String {
        val agent = agents[chance.nextInt(agents.size / 2)]
        val to = when (agent.does) {
            Does.Works -> listOf(Does.Works, Does.Works, Does.Rests, Does.Asks, Does.Failed).random(chance)
            Does.Asks -> listOf(Does.Works, Does.Rests).random(chance)
            else -> Does.Works
        }
        val from = agent.does
        if (from == Does.Works && to == Does.Works) agent.since = System.currentTimeMillis()
        turn(agent, to)
        return "${agent.title} $from -> $to"
    }

    private fun at(time: Long) = Instant.ofEpochMilli(time).toString()

    private fun tell(agent: Agent) = with(agent) {
        val r = "$id-r$run"
        val busy = does == Does.Works || does == Does.Asks
        val row = buildString {
            append("""{"title":"$title","latestRunId":"$r","latestRunRequestedAt":"${at(since)}","latestRunStartedAt":"${at(since)}","lastVisitedAt":"${at(began - 60_000)}","updatedAt":"${at(System.currentTimeMillis())}"""")
            if (busy) append(""","status":"running","activityRunStatus":"running","activeRunId":"$r","activityRunStartedAt":"${at(since)}"""")
            else append(""","status":"${if (does == Does.Failed) "failed" else "completed"}","latestRunCompletedAt":"${at(ended)}","latestVisibleMessage":{"id":"$r-m","role":"assistant","text":"It is done, and all of the tests pass.","updatedAt":"${at(ended)}"}""")
            if (does == Does.Asks) append(""","pendingRuntimeRequest":{"id":"$r-q","kind":"command","createdAt":"${at(since)}"}""")
            append("}")
        }
        val runs = """"runs":[{"id":"$r","ordinal":$run,"status":"${if (busy) "running" else "completed"}","userMessageId":"u1","requestedAt":"${at(since)}","startedAt":"${at(since)}"}]"""
        val asked = if (does != Does.Asks) "" else ""","runtimeRequests":[{"id":"$r-q","kind":"command","status":"pending","createdAt":"${at(since)}","responseCapability":{"type":"live"}}],"visibleTurnItems":[{"visibility":"local","sourceThreadId":"$id","sourceItemId":"$r-i","item":{"id":"$r-i","threadId":"$id","runId":"$r","ordinal":2,"status":"in_progress","updatedAt":"${at(since)}","requestId":"$r-q","type":"approval_request","requestKind":"command","prompt":"make $id"}}]"""
        mac.thread(id, row, "{$runs$asked}")
    }

    override fun close() = macs.forEach { it.close() }
}

/** Where things lie, frame by frame, and which of them moved. */
class Moves(private val height: Float) {
    class Move(val row: String, val at: Long, val from: Float, var to: Float, var last: Long)

    private val began = System.currentTimeMillis()
    val now get() = System.currentTimeMillis() - began
    val all = ArrayList<Move>()
    var places = emptyMap<String, Float>()
        private set

    fun see(seen: Map<String, Float>) {
        for ((name, y) in seen) {
            val was = places[name] ?: continue
            if (abs(y - was) < 0.4f || (was !in 0f..height && y !in 0f..height)) continue
            val going = all.lastOrNull { it.row == name && now - it.last < 90 }
            if (going != null) { going.to = y; going.last = now } else all += Move(name, now, was, y, now)
        }
        places = seen
    }

    fun since(count: Int) = all.drop(count).filter { abs(it.to - it.from) > 1f }.map { "${it.row} ${it.from.toInt()}→${it.to.toInt()} at ${it.at}" }

    /** How often the list changed, however many rows moved with it. */
    fun times(count: Int = 0) = all.drop(count).filter { abs(it.to - it.from) > 1f }.map { it.at }.sorted().fold(emptyList<Long>()) { all, at -> if (all.isEmpty() || at - all.last() > 250) all + at else all }.size

    fun tell(title: String, from: Int = 0) {
        val seen = all.drop(from).filter { abs(it.to - it.from) > 1f }
        println("== $title: ${seen.size} movements at ${times(from)} times")
        seen.groupBy { it.at / 200 }.forEach { (_, some) -> println("  %6d ms  %s".format(some[0].at, some.joinToString { "${it.row} ${it.from.toInt()}→${it.to.toInt()}" })) }
    }
}
