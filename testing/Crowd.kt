package dev.mako.vita.code.testing

import java.time.Instant

/** A computer as somebody with much work has it: 80 projects and 2,300 threads, nearly all of them subagents, and ten agents at work. */
class Crowd(private val projects: Int = 80, private val threads: Int = 2_300, listed: Int = 240) : AutoCloseable {
    val mac = StandInMac()
    private val began = System.currentTimeMillis() - 3_600_000L * 24
    private var sequence = 1_000_000L
    private var told = 0

    private fun at(time: Long) = Instant.ofEpochMilli(time).toString()
    private fun ago(minutes: Int) = at(System.currentTimeMillis() - minutes * 60_000L)

    private fun row(index: Int, listed: Int): String {
        val busy = index < Agents
        val task = index >= listed
        return """{"title":"Task $index: tidy up the way orders are written","projectId":"p${index % projects}","branch":"agent/task-$index","worktreePath":"/Users/sam/worktrees/task-$index","latestRunId":"r$index",
            "latestRunRequestedAt":"${ago(index + 30)}","latestRunStartedAt":"${ago(index + 30)}","latestUserMessageAt":"${ago(index + 30)}","latestUserAuthoredMessageAt":"${ago(index + 30)}","itemCount":${index % 90},"updatedAt":"${ago(index + 2)}",
            ${if (task) """"lineage":{"parentThreadId":"t${index % listed}","rootThreadId":"t${index % listed}","relationshipToParent":"subagent"},""" else ""}
            ${if (busy) """"status":"running","activityRunStatus":"running","activeRunId":"r$index","activityRunStartedAt":"${ago(index + 30)}"""" else """"status":"completed","latestRunCompletedAt":"${ago(index + 2)}","latestVisibleMessage":{"id":"m$index","role":"assistant","text":"Done. The orders are written in one place now, and the tests pass.","updatedAt":"${ago(index + 2)}"}"""}}"""
    }

    private fun skills(from: Int, count: Int) = (from until from + count).joinToString(",") {
        """{"name":"skill-$it","description":"Use when something of the kind $it has to be done, and not for anything else. It says how, step by step, with what to look at first.","path":"/Users/sam/.skills/skill-$it/SKILL.md","scope":"user","enabled":true,"displayName":"Skill $it","shortDescription":"Does what $it asks for"}"""
    }
    private val commands = (0 until 40).joinToString(",") { """{"name":"command-$it","description":"Runs what the command $it stands for in this folder","input":{"hint":"what to do"}}""" }

    /** Every account knows its skills once for the machine and once for each folder, as by the real one. */
    fun providers(version: Int): String = (0 until 6).joinToString(",", "[", "]") { account ->
        val models = (0 until 20).joinToString(",") { """{"slug":"model-$it","name":"Model $it","isDefault":${it == 0},"capabilities":{"optionDescriptors":[{"id":"effort","label":"Effort","type":"select","options":[{"id":"low","label":"Low"},{"id":"high","label":"High","isDefault":true}]}]}}""" }
        val folders = (0 until 8).joinToString(",") { """{"cwd":"/Users/sam/project-$it","checkedAt":"${at(began)}","slashCommands":[$commands],"skills":[${skills(0, 90)}]}""" }
        """{"instanceId":"account-$account","driver":"${if (account % 2 == 0) "claudeAgent" else "codex"}","displayName":"Account $account","enabled":true,"installed":true,"status":"ready","version":"1.0.$version","checkedAt":"${at(began + version * 1_000L)}","auth":{"status":"authenticated","email":"sam$account@example.com"},
            "models":[$models],"slashCommands":[$commands],"skills":[${skills(0, 90)}],"workspaceSnapshots":[$folders],
            "usageLimits":{"checkedAt":"${at(began)}","windows":[{"id":"five_hour","kind":"session","label":"Session","usedPercent":${20 + version % 50},"resetsAt":"${at(System.currentTimeMillis() + 3_600_000)}"}]}}"""
    }

    init {
        mac.projects = List(projects) {
            """{"id":"p$it","title":"Project $it","workspaceRoot":"/Users/sam/work/project-$it","createdAt":"${at(began)}","updatedAt":"${at(began + it)}",
                "repositoryIdentity":{"canonicalKey":"github.com/sam/project-$it","displayName":"sam/project-$it","name":"project-$it","rootPath":"/Users/sam/work/project-$it"}}"""
        }
        repeat(threads) { mac.thread("t$it", row(it, listed)) }
        mac.config = json("""{"environment":{"serverVersion":"1.0.0","capabilities":{}},"cwd":"/Users/sam","settings":{"defaultModelSelection":{"instanceId":"account-0","model":"model-0"}},"scratchWorkspaceRoot":"/Users/sam/scratch","providers":${providers(0)}}""")
    }

    private val listed = listed

    /**
     * What a busy computer says next, one kind after another. Answers the sequence it said it under. The phone takes its
     * time with what changes nothing one can see, so for whoever waits for each of them every one can be [plain] to see.
     */
    fun next(plain: Boolean = false): Long {
        val turn = told++
        val agent = turn % Agents
        val now = at(System.currentTimeMillis())
        val seq = ++sequence
        val shell = when (turn % 6) {
            0, 3 -> """{"kind":"thread.patched","location":"active","sequence":$seq,"threadId":"t$agent","patch":{${if (plain) """"title":"Task $agent, step $turn",""" else ""}"updatedAt":"$now","itemCount":$turn,"latestVisibleMessage":{"id":"m$turn","role":"assistant","text":"Step $turn: I am looking at how the orders are written.","updatedAt":"$now"}}}"""
            1 -> """{"kind":"thread.patched","location":"active","sequence":$seq,"threadId":"t${listed + turn % (threads - listed)}","patch":{"updatedAt":"$now","status":"running","activityRunStatus":"running","activeRunId":"a$turn"}}"""
            2 -> """{"kind":"thread.patched","location":"active","sequence":$seq,"threadId":"t${listed + (turn - 1) % (threads - listed)}","patch":{"updatedAt":"$now","status":"completed","activityRunStatus":null,"activeRunId":null,"latestRunCompletedAt":"$now"}}"""
            4 -> """{"kind":"thread.updated","location":"active","sequence":$seq,"thread":${json(StandInMac.row("t$agent", row(agent, listed)))}}"""
            else -> if (turn % 60 == 5) """{"kind":"project.updated","sequence":$seq,"project":{"id":"p$agent","title":"Project $agent","workspaceRoot":"/Users/sam/work/project-$agent","createdAt":"${at(began)}","updatedAt":"$now"}}"""
            else if (plain) """{"kind":"thread.patched","location":"active","sequence":$seq,"threadId":"t$agent","patch":{"title":"Task $agent, once more $turn"}}"""
            else """{"kind":"cursor","sequence":$seq}"""
        }
        mac.push("orchestration.subscribeShell", json(shell))
        return seq
    }

    /** The agents were looked at again, and next to nothing is new. */
    fun checkAgents(version: Int) = mac.push("subscribeServerConfig", json("""{"version":1,"type":"providerStatuses","payload":{"providers":${providers(version)}}}"""))
    fun press(level: Int) = mac.push("subscribeServerConfig", json("""{"version":1,"type":"hostPressureUpdated","payload":{"level":"high","sampledAt":"${at(began + level)}"}}"""))

    override fun close() = mac.close()

    private companion object { const val Agents = 10 }
}
