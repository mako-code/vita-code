package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PairingLinkTest {
    private fun check(input: String, base: String, code: String) {
        val target = parsePairingLink(input)
        assertEquals(base, target.httpBaseUrl.toString())
        assertEquals(code, target.code)
    }

    @Test
    fun `reads every form a pairing link takes`() {
        check("http://192.168.1.20:3773/pair#token=ABC", "http://192.168.1.20:3773/", "ABC")
        check("t3code://pair?pairingUrl=http%3A%2F%2F127.0.0.1%3A4773%2Fpair%23token%3DVDL6", "http://127.0.0.1:4773/", "VDL6")
        check("https://app.t3.codes/pair?host=https%3A%2F%2Fbox.example%3A8443&label=Box#token=Q1", "https://box.example:8443/", "Q1")
        check("wss://box.example/pair?token=Z", "https://box.example/", "Z")
        check("  https://box.example/pair#token=Z  ", "https://box.example/", "Z")
    }

    @Test
    fun `an address without a scheme is http only for an IP`() {
        assertEquals("http://10.0.0.4:3773/", pairingTarget("10.0.0.4:3773", "A").httpBaseUrl.toString())
        assertEquals("https://box.tail.ts.net/", pairingTarget("box.tail.ts.net", "A").httpBaseUrl.toString())
    }

    @Test
    fun `a typed address says how it will be reached before a code is there`() {
        assertEquals(false, pairingAddress("203.0.113.9:3773")!!.isHttps)
        assertEquals(false, pairingAddress("http://box.example.com")!!.isHttps)
        assertEquals(true, pairingAddress("box.example.com")!!.isHttps)
        assertEquals("http://192.168.1.5:3773/", pairingAddress("http://192.168.1.5:3773/pair#token=ABC").toString())
        assertEquals(null, pairingAddress("  "))
    }

    @Test
    fun `says what is missing`() {
        fun reason(input: String) = assertThrows(PairingLinkException::class.java) { parsePairingLink(input) }.reason
        assertEquals(PairingLinkException.Reason.MissingAddress, reason(" "))
        assertEquals(PairingLinkException.Reason.MissingCode, reason("https://box.example/pair"))
        assertEquals(PairingLinkException.Reason.InvalidAddress, reason("https://"))
    }
}
