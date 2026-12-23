package app.jrny.browser.signin

import android.os.Process
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.MainActivity
import app.jrny.browser.engine.PurgeBounceTrackersAtOnce
import app.jrny.browser.profile.ProfileId
import app.jrny.signin.APP
import app.jrny.signin.PROVIDER
import app.jrny.signin.SignInSite
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Staying signed in after Android ends the app. A test can't outlive its process, so this takes
 * two runs of the instrumentation, one after the other, with the app's data kept between them
 * (`android/signin-restart-test.sh` runs both): [signInBeforeTheAppEnds] signs Profiles in and
 * leaves notes of who signed in where, and the process ends with that run.
 * [stillSignedInAfterTheAppEnds] then starts the site again with the sessions it kept, and checks
 * each Profile. Both run only when the instrumentation is given `-e signinRestart true`, as the
 * script does, so a run of every test skips them.
 */
@RunWith(AndroidJUnit4::class)
class RestartSignInTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    /** Bounce trackers are purged within a second, so a sign-in the purge would break fails here. */
    @get:Rule
    val purge = PurgeBounceTrackersAtOnce()

    private val folder = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "signin-restart")
    private val siteFile = File(folder, "site.txt")

    /** The notes: the port, the process that signed in, then each Profile's id and Account, one a line. */
    private val notes = File(folder, "notes.txt")

    private var site: SignInSite? = null

    private val asked = InstrumentationRegistry.getArguments().getString("signinRestart") == "true"

    @After
    fun closeSite() {
        site?.close()
    }

    @Test
    fun signInBeforeTheAppEnds() {
        assumeTrue("Runs only from android/signin-restart-test.sh", asked)
        folder.deleteRecursively()
        folder.mkdirs()
        val site = SignInSite(stateFile = siteFile).also { site = it }
        val driver = SignInDriver(compose, site)
        val stays = driver.newProfile("Stays")
        val session = driver.newProfile("Session")
        val tokens = driver.newProfile("Tokens")
        val private = driver.newPrivateTab(driver.firstProfile())

        signIn(driver, stays, "ana", stay = true)
        signIn(driver, session, "ben", stay = false)
        val tab = driver.load(tokens, site.url(APP, "/signin/token")) { it == "App: sign in for tokens" }
        driver.submit(tab, "signin", "username" to "cleo", "password" to "cleo-password")
        driver.awaitTitle(tab, "App: cleo")
        val accounts = driver.load(tokens, site.url(PROVIDER, "/signin")) { it == "Accounts: sign in" }
        driver.submit(accounts, "signin", "username" to "cleo", "password" to "cleo-password")
        driver.awaitTitle(accounts, "Accounts: cleo")
        signIn(driver, private, "dev", stay = true)

        driver.assertSignedIn(stays, APP, "ana", COOKIES)
        driver.assertSignedIn(session, APP, "ben", COOKIES)
        driver.assertSignedIn(tokens, APP, "cleo", TOKENS)
        driver.assertSignedIn(private, APP, "dev", COOKIES)
        notes.writeText(
            (listOf("${site.port}", "${Process.myPid()}") + listOf(stays to "ana", session to "ben", tokens to "cleo").map { "${it.first.profile.id.value}\t${it.second}" })
                .joinToString("\n"),
        )
        // The engine writes cookies to disk within seconds of their setting (SPEC, "Data protection").
        Thread.sleep(5_000)
    }

    @Test
    fun stillSignedInAfterTheAppEnds() {
        assumeTrue("Runs only after signInBeforeTheAppEnds, in another process", asked && notes.exists())
        val lines = notes.readLines()
        assumeTrue("Runs only after the process that signed in has ended", lines[1].toInt() != Process.myPid())
        val site = SignInSite(port = lines[0].toInt(), stateFile = siteFile).also { site = it }
        val driver = SignInDriver(compose, site)
        driver.firstProfile()
        val places = lines.drop(2).map { it.split('\t') }.associate { (id, account) ->
            account to Place(driver.browser().profiles.value.single { it.id == ProfileId(id) })
        }
        try {
            // "Stay signed in" set lasting cookies, and the page's tokens and the provider's session last too.
            driver.assertSignedIn(places.getValue("ana"), APP, "ana", COOKIES)
            driver.assertSignedIn(places.getValue("cleo"), APP, "cleo", TOKENS)
            assertEquals("Accounts: cleo", driver.load(places.getValue("cleo"), site.url(PROVIDER)).title)
            // Without it, the cookies lasted only as long as the browser's session, which ended with the app.
            driver.assertSignedIn(places.getValue("ben"), APP, null, emptySet())
            // The Private Tab ended with the app, and its Profile's own Tab was never signed in.
            assertEquals(emptyList<Any>(), driver.browser().active.value!!.tabs.filter { it.isPrivate })
            driver.assertSignedIn(Place(driver.firstProfile()), APP, null, emptySet())
        } finally {
            places.values.forEach { compose.runOnUiThread { driver.browser().delete(it.profile) } }
            folder.deleteRecursively()
        }
    }

    private fun signIn(driver: SignInDriver, place: Place, account: String, stay: Boolean) {
        val tab = driver.load(place, driver.site.url(APP, "/signin/password")) { it == "App: sign in" }
        driver.submit(tab, "signin", "username" to account, "password" to "$account-password", "stay" to if (stay) "on" else "off")
        driver.awaitTitle(tab, "App: $account")
    }
}
