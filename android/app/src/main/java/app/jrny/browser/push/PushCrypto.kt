package app.jrny.browser.push

import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import java.security.spec.PKCS8EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * A push subscription's own keys (SPEC, "Push"): a P-256 key pair, the public half as an
 * uncompressed point and the private half PKCS #8 encoded, and a 16-byte auth secret. A site's
 * server encrypts each message to them, and they never leave the device.
 */
data class PushKeys(val publicKey: ByteArray, val privateKey: ByteArray, val authSecret: ByteArray) {
    override fun equals(other: Any?) = other is PushKeys && publicKey.contentEquals(other.publicKey) &&
        privateKey.contentEquals(other.privateKey) && authSecret.contentEquals(other.authSecret)

    override fun hashCode() = publicKey.contentHashCode()

    /** Keys stay out of logs. */
    override fun toString() = "PushKeys"
}

/**
 * Web Push message encryption, RFC 8291 over RFC 8188's `aes128gcm`. GeckoView passes a push
 * message's bytes to the service worker as they come and decrypts nothing itself
 * (`GeckoViewPushController.sys.mjs` hands them straight to `notifyPushWithData`), so Okapi
 * decrypts. AES-GCM authenticates each message with keys only the subscription and the site's
 * server share, so anything else, however it arrives, decrypts to nothing.
 */
object PushCrypto {
    /** A push message is at most 4,096 bytes (RFC 8030, and UnifiedPush). */
    const val MAX_MESSAGE = 4_096
    private const val SALT = 16
    private const val POINT = 65
    private const val TAG = 16
    private const val HEADER = SALT + 4 + 1

    private val random = SecureRandom()

    /** P-256 and its numbers, to check that a sender's key is a point on the curve. */
    private val curve: ECParameterSpec by lazy {
        AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }.getParameterSpec(ECParameterSpec::class.java)
    }

    /** A new subscription's keys. */
    fun newKeys(): PushKeys {
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), random) }.generateKeyPair()
        return PushKeys(point(pair.public as ECPublicKey), pair.private.encoded, ByteArray(16).also(random::nextBytes))
    }

    /** The message's salt, which no two messages share, or null when [message] is too short to have one. */
    fun salt(message: ByteArray): ByteArray? = if (message.size < HEADER) null else message.copyOf(SALT)

    /**
     * The plain text of [message], sent to [keys], or null when it wasn't: another subscription's,
     * changed on the way, malformed, longer than one record or than [MAX_MESSAGE].
     */
    fun decrypt(message: ByteArray, keys: PushKeys): ByteArray? = runCatching {
        if (message.size > MAX_MESSAGE || message.size < HEADER + POINT + TAG + 1) return null
        val header = ByteBuffer.wrap(message)
        val salt = ByteArray(SALT).also(header::get)
        val recordSize = header.int.toLong() and 0xffffffffL
        if (header.get().toInt() and 0xff != POINT) return null
        val senderPoint = ByteArray(POINT).also(header::get)
        val record = message.copyOfRange(header.position(), message.size)
        // One record only: a message longer than its record size would need more.
        if (recordSize < TAG + 2 || record.size > recordSize) return null
        val sender = publicKey(senderPoint) ?: return null
        val (key, nonce) = contentKeys(agree(privateKey(keys), sender), keys.authSecret, keys.publicKey, senderPoint, salt)
        val padded = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG * 8, nonce))
            doFinal(record)
        }
        // The text, then 2 for the last record, then any zeros.
        val end = padded.indexOfLast { it != 0.toByte() }
        if (end < 0 || padded[end] != 2.toByte()) return null
        padded.copyOf(end)
    }.getOrNull()

    /** Encrypts [text] to a subscription, as a site's server does. Tests send messages with it. */
    fun encrypt(text: ByteArray, publicKey: ByteArray, authSecret: ByteArray): ByteArray {
        val sender = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), random) }.generateKeyPair()
        val senderPoint = point(sender.public as ECPublicKey)
        val salt = ByteArray(SALT).also(random::nextBytes)
        val (key, nonce) = contentKeys(agree(sender.private, requireNotNull(publicKey(publicKey))), authSecret, publicKey, senderPoint, salt)
        val record = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG * 8, nonce))
            doFinal(text + 2.toByte())
        }
        return ByteBuffer.allocate(HEADER + POINT + record.size)
            .put(salt).putInt(MAX_MESSAGE).put(POINT.toByte()).put(senderPoint).put(record).array()
    }

    /** RFC 8291 section 3.4 and RFC 8188 section 2.2: the content key and the nonce. */
    private fun contentKeys(shared: ByteArray, authSecret: ByteArray, receiver: ByteArray, sender: ByteArray, salt: ByteArray): Pair<ByteArray, ByteArray> {
        val info = "WebPush: info".toByteArray() + 0.toByte() + receiver + sender
        val ikm = expand(hmac(authSecret, shared), info, 32)
        val prk = hmac(salt, ikm)
        return expand(prk, "Content-Encoding: aes128gcm".toByteArray() + 0.toByte(), 16) to expand(prk, "Content-Encoding: nonce".toByteArray() + 0.toByte(), 12)
    }

    /** HKDF-Expand for one block, which is all [length] up to 32 needs. */
    private fun expand(prk: ByteArray, info: ByteArray, length: Int) = hmac(prk, info + 1.toByte()).copyOf(length)

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256"))
        doFinal(data)
    }

    private fun agree(private: PrivateKey, public: PublicKey): ByteArray = KeyAgreement.getInstance("ECDH").run {
        init(private)
        doPhase(public, true)
        generateSecret()
    }

    private fun privateKey(keys: PushKeys): PrivateKey = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(keys.privateKey))

    /** The private key whose number is [raw], 32 bytes as in RFC 8291's example. */
    internal fun privateKey(raw: ByteArray): PrivateKey = KeyFactory.getInstance("EC").generatePrivate(ECPrivateKeySpec(BigInteger(1, raw), curve))

    /** [point] as a P-256 public key, or null when it is no point on the curve. */
    internal fun publicKey(point: ByteArray): PublicKey? {
        if (point.size != POINT || point[0] != 4.toByte()) return null
        val x = BigInteger(1, point.copyOfRange(1, 33))
        val y = BigInteger(1, point.copyOfRange(33, 65))
        val field = (curve.curve.field as java.security.spec.ECFieldFp).p
        if (x >= field || y >= field) return null
        // y² = x³ + ax + b, or the key would let a sender learn about the private key.
        val left = y.modPow(BigInteger.valueOf(2), field)
        val right = x.modPow(BigInteger.valueOf(3), field).add(curve.curve.a.multiply(x)).add(curve.curve.b).mod(field)
        if (left != right) return null
        return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), curve))
    }

    /** [key] as an uncompressed point: 4, then x and y in 32 bytes each. */
    private fun point(key: ECPublicKey): ByteArray {
        fun bytes(n: BigInteger) = n.toByteArray().takeLast(32).toByteArray().let { ByteArray(32 - it.size) + it }
        return byteArrayOf(4) + bytes(key.w.affineX) + bytes(key.w.affineY)
    }
}
