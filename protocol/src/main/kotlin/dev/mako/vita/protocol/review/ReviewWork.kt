package dev.mako.vita.protocol.review

import dev.mako.vita.protocol.Checkpoint
import dev.mako.vita.protocol.str
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
data class WorkFile(val path: String, val previousPath: String? = null, val changeType: String? = null, val additions: Double = 0.0, val deletions: Double = 0.0, val fingerprint: String? = null) {
    fun json(sourceKind: String): JsonObject = buildJsonObject {
        put("path", path)
        put("previousPath", previousPath?.let(::JsonPrimitive) ?: JsonNull)
        put("sourceKind", sourceKind)
        changeType?.let { put("changeType", it) }
    }
}

/** One comparison in a working copy: the branch against its base, or what is not committed. */
@Serializable
data class WorkSource(
    val id: String,
    val kind: String,
    val title: String,
    val baseRef: String? = null,
    val headRef: String? = null,
    val mergeBase: String? = null,
    val diff: String = "",
    val diffHash: String = "",
    val truncated: Boolean = false,
    @Serializable(WorkFilesOnce::class) val files: List<WorkFile>? = null,
)

@Serializable
data class WorkPreview(val cwd: String = "", val sources: List<WorkSource> = emptyList(), val incomplete: Boolean = false, val completionToken: String? = null, val completionMode: String? = null) {
    /** The tracked files came first. This adds what the second answer brought. */
    fun completedBy(rest: WorkPreview): WorkPreview = when (rest.completionMode) {
        "unchanged" -> copy(incomplete = false, completionToken = null)
        "append-files" -> copy(
            incomplete = false, completionToken = null,
            sources = sources.map { source ->
                val more = rest.sources.find { it.kind == source.kind } ?: return@map source
                if (source.files == null && more.files == null) more else more.copy(files = (source.files.orEmpty() + more.files.orEmpty()).sortedBy { it.path })
            },
        )
        else -> rest
    }
}

@Serializable
data class TurnRepositoryDiff(val name: String, val repositoryPath: String, val relativePath: String, val diff: String)

@Serializable
data class TurnDiff(val diff: String = "", val repositories: List<TurnRepositoryDiff>? = null) {
    /** All repositories in one patch, with paths as seen from the thread's folder. */
    fun parsed(): ParsedPatch {
        val parts = listOf(parsePatch(diff)) + repositories.orEmpty().filter { it.diff.isNotBlank() }.map { parsePatch(it.diff).inFolder(it.relativePath) }
        val filled = parts.filterNot { it.empty }
        return filled.singleOrNull() ?: ParsedPatch(filled.flatMap { it.files }, filled.firstNotNullOfOrNull { it.raw }.takeIf { filled.all { part -> part.files.isEmpty() } }, filled.firstNotNullOfOrNull { it.problem })
    }
}

class TurnRepository(val name: String, val path: String, val relativePath: String?, val files: List<String>, /** It changed, but nothing was recorded before to compare with. */ val unknown: Boolean)

/** What one turn of an agent changed. */
class Turn(val number: Int, val runId: String, val files: List<String>, val partial: Boolean, val repositories: List<TurnRepository>) {
    val changes: Boolean get() = files.isNotEmpty() || repositories.isNotEmpty()
}

private fun relative(from: String, to: String): String? {
    if (!from.startsWith("/") || !to.startsWith("/")) return null
    val a = from.split('/').filter { it.isNotEmpty() }
    val b = to.split('/').filter { it.isNotEmpty() }
    var shared = 0
    while (shared < a.size && shared < b.size && a[shared] == b[shared]) shared++
    return (List(a.size - shared) { ".." } + b.drop(shared)).joinToString("/")
}

/** The turns of a thread whose changes can be shown, newest first. */
fun turns(checkpoints: List<Checkpoint>, scopes: List<JsonObject>): List<Turn> {
    val byId = scopes.associateBy { it["id"].str().orEmpty() }
    val blank = checkpoints.filter { it.status == "missing" }.mapTo(HashSet()) { it.scopeId to it.ordinalWithinScope + 1 }
    val repositories = checkpoints.filter { it.runId != null && it.status == "ready" }.mapNotNull { point ->
        val scope = byId[point.scopeId] ?: return@mapNotNull null
        val path = scope["repositoryPath"].str() ?: return@mapNotNull null
        val unknown = point.files.isEmpty() && (point.scopeId to point.ordinalWithinScope) in blank
        if (point.files.isEmpty() && !unknown) return@mapNotNull null
        val cwd = scope["cwd"].str().orEmpty()
        val root = byId[scope["parentScopeId"].str()]?.get("cwd").str()
        point.runId!! to TurnRepository(scope["label"].str() ?: cwd.substringAfterLast('/'), path, root?.let { relative(it, cwd) }, point.files.map { it.path }, unknown)
    }.groupBy({ it.first }, { it.second })
    return checkpoints.filter { it.appRunOrdinal != null && it.runId != null && it.status != "stale" }
        .map { point -> Turn(point.appRunOrdinal!!, point.runId!!, point.files.map { it.path }, point.filesTotal != null, repositories[point.runId].orEmpty().sortedBy { it.name.lowercase() }) to point.status }
        .filter { (turn, status) -> status == "ready" || turn.repositories.isNotEmpty() }
        .map { it.first }.sortedByDescending { it.number }
}

/** The latest turn that changed a file someone named in a conversation, and the file's path in its diff. */
fun turnThatChanged(turns: List<Turn>, written: String): Pair<Turn, String>? {
    val link = written.replace(Regex("^(?:\\./)+"), "")
    for (turn in turns) {
        val paths = turn.files + turn.repositories.filter { it.relativePath != null && !it.relativePath.startsWith("..") }.flatMap { repository -> repository.files.map { if (repository.relativePath.isNullOrEmpty()) it else "${repository.relativePath}/$it" } }
        val found = if (link in paths) listOf(link) else if ('/' !in link) paths.filter { it.endsWith("/$link") } else emptyList()
        if (found.size == 1 && (found[0] == link || !turn.partial)) return turn to found[0]
        // An unclear or cut list must not send the reader to an older turn.
        if (found.isNotEmpty() || turn.partial) return null
    }
    return null
}

private const val GroupFiles = 32
private const val GroupLines = 3_000

/** How many files to ask for at once, from the first on. A long file goes alone. */
fun fileGroup(files: List<WorkFile>): Int {
    var lines = 0.0
    files.forEachIndexed { index, file ->
        lines += file.additions + file.deletions
        if (index == GroupFiles || (index > 0 && lines > GroupLines)) return index
    }
    return files.size
}

fun previewInput(cwd: String, source: String, vararg extra: Pair<String, JsonElement?>): JsonObject = JsonObject(buildMap {
    put("cwd", JsonPrimitive(cwd))
    put("sourceKind", JsonPrimitive(source))
    put("includeFileFingerprints", JsonPrimitive(true))
    extra.forEach { (key, value) -> if (value != null) put(key, value) }
})

/** Asks for the patches of some files of a comparison too large to send whole. */
fun patchInput(cwd: String, source: WorkSource, files: List<WorkFile>, grouped: Boolean): JsonObject = JsonObject(buildMap {
    put("cwd", JsonPrimitive(cwd))
    source.baseRef?.let { put("baseRef", JsonPrimitive(it)) }
    source.mergeBase?.let { put("mergeBase", JsonPrimitive(it)) }
    if (grouped) put("files", JsonArray(files.map { it.json(source.kind) })) else put("file", files.first().json(source.kind))
    put("includeFileFingerprints", JsonPrimitive(true))
})
