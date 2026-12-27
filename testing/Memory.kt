package dev.mako.vita.code.testing

/** What the Java machine a test runs in knows about its memory. By reflection, since Android has none of it. */
object Memory {
    private val factory = Class.forName("java.lang.management.ManagementFactory")
    private fun bean(name: String): Any = factory.getMethod(name).invoke(null)!!
    private val threads = Class.forName("com.sun.management.ThreadMXBean")
    private val threadBean = bean("getThreadMXBean")

    /** Bytes in use after everything nobody holds is gone. */
    fun retained(): Long {
        var least = Long.MAX_VALUE
        repeat(6) {
            System.gc()
            Thread.sleep(80)
            least = minOf(least, Runtime.getRuntime().run { totalMemory() - freeMemory() })
        }
        return least
    }

    /** Bytes that all threads but the asking one have ever made. */
    fun allocated(): Long {
        val ids = (Class.forName("java.lang.management.ThreadMXBean").getMethod("getAllThreadIds").invoke(threadBean) as LongArray).filter { it != Thread.currentThread().id }.toLongArray()
        return (threads.getMethod("getThreadAllocatedBytes", LongArray::class.java).invoke(threadBean, ids) as LongArray).sumOf { it.coerceAtLeast(0) }
    }

    fun collections(): Long = (bean("getGarbageCollectorMXBeans") as List<*>).sumOf { Class.forName("java.lang.management.GarbageCollectorMXBean").getMethod("getCollectionCount").invoke(it) as Long }

    /** Writes down who allocates while [block] runs, for `jfr print --events ObjectAllocationSample`. Only when VITA_PROFILE names a folder. */
    fun profile(name: String, block: () -> Unit) {
        val folder = System.getenv("VITA_PROFILE") ?: return block()
        val type = Class.forName("jdk.jfr.Recording")
        val recording = type.getConstructor().newInstance()
        val event = type.getMethod("enable", String::class.java).invoke(recording, "jdk.ObjectAllocationSample")
        val settings = Class.forName("jdk.jfr.EventSettings")
        settings.getMethod("with", String::class.java, String::class.java).invoke(event, "throttle", "20000/s")
        settings.getMethod("withStackTrace").invoke(event)
        type.getMethod("start").invoke(recording)
        try { block() } finally {
            type.getMethod("stop").invoke(recording)
            type.getMethod("dump", java.nio.file.Path::class.java).invoke(recording, java.io.File(folder, "$name.jfr").toPath())
            type.getMethod("close").invoke(recording)
        }
    }

    fun living() = sample().second

    /** Measure bytes before allocating the histogram. Collect only once per sample. */
    fun sample(): Pair<Long, Map<String, Pair<Long, Long>>> {
        val bytes = retained()
        val found = HashMap<String, Pair<Long, Long>>()
        histogram().lineSequence().forEach { line ->
            val words = line.trim().split(' ').filter { it.isNotEmpty() }
            if (words.size >= 4 && words[0].endsWith(":")) found.merge(words[3], (words[1].toLongOrNull() ?: 0) to (words[2].toLongOrNull() ?: 0)) { a, b -> a.first + b.first to a.second + b.second }
        }
        return bytes to found
    }

    /** What there is at least once more for each of [times] since [before], the largest first. */
    fun grown(before: Map<String, Pair<Long, Long>>, after: Map<String, Pair<Long, Long>>, times: Int): List<String> = after.mapNotNull { (name, now) ->
        val then = before[name] ?: (0L to 0L)
        if (now.first - then.first < times * 9 / 10) null else Triple(name, now.first - then.first, now.second - then.second)
    }.sortedByDescending { it.third }.map { (name, count, bytes) -> "+$count (${"%.1f".format(count.toDouble() / times)} each) +${bytes / 1_000} KB $name" }

    /** The whole heap as a file, to find who holds something. With [dead] also what nobody holds any more. Only when VITA_PROFILE names a folder. */
    fun dump(name: String, dead: Boolean = false) {
        val file = java.io.File(System.getenv("VITA_PROFILE") ?: return, "$name.hprof").also { it.delete() }
        val type = Class.forName("com.sun.management.HotSpotDiagnosticMXBean")
        val bean = factory.getMethod("getPlatformMXBean", Class::class.java).invoke(null, type)
        type.getMethod("dumpHeap", String::class.java, Boolean::class.javaPrimitiveType).invoke(bean, file.path, !dead)
    }

    private fun histogram(dead: Boolean = false): String {
        val server = bean("getPlatformMBeanServer")
        val names = Class.forName("javax.management.ObjectName")
        return Class.forName("javax.management.MBeanServer").getMethod("invoke", names, String::class.java, Array<Any>::class.java, Array<String>::class.java)
            .invoke(server, names.getConstructor(String::class.java).newInstance("com.sun.management:type=DiagnosticCommand"), "gcClassHistogram", arrayOf<Any>(if (dead) arrayOf("-all") else emptyArray<String>()), arrayOf("[Ljava.lang.String;")) as String
    }

    /** How many objects of each of [classes] there are. With [dead] also those nobody holds any more, as long as nothing was collected. */
    fun count(vararg classes: String, dead: Boolean = false): Map<String, Long> {
        // Splitting every column of a 30,000-line histogram can trigger a collection
        // during the very sample that is checking for short-lived allocations.
        val report = histogram(dead)
        return classes.associateWith { name ->
            val needle = " $name"
            var count = 0L
            var from = 0
            while (true) {
                val at = report.indexOf(needle, from)
                if (at < 0) break
                from = at + needle.length
                if (from < report.length && !report[from].isWhitespace()) continue
                // Rank, instances, bytes, class. A sandbox can load a class of the same name again.
                val columns = report.substring(report.lastIndexOf('\n', at) + 1, at).trim().split(' ').filter { it.isNotEmpty() }
                if (columns.size == 3 && columns[0].endsWith(':')) count += columns[1].toLong()
            }
            count
        }
    }
}
