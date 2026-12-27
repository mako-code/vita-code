package dev.mako.vita.code.push

import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.File
import java.security.KeyFactory
import java.security.KeyPair
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The relay opens the same file in its own tests, so both halves agree as long as both pass. */
class PushAddressTest {
    private val made = json(File("../relay/test/address.json").readText())
    private fun of(name: String) = made[name].str()!!
    private val place = made["place"].obj()!!.let { Place(it["fid"].str()!!, it["secret"].str()!!, it["word"].str()!!, it["urgent"].bool()!!, it["until"].long()!!) }

    @Test
    fun `an address is sealed as the relay opens it`() {
        val keys = KeyFactory.getInstance("EC")
        val oneTime = KeyPair(
            keys.generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(of("oneTimePublic")))),
            keys.generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(of("oneTimePrivate")))),
        )
        assertEquals("https://relay.example/v1/${of("address")}", pushAddress("https://relay.example/", relayKey(of("publicKey"))!!, place, oneTime))
        assertEquals("with the relay's password in it", "https://relay.example/v1/${of("addressWithPassword")}", pushAddress("https://relay.example/", relayKey(of("publicKey"))!!, place.copy(password = of("password")), oneTime))
    }

    @Test
    fun `no two addresses are alike, and none shows what is in it`() {
        val key = relayKey(of("publicKey"))!!
        val (one, two) = List(2) { pushAddress("https://relay.example", key, place) }
        assertNotEquals(one, two)
        listOf(place.installation, place.secret, place.word).forEach { secret -> assertEquals(false, secret in one) }
    }

    @Test
    fun `an address is as long with one password as with another, and with none`() {
        val key = relayKey(of("publicKey"))!!
        val lengths = listOf("", "twelve-signs", "\"\\".repeat(32), "a".repeat(64)).map { pushAddress("https://relay.example", key, place.copy(password = it)).length }
        assertEquals(1, lengths.toSet().size)
    }

    @Test
    fun `what is no key gives no pushes`() {
        listOf("", "AAAA", "not base64!", of("publicKey").drop(4)).forEach { assertNull(it, relayKey(it)) }
        // Anybody can put up a relay, so a point beside the curve must not reach what seals.
        val beside = java.util.Base64.getUrlDecoder().decode(made["publicKey"].str()!!).also { it[64] = (it[64] + 1).toByte() }
        assertNull(relayKey(java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(beside)))
    }
}
