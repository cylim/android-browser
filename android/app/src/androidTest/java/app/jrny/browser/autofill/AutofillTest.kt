package app.jrny.browser.autofill

import app.jrny.browser.closeKeyboard
import app.jrny.browser.LeavesTabsAsFound
import android.os.ParcelFileDescriptor
import app.jrny.browser.patientActivityRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.espresso.Espresso
import androidx.test.espresso.action.ViewActions
import androidx.test.espresso.matcher.RootMatchers
import androidx.test.espresso.matcher.ViewMatchers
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
import org.hamcrest.Matchers

/**
 * Password managers fill pages through Android Autofill (SPEC, "Browsing features"): in the real
 * window, where the page sits in the pull-to-refresh layout, tapping a sign-in form's username
 * field asks the person's password manager to fill that field of the page, and sending the form
 * offers to save what was typed.
 *
 * Android keeps a history of the fill requests it made, with the window, the password manager,
 * the field (a field of a page is a virtual child of the page's view) and where it is on screen.
 */
@RunWith(AndroidJUnit4::class)
class AutofillTest {

    @get:Rule
    val compose = patientActivityRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private var server: TestServer? = null
    private var before = ""

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).bufferedReader().readText().trim()

    @Before
    fun usePasswordManager() {
        before = CheckoutForms.usePasswordManager()
    }

    @After
    fun restore() {
        compose.activityRule.scenario.onActivity { activity -> activity.browser?.updateSettings { it.copy(privatePasswordFill = false) } }
        CheckoutForms.restore(before)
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

    /**
     * A sign-in page. The username field fills the top of the page, down to 80% of its height.
     * It holds [username] as the page loads, as when the person typed it before.
     */
    private fun signIn(username: String = ""): String = TestServer(
        mapOf(
            "/sign-in" to "<title>sign in</title><body style='margin:0'><form id=f action='/done'>" +
                "<input id=u name=u value='$username' autocomplete=username style='display:block;width:100%;height:80vh;font-size:32px'>" +
                "<input id=p name=p type=password autocomplete=current-password style='display:block;width:100%;height:10vh'></form>",
        ),
    ).also { server = it }.url("/sign-in")

    /** Waits until [tab] shows the page titled [title], with the keyboard down. */
    private fun shown(tab: Tab, title: String = "sign in") {
        // The first Tab opens with the keyboard up for an address, over the page.
        closeKeyboard()
        TestPages.await("loaded") { tab.title == title && !tab.isLoading }
        TestPages.await("page on screen") { SessionViews.viewOf(tab.session) != null }
    }

    /**
     * True when [request] is for a field of [tab]'s page taller than a quarter of its view: the
     * username field. The password field is a tenth. The page may have laid out 80vh while the
     * keyboard was still up, as on a tablet in landscape, so its field can be less than half the
     * view now.
     */
    private fun asksForUsername(tab: Tab, request: String): Boolean {
        val viewHeight = TestPages.onMain { SessionViews.viewOf(tab.session)!!.height }
        val bounds = Regex("""b=Rect\((\d+), (\d+) - (\d+), (\d+)\)""").find(request)?.groupValues?.drop(1)?.map(String::toInt)
        // A field of the page has a virtual id: "i=<view>:i<field>", or "i=<view>:<field>" on Android 12.
        return Regex(""" i=\d+:i?\d+ """).containsMatchIn(request) && bounds != null && bounds[3] - bounds[1] > viewHeight / 4
    }

    /** What the test's password manager says, in its own process: what it was asked and handed. */
    private fun passwordManager(): String =
        shell("dumpsys activity service app.jrny.browser.test/${TestPasswordManager::class.java.name}")
            .plus("\nfields=" + kept("described") + "\nsaved=" + kept("saved") + "\nsignin=" + kept("signin"))

    /** What the password manager wrote to its file [name], read even after Android ended its process. */
    private fun kept(name: String): String = shell("run-as app.jrny.browser.test cat files/$name").takeUnless { "No such file" in it }.orEmpty()

    /** Opens a sign-in page and taps its username field until Android asks the password manager to fill it. */
    private fun tapUsername(): Tab {
        val tab = open(signIn())
        shown(tab)
        assertTrue("the page's view takes part in Autofill", TestPages.onMain { SessionViews.viewOf(tab.session)!!.autofillEnabled })
        val earlier = fillRequests().toSet()
        fun usernameAsked() = (fillRequests() - earlier).any { asksForUsername(tab, it) }
        // The person taps the username field, as before signing in.
        repeat(5) {
            if (!usernameAsked()) {
                compose.waitForIdle()
                TestPages.tapPage(tab)
                runCatching { TestPages.await("asked to fill", 5_000) { usernameAsked() } }
            }
        }
        assertTrue("no fill request for the username field: " + (fillRequests() - earlier), usernameAsked())
        return tab
    }

    @Test
    fun tappingASignInFieldAsksThePasswordManagerToFillIt() {
        tapUsername()
        // Android describes the page's fields to it, not only the field's place on the screen.
        TestPages.await("the page's fields described") { "fields=u,p" in passwordManager() }
    }

    @Test
    fun aPrivateTabsFieldsAreNotHandedToThePasswordManager() {
        val url = signIn()
        compose.activityRule.scenario.onActivity { it.browser!!.run { openInPrivateTab(active.value!!.profile, url) } }
        var tab: Tab? = null
        compose.waitUntil(15_000) {
            compose.activityRule.scenario.onActivity { activity ->
                val browser = activity.browser!!
                tab = browser.active.value?.selected?.takeIf { it.isPrivate && it.url == url }?.let(browser::tabFor)
            }
            tab != null
        }
        val page = tab!!
        shown(page)
        val earlier = fillRequests().toSet()
        // The person taps the username field, which takes the focus.
        repeat(5) {
            if (TestPages.runInPage(page, "document.activeElement.id") != "\"u\"") {
                compose.waitForIdle()
                TestPages.tapPage(page)
                Thread.sleep(1_000)
            }
        }
        assertEquals("\"u\"", TestPages.runInPage(page, "document.activeElement.id"))
        // Android would have asked by now, as it does within a second for a Tab.
        Thread.sleep(3_000)
        val asked = (fillRequests() - earlier).filter { asksForUsername(page, it) }
        assertEquals("fill requests for a Private Tab's page", emptyList<String>(), asked)
        assertTrue("the page's fields were described", "fields=u,p" !in passwordManager())
    }

    /** Types [text] in the address field, over the address it shows. */
    private fun typeAddress(text: String) {
        compose.onNodeWithTag("address").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("address").performTextReplacement(text)
        compose.waitForIdle()
    }

    /**
     * Okapi's own fields are none of the password manager's business: the address field holds the
     * page's whole address, a Private Tab's too, and what the person searches for.
     */
    @Test
    fun aPrivateTabsAddressFieldIsNotHandedToThePasswordManager() {
        val url = signIn()
        val earlier = fillRequests().toSet()
        compose.activityRule.scenario.onActivity { it.browser!!.run { openInPrivateTab(active.value!!.profile, url) } }
        compose.waitUntil(15_000) {
            var open = false
            compose.activityRule.scenario.onActivity { activity -> open = activity.browser!!.active.value?.selected?.let { it.isPrivate && it.url == url } == true }
            open
        }
        typeAddress("a private search")
        // Android would have asked by now, as it does within a second for a page's field.
        Thread.sleep(3_000)
        assertEquals("handed from Okapi's own screen", "", kept("own"))
        assertEquals("fill requests for Okapi's own field", emptyList<String>(), fillRequests() - earlier)
    }

    /**
     * The person types an address, and is in a form before a slow password manager has answered
     * for anything else. Android 10 drops every later request of a window whose request was
     * answered with nothing after its field was left.
     */
    @Test
    fun aSlowPasswordManagerStillFillsTheFormAfterTheAddressField() {
        CheckoutForms.answerLate()
        typeAddress("shop")
        Thread.sleep(500)
        val url = CheckoutForms.server().also { server = it }.url("/checkout")
        val tab = open(url)
        shown(tab, "checkout")
        // Its answer to anything asked before comes now, before the person is in the form.
        Thread.sleep(TestPasswordManager.SLOW_MS + 1_000)
        assertEquals(CheckoutForms.expected(android.net.Uri.parse(url).host!!), CheckoutForms.tapName(tab) { compose.waitForIdle() })
    }

    /**
     * The engine hands Android only a form with a password field. Okapi describes a checkout
     * form's address, phone, card and one-time code fields itself, with Android's hints, and
     * fills what the person picks. Fields the person can't see are left out.
     */
    @Test
    fun aCheckoutFormIsHandedToThePasswordManagerWhichFillsIt() {
        val url = CheckoutForms.server().also { server = it }.url("/checkout")
        val tab = open(url)
        shown(tab, "checkout")
        assertEquals(CheckoutForms.expected(android.net.Uri.parse(url).host!!), CheckoutForms.tapName(tab) { compose.waitForIdle() })
        CheckoutForms.pickTestAddress()
        CheckoutForms.assertFilled(tab)
    }

    /**
     * A checkout whose fields have no autocomplete word is named by Firefox's rules from each
     * field's name, placeholder and label, and filled. A search field and a gift code stay out.
     */
    @Test
    fun anUnlabeledCheckoutFormIsNamedByItsFieldsAndFilled() {
        val url = CheckoutForms.server().also { server = it }.url("/unlabeled")
        val tab = open(url)
        shown(tab, "unlabeled")
        val site = android.net.Uri.parse(url).host!!
        val expected = listOf(
            "name=personName", "email=emailAddress", "tel=phoneNumber", "street-address=streetAddress", "postal-code=postalCode",
            "address-level2=addressLocality", "country=addressCountry",
        ).joinToString(",") { "$it@$site" }
        assertEquals(expected, CheckoutForms.tapName(tab) { compose.waitForIdle() })
        CheckoutForms.pickTestAddress()
        fun values() = TestPages.runInPage(tab, "['n','e','t','a','z','y','c','q','v'].map(id => document.getElementById(id).value).join('|')")
        val wanted = "\"Ada Lovelace|ada@example.com|+44 20 7946 0000|12 Analytical Row|NW1 6XE|London|United Kingdom||\""
        val deadline = System.currentTimeMillis() + 10_000
        while (values() != wanted && System.currentTimeMillis() < deadline) Thread.sleep(200)
        assertEquals(wanted, values())
    }

    /** A lone field that might be a name, as on a newsletter's form, is no address, and Okapi doesn't guess it is. */
    @Test
    fun aLoneFieldWithoutAnAutocompleteWordIsNotGuessed() {
        val url = CheckoutForms.server().also { server = it }.url("/lone")
        val tab = open(url)
        shown(tab, "lone")
        repeat(3) {
            compose.waitForIdle()
            TestPages.tapPage(tab)
            Thread.sleep(1_000)
        }
        assertEquals("\"n\"", TestPages.runInPage(tab, "document.activeElement.id"))
        Thread.sleep(3_000)
        assertEquals("", CheckoutForms.handed())
    }

    /**
     * A card form in a payment provider's frame from another site is handed to the password
     * manager as that frame's site, not the shop's, once the person is in it, and the card goes
     * into the frame's fields.
     */
    @Test
    fun aPaymentFramesCardFieldsAreHandedAsTheFramesSiteAndFilled() {
        val url = CheckoutForms.payServer().also { server = it }.url("/pay")
        val tab = open(url)
        shown(tab, "pay")
        val expected = listOf("cc-number=creditCardNumber", "cc-exp=creditCardExpirationDate", "cc-csc=creditCardSecurityCode")
            .joinToString(",") { "$it@pay.localhost" }
        assertEquals(expected, CheckoutForms.tapName(tab) { compose.waitForIdle() })
        CheckoutForms.pickTestAddress()
        val wanted = "\"4111111111111111|12/30|737\""
        fun got() = TestPages.runInPage(tab, "document.getElementById('got').textContent")
        val deadline = System.currentTimeMillis() + 10_000
        while (got() != wanted && System.currentTimeMillis() < deadline) Thread.sleep(200)
        assertEquals(wanted, got())
    }

    /**
     * The card the person picks for the payment provider's frame never reaches another site that
     * the frame showed meanwhile, even one whose field took the focus as it loaded.
     */
    @Test
    fun aFrameThatMovedToAnotherSiteGetsNoFill() {
        val payServer = CheckoutForms.payServer().also { server = it }
        val tab = open(payServer.url("/any"))
        shown(tab, "pay")
        assertEquals(
            listOf("cc-number=creditCardNumber", "cc-exp=creditCardExpirationDate", "cc-csc=creditCardSecurityCode").joinToString(",") { "$it@pay.localhost" },
            CheckoutForms.tapName(tab) { compose.waitForIdle() },
        )
        // Android's fill list is up for pay.localhost's fields. The frame now shows another site.
        TestPages.runInPage(tab, "document.getElementById('card').src = 'http://evil.localhost:' + location.port + '/taken'; 1")
        val deadline = System.currentTimeMillis() + 10_000
        while (payServer.requests.none { it.first == "/taken" } && System.currentTimeMillis() < deadline) Thread.sleep(100)
        Thread.sleep(2_000)
        CheckoutForms.pickTestAddress()
        Thread.sleep(5_000)
        val got = TestPages.runInPage(tab, "document.getElementById('got').textContent")
        assertFalse("the other site got $got", got.orEmpty().contains("4111"))
    }

    /** Not even with "Password manager in Private Tabs" on, which is for a Private Tab's sign-ins. */
    @Test
    fun aPrivateTabsCheckoutFormIsNotHandedToThePasswordManager() {
        compose.activityRule.scenario.onActivity { activity -> activity.browser!!.updateSettings { it.copy(privatePasswordFill = true) } }
        val url = CheckoutForms.server().also { server = it }.url("/checkout")
        compose.activityRule.scenario.onActivity { it.browser!!.run { openInPrivateTab(active.value!!.profile, url) } }
        var tab: Tab? = null
        compose.waitUntil(15_000) {
            compose.activityRule.scenario.onActivity { activity ->
                val browser = activity.browser!!
                tab = browser.active.value?.selected?.takeIf { it.isPrivate && it.url == url }?.let(browser::tabFor)
            }
            tab != null
        }
        shown(tab!!, "checkout")
        repeat(3) {
            compose.waitForIdle()
            TestPages.tapPage(tab!!)
            Thread.sleep(1_000)
        }
        assertEquals("\"n\"", TestPages.runInPage(tab!!, "document.activeElement.id"))
        // Android would have asked by now, as it does within a second for a Tab.
        Thread.sleep(3_000)
        assertEquals("", CheckoutForms.handed())
    }

    /**
     * A form for a new account has a password field, so the engine describes it itself, and
     * Okapi doesn't: GeckoView 162 hands over its username, password, email and fields that
     * aren't text, with its own hints, and leaves out its other text fields, here the name and
     * the street.
     */
    @Test
    fun aNewAccountFormIsHandedAsTheEngineDescribesIt() {
        val url = TestServer(
            mapOf(
                "/new" to "<title>new</title><body style='margin:0'><form action='/made'>" +
                    "<input id=n autocomplete=name style='display:block;width:100%;height:60vh;font-size:32px'>" +
                    "<input id=t type=tel autocomplete=tel><input id=a autocomplete=address-line1>" +
                    "<input id=e type=email autocomplete=email><input id=pw type=password autocomplete=new-password></form>",
            ),
        ).also { server = it }.url("/new")
        val tab = open(url)
        shown(tab, "new")
        // The engine asks Android to fill only a field it described: the email field.
        repeat(5) {
            if (CheckoutForms.handed().isEmpty()) {
                TestPages.runInPage(tab, "var e = document.getElementById('e'); e.blur(); e.focus()")
                runCatching { TestPages.await("handed the form", 5_000) { CheckoutForms.handed().isNotEmpty() } }
            }
        }
        val site = android.net.Uri.parse(url).host!!
        // In the order the engine lists them, which varies.
        assertEquals(setOf("new-password=password@$site", "email=username@$site", "tel=phone@$site"), CheckoutForms.handed().split(",").toSet())
    }

    /**
     * With "Password manager in Private Tabs" on, a Private Tab's sign-in is handed to the
     * password manager, but not what its fields hold, and what the person types is never
     * offered to it to save, even when Android ends the Autofill session as a closing window does.
     */
    @Test
    fun withThePasswordManagerInPrivateTabsItFillsButIsHandedNothingTyped() {
        compose.activityRule.scenario.onActivity { activity -> activity.browser!!.updateSettings { it.copy(privatePasswordFill = true) } }
        // Something the person typed before, which a Tab's page would hand over.
        val url = signIn(username = "alice")
        compose.activityRule.scenario.onActivity { it.browser!!.run { openInPrivateTab(active.value!!.profile, url) } }
        var found: Tab? = null
        compose.waitUntil(15_000) {
            compose.activityRule.scenario.onActivity { activity ->
                val browser = activity.browser!!
                found = browser.active.value?.selected?.takeIf { it.isPrivate && it.url == url }?.let(browser::tabFor)
            }
            found != null
        }
        val tab = found!!
        shown(tab)
        repeat(5) {
            if ("fields=u,p" !in passwordManager()) {
                compose.waitForIdle()
                TestPages.tapPage(tab)
                runCatching { TestPages.await("asked to fill", 5_000) { "fields=u,p" in passwordManager() } }
            }
        }
        assertTrue("the password manager wasn't asked to fill: " + passwordManager(), "fields=u,p" in passwordManager())
        // Android withholds what a page's fields hold from a fill request, Private Tab or not.
        assertEquals("what the username field held", "", kept("held"))
        type(tab, "p", "correct-horse")
        fun noSaveOffered(after: String) {
            // Android would show its save dialog within a second or two.
            val deadline = System.currentTimeMillis() + 5_000
            while (System.currentTimeMillis() < deadline) {
                assertTrue("Android offered to save a Private Tab's sign-in $after", !tapSave())
                Thread.sleep(200)
            }
        }
        // As when the window closes: Android offers to save what it saw change.
        compose.activityRule.scenario.onActivity { it.getSystemService(android.view.autofill.AutofillManager::class.java).commit() }
        noSaveOffered("when its Autofill session ended")
        TestPages.runInPage(tab, "document.getElementById('f').requestSubmit()")
        TestPages.await("the form sent") { tab.url?.contains("/done") == true }
        noSaveOffered("once sent")
        assertEquals("", kept("saved"))
    }

    /**
     * Types [text] into the page's field [id] as a person would, with keys. A key sent while the
     * engine still moves the focus can be lost, so it empties the field and types again, as a
     * person would.
     */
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
        throw AssertionError("The keys didn't reach $id: " + TestPages.runInPage(tab, "[document.activeElement.id, document.getElementById('$id').value.length]"))
    }

    /** Taps the button of Android's own save dialog, which shows outside Okapi's window. */
    private fun tapSave(): Boolean {
        val automation = instrumentation.uiAutomation
        automation.serviceInfo = automation.serviceInfo.apply { flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        val button = automation.windows.firstNotNullOfOrNull { window ->
            window.root?.findAccessibilityNodeInfosByViewId("android:id/autofill_save_yes")?.firstOrNull()
        } ?: return false
        return button.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
    }

    @Test
    fun sendingASignInFormOffersThePasswordManagerToSaveIt() {
        val tab = tapUsername()
        type(tab, "u", "alice")
        type(tab, "p", "correct-horse")
        // The engine tells Android of the password field's focus about 600 ms after it. Sent
        // before that, the form's save dialog is closed again by the field's own request.
        Thread.sleep(1_500)
        TestPages.runInPage(tab, "document.getElementById('f').requestSubmit()")
        // Android asks the person first, in its own dialog, and hands the sign-in over once they agree.
        val deadline = System.currentTimeMillis() + 15_000
        while (!tapSave()) {
            check(System.currentTimeMillis() < deadline) {
                "Android showed no save dialog. Windows: " + instrumentation.uiAutomation.windows.map { it.title } +
                    ", Autofill: " + shell("dumpsys autofill").lines().filter { "showsSaveUi" in it }
            }
            Thread.sleep(200)
        }
        TestPages.await("the sign-in handed to the password manager") { "saved=alice" in passwordManager() }
        // With a save Android hands over what each field held, not only the page's.
        assertEquals("handed from Okapi's own screen", "", kept("own"))
    }

    /** Shows the HTTP sign-in dialog of a site that asks for a password, opened as [open] does, and returns the site. */
    private fun signInDialog(open: (String) -> Unit): String {
        val url = TestServer(mapOf("/auth" to "auth:ana:s3cret:<title>signed in</title>")).also { server = it }.url("/auth")
        open(url)
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("http-auth-dialog").fetchSemanticsNodes().isNotEmpty() }
        return android.net.Uri.parse(url).host!!
    }

    /** Taps the dialog's username field, which takes the focus, as before signing in. */
    private fun tapSignInUsername() {
        Espresso.onView(ViewMatchers.withTagValue(Matchers.`is`("http-auth-username"))).inRoot(RootMatchers.isDialog()).perform(ViewActions.click())
    }

    @Test
    fun theSignInDialogNamesItsSiteToThePasswordManager() {
        val site = signInDialog { url -> compose.activityRule.scenario.onActivity { it.browser!!.openIncomingLink(url) } }
        repeat(3) {
            if ("signin=$site" !in passwordManager()) {
                tapSignInUsername()
                runCatching { TestPages.await("asked to fill", 5_000) { "signin=$site" in passwordManager() } }
            }
        }
        assertTrue("the password manager wasn't told the site: " + passwordManager(), "signin=$site" in passwordManager())
    }

    @Test
    fun aPrivateTabsSignInDialogIsNotHandedToThePasswordManager() {
        val site = signInDialog { url -> compose.activityRule.scenario.onActivity { it.browser!!.run { openInPrivateTab(active.value!!.profile, url) } } }
        tapSignInUsername()
        // Android would have asked by now, as it does within a second for a Tab's dialog.
        Thread.sleep(3_000)
        assertEquals("the field was handed to the password manager: " + passwordManager(), "", kept("signin"))
        val told = passwordManager()
        assertTrue("the password manager was told the site: $told", "signin=$site" !in told)
    }
}
