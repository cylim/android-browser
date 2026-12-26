package app.jrny.browser.signin

import app.jrny.browser.LeavesTabsAsFound
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.MainActivity
import app.jrny.browser.tab.Tab
import app.jrny.signin.APP
import app.jrny.signin.FORUM
import app.jrny.signin.PROVIDER
import app.jrny.signin.SignInSite
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Sign-in through an identity provider on another site, as most sign-ins are, in the real
 * window: App sends the person to Accounts and back with a code, in the same Tab, in a window
 * that answers its opener, or from Accounts' button in a frame on App's page. Each Profile and a
 * Private Tab sign in as their own Account at the same time.
 */
@RunWith(AndroidJUnit4::class)
class ProviderSignInTest {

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

    /** Signs [place] in to Accounts itself, as a person does before or during a sign-in elsewhere. */
    private fun signInToProvider(place: Place, account: String, expected: String = "Accounts: $account", tapFirst: Boolean = false) {
        val tab = driver.load(place, site.url(PROVIDER, "/signin")) { it == "Accounts: sign in" }
        if (tapFirst) {
            driver.tap(tab)
            Espresso.closeSoftKeyboard()
        }
        driver.submit(tab, "signin", "username" to account, "password" to "$account-password")
        driver.awaitTitle(tab, expected)
        driver.signsIn(place, account)
    }

    /** Chooses [account] on Accounts' chooser that [tab] shows, and returns the other Accounts it offered too. */
    private fun choose(tab: Tab, account: String, siteName: String = "App"): List<String> {
        driver.awaitTitle(tab, "Accounts: choose an Account for $siteName")
        val offered = driver.run(tab, "Array.from(document.querySelectorAll('button[data-account]')).map(function(b){return b.dataset.account}).join(',')")!!.trim('"').split(',')
        driver.run(tab, "document.querySelector('button[data-account=$account]').click();true")
        return offered
    }

    /** Signs [place] in to [host] through a redirect to Accounts, as [account], and returns the page it lands on. */
    private fun signInByRedirect(place: Place, host: String, account: String): Tab {
        val tab = driver.open(place, site.url(host, "/signin/redirect"))
        val siteName = if (host == APP) "App" else "Forum"
        choose(tab, account, siteName)
        driver.awaitTitle(tab, "$siteName: $account")
        driver.signsIn(place, account)
        return tab
    }

    /** The provider's page names who is signed in there. The engine can report its title after the load ends, so this waits for it. */
    private fun providerTitle(place: Place): String = driver.load(place, site.url(PROVIDER)) { it.startsWith("Accounts: ") }.title

    @Test
    fun aRedirectThroughTheProviderSignsEachProfileInAsItsOwnAccount() {
        val private = driver.newPrivateTab(driver.firstProfile())
        val ana = driver.newProfile("Ana")
        val ben = driver.newProfile("Ben")
        val cleo = driver.newProfile("Cleo")
        val signedIn = linkedMapOf(ana to "ana", ben to "ben", cleo to "cleo", private to "dev")
        signedIn.forEach { (place, account) ->
            signInToProvider(place, account)
            val landed = signInByRedirect(place, APP, account)
            // The way back is a redirect from another site: the Strict cookie stays home, the others come.
            assertEquals(COOKIES.associateWith { if (it == "strict_sid") "" else account } + TOKENS.associateWith { "" } + ("basic" to ""), driver.readStatus(landed))
        }
        fun checkAll() = signedIn.forEach { (place, account) -> driver.assertSignedIn(place, APP, account, COOKIES) }
        checkAll()

        // The state is the Profile's own: Ben's Profile refuses a code and state made for a sign-in it didn't start.
        val forged = site.url(APP, "/callback?code=${site.store.code("ana", APP)}&state=${site.store.randomId()}")
        driver.load(ben, forged) { it == "App: sign-in refused" }
        driver.assertSignedIn(ben, APP, "ben", COOKIES)

        // Two Accounts at the provider in one Profile: Ana adds Eli, and the chooser offers both.
        signInToProvider(ana, "eli", expected = "Accounts: eli + ana")
        val forum = driver.open(ana, site.url(FORUM, "/signin/redirect"))
        assertEquals(listOf("eli", "ana"), choose(forum, "eli", "Forum"))
        driver.awaitTitle(forum, "Forum: eli")
        driver.assertSignedIn(ana, FORUM, "eli", COOKIES)
        driver.assertSignedIn(ana, APP, "ana", COOKIES)
        // Nobody else's chooser has them.
        assertEquals("Accounts: ben", providerTitle(ben))

        // Ben signs out of App only: still signed in to Accounts, and the others are unchanged.
        val app = driver.load(ben, site.url(APP)) { it == "App: ben" }
        driver.submit(app, "signout")
        driver.awaitTitle(app, "App: signed out")
        assertTrue(site.store.sessions().none { it.host == APP && "ben" in it.accounts })
        assertEquals(emptySet<String>(), driver.sessionCookiesSent(ben, APP))
        signedIn.remove(ben)
        assertEquals("Accounts: ben", providerTitle(ben))
        checkAll()

        // Cleo signs out everywhere at Accounts: every session of hers ends, on every site.
        val accounts = driver.load(cleo, site.url(PROVIDER)) { it == "Accounts: cleo" }
        driver.submit(accounts, "everywhere")
        driver.awaitTitle(accounts, "Accounts: signed out")
        signedIn.remove(cleo)
        assertTrue(site.store.sessions().none { "cleo" in it.accounts })
        driver.assertSignedIn(cleo, APP, null, emptySet())
        checkAll()
        assertEquals("Accounts: eli + ana", providerTitle(ana))
        assertEquals("Accounts: dev", providerTitle(private))
        driver.assertNoRequestMixedPlaces()
    }

    @Test
    fun aSignInWindowAnswersItsOpenerAndClosesInEachProfile() {
        val private = driver.newPrivateTab(driver.firstProfile())
        val ana = driver.newProfile("Ana")
        val ben = driver.newProfile("Ben")
        val signedIn = linkedMapOf(ana to "ana", ben to "ben", private to "dev")
        signedIn.forEach { (place, account) ->
            val opener = driver.load(place, site.url(APP, "/signin/popup")) { it == "App: sign in in a window" }
            // Not yet signed in to Accounts: the window asks for the password, then the Account.
            val tabs = driver.browser().active.value!!.tabs.size
            val window = driver.openWindowFrom(opener)
            driver.awaitTitle(window, "Accounts: sign in")
            driver.submit(window, "signin", "username" to account, "password" to "$account-password")
            choose(window, account)
            driver.signsIn(place, account)
            // It answers its opener and closes, and the opener shows again, signed in.
            compose.waitUntil(15_000) { driver.browser().active.value!!.tabs.size == tabs }
            driver.awaitTitle(opener, "App: $account")
        }
        signedIn.forEach { (place, account) -> driver.assertSignedIn(place, APP, account, COOKIES) }
        signedIn.forEach { (place, account) -> assertEquals("Accounts: $account", providerTitle(place)) }
        driver.assertNoRequestMixedPlaces()
    }

    @Test
    fun theProvidersButtonInAFrameGetsItsCookiesOnlyOnceAllowedInThatProfile() {
        val ana = driver.newProfile("Ana")
        val ben = driver.newProfile("Ben")
        for ((place, account) in listOf(ana to "ana", ben to "ben")) {
            // With a tap on Accounts' own page: the engine asks only for a site the person has used.
            signInToProvider(place, account, tapFirst = true)
            val asked = site.store.seen.count { it.probe == "unasked" }
            val page = driver.load(place, site.url(APP, "/signin/frame")) { it == "App: sign in in a frame" }
            Thread.sleep(1_000)

            // In App's page the frame has a cookie jar of its own: before access, Accounts' cookie doesn't come.
            compose.waitUntil(10_000) { site.store.seen.count { it.probe == "unasked" } == asked + 1 }
            val unasked = site.store.seen.last { it.probe == "unasked" }
            assertEquals("The frame's request before access in $place", emptySet<String>() to emptySet<String>(), unasked.cookies to unasked.accounts)

            // Blocked, it can't sign in.
            driver.tap(page)
            driver.answerStorageAccess(allow = false)
            driver.awaitTitle(page, "App: frame: refused")

            driver.tap(page)
            driver.answerStorageAccess(allow = true)
            driver.awaitTitle(page, "App: $account")
            driver.signsIn(place, account)
        }
        driver.assertSignedIn(ana, APP, "ana", COOKIES)
        driver.assertSignedIn(ben, APP, "ben", COOKIES)
        assertFalse(site.store.sessions().any { it.host == APP && it.how != "frame" })
        driver.assertNoRequestMixedPlaces()
    }
}
