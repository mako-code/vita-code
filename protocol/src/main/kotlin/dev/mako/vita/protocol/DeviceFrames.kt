package dev.mako.vita.protocol

import java.nio.ByteBuffer

/** One message of an Android device's video socket. The picture starts at [offset] of [data]. */
class SemuPacket(val data: ByteArray, val offset: Int, val keyframe: Boolean, val timestampUs: Long?) {
    companion object {
        private const val Magic = 0x53454d55
        private const val Header = 16

        fun parse(bytes: ByteArray): SemuPacket {
            if (bytes.size > Header) {
                val view = ByteBuffer.wrap(bytes)
                if (view.getInt(0) == Magic && bytes[4].toInt() == 1) {
                    return SemuPacket(bytes, Header, bytes[5].toInt() and 1 != 0, view.getLong(8).takeIf { it >= 0 })
                }
            }
            return SemuPacket(bytes, 0, H264.isKeyframe(bytes), null)
        }
    }
}

/** Splits the endless body of an iOS simulator's video into its records. */
class AvccDemuxer {
    enum class Kind { Config, Keyframe, Delta, Seed, End }

    class Record(val kind: Kind, val payload: ByteArray)

    private var buffer = ByteArray(64 * 1024)
    private var length = 0

    fun push(bytes: ByteArray, count: Int = bytes.size, each: (Record) -> Unit) {
        if (length + count > buffer.size) buffer = buffer.copyOf(maxOf(buffer.size * 2, length + count))
        bytes.copyInto(buffer, length, 0, count)
        length += count
        var at = 0
        while (length - at >= 4) {
            val size = ByteBuffer.wrap(buffer, at, 4).int
            if (size < 0 || size > MaxRecord) throw java.io.IOException("The video stream is damaged")
            if (length - at - 4 < size) break
            if (size >= 1) {
                val kind = when (buffer[at + 4].toInt()) {
                    1 -> Kind.Config
                    2 -> Kind.Keyframe
                    3 -> Kind.Delta
                    4 -> Kind.Seed
                    7 -> Kind.End
                    else -> null
                }
                if (kind != null) each(Record(kind, buffer.copyOfRange(at + 5, at + 4 + size)))
            }
            at += 4 + size
        }
        if (at > 0) {
            buffer.copyInto(buffer, 0, at, length)
            length -= at
        }
    }

    private companion object {
        const val MaxRecord = 64 * 1024 * 1024
    }
}

/** Splits a multipart picture stream into JPEGs by their own markers, so any boundary works. */
class MjpegSplitter {
    private var buffer = ByteArray(256 * 1024)
    private var length = 0
    private var scanned = 0
    private var start = -1

    fun push(bytes: ByteArray, count: Int = bytes.size, each: (ByteArray) -> Unit) {
        if (length + count > buffer.size) {
            if (length + count > MaxFrame) throw java.io.IOException("The picture stream is damaged")
            buffer = buffer.copyOf(maxOf(buffer.size * 2, length + count))
        }
        bytes.copyInto(buffer, length, 0, count)
        length += count
        while (scanned + 1 < length) {
            if (buffer[scanned] != Marker) {
                scanned++
                continue
            }
            val next = buffer[scanned + 1].toInt() and 0xff
            if (next == 0xd8 && start < 0) {
                start = scanned
                scanned += 2
            } else if (next == 0xd9 && start >= 0) {
                each(buffer.copyOfRange(start, scanned + 2))
                val rest = scanned + 2
                buffer.copyInto(buffer, 0, rest, length)
                length -= rest
                scanned = 0
                start = -1
            } else {
                scanned++
            }
        }
        if (start < 0 && scanned > 0) {
            buffer.copyInto(buffer, 0, scanned, length)
            length -= scanned
            scanned = 0
        }
    }

    private companion object {
        const val Marker = 0xff.toByte()
        const val MaxFrame = 64 * 1024 * 1024
    }
}
