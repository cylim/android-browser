package app.jrny.browser

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocketFactory
import javax.security.auth.x500.X500Principal

/**
 * A certificate that a test server signs itself, as a router or a NAS does: no authority vouches
 * for it and it names no site. Android's keystore makes the key and the certificate on the device,
 * so the repository holds no key.
 */
object TestCertificate {
    private const val ALIAS = "okapi-test-tls"

    private val keyStore: KeyStore by lazy {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!store.containsAlias(ALIAS)) {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
                initialize(
                    KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                        .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256)
                        .setCertificateSubject(X500Principal("CN=Okapi test device"))
                        .setCertificateSerialNumber(BigInteger.ONE)
                        .build(),
                )
            }.generateKeyPair()
        }
        store
    }

    /** The certificate, which signs itself. */
    val certificate: X509Certificate get() = keyStore.getCertificate(ALIAS) as X509Certificate

    /** Server sockets that answer over TLS with [certificate]. */
    fun serverSockets(): SSLServerSocketFactory {
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keyStore, null) }
        return SSLContext.getInstance("TLS").apply { init(keys.keyManagers, null, null) }.serverSocketFactory
    }
}
