package dev.mako.vita.protocol

/** The size a decoder needs before its first frame. */
data class VideoSize(val width: Int, val height: Int)

/** Decoder setup, with each unit in the start-code form that Android's decoders take. */
class VideoConfig(val sps: ByteArray, val pps: ByteArray, val size: VideoSize)

/** The little of H.264 this app has to understand itself. */
object H264 {
    private val startCode = byteArrayOf(0, 0, 0, 1)

    private const val Idr = 5
    private const val Sps = 7
    private const val Pps = 8

    /** Calls [each] with the bounds of every unit in a stream that separates them by start codes. */
    inline fun units(data: ByteArray, from: Int = 0, each: (type: Int, start: Int, end: Int) -> Unit) {
        var start = -1
        var i = from
        while (i + 2 < data.size) {
            if (data[i + 2] > 1) {
                i += 3
                continue
            }
            if (data[i].toInt() == 0 && data[i + 1].toInt() == 0 && data[i + 2].toInt() == 1) {
                if (start >= 0) each(data[start].toInt() and 0x1f, start, if (i > start && data[i - 1].toInt() == 0) i - 1 else i)
                start = i + 3
                i += 3
            } else {
                i++
            }
        }
        if (start in data.indices) each(data[start].toInt() and 0x1f, start, data.size)
    }

    fun isKeyframe(data: ByteArray, from: Int = 0): Boolean {
        units(data, from) { type, _, _ -> if (type == Idr) return true }
        return false
    }

    /**
     * Where the picture starts behind any setup in front of it. A decoder that has been set up
     * already must not see the setup again, or it goes back to waiting for reordered frames.
     */
    fun pictureStart(data: ByteArray, from: Int = 0): Int {
        units(data, from) { type, start, _ ->
            if (type != Sps && type != Pps) return if (start >= from + 4 && data[start - 4].toInt() == 0) start - 4 else start - 3
        }
        return from
    }

    /** The setup carried in front of a keyframe, when it is there. */
    fun configIn(data: ByteArray, from: Int = 0): VideoConfig? {
        var sps: ByteArray? = null
        var pps: ByteArray? = null
        units(data, from) { type, start, end ->
            if (type == Sps && sps == null) sps = data.copyOfRange(start, end)
            if (type == Pps && pps == null) pps = data.copyOfRange(start, end)
        }
        return config(sps ?: return null, pps ?: return null)
    }

    /** The setup of a stream whose units are prefixed by their length (an `avcC` record). */
    fun configFrom(avcc: ByteArray): VideoConfig? = runCatching {
        if (avcc.size < 7) return null
        var at = 5
        fun unit(): ByteArray {
            val length = (avcc[at].toInt() and 0xff shl 8) or (avcc[at + 1].toInt() and 0xff)
            return avcc.copyOfRange(at + 2, at + 2 + length).also { at += 2 + length }
        }
        val spsCount = avcc[at++].toInt() and 0x1f
        val sps = List(spsCount) { unit() }.first()
        val ppsCount = avcc[at++].toInt() and 0xff
        val pps = List(ppsCount) { unit() }.first()
        config(sps, pps)
    }.getOrNull()

    /** How many bytes hold a unit's length in a stream set up by [avcc]. */
    fun lengthSize(avcc: ByteArray): Int = if (avcc.size > 4) (avcc[4].toInt() and 3) + 1 else 4

    /** Turns length prefixes into start codes. In place when the prefix has the same size. */
    fun toStartCodes(data: ByteArray, lengthSize: Int): ByteArray {
        val out = if (lengthSize == 4) data else ByteArray(data.size + unitCount(data, lengthSize) * (4 - lengthSize))
        var at = 0
        var to = 0
        while (at + lengthSize <= data.size) {
            var length = 0
            repeat(lengthSize) { length = (length shl 8) or (data[at + it].toInt() and 0xff) }
            if (length < 0 || at + lengthSize + length > data.size) break
            startCode.copyInto(out, to)
            if (out !== data) data.copyInto(out, to + 4, at + lengthSize, at + lengthSize + length)
            at += lengthSize + length
            to += 4 + length
        }
        return out
    }

    private fun unitCount(data: ByteArray, lengthSize: Int): Int {
        var count = 0
        var at = 0
        while (at + lengthSize <= data.size) {
            var length = 0
            repeat(lengthSize) { length = (length shl 8) or (data[at + it].toInt() and 0xff) }
            if (length < 0 || at + lengthSize + length > data.size) break
            at += lengthSize + length
            count++
        }
        return count
    }

    private fun config(sps: ByteArray, pps: ByteArray): VideoConfig? = runCatching {
        val parsed = SpsReader(sps).read()
        VideoConfig(startCode + (parsed.immediate ?: sps), startCode + pps, parsed.size)
    }.getOrNull()

    private class ParsedSps(val size: VideoSize, val immediate: ByteArray?)

    private class SpsReader(sps: ByteArray) {
        private val header = sps[0]
        private val bits = Bits(unescape(sps))

        fun read(): ParsedSps {
            val profile = bits.read(8)
            bits.read(16)
            bits.golomb()
            var chroma = 1
            if (profile in highProfiles) {
                chroma = bits.golomb()
                if (chroma == 3) bits.read(1)
                bits.golomb()
                bits.golomb()
                bits.read(1)
                if (bits.flag()) repeat(if (chroma == 3) 12 else 8) { if (bits.flag()) skipScaling(if (it < 6) 16 else 64) }
            }
            bits.golomb()
            when (bits.golomb()) {
                0 -> bits.golomb()
                1 -> {
                    bits.read(1)
                    bits.signed()
                    bits.signed()
                    repeat(bits.golomb()) { bits.signed() }
                }
            }
            val references = bits.golomb()
            bits.read(1)
            val columns = bits.golomb() + 1
            val rows = bits.golomb() + 1
            val frames = bits.read(1)
            if (frames == 0) bits.read(1)
            bits.read(1)
            var width = columns * 16
            var height = rows * 16 * (2 - frames)
            if (bits.flag()) {
                val stepX = if (chroma == 1 || chroma == 2) 2 else 1
                val stepY = (if (chroma == 1) 2 else 1) * (2 - frames)
                width -= (bits.golomb() + bits.golomb()) * stepX
                height -= (bits.golomb() + bits.golomb()) * stepY
            }
            return ParsedSps(VideoSize(width, height), withoutReordering(references))
        }

        /**
         * The same setup with a promise that frames arrive in display order. Without it many decoders
         * hold back several frames in case one arrives late, which is felt as lag.
         */
        private fun withoutReordering(references: Int): ByteArray? {
            val out = BitWriter()
            val vuiAt = bits.position
            if (!bits.flag()) {
                out.copy(bits.data, vuiAt)
                out.write(1, 1)
                // No aspect ratio, overscan, video signal, chroma location, timing, NAL or VCL limits, or picture structure.
                out.write(0, 8)
            } else {
                if (bits.flag() && bits.read(8) == 255) bits.read(32)
                if (bits.flag()) bits.read(1)
                if (bits.flag()) {
                    bits.read(4)
                    if (bits.flag()) bits.read(24)
                }
                if (bits.flag()) {
                    bits.golomb()
                    bits.golomb()
                }
                if (bits.flag()) {
                    bits.read(32)
                    bits.read(32)
                    bits.read(1)
                }
                val nal = bits.flag()
                if (nal) skipHrd()
                val vcl = bits.flag()
                if (vcl) skipHrd()
                if (nal || vcl) bits.read(1)
                bits.read(1)
                if (bits.flag()) return null
                out.copy(bits.data, bits.position - 1)
            }
            out.write(1, 1)
            out.write(1, 1)
            out.golomb(0)
            out.golomb(0)
            out.golomb(16)
            out.golomb(16)
            out.golomb(0)
            out.golomb(references.coerceAtLeast(1))
            out.write(1, 1)
            return byteArrayOf(header) + escape(out.bytes())
        }

        private fun skipHrd() {
            val count = bits.golomb() + 1
            bits.read(8)
            repeat(count) {
                bits.golomb()
                bits.golomb()
                bits.read(1)
            }
            bits.read(20)
        }

        private fun skipScaling(size: Int) {
            var last = 8
            var next = 8
            repeat(size) {
                if (next != 0) next = (last + bits.signed() + 256) % 256
                if (next != 0) last = next
            }
        }
    }

    private val highProfiles = setOf(100, 110, 122, 244, 44, 83, 86, 118, 128, 138, 139, 134, 135)

    private class Bits(val data: ByteArray) {
        var position = 0

        fun read(count: Int): Int {
            var value = 0
            repeat(count) {
                value = (value shl 1) or ((data[position ushr 3].toInt() ushr (7 - (position and 7))) and 1)
                position++
            }
            return value
        }

        fun flag() = read(1) == 1

        fun golomb(): Int {
            var zeros = 0
            while (!flag()) if (++zeros > 31) throw IllegalStateException("Not a number")
            return (1 shl zeros) - 1 + read(zeros)
        }

        fun signed(): Int = golomb().let { if (it % 2 == 1) (it + 1) / 2 else -it / 2 }
    }

    private class BitWriter {
        private val out = java.io.ByteArrayOutputStream()
        private var current = 0
        private var used = 0

        fun write(value: Int, count: Int) {
            for (shift in count - 1 downTo 0) {
                current = (current shl 1) or ((value ushr shift) and 1)
                if (++used == 8) {
                    out.write(current)
                    current = 0
                    used = 0
                }
            }
        }

        fun golomb(value: Int) {
            val length = 32 - (value + 1).countLeadingZeroBits()
            write(0, length - 1)
            write(value + 1, length)
        }

        fun copy(from: ByteArray, bitCount: Int) {
            for (bit in 0 until bitCount) write((from[bit ushr 3].toInt() ushr (7 - (bit and 7))) and 1, 1)
        }

        fun bytes(): ByteArray {
            while (used != 0) write(0, 1)
            return out.toByteArray()
        }
    }

    /** The payload after the unit's first byte, without the bytes that keep start codes from appearing in it. */
    private fun unescape(unit: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream(unit.size)
        var zeros = 0
        for (i in 1 until unit.size) {
            val byte = unit[i].toInt()
            if (zeros >= 2 && byte == 3) {
                zeros = 0
                continue
            }
            zeros = if (byte == 0) zeros + 1 else 0
            out.write(byte)
        }
        return out.toByteArray()
    }

    private fun escape(payload: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream(payload.size + 4)
        var zeros = 0
        for (byte in payload) {
            if (zeros >= 2 && byte in 0..3) {
                out.write(3)
                zeros = 0
            }
            zeros = if (byte.toInt() == 0) zeros + 1 else 0
            out.write(byte.toInt())
        }
        return out.toByteArray()
    }
}
