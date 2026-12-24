package app.jrny.browser.autofill

import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.MainActivity
import app.jrny.browser.TestPages
import app.jrny.browser.TestServer
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.SessionViews
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Password managers fill pages through Android Autofill (SPEC, "Browsing features"): in the real
 * window, where the page sits in the pull-to-refresh layout, tapping a sign-in form's username
 * field asks the person's password manager to fill that field of the page.
 *
 * Android keeps a history of the fill requests it made, with the window, the password manager,
 * the field (a field of a page is a virtual child of the page's view) and where it is on screen.
 */
@RunWith(AndroidJUnit4::class)
class AutofillTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private var server: TestServer? = null
    private var before = ""

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).bufferedReader().readText().trim()

    @Before
    fun usePasswordManager() {
        before = shell("settings get secure autofill_service")
        shell("settings put secure autofill_service app.jrny.browser.test/${TestPasswordManager::class.java.name}")
    }

    @After
    fun restore() {
        shell(if (before.isEmpty() || before == "null") "settings delete secure autofill_service" else "settings put secure autofill_service $before")
        server?.close()
    }

    /** Opens [url] as a link from another app does, and returns its Tab once it shows the page. */
    private fun open(url: String): Tab {
        compose.activityRule.scenario.onActivity { it.browser!!.openIncomingLink(url) }
        var tab: Tab? = null
        compose.waitUntil(15_000) {
            compose.activityRule.scenario.onActivity { activity ->
                val browser = activity.browser!!
                tab = browser.active.value?.selected?.takeIf { it.url == url }?.let(browser::tabFor)
            }
            tab != null
        }
        return tab!!
    }

    /** The fill requests Android made to the test's password manager for Okapi's window, as Android lists them. */
    private fun fillRequests(): List<String> = shell("dumpsys autofill").lines().filter {
        "a={app.jrny.browser/app.jrny.browser.MainActivity}" in it && "s=app.jrny.browser.test " in it
    }

    @Test
    fun tappingASignInFieldAsksThePasswordManagerToFillIt() {
        val pages = TestServer(
            // The username field fills the top of the page, down to 80% of its height.
            mapOf(
                "/sign-in" to "<title>sign in</title><body style='margin:0'><form>" +
                    "<input id=u autocomplete=username style='display:block;width:100%;height:80vh;font-size:32px'>" +
                    "<input id=p type=password autocomplete=current-password style='display:block;width:100%;height:10vh'></form>",
            ),
        ).also { server = it }
        val tab = open(pages.url("/sign-in"))
        // The first Tab opens with the keyboard up for an address, over the page.
        Espresso.closeSoftKeyboard()
        TestPages.await("loaded") { tab.title == "sign in" && !tab.isLoading }
        TestPages.await("page on screen") { SessionViews.viewOf(tab.session) != null }
        assertTrue("the page's view takes part in Autofill", TestPages.onMain { SessionViews.viewOf(tab.session)!!.autofillEnabled })
        val earlier = fillRequests().toSet()
        val viewHeight = TestPages.onMain { SessionViews.viewOf(tab.session)!!.height }

        // A request for a field of the page, taller than a quarter of the view: the username field.
        // The password field is a tenth. The page may have laid out 80vh while the keyboard was
        // still up, as on a tablet in landscape, so its field can be less than half the view now.
        fun usernameAsked() = (fillRequests() - earlier).any { request ->
            val bounds = Regex("""b=Rect\((\d+), (\d+) - (\d+), (\d+)\)""").find(request)?.groupValues?.drop(1)?.map(String::toInt)
            // A field of the page has a virtual id: "i=<view>:i<field>", or "i=<view>:<field>" on Android 12.
            Regex(""" i=\d+:i?\d+ """).containsMatchIn(request) && bounds != null && bounds[3] - bounds[1] > viewHeight / 4
        }
        // The person taps the username field, as before signing in.
        repeat(5) {
            if (!usernameAsked()) {
                compose.waitForIdle()
                TestPages.tapPage(tab)
                runCatching { TestPages.await("asked to fill", 5_000) { usernameAsked() } }
            }
        }
        assertTrue("no fill request for the username field: " + (fillRequests() - earlier), usernameAsked())
    }
}
