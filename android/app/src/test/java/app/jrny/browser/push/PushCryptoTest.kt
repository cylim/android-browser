package app.jrny.browser.push

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Base64

class PushCryptoTest {
    private fun bytes(base64url: String): ByteArray = Base64.getUrlDecoder().decode(base64url)

    /** RFC 8291, Appendix A: the user agent's keys and auth secret, and the message sent to them, whose header and record it gives apart. */
    private val keys = PushKeys(
        publicKey = bytes("BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4"),
        privateKey = PushCrypto.privateKey(bytes("q1dXpw3UpT5VOmu_cf_v6ih07Aems3njxI-JWgLcM94")).encoded,
        authSecret = bytes("BTBZMqHH6r4Tts7J_aSIgg"),
    )
    private val message = bytes(
        "DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8",
    ) + bytes(
        "8pfeW0KbunFT06SuDKoJH9Ql87S1QUrdirN6GcG7sFz1y1sqLgVi1VhjVkHsUoEsbI_0LpXMuGvnzQ",
    )

    @Test
    fun decryptsTheRfcsExampleMessage() {
        assertEquals("When I grow up, I want to be a watermelon", PushCrypto.decrypt(message, keys)?.toString(Charsets.UTF_8))
    }

    @Test
    fun theSaltNamesTheMessage() {
        assertArrayEquals(bytes("DGv6ra1nlYgDCS1FRnbzlw"), PushCrypto.salt(message))
        assertNull(PushCrypto.salt(ByteArray(10)))
    }

    @Test
    fun aMessageItsOwnSenderEncryptsDecrypts() {
        val made = PushCrypto.newKeys()
        val sent = PushCrypto.encrypt("Lunch is ready".toByteArray(), made.publicKey, made.authSecret)
        assertEquals("Lunch is ready", PushCrypto.decrypt(sent, made)?.toString(Charsets.UTF_8))
        // Each message has its own salt and sender key.
        val again = PushCrypto.encrypt("Lunch is ready".toByteArray(), made.publicKey, made.authSecret)
        assert(!PushCrypto.salt(sent).contentEquals(PushCrypto.salt(again)))
    }

    @Test
    fun anythingElseDecryptsToNothing() {
        // Another subscription's keys, another auth secret.
        assertNull(PushCrypto.decrypt(message, PushCrypto.newKeys()))
        assertNull(PushCrypto.decrypt(message, keys.copy(authSecret = ByteArray(16))))
        // One byte changed anywhere: in the salt, the sender's key, or the encrypted text.
        for (at in listOf(0, 30, message.size - 1)) {
            assertNull("byte $at", PushCrypto.decrypt(message.copyOf().also { it[at] = (it[at] + 1).toByte() }, keys))
        }
        // Cut short, empty, a record size the header can't have, or a sender key that is no point on the curve.
        assertNull(PushCrypto.decrypt(message.copyOf(message.size - 1), keys))
        assertNull(PushCrypto.decrypt(ByteArray(0), keys))
        assertNull(PushCrypto.decrypt(message.copyOf().also { it[16] = 0; it[17] = 0; it[18] = 0; it[19] = 1 }, keys))
        assertNull(PushCrypto.decrypt(message.copyOf().also { it[22] = (it[22] + 1).toByte() }, keys))
        // A key id that isn't a P-256 public key.
        assertNull(PushCrypto.decrypt(message.copyOf().also { it[20] = 64 }, keys))
        // Longer than the 4,096 bytes a push message may have.
        assertNull(PushCrypto.decrypt(message + ByteArray(4_000), keys))
    }

    @Test
    fun aSenderKeyOffTheCurveIsNoKey() {
        // A changed byte also breaks decryption, so this asks the key check itself: a point whose
        // y doesn't fit x could let a sender learn the private key, whatever the provider does.
        val point = PushCrypto.newKeys().publicKey
        assertNotNull(PushCrypto.publicKey(point))
        assertNull(PushCrypto.publicKey(point.copyOf().also { it[64] = (it[64] + 1).toByte() }))
    }

    @Test
    fun newKeysAreP256WithASixteenByteSecret() {
        val made = PushCrypto.newKeys()
        assertEquals(65, made.publicKey.size)
        assertEquals(4.toByte(), made.publicKey[0])
        assertEquals(16, made.authSecret.size)
        assert(!made.authSecret.contentEquals(PushCrypto.newKeys().authSecret))
    }
}
