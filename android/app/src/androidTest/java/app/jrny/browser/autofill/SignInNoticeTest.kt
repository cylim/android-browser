package app.jrny.browser.autofill

import app.jrny.browser.LeavesTabsAsFound
import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performClick
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.MainActivity
import app.jrny.browser.TestPages
import app.jrny.browser.TestServer
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.SessionViews
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Okapi keeps no passwords (SPEC, "Browsing features"). When a page's sign-in form is sent and
 * Android has no password manager, a bar says once that nothing saves it, with Android's list of
 * password managers. Never in a Private Tab, never twice, and nothing about the site is kept.
 */
@RunWith(AndroidJUnit4::class)
class SignInNoticeTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val settings = instrumentation.targetContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private var server: TestServer? = null
    private var before = ""

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).bufferedReader().readText().trim()

    @Before
    fun noPasswordManager() {
        before = shell("settings get secure autofill_service")
        shell("settings delete secure autofill_service")
        settings.edit().remove(NOTICE_SHOWN).commit()
    }

    @After
    fun restore() {
        if (before.isNotEmpty() && before != "null") shell("settings put secure autofill_service $before")
        settings.edit().remove(NOTICE_SHOWN).commit()
        server?.close()
    }

    private fun signIn(): String = TestServer(
        mapOf(
            // The username field fills most of the page, so a tap on the page lands in it.
            "/sign-in" to "<title>sign in</title><body style='margin:0'><form id=f action='/done'>" +
                "<input id=u name=u autocomplete=username style='display:block;width:100%;height:80vh;font-size:32px'>" +
                "<input id=p name=p type=password autocomplete=current-password style='display:block;width:100%;height:10vh'></form>",
        ),
    ).also { server = it }.url("/sign-in")

    private fun open(url: String, private: Boolean): Tab {
        compose.activityRule.scenario.onActivity { activity ->
            activity.browser!!.run { if (private) openInPrivateTab(active.value!!.profile, url) else openIncomingLink(url) }
        }
        var tab: Tab? = null
        compose.waitUntil(15_000) {
            compose.activityRule.scenario.onActivity { activity ->
                val browser = activity.browser!!
                tab = browser.active.value?.selected?.takeIf { it.url == url && it.isPrivate == private }?.let(browser::tabFor)
            }
            tab != null
        }
        Espresso.closeSoftKeyboard()
        TestPages.await("loaded") { tab!!.title == "sign in" && !tab!!.isLoading }
        TestPages.await("page on screen") { SessionViews.viewOf(tab!!.session) != null }
        return tab!!
    }

    /** Types [text] into the page's field [id] with keys, as a person does: the engine saves only what a person typed. */
    private fun type(tab: Tab, id: String, text: String) {
        fun value() = TestPages.runInPage(tab, "document.getElementById('$id').value")
        repeat(3) {
            TestPages.runInPage(tab, "var f = document.getElementById('$id'); f.focus(); f.value = ''")
            while (TestPages.runInPage(tab, "document.activeElement.id") != "\"$id\"") Thread.sleep(100)
            Thread.sleep(300)
            instrumentation.sendStringSync(text)
            val deadline = System.currentTimeMillis() + 3_000
            while (System.currentTimeMillis() < deadline) {
                if (value() == "\"$text\"") return
                Thread.sleep(200)
            }
        }
        throw AssertionError("The keys didn't reach $id")
    }

    private fun signInOn(tab: Tab) {
        // The person taps the username field first, which gives the page the keyboard's keys.
        repeat(5) {
            if (TestPages.runInPage(tab, "document.activeElement.id") != "\"u\"") {
                compose.waitForIdle()
                TestPages.tapPage(tab)
                Thread.sleep(1_000)
            }
        }
        type(tab, "u", "alice")
        type(tab, "p", "correct-horse")
        TestPages.runInPage(tab, "document.getElementById('f').requestSubmit()")
        // The server answers only the bare path, so the sent form's page is a 404: what counts is that it went.
        TestPages.await("sent") { server!!.requests.any { it.first.startsWith("/done?") } }
    }

    private fun noticeShown() = compose.onAllNodesWithTag("sign-in-notice-prompt").fetchSemanticsNodes().isNotEmpty()

    /** The bar is about the sign-in just sent: it ends once the person goes on from the page the form led to. */
    @Test
    fun theBarEndsOnTheNextPage() {
        val tab = open(signIn(), private = false)
        signInOn(tab)
        compose.waitUntil(10_000) { noticeShown() }
        TestPages.await("the sent form's page") { tab.url?.contains("/done") == true && !tab.isLoading }
        Thread.sleep(1_000)
        assertTrue("ended on the form's own page", noticeShown())
        compose.runOnUiThread { tab.load(server!!.url("/sign-in")) }
        compose.waitUntil(10_000) { !noticeShown() }
    }

    @Test
    fun aSignInNothingSavesIsSaidOnceWithTheWayToAPasswordManager() {
        signInOn(open(signIn(), private = false))
        compose.waitUntil(10_000) { noticeShown() }
        assertEquals(true, settings.getBoolean(NOTICE_SHOWN, false))
        // It keeps one flag and nothing of the site.
        assertFalse(settings.all.values.any { it.toString().contains("127.0.0.1") || it.toString().contains("alice") })
        compose.onNode(hasContentDescription("Dismiss") and hasAnyAncestor(hasTestTag("sign-in-notice-prompt"))).performClick()
        compose.waitUntil(5_000) { !noticeShown() }

        // Never twice.
        signInOn(open(signIn(), private = false))
        Thread.sleep(3_000)
        assertFalse("said twice", noticeShown())
    }

    @Test
    fun aPrivateTabsSignInRaisesNoNotice() {
        signInOn(open(signIn(), private = true))
        Thread.sleep(3_000)
        assertFalse("a Private Tab raised it", noticeShown())
        assertFalse(settings.getBoolean(NOTICE_SHOWN, false))
    }

    private companion object {
        const val NOTICE_SHOWN = "sign_in_notice_shown"
    }
}
