package dev.mako.vita.protocol

import java.time.Instant
import java.time.ZoneId

const val SettledFirstCount = 10
const val SettledPageCount = 25
const val FolderPreviewCount = 6

/** What the hidden threads of a closed folder or group want, the most urgent first. */
enum class HiddenSignal { NeedsYou, Failed, Working, Done }

fun hiddenSignal(threads: List<HomeThread>): HiddenSignal? = threads.mapNotNull { thread ->
    when (thread.shell.status(connected = true, connecting = false, thread.child, thread.remoteWorking)) {
        ThreadStatus.Input, ThreadStatus.Action, ThreadStatus.Approval, ThreadStatus.Request, ThreadStatus.Limited -> HiddenSignal.NeedsYou
        ThreadStatus.Failed -> HiddenSignal.Failed
        ThreadStatus.Working, ThreadStatus.Preparing, ThreadStatus.Waiting -> HiddenSignal.Working
        ThreadStatus.Done -> HiddenSignal.Done
        else -> null
    }
}.minOrNull()

/** Which facts differ inside a group. Its rows show only these. */
data class GroupDifferences(val machine: Boolean, val model: Boolean, val pull: Boolean, val project: Boolean)

fun groupDifferences(members: List<HomeThread>): GroupDifferences {
    fun differs(of: (HomeThread) -> Any?) = members.mapTo(HashSet(), of).size > 1
    return GroupDifferences(
        machine = differs { it.environmentId },
        model = differs { it.shell.modelSelection.instanceId to it.shell.modelSelection.model },
        pull = differs { it.shell.pullIdentity() },
        project = differs { it.projectKey },
    )
}

/** The name over the threads of a group in one section. */
data class GroupHeading(
    val group: ThreadGroup,
    val section: ThreadSection,
    val members: List<HomeThread>,
    /** More of the group is settled below what is loaded, so the count reads "3+". */
    val partial: Boolean,
    val open: Boolean,
    val signal: HiddenSignal?,
    val pulls: Int,
    /** Set when all of them wake together. */
    val wakeAt: Long?,
) {
    val key: String get() = "${section.name}:${group.id}"
}

/** A day a list of the newest threads is parted by. */
enum class ListDay { Today, Yesterday, Earlier }

sealed interface HomeEntry {
    data class Label(val section: ThreadSection, val count: SectionCount, val open: Boolean) : HomeEntry
    data class Day(val day: ListDay, val count: SectionCount, val open: Boolean) : HomeEntry
    data class Shelf(val section: ThreadSection, val count: Int, val open: Boolean, val news: SectionCount) : HomeEntry
    data class Heading(val heading: GroupHeading) : HomeEntry
    data class Folder(val scope: ProjectScope, val open: Boolean, val hidden: Int, val signal: HiddenSignal?, val count: SectionCount) : HomeEntry
    data class FolderMore(val scope: ProjectScope, val hidden: Int) : HomeEntry
    data class MoreSettled(val hidden: Int) : HomeEntry
    data class Row(
        val thread: HomeThread,
        val section: ThreadSection,
        val differences: GroupDifferences? = null,
        val lastOfGroup: Boolean = false,
        /** Its heading already says when it wakes. */
        val wakesWithGroup: Boolean = false,
    ) : HomeEntry
}

class HomeListInput(
    /** Threads in scope, without anything hidden. */
    val threads: List<HomeThread>,
    val now: Long,
    val queued: Set<String> = emptySet(),
    /** Threads that already stand on the board above the list. They count in their section and are not listed again. */
    val live: Set<String> = emptySet(),
    /** Set to list Active newest first, and not in the order the user gave it. */
    val inbox: InboxReturns.View? = null,
    /** Set to part Active by day. */
    val zone: ZoneId? = null,
    /** Set to group Active by project. */
    val folders: List<ProjectScope>? = null,
    val folderFilter: Boolean = false,
    val closedSections: Set<String> = emptySet(),
    val closedFolders: Set<String> = emptySet(),
    val fullFolders: Set<String> = emptySet(),
    val openShelves: Set<ThreadSection> = emptySet(),
    val toggledGroups: Set<String> = emptySet(),
    val openThread: String? = null,
    val settledLimit: Int = SettledFirstCount,
    val settledFrontier: SettledCursor? = null,
    val unloadedSettled: Int = 0,
)

class HomeListResult(
    val entries: List<HomeEntry>,
    /** Every section in list order, whether shown or not, with the threads of the board. */
    val sections: Map<ThreadSection, List<HomeThread>>,
    val listedSettled: Int,
    /** When the next snooze ends. */
    val nextWakeAt: Long?,
    /** The loaded threads behind each heading, including closed groups and the rest of a project preview. */
    val members: Map<String, List<String>>,
)

private val ThreadSection.parked: Boolean get() = this == ThreadSection.Snoozed || this == ThreadSection.Settled

/** Groups of sleeping and settled threads start closed. Pinned and Active share one memory per group. */
fun groupToggleKey(section: ThreadSection, groupId: String): String = if (section.parked) "${section.name.lowercase()}:$groupId" else groupId

fun groupOpen(section: ThreadSection, groupId: String, toggled: Set<String>) = (groupToggleKey(section, groupId) in toggled) == section.parked

fun sectionThreads(input: HomeListInput): Map<ThreadSection, List<HomeThread>> {
    val parts = ThreadSection.entries.associateWith { ArrayList<HomeThread>() }
    for (thread in input.threads) parts.getValue(thread.shell.section(input.now, thread.child, thread.key in input.queued)) += thread
    // One pinned member keeps its whole group in Pinned.
    val pinned = parts.getValue(ThreadSection.Pinned)
    val active = parts.getValue(ThreadSection.Active)
    val pinnedGroups = pinned.mapNotNullTo(HashSet()) { it.shell.group?.id }
    if (pinnedGroups.isNotEmpty()) {
        val (join, stay) = active.partition { it.shell.group?.id in pinnedGroups }
        pinned += join
        active.clear()
        active += stay
    }
    return mapOf(
        ThreadSection.Pinned to groupsTogether(sortPinned(pinned)),
        ThreadSection.Active to when {
            input.folders != null -> sortBySend(active)
            input.inbox != null -> groupsTogether(sortActive(active, input.inbox, input.threads), groupsFirst = true)
            else -> groupsTogether(sortActive(active, ArrangedOrder, input.threads), groupsFirst = true)
        },
        ThreadSection.Snoozed to groupsTogether(parts.getValue(ThreadSection.Snoozed).sortedBy { it.shell.snoozedUntil }, groupsFirst = true),
        ThreadSection.Settled to sortSettled(parts.getValue(ThreadSection.Settled)),
    )
}

fun homeList(input: HomeListInput): HomeListResult {
    val sections = sectionThreads(input)
    fun below(section: ThreadSection) = sections.getValue(section).let { all -> if (input.live.isEmpty()) all else all.filter { it.key !in input.live } }
    val icons = HashMap<String, ProjectIcon>()
    input.threads.forEach { thread -> thread.shell.group?.let { group -> group.icon?.let { icons.putIfAbsent(group.id, it) } } }
    val entries = ArrayList<HomeEntry>()
    val membership = HashMap<String, List<String>>()

    fun rows(section: ThreadSection, threads: List<HomeThread>, loaded: List<HomeThread> = threads) {
        val groups = threads.filter { it.shell.group != null }.groupBy { it.shell.group!!.id }
        val seen = HashSet<String>()
        for (thread in threads) {
            val group = thread.shell.group
            if (group == null) {
                entries += HomeEntry.Row(thread, section)
                continue
            }
            val members = groups.getValue(group.id)
            val open = groupOpen(section, group.id, input.toggledGroups)
            val wake = members[0].shell.snoozedUntil?.takeIf { at -> section == ThreadSection.Snoozed && members.all { it.shell.snoozedUntil == at } }
            if (seen.add(group.id)) {
                membership["group:${section.name}:${group.id}"] = members.map { it.key }
                entries += HomeEntry.Heading(
                    GroupHeading(
                        group.copy(icon = icons[group.id]), section, members,
                        partial = loaded.count { it.shell.group?.id == group.id } > members.size,
                        open = open, signal = if (open) null else hiddenSignal(members), pulls = pullCount(members), wakeAt = wake,
                    ),
                )
            }
            if (open || thread.key == input.openThread) {
                entries += HomeEntry.Row(thread, section, groupDifferences(members), lastOfGroup = !open || thread === members.last(), wakesWithGroup = wake != null)
            }
        }
    }

    // A thread opened beside the list or reached from elsewhere keeps just its own row.
    fun section(section: ThreadSection, threads: List<HomeThread>, day: ListDay? = null) {
        if (threads.isEmpty()) return
        val key = day?.let { "day:$it" } ?: "label:$section"
        val open = key !in input.closedSections
        membership[key] = threads.map { it.key }
        val count = threads.sectionCount()
        entries += if (day == null) HomeEntry.Label(section, count, open) else HomeEntry.Day(day, count, open)
        if (open) rows(section, threads)
        else threads.find { it.key == input.openThread }?.let { entries += HomeEntry.Row(it, section) }
    }

    val pinned = below(ThreadSection.Pinned)
    section(ThreadSection.Pinned, pinned)
    val active = below(ThreadSection.Active)
    if (input.folders != null) {
        folders(input, active, entries, membership)
    } else if (input.zone != null) {
        for ((day, threads) in byDay(active, input.now, input.zone) { input.inbox?.isPlaced(it) == true }) {
            section(ThreadSection.Active, threads, day)
        }
    } else {
        section(ThreadSection.Active, active)
    }
    val asleep = below(ThreadSection.Snoozed)
    if (asleep.isNotEmpty()) {
        membership["shelf:Snoozed"] = asleep.map { it.key }
        val open = ThreadSection.Snoozed in input.openShelves
        entries += HomeEntry.Shelf(ThreadSection.Snoozed, asleep.size, open, asleep.sectionCount())
        // A closed shelf still lists the thread that is open beside it.
        if (open) rows(ThreadSection.Snoozed, asleep) else asleep.filter { it.key == input.openThread }.forEach { entries += HomeEntry.Row(it, ThreadSection.Snoozed) }
    }
    val settled = below(ThreadSection.Settled)
    val listed = settled.filter { it.shell.isAbove(input.settledFrontier) }
    val count = settled.size + input.unloadedSettled
    if (count > 0) {
        membership["shelf:Settled"] = settled.map { it.key }
        val open = ThreadSection.Settled in input.openShelves
        entries += HomeEntry.Shelf(ThreadSection.Settled, count, open, settled.sectionCount(count))
        val shown = listed.take(input.settledLimit).let { page ->
            page + settled.filter { it.key == input.openThread && it !in page }
        }
        if (open) {
            rows(ThreadSection.Settled, groupsTogether(shown), settled)
            if (count > shown.size) entries += HomeEntry.MoreSettled(count - shown.size)
        } else {
            settled.filter { it.key == input.openThread }.forEach { entries += HomeEntry.Row(it, ThreadSection.Settled) }
        }
    }
    val nextWake = input.threads.mapNotNull { thread -> thread.shell.snoozedUntil?.takeIf { it > input.now } }.minOrNull()
    return HomeListResult(entries, sections, listed.size, nextWake, membership)
}

/**
 * The threads of each day, in the order they have. A group stays together, on the day of its newest thread. One the user
 * has [placed] stands with those it was put between, whatever day it is from.
 */
private fun byDay(threads: List<HomeThread>, now: Long, zone: ZoneId, placed: (HomeThread) -> Boolean): Map<ListDay, List<HomeThread>> {
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val since = today.atStartOfDay(zone).toInstant().toEpochMilli()
    val before = today.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    fun dayOf(thread: HomeThread) = thread.shell.lastActivityAt.let { if (it >= since) ListDay.Today else if (it >= before) ListDay.Yesterday else ListDay.Earlier }
    val groups = threads.filter { it.shell.group != null }.groupBy { it.shell.group!!.id }.mapValues { (_, members) -> members.minOf(::dayOf) }
    val days = HashMap<String, ListDay>()
    val loose = threads.filter { it.shell.group == null }
    // From the end, each knows the day of the next one that stands where its time puts it.
    val below = HashMap<String, ListDay>()
    loose.asReversed().fold(ListDay.Earlier) { day, thread -> below[thread.key] = day; if (placed(thread)) day else dayOf(thread) }
    loose.fold(ListDay.Today) { above, thread ->
        val own = dayOf(thread)
        (if (placed(thread)) own.coerceIn(above, maxOf(above, below.getValue(thread.key))) else own).also { days[thread.key] = it }
    }
    return threads.groupBy { thread -> thread.shell.group?.let { groups[it.id] } ?: days.getValue(thread.key) }.toSortedMap()
}

private fun folders(input: HomeListInput, active: List<HomeThread>, entries: MutableList<HomeEntry>, membership: MutableMap<String, List<String>>) {
    for (scope in input.folders.orEmpty()) {
        val threads = active.filter { it.projectKey in scope.projectKeys }
        if (threads.isEmpty() && !(input.folderFilter || scope.pinned && !scope.archived)) continue
        membership["folder:${scope.key}"] = threads.map { it.key }
        val open = scope.key !in input.closedFolders
        val preview = if (open) FolderPreviewCount else 0
        val hidden = threads.drop(preview).filter { it.key != input.openThread }
        val full = open && scope.key in input.fullFolders
        val all = full || hidden.isEmpty()
        entries += HomeEntry.Folder(scope, open, if (all) 0 else hidden.size, if (all) null else hiddenSignal(hidden), threads.sectionCount())
        val shown = if (all) threads else threads.filterIndexed { index, thread -> index < preview || thread.key == input.openThread }
        shown.forEach { entries += HomeEntry.Row(it, ThreadSection.Active) }
        if (open && !all) entries += HomeEntry.FolderMore(scope, hidden.size) else if (full && hidden.isNotEmpty()) entries += HomeEntry.FolderMore(scope, 0)
    }
}
