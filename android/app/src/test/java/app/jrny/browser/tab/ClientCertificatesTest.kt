package app.jrny.browser.tab

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The certificate a Profile's store chose for a host stays with that store and host only (SPEC, "Client certificates"). */
class ClientCertificatesTest {

    private val work = "jrny-profile-work"
    private val personal = "jrny-profile-personal"
    private val privateSession = "jrny-private-work-1"

    @After
    fun forgetAll() = listOf(work, personal, privateSession, "jrny-private-work-2").forEach(ClientCertificates::forget)

    @Test
    fun aChoiceIsKeptForItsStoreAndHostOnly() {
        ClientCertificates.remember(work, "portal.example", "work-id")

        assertEquals("work-id", ClientCertificates.chosen(work, "portal.example"))
        assertNull(ClientCertificates.chosen(work, "other.example"))
        assertNull(ClientCertificates.chosen(personal, "portal.example"))
        assertNull(ClientCertificates.chosen(privateSession, "portal.example"))
    }

    @Test
    fun clearingAStoreForgetsItsChoicesAndNoOthers() {
        ClientCertificates.remember(privateSession, "portal.example", "work-id")
        ClientCertificates.remember(work, "portal.example", "work-id")

        // The Private Tabs' session ends: the next one is asked again.
        ClientCertificates.forget(privateSession)

        assertNull(ClientCertificates.chosen(privateSession, "portal.example"))
        assertNull(ClientCertificates.chosen("jrny-private-work-2", "portal.example"))
        assertEquals("work-id", ClientCertificates.chosen(work, "portal.example"))
    }
}
