package dev.mako.vita.protocol

import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceFramesTest {
    private fun hex(text: String) = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    private val macSps = hex("27640032ac56804a0141e4b4")
    private val macPps = hex("28ee3cb0")
    private val phoneSps = hex("6742c032d90044012de5f0110000030001000003003c0f183248")
    private val phonePps = hex("68cb83cb20")

    @Test
    fun `reads the size out of both kinds of setup`() {
        val stream = byteArrayOf(0, 0, 0, 1) + phoneSps + byteArrayOf(0, 0, 1) + phonePps + byteArrayOf(0, 0, 1, 0x65, 1, 2)
        assertEquals(VideoSize(1080, 2400), H264.configIn(stream)?.size)
        assertTrue(H264.isKeyframe(stream))
        assertEquals(stream.size - 6, H264.pictureStart(stream))
        val record = byteArrayOf(1, 0x64, 0, 0x32, -1, -31) + size(macSps) + macSps + byteArrayOf(1) + size(macPps) + macPps
        val config = H264.configFrom(record)!!
        assertEquals(VideoSize(1178, 2556), config.size)
        assertEquals(4, H264.lengthSize(record))
        assertArrayEquals(byteArrayOf(0, 0, 0, 1) + macPps, config.pps)
        if (System.getenv("VITA_PRINT") != null) println("SPS ${config.sps.hex()} ${H264.configIn(stream)!!.sps.hex()}")
        // The rewritten setup must still describe the same picture.
        assertEquals(VideoSize(1178, 2556), H264.configIn(config.sps + config.pps)?.size)
    }

    private fun size(bytes: ByteArray) = byteArrayOf(0, bytes.size.toByte())

    @Test
    fun `turns lengths into start codes`() {
        assertEquals("0000000165010000000141", H264.toStartCodes(hex("0000000265010000000141"), 4).hex())
        assertEquals("0000000165010000000141", H264.toStartCodes(hex("00026501000141"), 2).hex())
    }

    @Test
    fun `reads an android packet with and without its header`() {
        val body = byteArrayOf(0, 0, 0, 1, 0x41, 9)
        val packet = ByteBuffer.allocate(16 + body.size).putInt(0x53454d55).put(1).put(1).putShort(0).putLong(77).put(body).array()
        val parsed = SemuPacket.parse(packet)
        assertTrue(parsed.keyframe)
        assertEquals(77L, parsed.timestampUs)
        assertEquals(16, parsed.offset)
        val bare = SemuPacket.parse(body)
        assertFalse(bare.keyframe)
        assertEquals(0, bare.offset)
    }

    @Test
    fun `puts records together from any split`() {
        val stream = hex("00000003" + "01aabb" + "00000002" + "02cc" + "00000002" + "09dd" + "00000001" + "03")
        for (step in 1..stream.size) {
            val found = ArrayList<String>()
            val demuxer = AvccDemuxer()
            stream.toList().chunked(step).forEach { part -> demuxer.push(part.toByteArray()) { found += "${it.kind}:${it.payload.hex()}" } }
            assertEquals(listOf("Config:aabb", "Keyframe:cc", "Delta:"), found)
        }
    }

    @Test
    fun `finds pictures whatever is between them`() {
        val stream = "--x\r\nContent-Length: 5\r\n\r\n".toByteArray() + hex("ffd811ffd9") + "\r\n--x\r\n".toByteArray() + hex("ffd8ff002233ffd9")
        for (step in 1..stream.size) {
            val found = ArrayList<String>()
            val splitter = MjpegSplitter()
            stream.toList().chunked(step).forEach { part -> splitter.push(part.toByteArray()) { found += it.hex() } }
            assertEquals(listOf("ffd811ffd9", "ffd8ff002233ffd9"), found)
        }
    }

    @Test
    fun `maps a touch back onto a turned device`() {
        val left = DeviceScreen(1000f, 2000f, "landscape_left")
        assertEquals(2f, left.aspect)
        assertEquals(90, left.rotation)
        assertEquals(0.25f to 0.9f, left.raw(0.1f, 0.25f))
        assertEquals("portrait_upside_down", left.next)
        assertEquals(0, DeviceScreen(2000f, 1000f, "landscape_left").rotation)
        assertNotNull(SimulatorInput.screen(byteArrayOf(0x82.toByte()) + """{"width":1,"height":2,"orientation":"portrait","x":1}""".toByteArray()))
    }

    @Test
    fun `splits text by its size in bytes`() {
        fun pieces(text: String) = AndroidDeviceInput.text(text).map { message ->
            val json = WireJson.parseToJsonElement(message).obj()!!
            assertEquals(setOf("type", "text"), json.keys)
            assertEquals("text", json["type"].str())
            json["text"].str()!!
        }
        assertEquals(listOf("€".repeat(100), "€"), pieces("€".repeat(101)))
        assertEquals("exactly full", listOf("a".repeat(300)), pieces("a".repeat(300)))
        assertEquals("two bytes each", listOf("é".repeat(150), "é"), pieces("é".repeat(151)))
        assertEquals("a pair of surrogates stays whole", listOf("a" + "😀".repeat(74), "😀b"), pieces("a" + "😀".repeat(75) + "b"))
        assertEquals(emptyList<String>(), pieces(""))
        assertEquals(0x1f to true, SimulatorInput.usage('@'))
        assertEquals(0x38 to true, SimulatorInput.usage('?'))
        assertEquals(null, SimulatorInput.usage('é'))
    }

    @Test
    fun `tells one press from two and a shake from a bump`() {
        val home = HomePress()
        assertEquals(DeviceButton.Home, home.press(1_000))
        assertEquals(DeviceButton.Recents, home.press(1_300))
        assertEquals(DeviceButton.Home, home.press(1_500))
        val shake = ShakeDetector()
        assertFalse(shake.sample(2f, 0))
        assertFalse(shake.sample(1f, 50))
        assertTrue(shake.sample(2f, 200))
        assertFalse(shake.sample(2f, 400))
        assertFalse(shake.sample(2f, 2_000))
        assertFalse(shake.sample(2f, 3_000))
    }
}
