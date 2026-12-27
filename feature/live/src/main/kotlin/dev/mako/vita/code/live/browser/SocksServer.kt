package dev.mako.vita.code.live.browser

import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString

/** Why a page on the machine could not be reached. */
internal enum class TunnelTrouble {
    /** Nothing listens on that port. */
    Port,

    /** The machine shares no ports. */
    Disabled,

    /** The machine's server is too old to have a tunnel. */
    Outdated,

    /** The machine itself is out of reach. */
    Machine,
}

/**
 * Lets the page view reach the machine's localhost. It speaks SOCKS on this phone's loopback, at a
 * port the system picks, and carries each connection through a tunnel of its own.
 *
 * Any app on the phone can connect to a loopback port, so a connection that this process did not
 * make itself is closed before a byte of it is read.
 */
internal class SocksServer(
    private val http: OkHttpClient,
    /** The request that opens a tunnel to a port, or null while the machine is out of reach. */
    private val tunnel: (port: Int, renew: Boolean) -> Request?,
    private val isOwn: (peerPort: Int, listenerPort: Int) -> Boolean = Loopback::ownsPeer,
    private val onTrouble: (port: Int, TunnelTrouble) -> Unit,
) : Closeable {
    private val listener = ServerSocket(0, 64, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
    private val threads = Executors.newCachedThreadPool { Thread(it, "preview-tunnel").apply { isDaemon = true } }
    private val room = Semaphore(MaxConnections)
    private val open = ConcurrentHashMap.newKeySet<Socket>()
    val port: Int get() = listener.localPort

    init {
        threads.execute {
            while (!listener.isClosed) {
                val client = try {
                    listener.accept()
                } catch (_: IOException) {
                    break
                }
                if (!room.tryAcquire()) {
                    client.close()
                    continue
                }
                threads.execute {
                    open += client
                    try {
                        if (client.inetAddress.isLoopbackAddress && isOwn(client.port, port)) serve(client)
                    } catch (_: IOException) {
                        // The page went away, or what connected did not speak SOCKS.
                    } finally {
                        open -= client
                        client.close()
                        room.release()
                    }
                }
            }
        }
    }

    private class Target(val host: String, val port: Int, val reply: (accepted: Boolean, refusal: Int) -> Unit)

    private fun serve(client: Socket) {
        client.tcpNoDelay = true
        client.soTimeout = HandshakeMs
        val input = DataInputStream(client.getInputStream().buffered(BufferBytes))
        val target = when (input.readUnsignedByte()) {
            5 -> greet5(input, client)
            4 -> greet4(input, client)
            else -> return
        } ?: return
        // The machine's localhost is all this is for. Everything else goes out directly.
        if (!isLoopbackName(target.host)) return target.reply(false, NotAllowed)
        val pipe = Pipe(client)
        val trouble = connect(target.port, pipe)
        if (trouble != null) {
            onTrouble(target.port, trouble)
            return target.reply(false, if (trouble == TunnelTrouble.Port) Refused else Unreachable)
        }
        target.reply(true, 0)
        client.soTimeout = 0
        pipe.start()
        pipe.send(input)
    }

    private fun greet5(input: DataInputStream, client: Socket): Target? {
        val methods = ByteArray(input.readUnsignedByte()).also(input::readFully)
        val out = client.getOutputStream()
        if (0.toByte() !in methods) {
            out.write(byteArrayOf(5, -1))
            return null
        }
        out.write(byteArrayOf(5, 0))
        if (input.readUnsignedByte() != 5) return null
        val command = input.readUnsignedByte()
        input.readUnsignedByte()
        val host = when (input.readUnsignedByte()) {
            1 -> InetAddress.getByAddress(ByteArray(4).also(input::readFully)).hostAddress
            3 -> String(ByteArray(input.readUnsignedByte()).also(input::readFully), Charsets.US_ASCII)
            4 -> InetAddress.getByAddress(ByteArray(16).also(input::readFully)).hostAddress
            else -> return null
        }.orEmpty()
        val port = input.readUnsignedShort()
        fun reply(code: Int) = out.write(byteArrayOf(5, code.toByte(), 0, 1, 0, 0, 0, 0, 0, 0))
        if (command != Connect) {
            reply(7)
            return null
        }
        return Target(host, port) { accepted, refusal -> reply(if (accepted) 0 else refusal) }
    }

    private fun greet4(input: DataInputStream, client: Socket): Target? {
        val command = input.readUnsignedByte()
        val port = input.readUnsignedShort()
        val address = ByteArray(4).also(input::readFully)
        readName(input)
        // An address of 0.0.0.x means the name follows.
        val named = address[0].toInt() == 0 && address[1].toInt() == 0 && address[2].toInt() == 0 && address[3].toInt() != 0
        val host = if (named) readName(input) else InetAddress.getByAddress(address).hostAddress.orEmpty()
        val out = client.getOutputStream()
        fun reply(accepted: Boolean) = out.write(byteArrayOf(0, if (accepted) 90 else 91, 0, 0, 0, 0, 0, 0))
        if (command != Connect) {
            reply(false)
            return null
        }
        return Target(host, port) { accepted, _ -> reply(accepted) }
    }

    private fun readName(input: DataInputStream): String {
        val name = StringBuilder()
        while (true) {
            val byte = input.readUnsignedByte()
            if (byte == 0) return name.toString()
            if (name.length >= 255) throw IOException("The name is too long")
            name.append(byte.toChar())
        }
    }

    /** Null once the machine has reached the port. */
    private fun connect(port: Int, pipe: Pipe): TunnelTrouble? {
        repeat(2) { attempt ->
            val request = tunnel(port, attempt > 0) ?: return TunnelTrouble.Machine
            pipe.opened = CompletableFuture()
            pipe.socket = http.newWebSocket(request, pipe)
            val response = try {
                pipe.opened.get(OpenMs, TimeUnit.MILLISECONDS) ?: return null
            } catch (_: TimeoutException) {
                pipe.socket?.cancel()
                return TunnelTrouble.Machine
            } catch (_: ExecutionException) {
                return TunnelTrouble.Machine
            }
            val marked = response.header("x-t3-tunnel-port-refused") != null
            when {
                (response.code == 404 || response.code == 403) && marked -> return TunnelTrouble.Port
                response.code == 403 && response.header("x-t3-tunnel-disabled") != null -> return TunnelTrouble.Disabled
                response.code == 404 || response.code in 200..299 -> return TunnelTrouble.Outdated
                response.code != 401 && response.code != 403 -> return TunnelTrouble.Machine
            }
            // The ticket may have run out, so one new one is worth a try.
        }
        return TunnelTrouble.Machine
    }

    /** Carries bytes both ways. The tunnel has no framing: messages are pieces of one stream. */
    private class Pipe(private val client: Socket) : WebSocketListener() {
        /** Holds null once open, or the answer that refused. */
        @Volatile var opened = CompletableFuture<Response?>()
        @Volatile var socket: WebSocket? = null
        private val started = CompletableFuture<Unit>()

        fun start() = started.complete(Unit)

        override fun onOpen(webSocket: WebSocket, response: Response) {
            opened.complete(null)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            try {
                // A server may speak first, but the page has to hear that it is connected before that.
                started.get(OpenMs, TimeUnit.MILLISECONDS)
                client.getOutputStream().write(bytes.toByteArray())
            } catch (_: Exception) {
                webSocket.cancel()
                client.close()
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            client.close()
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (response != null) opened.complete(response) else opened.completeExceptionally(t)
            if (started.isDone) client.close()
        }

        fun send(input: DataInputStream) {
            val socket = socket ?: return
            val buffer = ByteArray(BufferBytes)
            try {
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (!socket.send(buffer.toByteString(0, count))) return
                    while (socket.queueSize() > MaxQueued && !client.isClosed) Thread.sleep(4)
                }
                socket.close(1000, null)
            } catch (_: EOFException) {
                socket.close(1000, null)
            } catch (_: IOException) {
                socket.cancel()
            }
        }
    }

    override fun close() {
        listener.close()
        open.forEach { it.close() }
        threads.shutdown()
    }

    companion object {
        private const val MaxConnections = 64
        private const val HandshakeMs = 10_000
        private const val OpenMs = 15_000L
        private const val MaxQueued = 1024L * 1024
        private const val BufferBytes = 32 * 1024
        private const val Connect = 1
        private const val NotAllowed = 2
        private const val Unreachable = 4
        private const val Refused = 5

        fun isLoopbackName(host: String): Boolean {
            val name = host.lowercase().trimEnd('.')
            if (name == "localhost" || name.endsWith(".localhost") || name == "::1" || name == "0:0:0:0:0:0:0:1") return true
            val parts = name.split('.')
            return parts.size == 4 && parts[0] == "127" && parts.all { part -> part.toIntOrNull()?.let { it in 0..255 } == true }
        }
    }
}
