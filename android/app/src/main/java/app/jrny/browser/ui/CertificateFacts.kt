package app.jrny.browser.ui

import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.Locale

/** What the connection sheet shows of a site's certificate beyond its owner, issuer and expiry. */
object CertificateFacts {
    /** The SHA-256 fingerprint of [certificate], as Firefox's certificate viewer writes it: pairs of capital hex digits joined by colons. */
    fun sha256(certificate: X509Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
            .joinToString(":") { String.format(Locale.ROOT, "%02X", it) }

    /** The DNS names and IP addresses [certificate] is for (its subject alternative names), in its own order. */
    fun names(certificate: X509Certificate): List<String> =
        runCatching { certificate.subjectAlternativeNames.orEmpty() }.getOrDefault(emptyList())
            // 2 is a DNS name and 7 an IP address (RFC 5280); the rest name no site.
            .filter { (it[0] as? Int) == 2 || (it[0] as? Int) == 7 }
            .mapNotNull { it[1] as? String }
            .distinct()

    /**
     * The authority among [installed] that signed [certificate], or null when none did. A site that
     * one of them vouches for loads only with "Trust certificates installed on this device" on.
     */
    fun deviceAuthority(certificate: X509Certificate, installed: List<X509Certificate>): X509Certificate? =
        installed.firstOrNull { authority ->
            authority.subjectX500Principal == certificate.issuerX500Principal &&
                runCatching { certificate.verify(authority.publicKey) }.isSuccess
        }

    /**
     * The certificate authorities installed in Android's settings, by the person, their work or their
     * school: the "user:" entries of AndroidCAStore, the same ones the engine reads.
     */
    fun installedAuthorities(): List<X509Certificate> = runCatching {
        val store = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
        store.aliases().toList().filter { it.startsWith("user:") }.mapNotNull { store.getCertificate(it) as? X509Certificate }
    }.getOrDefault(emptyList())
}
