package dev.mako.vita.protocol

import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.math.BigInteger
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DpopTest {
    private fun decode(part: String) = Base64.getUrlDecoder().decode(part)

    @Test
    fun `proof verifies against the key it carries`() {
        repeat(50) {
            val key = SoftwareDpopKey.generate()
            val (header, payload, signature) = key.proof("post", "https://Host.example:443/oauth/token?x=1#y").split('.')
            val point = ECPoint(BigInteger(1, decode(key.x)), BigInteger(1, decode(key.y)))
            val curve = AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }
                .getParameterSpec(ECParameterSpec::class.java)
            val verified = Signature.getInstance("SHA256withECDSAinP1363Format").run {
                initVerify(KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, curve)))
                update("$header.$payload".toByteArray())
                verify(decode(signature))
            }
            assertTrue(verified)
            val claims = WireJson.parseToJsonElement(String(decode(payload))).obj()!!
            assertEquals("POST", claims["htm"].str())
            assertEquals("https://host.example/oauth/token", claims["htu"].str())
        }
    }

    @Test
    fun `htu keeps a port that is not the default`() {
        assertEquals("http://127.0.0.1:4773/ws", dpopHtu("http://127.0.0.1:4773/ws?wsTicket=a"))
        assertEquals("http://[::1]/", dpopHtu("http://[::1]:80"))
        assertEquals("http://dev_box:4773/a%2Fb", dpopHtu("http://DEV_box:4773/a%2Fb?q=1#part"))
        assertEquals("wss://my_box.local/ws", dpopHtu("wss://MY_box.local:443/ws?ticket=redacted"))
        assertEquals("ws://[::1]:4773/", dpopHtu("ws://[::1]:4773"))
    }
}
