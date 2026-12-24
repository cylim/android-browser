package app.jrny.browser.signin

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.BrowsingData
import app.jrny.browser.MainActivity
import app.jrny.browser.engine.PurgeBounceTrackersAtOnce
import app.jrny.signin.APP
import app.jrny.signin.SignInSite
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A sign-in a page keeps itself, in the real window: one token pair in localStorage, one in
 * IndexedDB and one in a service worker's own IndexedDB. Access tokens last 2 seconds, so each
 * check past that refreshes them.
 */
@RunWith(AndroidJUnit4::class)
class TokenSignInTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    /** Bounce trackers are purged within a second, so a sign-in the purge would break fails here. */
    @get:Rule
    val purge = PurgeBounceTrackersAtOnce()

    private val site = SignInSite(tokenSeconds = 2)
    private val driver = SignInDriver(compose, site)

    @After
    fun cleanUp() {
        driver.deleteMade()
        site.close()
    }

    @Test
    fun eachProfileKeepsItsOwnTokensAndRefreshesThem() {
        val private = driver.newPrivateTab(driver.firstProfile())
        val ana = driver.newProfile("Ana")
        val ben = driver.newProfile("Ben")
        val cleo = driver.newProfile("Cleo")
        val signedIn = linkedMapOf(ana to "ana", ben to "ben", cleo to "cleo", private to "dev")
        signedIn.forEach { (place, account) ->
            val tab = driver.load(place, site.url(APP, "/signin/token")) { it == "App: sign in for tokens" }
            driver.submit(tab, "signin", "username" to account, "password" to "$account-password")
            driver.awaitTitle(tab, "App: $account")
            driver.signsIn(place, account)
        }
        fun checkAll() = signedIn.forEach { (place, account) -> driver.assertSignedIn(place, APP, account, TOKENS) }
        checkAll()

        // Past the access tokens' life, every store swaps its refresh token for a new pair.
        Thread.sleep(2_500)
        val before = site.store.refreshes
        checkAll()
        assertTrue("${site.store.refreshes - before} refreshes", site.store.refreshes - before >= 3 * signedIn.size)

        // Ben's Profile clears its cookies and site data: every store forgets him, there only.
        compose.runOnUiThread { driver.browser().clearBrowsingData(ben.profile, setOf(BrowsingData.Cookies)) }
        signedIn.remove(ben)
        driver.eventually { driver.assertSignedIn(ben, APP, null, emptySet()) }
        checkAll()

        // Ana signs out: the page drops its tokens and the server revokes them.
        val tab = driver.load(ana, site.url(APP)) { it == "App: ana" }
        driver.submit(tab, "signout")
        driver.awaitTitle(tab, "App: signed out")
        signedIn.remove(ana)
        assertEquals(emptyList<Any>(), site.store.tokens().filter { it.account == "ana" })
        checkAll()

        // Cleo's Profile is deleted, and a Profile made now has no tokens.
        compose.runOnUiThread { driver.browser().delete(cleo.profile) }
        compose.waitUntil(10_000) { driver.browser().profiles.value.none { it.id == cleo.profile.id } }
        signedIn.remove(cleo)
        driver.assertSignedIn(driver.newProfile("Late"), APP, null, emptySet())
        checkAll()
        driver.assertNoRequestMixedPlaces()
    }
}
