package app.jrny.browser.tab

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Whose a load is that the Tab sends again, as without tracking parameters or over https. */
class LoadOwnerTest {
    @Test
    fun aTapIsThePersons() {
        assertTrue(LoadOwner.isPersons(gesture = true, redirect = false, direct = false, personsLoadWaits = false))
    }

    @Test
    fun anAddressThePersonTypedAndItsRedirectsAreThePersons() {
        assertTrue(LoadOwner.isPersons(gesture = false, redirect = false, direct = true, personsLoadWaits = true))
        assertTrue(LoadOwner.isPersons(gesture = false, redirect = true, direct = false, personsLoadWaits = true))
    }

    /** The page's script sends the Tab elsewhere while the person's slow load waits. */
    @Test
    fun aLoadThePageStartsByItselfIsntThePersonsWhileTheirLoadWaits() {
        assertFalse(LoadOwner.isPersons(gesture = false, redirect = false, direct = false, personsLoadWaits = true))
    }

    @Test
    fun aRedirectOfAPagesOwnLoadIsntThePersons() {
        assertFalse(LoadOwner.isPersons(gesture = false, redirect = true, direct = false, personsLoadWaits = false))
    }
}
