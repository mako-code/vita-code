package dev.mako.vita.code.composer

import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Shows the one test server as a second computer: it passes everything on and only changes the
 * computer's id on the way, both ways, so the app sees two that have the same projects.
 */
class SecondMac(target: String, private val real: String) : AutoCloseable {
    val id: String = (if (real.first() == 'b') "c" else "b") + real.drop(1)
    private val listener = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val url = "http://127.0.0.1:${listener.localPort}"
    private val port = target.substringAfterLast(':').trimEnd('/').toInt()
    private val open = java.util.Collections.synchronizedList(ArrayList<Socket>())

    init {
        thread(isDaemon = true) {
            while (!listener.isClosed) {
                val near = runCatching { listener.accept() }.getOrNull() ?: break
                val far = Socket("127.0.0.1", port)
                open += near; open += far
                thread(isDaemon = true) { runCatching { up(near.getInputStream(), far.getOutputStream()) }; runCatching { far.shutdownOutput() } }
                thread(isDaemon = true) { runCatching { down(far.getInputStream(), near.getOutputStream()) }; runCatching { near.close() } }
            }
        }
    }

    private fun swap(bytes: ByteArray, count: Int, from: String, to: String) {
        val text = from.toByteArray()
        val other = to.toByteArray()
        var at = 0
        while (at <= count - text.size) {
            if (text.indices.all { bytes[at + it] == text[it] }) { other.copyInto(bytes, at); at += text.size } else at++
        }
    }

    /** How much of an id the end of [bytes] could be the beginning of. */
    private fun started(bytes: ByteArray, count: Int): Boolean {
        val text = real.toByteArray()
        return (1 until text.size).any { size -> size <= count && (0 until size).all { bytes[count - size + it] == text[it] } }
    }

    private fun down(from: InputStream, to: OutputStream) {
        val buffer = ByteArray(1 shl 20)
        var held = 0
        while (true) {
            val read = from.read(buffer, held, buffer.size - held)
            if (read < 0) { to.write(buffer, 0, held); to.flush(); return }
            held += read
            if (started(buffer, held) && held < buffer.size) {
                // The rest of a cut id is on its way. A lone first letter is not worth waiting for.
                Thread.sleep(3)
                if (from.available() > 0) continue
            }
            swap(buffer, held, real, id)
            to.write(buffer, 0, held); to.flush()
            held = 0
        }
    }

    private fun up(stream: InputStream, to: OutputStream) {
        val from = DataInputStream(stream.buffered())
        while (true) {
            val head = StringBuilder()
            while (!head.endsWith("\r\n\r\n")) { val next = from.read(); if (next < 0) return; head.append(next.toChar()) }
            // Without packing, the ids stay readable on their way.
            val said = head.toString().replace("Accept-Encoding: gzip", "Accept-Encoding: none").replace("Sec-WebSocket-Extensions", "Xec-WebSocket-Extensions").replace(id, real)
            to.write(said.toByteArray(Charsets.ISO_8859_1))
            val length = Regex("(?i)content-length: (\\d+)").find(said)?.groupValues?.get(1)?.toInt() ?: 0
            if (length > 0) { val body = ByteArray(length); from.readFully(body); swap(body, length, id, real); to.write(body) }
            to.flush()
            if ("upgrade: websocket" in said.lowercase()) return frames(from, to)
        }
    }

    private fun frames(from: DataInputStream, to: OutputStream) {
        while (true) {
            val first = from.read(); if (first < 0) return
            val second = from.read()
            val short = second and 0x7f
            val extra = ByteArray(if (short == 126) 2 else if (short == 127) 8 else 0).also(from::readFully)
            val length = if (short < 126) short else extra.fold(0L) { sum, byte -> (sum shl 8) or (byte.toLong() and 0xff) }.toInt()
            val mask = ByteArray(4).also(from::readFully)
            val body = ByteArray(length).also(from::readFully)
            fun turn() { for (i in body.indices) body[i] = (body[i].toInt() xor mask[i % 4].toInt()).toByte() }
            turn(); swap(body, length, id, real); turn()
            to.write(byteArrayOf(first.toByte(), second.toByte()) + extra + mask + body); to.flush()
        }
    }

    override fun close() {
        listener.close()
        synchronized(open) { open.forEach { runCatching { it.close() } } }
    }
}
