package dev.mako.vita.code.data

import android.util.AtomicFile
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream

/**
 * What was written last. [AtomicFile.openRead] takes away what is just being written to the file, and that write is lost
 * without a word. The file itself is whole at any moment, since each write takes its place only at its end.
 */
fun AtomicFile.kept(): InputStream = baseFile.inputStream()

fun AtomicFile.keptBytes(): ByteArray = baseFile.readBytes()

/** Android only logs a failed sync or rename. A cache may skip the next write
 * only when this one really replaced the file. The caller serializes writers. */
internal fun AtomicFile.finishChecked(stream: FileOutputStream): Boolean {
    stream.fd.sync()
    finishWrite(stream)
    return !File(baseFile.path + ".new").exists() && baseFile.isFile
}

/** Puts [bytes] in the place of what is there. False when the phone does not take them, as when it is full. What was there stays then. */
fun AtomicFile.keep(bytes: ByteArray): Boolean = try {
    val stream = startWrite()
    try {
        stream.write(bytes)
        finishWrite(stream)
    } catch (error: Throwable) {
        failWrite(stream)
        throw error
    }
    true
} catch (_: IOException) {
    false
}
