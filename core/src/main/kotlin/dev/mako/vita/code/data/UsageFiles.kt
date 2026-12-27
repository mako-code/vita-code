package dev.mako.vita.code.data

import android.content.Context
import android.util.AtomicFile
import dev.mako.vita.protocol.WireJson
import java.io.File
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream

/** What a computer last said about usage, one file for each. There are titles of threads in it, so it goes with the computer. */
@OptIn(ExperimentalSerializationApi::class)
object UsageFiles {
    private fun folder(context: Context) = File(context.filesDir, "usage")

    private fun file(context: Context, environmentId: String) =
        AtomicFile(File(folder(context), Integer.toHexString(environmentId.hashCode()) + "-" + environmentId.takeLast(80).map { if (it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-') it else '_' }.joinToString("") + ".json"))

    fun <T> read(context: Context, environmentId: String, serializer: KSerializer<T>): T? = runCatching {
        file(context, environmentId).kept().buffered().use { WireJson.decodeFromStream(serializer, it) }
    }.getOrNull()

    fun <T> write(context: Context, environmentId: String, serializer: KSerializer<T>, value: T) {
        folder(context).mkdirs()
        val file = file(context, environmentId)
        val stream = runCatching { file.startWrite() }.getOrNull() ?: return
        // AtomicFile owns the stream. Flush the buffer before committing the new file.
        runCatching {
            val output = stream.buffered()
            WireJson.encodeToStream(serializer, value, output)
            output.flush()
        }.onSuccess { file.finishWrite(stream) }.onFailure { file.failWrite(stream) }
    }

    fun forget(context: Context, environmentId: String) = file(context, environmentId).delete()
}
