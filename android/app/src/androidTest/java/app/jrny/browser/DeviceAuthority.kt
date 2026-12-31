package app.jrny.browser

import androidx.test.platform.app.InstrumentationRegistry
import java.security.KeyFactory
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocketFactory

/**
 * A certificate authority made for one test run, as a person, their work or their school might
 * install in Android's settings, and a certificate it signed for 127.0.0.1 that [TestServer] can
 * serve. No key is kept in the repository: the run passes them as instrumentation arguments
 * (`okapiRoot`, `okapiSite` and `okapiSiteKey`, each base64 of its DER), made with openssl and the
 * authority installed by android/device-authority-test.sh. Without them the tests that need it
 * are skipped.
 */
object DeviceAuthority {
    private val arguments get() = InstrumentationRegistry.getArguments()

    private fun bytes(name: String): ByteArray? = arguments.getString(name)?.let { Base64.getDecoder().decode(it) }

    private fun read(der: ByteArray) = CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate

    val root: X509Certificate? by lazy { bytes("okapiRoot")?.let(::read) }

    /** The certificate for 127.0.0.1 that [root] signed. */
    val site: X509Certificate by lazy { read(bytes("okapiSite")!!) }

    /**
     * Skips a test when the run gave no authority, and fails it when the run gave one that isn't
     * installed in Android's settings, so a run of device-authority-test.sh can't pass by skipping.
     */
    fun assumeInstalled() {
        org.junit.Assume.assumeTrue("the run gave no test authority", root != null)
        org.junit.Assert.assertTrue("the test authority is installed", app.jrny.browser.ui.CertificateFacts.installedAuthorities().contains(root))
    }

    /** Sockets that answer with the site certificate [root] signed. */
    fun serverSockets(): SSLServerSocketFactory {
        val key = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(bytes("okapiSiteKey")!!))
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null)
            setKeyEntry("site", key, CharArray(0), arrayOf(site, root!!))
        }
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, CharArray(0)) }
        return SSLContext.getInstance("TLS").apply { init(keys.keyManagers, null, null) }.serverSocketFactory
    }
}
