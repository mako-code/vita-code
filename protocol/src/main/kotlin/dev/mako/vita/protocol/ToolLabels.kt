package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

private val ToolSearchQueryKeys = listOf("pattern", "query", "searchTerm", "regex", "grep", "needle")
private val ToolSearchGlobKeys = listOf("glob", "globPattern", "glob_pattern", "include", "filePattern", "file_pattern")
private val ToolSearchTargetKeys = listOf("path", "target_directory", "targetDirectory", "directory", "cwd", "root")

private fun JsonObject.firstToolText(keys: List<String>): String? = keys.firstNotNullOfOrNull { get(it).toolText() }

data class SearchToolLabelParts(val query: String?, val glob: String?, val target: String?)

fun searchToolLabelParts(data: JsonElement?): SearchToolLabelParts {
    val fields = data.obj() ?: return SearchToolLabelParts(null, null, null)
    val input = fields["rawInput"].filledObj() ?: fields["input"].filledObj()
        ?: fields["item"].obj()?.get("input").filledObj() ?: fields
    return SearchToolLabelParts(
        query = input.firstToolText(ToolSearchQueryKeys),
        glob = input.firstToolText(ToolSearchGlobKeys),
        target = input.firstToolText(ToolSearchTargetKeys)?.split('/', '\\')?.lastOrNull { it.isNotEmpty() && it != "." },
    )
}

private fun JsonElement?.filledObj(): JsonObject? = obj()?.takeIf { it.isNotEmpty() }

fun formatSearchToolLabel(data: JsonElement?): String? = formatSearchToolLabel(data, threadWords)

internal fun formatSearchToolLabel(data: JsonElement?, words: ThreadWords): String? {
    val (query, glob, target) = searchToolLabelParts(data)
    val scope = target ?: glob
    return when {
        query != null && scope != null -> words.searchedForIn(query, scope)
        glob != null && target != null -> words.searchedFilesForIn(glob, target)
        glob != null -> words.searchedFilesFor(glob)
        query != null -> words.searchedFor(query)
        target != null -> words.searchedIn(target)
        else -> null
    }
}

fun formatReadToolLabel(path: String, extraCount: Int = 0): String {
    val shown = path.toolText()
    return when {
        shown == null -> if (extraCount > 0) threadWords.readFileAndMore(extraCount) else threadWords.readFile()
        extraCount > 0 -> threadWords.readPathAndMore(shown, extraCount)
        else -> threadWords.readPath(shown)
    }
}

/** What a change did to its one file: `create`, `edit`, `delete` or `move`. Null when it touched several. */
fun fileChangeOperation(item: TurnItem): String? {
    if (item.changes.isEmpty()) return item.operation
    val change = item.changes.singleOrNull() ?: return null
    return when (change.operation) {
        "add", "added", "create" -> "create"
        "modify", "modified", "update", "edit" ->
            if (!change.oldPath.isNullOrEmpty() && change.oldPath != change.path) "move" else "edit"
        "delete", "deleted" -> "delete"
        "move" -> "move"
        else -> null
    }
}

/** A notice about one background command, split so the command can be set as code. */
data class CommandNotificationLabel(val label: String, val command: String, val suffix: String)

private const val ToolCommandOutcome = """(?:finished|failed|was stopped|updated)"""
private const val ToolCommandExit = """(?: \(exit -?[0-9]+\))?"""
private val ToolCommandNotice = Regex("""(Command "($ToolAnyChar+))(" $ToolCommandOutcome$ToolCommandExit)""")
private val ToolSeveralCommands = Regex(
    """"(?: $ToolCommandOutcome)?$ToolCommandExit""" +
        """(?: and command "|, command(?: "|(?: $ToolCommandOutcome)?$ToolCommandExit and command "))""",
)

fun commandNotificationLabel(notification: TurnItem): CommandNotificationLabel? {
    val source = notification.source.obj()
    if (source?.get("kind").str() != "command") return null
    // Servers from before this count leave it to the words whether there were several.
    val count = source?.get("commandCount").long()
    if (count != null && count != 1L) return null
    val (label, command, suffix) = ToolCommandNotice.matchEntire(notification.summary ?: return null)?.destructured ?: return null
    return if (count == null && ToolSeveralCommands.containsMatchIn(command)) null else CommandNotificationLabel(label, command, suffix)
}

/** The known start of a command the notice cut short. */
fun truncatedCommandNotificationPrefix(notification: TurnItem): String? =
    commandNotificationLabel(notification)?.command?.takeIf { it.endsWith('…') && it.length > 1 }?.dropLast(1)
