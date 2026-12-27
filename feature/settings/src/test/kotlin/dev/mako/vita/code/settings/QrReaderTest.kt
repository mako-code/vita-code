package dev.mako.vita.code.settings

import com.google.zxing.BarcodeFormat
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.qrcode.QRCodeWriter
import dev.mako.vita.protocol.parsePairingLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QrReaderTest {
    /** What a camera gives: brightness only, with the code somewhere in a larger, slightly noisy picture. */
    private fun camera(text: String, dark: Int = 40, light: Int = 215): PlanarYUVLuminanceSource {
        val (width, height) = 640 to 480
        val code = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 300, 300)
        val noise = java.util.Random(3)
        val picture = ByteArray(width * height) { index ->
            val (x, y) = index % width - 200 to index / width - 90
            val ink = x in 0 until 300 && y in 0 until 300 && code[x, y]
            ((if (ink) dark else light) + noise.nextInt(24) - 12).toByte()
        }
        return PlanarYUVLuminanceSource(picture, width, height, 0, 0, width, height, false)
    }

    @Test
    fun `every kind of pairing code is read and understood`() {
        val kinds = listOf(
            "http://192.168.1.20:3773/pair#token=ABCDEFGH", "http://192.168.1.20:3773/pair?token=ABCDEFGH",
            "t3code://pair?pairingUrl=http%3A%2F%2F192.168.1.20%3A3773%2Fpair%23token%3DABCDEFGH",
        )
        for (kind in kinds) {
            val read = readQr(camera(kind))
            assertEquals(kind, read)
            val target = parsePairingLink(read!!)
            assertEquals(kind, "192.168.1.20:3773 ABCDEFGH", "${target.httpBaseUrl.host}:${target.httpBaseUrl.port} ${target.code}")
        }
    }

    @Test
    fun `a dim picture is read, an empty one is not`() {
        assertEquals("hello", readQr(camera("hello", dark = 60, light = 120)))
        assertNull(readQr(PlanarYUVLuminanceSource(ByteArray(640 * 480) { 120 }, 640, 480, 0, 0, 640, 480, false)))
    }

    @Test
    fun `every settings link of the official app opens a page`() {
        val links = listOf(
            "notifications", "organization", "project-grouping", "language", "appearance", "thread-rows", "follow-ups", "navigation-tabs", "keyboard", "chat", "voice", "microphone", "voice/advanced",
            "providers", "provider-accounts", "threads", "thread-preferences", "new-threads", "agent-behavior", "tools", "projects", "project", "source-control", "worktrees", "maintenance", "labs", "about",
            "client-storage", "diagnostics", "open-source-licenses", "legal", "scheduled-tasks", "auth", "waitlist", "environments", "connect", "archive", "general", "agents", "thread-list", "code-hosts", "issue-trackers", "usage",
        )
        val pages = SettingsPages::class.java.declaredFields.filter { it.type == String::class.java }.map { it.get(null) as String }.toSet()
        assertEquals(emptyList<String>(), links.filter { SettingsPages.named(it) !in pages })
    }
}
