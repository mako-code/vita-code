package dev.mako.vita.code.data

import java.io.File
import java.io.IOException

/** A name for a file on this phone, made from one that came from somewhere else: no folder in it, nothing that does not show, not too long. */
fun fileName(name: String): String {
    val plain = name.map { if (it.code < 32 || it.code in 127..159 || it.category == CharCategory.FORMAT || it in "\\/:*?\"<>|") '_' else it }.joinToString("").trim().trimStart('.')
    if (plain.length <= 120) return plain.ifEmpty { "file" }
    val ending = plain.substringAfterLast('.', "").takeIf { it.length in 1..12 }?.let { ".$it" }.orEmpty()
    return plain.take(120 - ending.length).dropLastWhile { it.isHighSurrogate() } + ending
}

/** The file for [name] in [folder]. The name is cleaned first, and what comes out lies in the folder or is refused. */
fun fileIn(folder: File, name: String): File {
    val file = File(folder, fileName(name))
    if (file.canonicalFile.parentFile != folder.canonicalFile) throw IOException()
    return file
}
