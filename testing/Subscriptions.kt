package dev.mako.vita.code.testing

import okhttp3.WebSocket

/** RPC request ids start over on every socket, including a reconnect to the same computer. */
internal class Subscriptions {
    data class Request(val socket: WebSocket, val id: String)

    private val streams = LinkedHashMap<Request, String>()

    @Synchronized fun follow(stream: String, socket: WebSocket, id: String) {
        streams[Request(socket, id)] = stream
    }

    @Synchronized fun count(stream: String): Int = streams.values.count { it == stream }

    @Synchronized fun listeners(stream: String): List<Request> = streams.filterValues { it == stream }.keys.toList()

    @Synchronized fun interrupt(socket: WebSocket, id: String?) {
        if (id != null) streams.remove(Request(socket, id))
    }

    @Synchronized fun close(socket: WebSocket) {
        streams.keys.removeAll { it.socket === socket }
    }

    @Synchronized fun clear() = streams.clear()
}
