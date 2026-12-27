package dev.mako.vita.protocol

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import kotlin.coroutines.ContinuationInterceptor

/**
 * Receive one browser response to a T3 client-mode authorization. The OS browser stays outside the app.
 * Bind before opening it, on the loopback literal only, and release the port on cancellation or timeout.
 */
suspend fun ChatGptPage.awaitCallback(message: String, openBrowser: () -> Unit): String? {
    require(port in 49152..65535)
    val caller = requireNotNull(currentCoroutineContext()[ContinuationInterceptor])
    return withTimeoutOrNull(3 * 60_000L) {
        withContext(Dispatchers.IO) {
            ServerSocket(port, 4, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))).use { listener ->
                listener.soTimeout = 400
                withContext(caller) { openBrowser() }
                var answer: String? = null
                while (answer == null) {
                    currentCoroutineContext().ensureActive()
                    val connection = try {
                        listener.accept()
                    } catch (_: SocketTimeoutException) {
                        continue
                    }
                    connection.use {
                        if (it.inetAddress.isLoopbackAddress) {
                            try {
                                answer = readCallback(it)
                                it.reply(if (answer == null) null else message)
                            } catch (_: IOException) {
                                // A cancelled preconnect or a browser closing the page cannot consume another response.
                            }
                        }
                    }
                }
                answer
            }
        }
    }
}

private suspend fun ChatGptPage.readCallback(socket: Socket): String? {
    socket.soTimeout = 700
    val input = BufferedInputStream(socket.getInputStream())
    val deadline = System.nanoTime() + 2_000_000_000L
    var bytes = 0
    fun line(): String? {
        val result = StringBuilder()
        while (++bytes <= 32_768) {
            if (System.nanoTime() >= deadline) return null
            val byte = input.read()
            if (byte == 13) return if (input.read() == 10) result.toString() else null
            if (byte !in 32..126) return null
            result.append(byte.toChar())
        }
        return null
    }
    val start = line() ?: return null
    if (!start.startsWith("GET /auth/callback?") || !start.endsWith(" HTTP/1.1")) return null
    val path = start.substring(4, start.length - 9)
    val answer = callbackFrom("http://127.0.0.1:$port$path") ?: return null
    var host = false
    while (true) {
        currentCoroutineContext().ensureActive()
        val header = line() ?: return null
        if (header.isEmpty()) return answer.takeIf { host }
        if (header.startsWith("Host:", ignoreCase = true)) {
            if (host || header.substringAfter(':').trim() != "127.0.0.1:$port") return null
            host = true
        }
    }
}

private fun Socket.reply(message: String?) {
    val body = message.orEmpty().toByteArray()
    val headers = listOf(
        if (message == null) "HTTP/1.1 400 Bad Request" else "HTTP/1.1 200 OK",
        "Content-Type: text/plain; charset=utf-8", "Content-Length: ${body.size}", "Cache-Control: no-store",
        "Referrer-Policy: no-referrer", "Content-Security-Policy: default-src 'none'", "X-Content-Type-Options: nosniff",
        "Connection: close",
    )
    getOutputStream().apply {
        write(headers.joinToString("\r\n", postfix = "\r\n\r\n").toByteArray())
        write(body)
        flush()
    }
}
