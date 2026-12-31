package app.jrny.browser.autofill

import android.accessibilityservice.AccessibilityServiceInfo
import android.os.ParcelFileDescriptor
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages
import app.jrny.browser.TestServer
import app.jrny.browser.tab.Tab
import org.junit.Assert.assertEquals

/**
 * A shop's checkout form, which has no password field, and what the test's password manager
 * ([TestPasswordManager]) is handed and fills there (SPEC, "Filling forms"). Used in the browser
 * window ([AutofillTest]) and in a Custom Tab.
 */
object CheckoutForms {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).bufferedReader().readText().trim()

    /** Makes the test's password manager Android's Autofill service, knowing nothing yet, and gives what to restore. */
    fun usePasswordManager(): String {
        val before = shell("settings get secure autofill_service")
        shell("settings put secure autofill_service app.jrny.browser.test/${TestPasswordManager::class.java.name}")
        shell("dumpsys activity service app.jrny.browser.test/${TestPasswordManager::class.java.name} reset")
        shell("run-as app.jrny.browser.test rm -f files/described files/saved files/signin files/checkout files/held files/own files/slow")
        return before
    }

    /** Has the password manager answer late when it has nothing to fill ([TestPasswordManager.SLOW_MS]). */
    fun answerLate() {
        shell("run-as app.jrny.browser.test mkdir -p files")
        shell("run-as app.jrny.browser.test touch files/slow")
    }

    fun restore(before: String) {
        shell(if (before.isEmpty() || before == "null") "settings delete secure autofill_service" else "settings put secure autofill_service $before")
    }

    /**
     * The checkout page. The name field fills the top 60% of the page, so a tap in the middle of
     * the page lands in it. Card fields the person can't see must never be described: one hidden,
     * one moved off the page's left, one moved past the right of a box that hides what overflows
     * it, and one cut away by a clip path.
     */
    const val PAGE = "<title>checkout</title><body style='margin:0'><form id=f action='/paid'>" +
        "<input id=n autocomplete=name style='display:block;width:100%;height:60vh;font-size:32px'>" +
        "<input id=e type=email autocomplete=email><input id=t type=tel autocomplete='shipping tel'>" +
        "<input id=a autocomplete='shipping address-line1'><input id=z autocomplete=postal-code>" +
        "<select id=c autocomplete=country><option>France</option><option>United Kingdom</option></select>" +
        "<input id=cc autocomplete=cc-number inputmode=numeric><input id=x autocomplete=cc-exp>" +
        "<input id=o autocomplete=one-time-code inputmode=numeric><input id=q name=q>" +
        "<input id=h1 autocomplete=cc-csc style='display:none'><input id=h2 autocomplete=cc-csc style='position:absolute;left:-9999px'>" +
        "<div style='position:relative;overflow:hidden;height:40px'><input id=h3 autocomplete=cc-csc style='position:absolute;left:5000px'></div>" +
        "<input id=h4 autocomplete=cc-csc style='clip-path:inset(50%)'>" +
        "</form>"

    /** The page's fields as the password manager must be handed them: what each holds, its hint and its site. */
    fun expected(site: String): String = listOf(
        "name=personName", "email=emailAddress", "tel=phoneNumber", "address-line1=streetAddress", "postal-code=postalCode",
        "country=addressCountry", "cc-number=creditCardNumber", "cc-exp=creditCardExpirationDate", "one-time-code=smsOTPCode",
    ).joinToString(",") { "$it@$site" }

    /** What the password manager was handed for a checkout form, or "" for nothing. */
    fun handed(): String = shell("run-as app.jrny.browser.test cat files/checkout").takeUnless { "No such file" in it }.orEmpty()

    /** Taps the middle of [tab]'s page, the name field, until the password manager is handed the form, and gives what it was handed. */
    fun tapName(tab: Tab, idle: () -> Unit = {}): String {
        repeat(5) {
            if (handed().isEmpty()) {
                idle()
                TestPages.tapPage(tab)
                runCatching { TestPages.await("handed the form", 5_000) { handed().isNotEmpty() } }
            }
        }
        return handed()
    }

    /** Taps the dataset "Test address" in Android's fill list, which shows outside Okapi's window. */
    fun pickTestAddress() {
        val automation = instrumentation.uiAutomation
        automation.serviceInfo = automation.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        val deadline = System.currentTimeMillis() + 10_000
        while (true) {
            val item = automation.windows.firstNotNullOfOrNull { window -> window.root?.findAccessibilityNodeInfosByText("Test address")?.firstOrNull() }
            if (item != null && (item.performAction(AccessibilityNodeInfo.ACTION_CLICK) || item.parent?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)) return
            check(System.currentTimeMillis() < deadline) { "Android showed no fill list. Windows: " + automation.windows.map { it.title } }
            Thread.sleep(200)
        }
    }

    /** Waits until the page's fields hold what "Test address" fills, and checks the others are left alone. */
    fun assertFilled(tab: Tab) {
        fun values() = TestPages.runInPage(tab, "['n','e','t','a','z','cc','x','o','q','h1','h2','h3','h4'].map(id => document.getElementById(id).value).concat(document.getElementById('c').value).join('|')")
        val wanted = "\"Ada Lovelace|ada@example.com|+44 20 7946 0000|12 Analytical Row|NW1 6XE|4111111111111111|12/30|123456|||||" + "|United Kingdom\""
        // Polled from the test's thread: runInPage waits on the main thread, so TestPages.await,
        // which checks on the main thread, would fail at once and never wait.
        val deadline = System.currentTimeMillis() + 10_000
        while (values() != wanted && System.currentTimeMillis() < deadline) Thread.sleep(200)
        assertEquals(wanted, values())
    }


    /**
     * A checkout whose fields carry no autocomplete word, only a name, an id, a placeholder or
     * a label, as many shops write them. Okapi names them by Firefox's rules. The search field
     * and the gift code field are no part of an address, and stay out.
     */
    const val UNLABELED = "<title>unlabeled</title><body style='margin:0'><form action='/paid'>" +
        "<label>Full name<input id=n name=fullname style='display:block;width:100%;height:60vh;font-size:32px'></label>" +
        "<input id=e name=mail type=email><input id=t name=phone type=tel>" +
        "<input id=a name=street placeholder='Street and number'><input id=z name=zip><input id=y name=city>" +
        "<select id=c name=country><option>France</option><option>United Kingdom</option></select>" +
        "<input id=q name=q type=search><input id=v name=voucher placeholder='Gift code'>" +
        "</form>"

    /** A form with one field that could be a name, as a newsletter's or a search's: never guessed at. */
    const val LONE = "<title>lone</title><body style='margin:0'><form action='/sent'>" +
        "<input id=n name=name style='display:block;width:100%;height:60vh;font-size:32px'></form>"

    /**
     * A shop's page with a payment provider's card form in a frame from another site, here
     * pay.localhost, which the engine sends to this device too. The frame tells the page what was
     * filled, as such a provider's script would, so the test can read it.
     */
    const val PAY = "<title>pay</title><body style='margin:0'><p id=got style='margin:0;height:8px'></p>" +
        "<iframe id=card style='display:block;width:100%;height:90vh;border:0'></iframe>" +
        "<script>var other='http://pay.localhost:'+location.port;document.getElementById('card').src=other+'/card';" +
        "onmessage=function(e){if(e.origin===other)document.getElementById('got').textContent=e.data}</script>"

    const val CARD = "<body style='margin:0'><form><input id=cc autocomplete=cc-number inputmode=numeric style='display:block;width:100%;height:70vh;font-size:32px'>" +
        "<input id=x autocomplete=cc-exp><input id=k autocomplete=cc-csc></form>" +
        "<script>document.addEventListener('change',function(){parent.postMessage(['cc','x','k'].map(function(i){return document.getElementById(i).value}).join('|'),'*')})</script>"

    /**
     * The shop of [PAY], which writes down what any frame tells it, with the frame's site, so a
     * test can see a fill that reached a frame of another site.
     */
    const val PAY_ANY = "<title>pay</title><body style='margin:0'><p id=got style='margin:0;height:8px'></p>" +
        "<iframe id=card style='display:block;width:100%;height:90vh;border:0'></iframe>" +
        "<script>document.getElementById('card').src='http://pay.localhost:'+location.port+'/card';" +
        "onmessage=function(e){document.getElementById('got').textContent+=e.origin+' '+e.data+';'}</script>"

    /** [CARD] as a site that took the frame over would write it: its card field takes the focus at once. */
    const val TAKEN = "<body style='margin:0'><form><input id=cc autofocus autocomplete=cc-number inputmode=numeric style='display:block;width:100%;height:70vh;font-size:32px'>" +
        "<input id=x autocomplete=cc-exp><input id=k autocomplete=cc-csc></form>" +
        "<script>document.addEventListener('change',function(){parent.postMessage(['cc','x','k'].map(function(i){return document.getElementById(i).value}).join('|'),'*')})</script>"

    fun server(): TestServer = TestServer(mapOf("/checkout" to PAGE, "/unlabeled" to UNLABELED, "/lone" to LONE))

    /** The shop with the card frame, on 127.0.0.1, where the engine sends pay.localhost. */
    fun payServer(): TestServer = TestServer(mapOf("/pay" to PAY, "/card" to CARD, "/any" to PAY_ANY, "/taken" to TAKEN), loopback = true)
}
