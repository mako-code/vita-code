package dev.mako.vita.code.connect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NearbyTest {
    @Test
    fun `the field takes a code or a whole link`() {
        assertEquals("AB12CD34", pairingCodeIn(" ab12cd34 "))
        assertEquals("tOkEn", pairingCodeIn("http://192.168.1.20:3773/pair#token=tOkEn"))
        assertEquals("tOkEn", pairingCodeIn("https://app.t3.codes/pair?host=http%3A%2F%2F192.168.1.20%3A3773#token=tOkEn"))
        assertEquals("", pairingCodeIn("  "))
        assertNull("a link without a code", pairingCodeIn("http://192.168.1.20:3773/"))
    }
}
