package dev.mako.vita.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
data class WorkflowProblem(val message: String, val file: String? = null, val line: Int? = null)

@Serializable
data class WorkflowFile(
    val name: String,
    val source: String,
    /** Each workflow and version in this file, as of its last successful load. */
    val workflows: List<String> = emptyList(),
    val problems: List<WorkflowProblem> = emptyList(),
)

internal object WorkflowFilesOnce : OnceEach<WorkflowFile>(WorkflowFile.serializer(), "workflow files", { it.name })

@Serializable
data class WorkflowFiles(
    val directory: String,
    val single: Boolean,
    @Serializable(WorkflowFilesOnce::class) val files: List<WorkflowFile>,
    val problems: List<WorkflowProblem> = emptyList(),
    val problem: String? = null,
) {
    fun file(name: String): WorkflowFile? = files.find { it.name == name }

    val mayAdd: Boolean get() = !single && !(files.isEmpty() && problems.isNotEmpty())

    fun newName(drafts: List<String> = emptyList()): String {
        val taken = files.mapTo(HashSet()) { it.name.lowercase() }
        drafts.mapTo(taken) { it.lowercase() }
        var name = "workflow.ts"
        var next = 2
        while (name in taken) name = "workflow-${next++}.ts"
        return name
    }
}

@Serializable
data class WorkflowWrite(val changed: Boolean, val problems: List<WorkflowProblem>)

/** A leaf name, matching the computer's workflow folder. Hidden files are reserved for validation. */
private val fileName = Regex("[A-Za-z0-9_][a-zA-Z0-9_.-]*\\.(ts|mts|js|mjs)")

fun isWorkflowFile(name: String) = fileName.matches(name)

/** A manual workflow. Nothing starts on its own when the computer loads the file. */
fun workflowExample(name: String): String {
    val workflow = if (isWorkflowFile(name)) name.substringBeforeLast('.') else "workflow"
    return """
        T3.workflow(
          "$workflow",
          { version: 1, payload: Schema.Struct({}) },
          Effect.fn(function* () {
            yield* T3.ask("review", {
              title: "Ready?",
              choices: ["Yes", "No"],
            })
          }),
        )
    """.trimIndent() + "\n"
}

/** A save only accepts name and source. Compare this file with a fresh read immediately before writing.
 * A folder-wide revision would also change on edits to unrelated files. */
@Serializable
data class WorkflowEdit(val directory: String, val original: WorkflowFile?, val name: String, val source: String) {
    val dirty get() = original?.source != source

    fun named(next: String): WorkflowEdit {
        require(original == null)
        return copy(name = next, source = if (source == workflowExample(name)) workflowExample(next) else source)
    }

    enum class Problem { Name, Empty, Taken, Changed, Folder }

    fun matches(folder: WorkflowFiles) = directory == folder.directory && source == folder.file(name)?.source

    fun problem(folder: WorkflowFiles): Problem? = when {
        !isWorkflowFile(name) -> Problem.Name
        source.isBlank() -> Problem.Empty
        directory != folder.directory -> Problem.Folder
        original == null && !folder.mayAdd -> Problem.Folder
        original == null && folder.files.any { it.name.equals(name, ignoreCase = true) } -> Problem.Taken
        original != null && (original.name != name || original.source != folder.file(name)?.source) -> Problem.Changed
        else -> null
    }
}

class WorkflowFileStore(private val call: suspend (String, JsonObject) -> JsonElement) {
    suspend fun read(): WorkflowFiles = WireJson.decodeFromJsonElement(
        WorkflowFiles.serializer(), call("workflows.getDefinition", buildJsonObject {}),
    )

    /** No second request when the first one found a conflict, or a previous save already went through. */
    suspend fun save(edit: WorkflowEdit): Pair<WorkflowFiles, WorkflowWrite?> {
        val current = read()
        if (edit.matches(current)) {
            val file = current.file(edit.name)!!
            return current to WorkflowWrite(true, file.problems + current.problems)
        }
        if (edit.problem(current) != null) return current to null
        val answer = call("workflows.saveDefinition", buildJsonObject {
            put("name", edit.name)
            put("source", edit.source)
        })
        return current to WireJson.decodeFromJsonElement(WorkflowWrite.serializer(), answer)
    }
}
