package dev.mako.vita.protocol

/** Count members, including those inside a group or beyond a preview. Only known threads can report news. */
data class SectionCount(val total: Int, val waiting: Int = 0, val failed: Int = 0, val unread: Int = 0) {
    val quiet get() = waiting + failed + unread == 0
}

inline fun <T> sectionCount(members: List<T>, total: Int = members.size, status: (T) -> ThreadStatus): SectionCount {
    var waiting = 0
    var failed = 0
    var unread = 0
    for (member in members) when (status(member)) {
        ThreadStatus.Input, ThreadStatus.Action, ThreadStatus.Approval, ThreadStatus.Request -> waiting++
        ThreadStatus.Failed, ThreadStatus.Limited -> failed++
        ThreadStatus.Done -> unread++
        else -> Unit
    }
    return SectionCount(total, waiting, failed, unread)
}

fun List<HomeThread>.sectionCount(total: Int = size) = sectionCount(this, total) {
    it.shell.status(connected = true, connecting = false, it.child, it.remoteWorking)
}
