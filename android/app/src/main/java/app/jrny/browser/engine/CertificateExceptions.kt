package app.jrny.browser.engine

import android.util.Base64
import app.jrny.browser.profile.WebProfile
import java.security.cert.X509Certificate
import java.util.Date
import java.util.Locale

/**
 * The way past a certificate the engine refused, for a device of the person's own on their
 * network, such as a router or a NAS (SPEC, "Error pages"). Only for a [local] host; a public
 * site's certificate can be read, to say what is wrong with it, but never let through. The engine
 * keeps the exception for that host and port in one Profile's store, its own or its Private
 * Tabs', until the app's process ends, and never for a host that asked for HTTPS only (HSTS).
 *
 * Use it on the main thread.
 */
object CertificateExceptions {
    /** What is wrong with a certificate, as the person is told before they let it through. */
    sealed interface Problem {
        data class Expired(val on: Date) : Problem
        data class NotYetValid(val from: Date) : Problem

        /** It names another site, [name], or none at all when [name] is null. */
        data class WrongSite(val name: String?) : Problem
        data object SelfSigned : Problem

        /** It comes from an authority the engine doesn't trust. */
        data object UnknownIssuer : Problem
    }

    /** The exceptions given in this process: a store's name, the host and the port. */
    private val held = mutableSetOf<Triple<String, String, Int>>()

    /**
     * True when another store let [host]'s certificate on [port] through and [profile]'s didn't.
     * GeckoView 162 keeps a certificate exception for the whole engine, whatever the session
     * context it was given for, so the Tab refuses such a page itself before it is asked for.
     */
    fun heldElsewhere(profile: WebProfile, host: String, port: Int): Boolean {
        val name = host.lowercase(Locale.ROOT)
        return !holds(profile, name, port) && held.any { it.second == name && it.third == port }
    }

    /** True while [profile]'s store lets [host]'s certificate on [port] through. */
    fun holds(profile: WebProfile, host: String, port: Int): Boolean = Triple(profile.name, host.lowercase(Locale.ROOT), port) in held

    /** A certificate a site shows, and whether the engine trusts the authorities that issued it. */
    class Shown(val certificate: X509Certificate, val issuerTrusted: Boolean)

    /**
     * Reads the certificate [host] on [port] shows to [profile]'s store, without sending it a
     * request. [then] gets it, or null when the host keeps to HTTPS only (HSTS), the engine marks
     * its error as one no exception can pass, or it couldn't be read. Only a [local] host's can
     * then be let through with [allow].
     */
    fun inspect(profile: WebProfile, host: String, port: Int, then: (Shown?) -> Unit) {
        InsecureSites.inspectCertificate(host, port, profile) { found ->
            val usable = found?.takeIf { it.optBoolean("overridable") && !it.optBoolean("hsts", true) }
            val certificate = usable?.optString("certificate")?.let(::parse)
            then(certificate?.let { Shown(it, usable.optBoolean("issuerTrusted")) })
        }
    }

    private fun parse(base64: String): X509Certificate? = runCatching {
        java.security.cert.CertificateFactory.getInstance("X.509")
            .generateCertificate(Base64.decode(base64, Base64.DEFAULT).inputStream()) as X509Certificate
    }.getOrNull()

    /**
     * Lets [certificate] through for [host] on [port] in [profile]'s store, until the process
     * ends. [then] gets true once it may, or false when the engine refused, as for a host with HSTS.
     */
    fun allow(profile: WebProfile, host: String, port: Int, certificate: X509Certificate, then: (Boolean) -> Unit) {
        if (!local(host)) return then(false)
        val encoded = Base64.encodeToString(certificate.encoded, Base64.NO_WRAP)
        InsecureSites.allowCertificate(host, port, profile, encoded) { ok ->
            if (ok) held += Triple(profile.name, host.lowercase(Locale.ROOT), port)
            then(ok)
        }
    }

    /**
     * True for a host on the person's own network or device: a private, link-local or loopback
     * address, a name of one label such as `nas`, or one under `.local`, `.lan`, `.home.arpa`,
     * `.internal` or `.localdomain`. Never a public site, which has no reason for a certificate
     * the engine can't trust.
     */
    fun local(host: String): Boolean {
        val name = host.removePrefix("[").removeSuffix("]").trimEnd('.').lowercase(Locale.ROOT)
        if (name.isEmpty()) return false
        if (':' in name) return localIpv6(name)
        ipv4(name)?.let { return localIpv4(it) }
        if (name.any { !(it.isLetterOrDigit() && it.code < 128) && it != '-' && it != '.' }) return false
        return '.' !in name || LOCAL_SUFFIXES.any { name.endsWith(it) }
    }

    private fun ipv4(name: String): IntArray? {
        val parts = name.split('.')
        if (parts.size != 4) return null
        return IntArray(4) { parts[it].toIntOrNull()?.takeIf { n -> n in 0..255 && parts[it].length in 1..3 } ?: return null }
    }

    private fun localIpv4(a: IntArray): Boolean = a[0] == 10 || a[0] == 127 ||
        (a[0] == 172 && a[1] in 16..31) || (a[0] == 192 && a[1] == 168) || (a[0] == 169 && a[1] == 254)

    private fun localIpv6(name: String): Boolean {
        if (name == "::1") return true
        val first = name.substringBefore(':').ifEmpty { return false }.toIntOrNull(16) ?: return false
        // fc00::/7, unique local, and fe80::/10, link-local.
        return first and 0xfe00 == 0xfc00 || first and 0xffc0 == 0xfe80
    }

    /**
     * What is wrong with [certificate] for [host], at [now]: at least one problem. Its issuer is
     * named as a problem unless the engine trusts it, [issuerTrusted].
     */
    fun problemsOf(certificate: X509Certificate, host: String, now: Date = Date(), issuerTrusted: Boolean = false): List<Problem> = buildList {
        if (now.after(certificate.notAfter)) add(Problem.Expired(certificate.notAfter))
        if (now.before(certificate.notBefore)) add(Problem.NotYetValid(certificate.notBefore))
        val names = runCatching { certificate.subjectAlternativeNames }.getOrNull().orEmpty()
            .filter { it.size >= 2 && (it[0] == DNS || it[0] == IP) }
            .mapNotNull { (it[1] as? String)?.lowercase(Locale.ROOT) }
        val wanted = host.removePrefix("[").removeSuffix("]").lowercase(Locale.ROOT)
        if (names.none { matches(it, wanted) }) add(Problem.WrongSite(names.firstOrNull()))
        if (issuerTrusted && isNotEmpty()) return@buildList
        add(if (certificate.issuerX500Principal == certificate.subjectX500Principal) Problem.SelfSigned else Problem.UnknownIssuer)
    }

    /** True when the certificate's [name] covers [host], with a `*.` that stands for one label. */
    private fun matches(name: String, host: String): Boolean =
        name == host || (name.startsWith("*.") && host.substringAfter('.', "") == name.removePrefix("*.") && host.substringBefore('.').isNotEmpty())

    private val LOCAL_SUFFIXES = listOf(".local", ".lan", ".home.arpa", ".internal", ".localdomain")
    private const val DNS = 2
    private const val IP = 7
}
