package app.jrny.browser.signin

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.MainActivity
import app.jrny.browser.engine.PurgeBounceTrackersAtOnce
import app.jrny.signin.APP
import app.jrny.signin.SignInSite
import app.jrny.signin.TWO_STEP_CODE
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A two-step sign-in, a password and then a code, and an HTTP sign-in through Okapi's own
 * dialog, in each of three Profiles and a Private Tab at the same time.
 */
@RunWith(AndroidJUnit4::class)
class CodeAndHttpSignInTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    /** Bounce trackers are purged within a second, so a sign-in the purge would break fails here. */
    @get:Rule
    val purge = PurgeBounceTrackersAtOnce()

    private val site = SignInSite()
    private val driver = SignInDriver(compose, site)

    @After
    fun cleanUp() {
        driver.deleteMade()
        site.close()
    }

    @Test
    fun eachProfileSignsInWithACodeAndByHttpAsItsOwnAccount() {
        val private = driver.newPrivateTab(driver.firstProfile())
        val ana = driver.newProfile("Ana")
        val ben = driver.newProfile("Ben")
        val cleo = driver.newProfile("Cleo")
        val places = linkedMapOf(ana to "ana", ben to "ben", cleo to "cleo", private to "dev")
        // Every place gets past the password before any sends its code, so each code step finds
        // only its own place's half-done sign-in in its cookie, and not the last one's.
        places.forEach { (place, account) ->
            val tab = driver.load(place, site.url(APP, "/signin/twostep")) { it == "App: two-step sign-in" }
            driver.submit(tab, "signin", "username" to account, "password" to "$account-password")
            driver.awaitTitle(tab, "App: two-step code")
            // Past the password only: not signed in yet.
            val rows = driver.status(place, APP).first
            assertTrue("After the password only, $place's status page says $rows", rows.values.all { it.isEmpty() })
        }
        places.forEach { (place, account) ->
            val code = driver.load(place, site.url(APP, "/signin/twostep/code")) { it == "App: two-step code" }
            driver.submit(code, "code", "code" to "000000")
            driver.awaitTitle(code, "App: two-step code, refused")
            driver.submit(code, "code", "code" to TWO_STEP_CODE)
            driver.awaitTitle(code, "App: $account")
            driver.signsIn(place, account)
        }
        places.forEach { (place, account) -> driver.assertSignedIn(place, APP, account, COOKIES) }

        // Each also signs in by HTTP, and the engine sends that sign-in only from its own Profile.
        places.forEach { (place, account) ->
            val tab = driver.open(place, site.url(APP, "/basic/"))
            driver.answerHttpSignIn(account)
            driver.awaitTitle(tab, "App: HTTP sign-in as $account")
            Espresso.closeSoftKeyboard()
        }
        places.forEach { (place, account) -> driver.assertSignedIn(place, APP, account, COOKIES + "basic") }
        driver.assertNoRequestMixedPlaces()
    }
}
