package app.jrny.browser.signin

import app.jrny.browser.LeavesTabsAsFound
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.BrowsingData
import app.jrny.browser.MainActivity
import app.jrny.signin.APP
import app.jrny.signin.FORUM
import app.jrny.signin.SignInSite
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Okapi's main promise with the sign-in test site's password form, in the real window: three
 * Profiles and a Private Tab are each signed in to the same site as a different Account at the
 * same time, and each keeps its own Account while another signs out, clears its cookies and site
 * data, or is deleted. The form sets the session id in four cookies: SameSite Lax, Strict and
 * None, and a `__Host-` one, the last two Secure, which `*.localhost` allows.
 */
@RunWith(AndroidJUnit4::class)
class PasswordSignInTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private val site = SignInSite()
    private val driver = SignInDriver(compose, site)

    @After
    fun cleanUp() {
        driver.deleteMade()
        site.close()
    }

    private fun signIn(place: Place, account: String, stay: Boolean) {
        val tab = driver.load(place, site.url(APP, "/signin/password")) { it == "App: sign in" }
        driver.submit(tab, "signin", "username" to account, "password" to "$account-password", "stay" to if (stay) "on" else "off")
        driver.awaitTitle(tab, "App: $account")
        driver.signsIn(place, account)
    }

    @Test
    fun eachProfileKeepsItsOwnAccountWhileTheOthersSignOutClearAndAreDeleted() {
        val first = driver.firstProfile()
        val private = driver.newPrivateTab(first)
        val ana = driver.newProfile("Ana")
        val ben = driver.newProfile("Ben")
        val cleo = driver.newProfile("Cleo")
        val signedIn = linkedMapOf(ana to "ana", ben to "ben", cleo to "cleo", private to "dev")
        signedIn.forEach { (place, account) -> signIn(place, account, stay = place == ana) }

        // All at once, each its own Account, in every cookie; the first Profile's own Tab saw none.
        fun checkAll() = signedIn.forEach { (place, account) -> driver.assertSignedIn(place, APP, account, COOKIES) }
        checkAll()
        driver.assertSignedIn(Place(first), APP, null, emptySet())
        // Another site of the same server knows none of them.
        driver.assertSignedIn(ana, FORUM, null, emptySet())
        assertEquals(emptySet<String>(), driver.sessionCookiesSent(ana, FORUM))

        // Back and forth.
        driver.assertSignedIn(ben, APP, "ben", COOKIES)
        driver.assertSignedIn(ana, APP, "ana", COOKIES)
        driver.assertSignedIn(ben, APP, "ben", COOKIES)

        // Ben signs out: the server ends his session, and nobody else's, and his Profile drops the cookies.
        val tab = driver.load(ben, site.url(APP)) { it == "App: ben" }
        driver.submit(tab, "signout")
        driver.awaitTitle(tab, "App: signed out")
        assertTrue(site.store.sessions().none { "ben" in it.accounts })
        assertEquals(emptySet<String>(), driver.sessionCookiesSent(ben, APP))
        signedIn.remove(ben)
        driver.assertSignedIn(ben, APP, null, emptySet())
        checkAll()

        // Cleo's Profile clears its cookies and site data: signed out there only. The server still
        // has her session, which only the browser forgot.
        compose.runOnUiThread { driver.browser().clearBrowsingData(cleo.profile, setOf(BrowsingData.Cookies)) }
        signedIn.remove(cleo)
        driver.eventually { driver.assertSignedIn(cleo, APP, null, emptySet()) }
        assertTrue(site.store.sessions().any { "cleo" in it.accounts })
        checkAll()

        // Ana's Profile is deleted: the others stay signed in.
        compose.runOnUiThread { driver.browser().delete(ana.profile) }
        compose.waitUntil(10_000) { driver.browser().profiles.value.none { it.id == ana.profile.id } }
        signedIn.remove(ana)
        checkAll()

        // A Profile made after the others signed in is signed out.
        val late = driver.newProfile("Late")
        driver.assertSignedIn(late, APP, null, emptySet())
        driver.assertSignedIn(private, APP, "dev", COOKIES)
        driver.assertNoRequestMixedPlaces()
        assertEquals(setOf("ana", "cleo", "dev"), site.store.sessions().flatMap { it.accounts }.toSet())
    }

    @Test
    fun aTabOpenedInOrMovedToAnotherProfileShowsThatProfilesAccount() {
        val ana = driver.newProfile("Ana")
        val ben = driver.newProfile("Ben")
        val cleo = driver.newProfile("Cleo")
        signIn(ana, "ana", stay = false)
        signIn(ben, "ben", stay = false)
        driver.load(ana, site.url(APP, "/?probe=moving")) { it == "App: ana" }
        val anasTab = driver.browser().active.value!!.selected

        // Open in Profile: the same address, with Ben's Account, and Ana's Tab stays.
        compose.runOnUiThread { driver.browser().openInProfile(anasTab, ben.profile) }
        compose.waitUntil(10_000) { driver.browser().active.value?.profile?.id == ben.profile.id }
        val opened = driver.tab()
        assertEquals(COOKIES.associateWith { "ben" } + TOKENS.associateWith { "" } + ("basic" to ""), driver.readStatus(opened))
        assertEquals(setOf("ben"), site.store.seen.last { it.probe == "moving" }.accounts)

        // Move to Cleo's Profile, which isn't signed in: the page reloads signed out, and Ana's Tab closes.
        driver.show(ana)
        // Ana's Tab may have been unloaded and load again when shown. That load is hers, so it ends
        // before the Move, or the server sees it after the moved Tab's.
        assertEquals(COOKIES.associateWith { "ana" } + TOKENS.associateWith { "" } + ("basic" to ""), driver.readStatus(driver.tab()))
        val moving = driver.browser().active.value!!.selected
        compose.runOnUiThread { driver.browser().moveTab(moving, cleo.profile) }
        compose.waitUntil(10_000) { driver.browser().active.value?.profile?.id == cleo.profile.id }
        assertEquals(COOKIES.associateWith { "" } + TOKENS.associateWith { "" } + ("basic" to ""), driver.readStatus(driver.tab()))
        assertEquals(emptySet<String>(), site.store.seen.last { it.probe == "moving" }.accounts)

        // Ana is still signed in.
        driver.assertSignedIn(ana, APP, "ana", COOKIES)
        driver.assertNoRequestMixedPlaces()
    }
}
