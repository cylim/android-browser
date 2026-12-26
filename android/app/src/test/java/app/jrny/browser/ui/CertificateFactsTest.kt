package app.jrny.browser.ui

import app.jrny.browser.engine.CertificateExceptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

/** The fingerprint and names the connection sheet shows, against what openssl says of the same certificate. */
class CertificateFactsTest {
    /** Made with openssl for okapi.test, www.okapi.test and 192.168.1.1. */
    private val pem = """
        -----BEGIN CERTIFICATE-----
        MIIBijCCATGgAwIBAgIUDj2Cp49e40uH/UAh6wqtSSa4KnkwCgYIKoZIzj0EAwIw
        FTETMBEGA1UEAwwKb2thcGkudGVzdDAeFw0yNjEyMjYxNDA2NDZaFw0zNjEyMjMx
        NDA2NDZaMBUxEzARBgNVBAMMCm9rYXBpLnRlc3QwWTATBgcqhkjOPQIBBggqhkjO
        PQMBBwNCAASyAN5Gkg0m8GEtis8uhYxcl6A99yvg4FeokxWCYldbN7H6MRq+XP+T
        /+VsM919KjpBZRdcTpfhGvOKzIXIRhtbo18wXTAdBgNVHQ4EFgQUPaLuPhP+pnuT
        eoNcfj27a94rYlwwDwYDVR0TAQH/BAUwAwEB/zArBgNVHREEJDAiggpva2FwaS50
        ZXN0gg53d3cub2thcGkudGVzdIcEwKgBATAKBggqhkjOPQQDAgNHADBEAiBwe/0c
        nsoDFmI+8OUgZAyvBWLYIDhBLGY1DANi+/Bq7AIgRcatjHcPz+X7SgmNfiKY8DrH
        tbp/HB2BYpPVSwWp8vI=
        -----END CERTIFICATE-----
    """.trimIndent()

    private val certificate = CertificateFactory.getInstance("X.509").generateCertificate(pem.byteInputStream()) as X509Certificate

    @Test
    fun theFingerprintIsOpensslsSha256() {
        // openssl x509 -noout -fingerprint -sha256
        assertEquals(
            "73:B9:BD:55:E7:2C:55:5A:F3:E5:11:FF:00:F2:EF:CE:FA:51:6A:83:3D:71:50:02:D1:19:06:E1:C0:3A:50:EA",
            CertificateFacts.sha256(certificate),
        )
    }

    /**
     * The engine names only its worst problem with a certificate (trust, then the name, then the
     * time), so what the error's Details say follows it: an expired certificate of a trusted
     * authority isn't said to come from an unknown one.
     */
    @Test
    fun theReasonsFollowTheEnginesWorstProblem() {
        val later = java.util.Date(certificate.notAfter.time + 1000)
        assertEquals(
            listOf(CertificateExceptions.Problem.Expired(certificate.notAfter)),
            CertificateExceptions.problemsOf(certificate, "okapi.test", category = 3, now = later),
        )
        assertEquals(
            listOf(CertificateExceptions.Problem.WrongSite("okapi.test")),
            CertificateExceptions.problemsOf(certificate, "other.test", category = CertificateExceptions.ERROR_DOMAIN),
        )
        assertEquals(
            listOf(CertificateExceptions.Problem.WrongSite("okapi.test"), CertificateExceptions.Problem.SelfSigned),
            CertificateExceptions.problemsOf(certificate, "other.test", category = CertificateExceptions.ERROR_TRUST),
        )
        assertEquals(listOf(CertificateExceptions.Problem.SelfSigned), CertificateExceptions.problemsOf(certificate, "okapi.test"))
    }

    @Test
    fun theNamesAreTheSitesAndAddressesItIsFor() {
        assertEquals(listOf("okapi.test", "www.okapi.test", "192.168.1.1"), CertificateFacts.names(certificate))
    }

    private fun read(text: String) = CertificateFactory.getInstance("X.509").generateCertificate(text.trimIndent().byteInputStream()) as X509Certificate

    /** An authority a person might install, and a site certificate it signed (openssl, P-256). */
    private val authority = read(
        """
        -----BEGIN CERTIFICATE-----
        MIIBuTCCAV6gAwIBAgIUI4C2g7PJwwzkYp7BEJIY4Ium8/QwCgYIKoZIzj0EAwIw
        OTEdMBsGA1UECgwUT2thcGkgVGVzdCBBdXRob3JpdHkxGDAWBgNVBAMMD09rYXBp
        IFRlc3QgUm9vdDAgFw0yNjEyMjYxNDMyNDdaGA8yMTI2MTIwMjE0MzI0N1owOTEd
        MBsGA1UECgwUT2thcGkgVGVzdCBBdXRob3JpdHkxGDAWBgNVBAMMD09rYXBpIFRl
        c3QgUm9vdDBZMBMGByqGSM49AgEGCCqGSM49AwEHA0IABNtuHYfzkHhcyR/IGWUJ
        LnXF4zGHrg7NfgT4GCdYBQPuzkdPbvLb6X0R0d3BE5jWxF8OZro6A1mr2S0LGTM2
        2ZmjQjBAMB0GA1UdDgQWBBRstneHZ91U9IzuGA0Kmx3Zqi4UhzAPBgNVHRMBAf8E
        BTADAQH/MA4GA1UdDwEB/wQEAwIBBjAKBggqhkjOPQQDAgNJADBGAiEA+VjDcM3k
        aaVoo77/E6YM5Wt77Nv4b05MR7oBg5xi4poCIQCw5yhc+bLuhi0msZnKzywpdKl6
        C85GLSE3leimIA7mpQ==
        -----END CERTIFICATE-----
        """,
    )
    private val signed = read(
        """
        -----BEGIN CERTIFICATE-----
        MIIBkDCCATWgAwIBAgIUJJ+Z5Y2+3TEzuecPV1BE4qW//EEwCgYIKoZIzj0EAwIw
        OTEdMBsGA1UECgwUT2thcGkgVGVzdCBBdXRob3JpdHkxGDAWBgNVBAMMD09rYXBp
        IFRlc3QgUm9vdDAgFw0yNjEyMjYxNDMyNDdaGA8yMTI2MTIwMjE0MzI0N1owFDES
        MBAGA1UEAwwJbG9jYWxob3N0MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEPNjG
        S94vFAIiLCTFz2uzrY1oYZo6bCooQRl88QJor1BK6Ius1YVp8nNORcnOcM5cxc6u
        ISqCEaGL293LuutZ+qM+MDwwGgYDVR0RBBMwEYIJbG9jYWxob3N0hwR/AAABMAkG
        A1UdEwQCMAAwEwYDVR0lBAwwCgYIKwYBBQUHAwEwCgYIKoZIzj0EAwIDSQAwRgIh
        AKq+D7tVdfxEfVkDH84wU4xeRT65ADZtEbL8VFm0YPCrAiEA3Tr3NMmmK1g9xVqn
        RBADrIiKuPK5oEfZQrYH4OH165Y=
        -----END CERTIFICATE-----
        """,
    )

    /** Another authority with the very same name but a key of its own. */
    private val lookAlike = read(
        """
        -----BEGIN CERTIFICATE-----
        MIIBpzCCAU6gAwIBAgIUSbB0YI3uPbh4y1S1R624twKiT6MwCgYIKoZIzj0EAwIw
        OTEdMBsGA1UECgwUT2thcGkgVGVzdCBBdXRob3JpdHkxGDAWBgNVBAMMD09rYXBp
        IFRlc3QgUm9vdDAgFw0yNjEyMjYxNDMyNDdaGA8yMTI2MTIwMjE0MzI0N1owOTEd
        MBsGA1UECgwUT2thcGkgVGVzdCBBdXRob3JpdHkxGDAWBgNVBAMMD09rYXBpIFRl
        c3QgUm9vdDBZMBMGByqGSM49AgEGCCqGSM49AwEHA0IABBOh4ajRcMGaOZcv4i61
        clPzOMZPlasGvcVhnL0d4Ry7fb168DeWWi/jGoUNYnKB+Rhcujm6J0ksldLxArjG
        UZSjMjAwMB0GA1UdDgQWBBQ1eGhSmHoV2iuTQPld8HIyZ/hGCjAPBgNVHRMBAf8E
        BTADAQH/MAoGCCqGSM49BAMCA0cAMEQCIGCBVv0rML5jurxE+Z0VaQubNzczH+VM
        RqJjSG68qumVAiAzMeE4QCY/AJtZ0N6FidlAq7KXlx7uPdL2qUxS9jpYrQ==
        -----END CERTIFICATE-----
        """,
    )

    @Test
    fun anInstalledAuthorityIsNamedOnlyWhenItSignedTheSite() {
        assertEquals(authority, CertificateFacts.deviceAuthority(signed, listOf(lookAlike, authority)))
        // The same name is not enough: the signature must check out against its key.
        assertNull(CertificateFacts.deviceAuthority(signed, listOf(lookAlike)))
        assertNull(CertificateFacts.deviceAuthority(signed, emptyList()))
        // A public site's certificate, signed by none of them, names none.
        assertNull(CertificateFacts.deviceAuthority(certificate, listOf(authority, lookAlike)))
    }
}
