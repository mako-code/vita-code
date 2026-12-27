package dev.mako.vita.protocol.play

import java.time.LocalDate
import java.util.stream.Collectors
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val Hour = 60 * 60_000L
private const val Days = 180

/** How somebody spends the days on which they are there. Each number is what is there to be done on such a day. */
private class Person(
    val name: String,
    /** Whether they are there on this day, 0 being a Monday. */
    val there: (Int, Random) -> Boolean,
    val messages: IntRange,
    val results: IntRange,
    val requests: IntRange,
    /** The chance of a merge and of a review, tried [tries] times. */
    val pulls: Double,
    val tries: Int,
    /** The chance that they look after the pet, and that they look at its wishes. */
    val cares: Double,
    /** Some of what they write they write at a computer. */
    val atComputer: Double = 0.2,
    val cheats: Boolean = false,
)

private val workdays: (Int, Random) -> Boolean = { day, chance -> day % 7 < 5 || chance.nextInt(4) == 0 }

/**
 * Six people over 180 days. More accounts and computers mean that no agent ever makes them wait: there are three times as
 * many results and requests, half as many messages again, and more pull requests. It is all fed in as deeds, for the rules
 * do not know an account. What agents do by themselves is no deed, so there is nothing of it to feed in.
 */
private val people = listOf(
    Person("Once a week", { day, _ -> day % 7 == 2 }, 4..8, 2..4, 0..3, 0.1, 1, 0.5),
    Person("A few messages a day", { _, chance -> chance.nextInt(8) != 0 }, 2..5, 1..3, 0..2, 0.05, 1, 0.4),
    Person("An ordinary day", workdays, 6..14, 3..7, 2..5, 0.25, 1, 0.5),
    Person("A heavy day", workdays, 30..60, 10..20, 6..14, 0.6, 3, 0.5),
    Person("Heavy, five accounts, three computers", workdays, 45..90, 30..60, 18..42, 0.8, 5, 0.5, atComputer = 0.7),
    Person("Cheats", { _, _ -> true }, 400..400, 0..0, 0..0, 0.0, 0, 1.0, cheats = true),
)

/** The same hands with five accounts: as many messages, but three times as many agents that answer and ask. */
private fun Person.withMachines() = Person(name, there, messages, results.first * 3..results.last * 3, requests.first * 3..requests.last * 3, pulls, tries, cares, atComputer)

private class Outcome(val name: String, val total: Long, val days: Int, val opened: Int, val best: Int, val reached: Map<Int, Int>, val badges: Int, val finds: Int, val level: Int)

private fun live(person: Person, days: Int = Days, seed: Int = 1): Outcome {
    val chance = Random(seed * 1000 + person.name.length)
    val start = LocalDate.of(2026, 1, 5).toEpochDay()
    var growth = Growth()
    var next = 0
    var opened = 0
    var best = 0
    val reached = LinkedHashMap<Int, Int>()

    for (index in 0 until days) {
        if (!person.there(index, chance)) continue
        opened++
        val midnight = (start + index) * 24 * Hour
        var gained = 0
        var ahead = 0L

        fun did(deed: Deed, time: Long, how: Set<How> = emptySet(), words: Int? = null, phone: Boolean = true) {
            val at = time + ahead
            // The phone has been on since the first day.
            val ran = if (phone) time - start * 24 * Hour else null
            val grown = growth.after(Did(deed, "k${next++}", at, Math.floorDiv(at, 24 * Hour), how, ran, words, if (phone) 1 else null), "nook")
            growth = grown.growth
            gained += grown.gained
        }

        fun moment() = midnight + 8 * Hour + chance.nextLong(11 * Hour)
        val plan = ArrayList<Pair<Long, () -> Unit>>()
        fun plan(many: Int, what: (Long) -> Unit) = repeat(many) { moment().let { time -> plan += time to { what(time) } } }

        if (person.cheats) {
            // One letter after another, and the date set on after every thirty.
            val from = midnight + 9 * Hour
            repeat(person.messages.first) { i ->
                if (i % 30 == 29) ahead += 24 * Hour
                did(Deed.Message, from + i * 21_000L, words = i)
            }
            ahead = 0
        } else {
            plan(person.messages.random(chance)) { did(Deed.Message, it, words = next, phone = chance.nextDouble() >= person.atComputer) }
            plan(person.results.random(chance)) { did(Deed.Read, it) }
            plan(person.requests.random(chance)) { did(Deed.Answer, it, setOf(How.Question)) }
            plan(chance.nextInt(4)) { did(Deed.Settle, it) }
            repeat(person.tries) {
                if (chance.nextDouble() < person.pulls) plan(1) { did(Deed.Merge, it, setOf(How.Green)) }
                if (chance.nextDouble() < person.pulls) plan(1) { did(Deed.Review, it, setOf(How.Approves)) }
            }
        }
        if (chance.nextDouble() < person.cares) plan(1) { time ->
            did(Deed.Care, time, setOf(How.Stroke))
            did(Deed.Care, time + 20_000, setOf(How.Treat))
        }
        plan.sortedBy { it.first }.forEach { it.second() }
        best = maxOf(best, gained)
        for (level in 1..growth.of("nook").level) reached.putIfAbsent(level, index + 1)
    }
    return Outcome(person.name, growth.of("nook").total, days, opened, best, reached, growth.earned.values.sumOf { it.size }, growth.finds.size, growth.of("nook").level)
}

private const val Runs = 20

/** What each of [people] has in the end on average, over the same [Runs] seeds. No life depends on another, so every core lives some. */
private fun averages(people: List<Person>): Map<Person, Double> =
    people.flatMap { person -> (1..Runs).map { person to it } }.parallelStream().map { (person, seed) -> person to live(person, seed = seed).total }
        .collect(Collectors.toList()).groupBy({ it.first }, { it.second }).mapValues { it.value.average() }

class BalanceTest {
    private fun of(name: String) = lives.first { it.name == name }

    @Test
    fun `nobody gets far ahead with more machines, and nobody by cheating`() {
        println("%-38s %5s %6s %6s %5s %6s %5s  %s".format("180 days", "there", "a day", "best", "level", "steps", "finds", "day of level 5, 10, 20, 25, 30"))
        for (one in lives) println("%-38s %5d %6d %6d %5d %6d %5d  %s".format(one.name, one.opened, one.total / one.opened, one.best, one.level, one.badges, one.finds, listOf(5, 10, 20, 25, 30).joinToString { "${one.reached[it] ?: "-"}" }))
        val pairs = people.dropLast(1).map { it to it.withMachines() }
        val average = averages(pairs.flatMap { it.toList() })
        val heavy = average.getValue(people[3])
        val many = average.getValue(people[4])
        println("Five accounts against one, $Runs runs: %.3f".format(many / heavy))
        for ((person, machines) in pairs) {
            val one = average.getValue(person)
            val more = average.getValue(machines)
            println("%s, three times the agents: %.3f".format(person.name, more / one))
            assertTrue("${person.name}: $more of $one", more <= one * 1.1)
        }
        assertTrue("$many of $heavy", many <= heavy * 1.1)
        assertTrue(of("Cheats").total < of("A heavy day").total)
        assertTrue(lives.all { it.best <= DayMost })
    }

    @Test
    fun `an ordinary day goes as fast as it was promised`() {
        // The promise counts days somebody is there.
        val daily = Person("An ordinary day", { _, _ -> true }, 6..14, 3..7, 2..5, 0.25, 1, 0.5)
        val one = live(daily, days = 400)
        println("An ordinary day, every day: ${one.total / one.opened} a day, levels ${listOf(5, 10, 20, 30, 40, 50).associateWith { one.reached[it] }}")
        assertTrue("${one.total / one.opened}", one.total / one.opened in 135..165)
        assertTrue("${one.reached}", one.reached.getValue(5) in 3..4 && one.reached.getValue(10) in 10..13 && one.reached.getValue(20) in 38..46 && one.reached.getValue(30) in 85..100 && one.reached.getValue(50) in 230..270)
    }

    @Test
    fun `a little every day is worth more than a lot at once`() {
        val little = of("A few messages a day")
        assertTrue(little.total / little.opened * 7 > 2 * DayMost)
        assertEquals(26, of("Once a week").opened)
        assertTrue(of("Once a week").level >= 10)
    }

    private companion object {
        /** The same for every test, and none of them changes one. */
        val lives by lazy { people.map(::live) }
    }
}
