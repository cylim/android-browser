package app.jrny.browser.push

import app.jrny.browser.LeavesTabsAsFound
import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.core.app.NotificationCompat
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.BrowserState
import app.jrny.browser.MainActivity
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestPages.tapPage
import app.jrny.browser.TestServer
import app.jrny.browser.profile.Profile
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.SessionViews
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.net.URLDecoder
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Push in the real app (SPEC, "Push"), through [TestDistributor], a distributor app of its own:
 * a site subscribes from its page, its service worker shows the notification a push brings once
 * the page is closed, with the site's icon and button, and hears a tap on the button and a
 * swipe. Messages from anyone else, sent twice, too large, changed on the way or for a locked
 * Profile show nothing.
 */
@RunWith(AndroidJUnit4::class)
class PushTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    /** The site's own key, which signs what its server sends (VAPID). */
    private val serverKey = Base64.getUrlEncoder().withoutPadding().encodeToString(PushCrypto.newKeys().publicKey)

    /** A small red square, the site's icon for its notifications. */
    private val icon = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.RED) }.let { bitmap ->
        "data:image/png;base64," + Base64.getEncoder().encodeToString(ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray())
    }

    /** A tap allows notifications, registers the service worker and subscribes; the subscription goes to the server. */
    private val page = "<title>-</title><script>" +
        "document.title = Notification.permission;" +
        "async function go() {" +
        " const p = await Notification.requestPermission(); if (p !== 'granted') { document.title = p; return }" +
        " const r = await navigator.serviceWorker.register('/sw.js'); await navigator.serviceWorker.ready;" +
        " const key = Uint8Array.from(atob('$serverKey'.replace(/-/g, '+').replace(/_/g, '/') + '='), c => c.charCodeAt(0));" +
        " const s = await r.pushManager.subscribe({userVisibleOnly: true, applicationServerKey: key});" +
        " await fetch('/subscribed?' + encodeURIComponent(JSON.stringify(s.toJSON()))); document.title = 'subscribed' }" +
        "</script><div style='height:100vh' onclick=\"go().catch(e => { document.title = 'error ' + e })\">tap</div>"

    /** Shows each push as a notification with no tag, so a message shown twice would show twice. */
    private val worker = "script:" +
        "self.addEventListener('push', e => { const d = e.data.json();" +
        " e.waitUntil(self.registration.showNotification(d.title, {body: d.body, icon: '$icon', actions: [{action: 'reply', title: 'Reply'}]})) });" +
        "self.addEventListener('notificationclick', e => { e.waitUntil(fetch('/clicked?' + (e.action || 'none'))) });" +
        "self.addEventListener('notificationclose', e => { e.waitUntil(fetch('/closed?' + encodeURIComponent(e.notification.title))) });"

    private val server = TestServer(mapOf("/" to page, "/sw.js" to worker, "/other" to "<title>other</title>"), loopback = true)
    private val site = "push${System.nanoTime()}.localhost"
    private fun address(path: String) = server.url(path).replace("127.0.0.1", site)
    private lateinit var browser: BrowserState
    private lateinit var profile: Profile

    /** What [TestDistributor] was sent: its action, with the token and the sender it could name. */
    private val distributorSaw = CopyOnWriteArrayList<Intent>()
    private val listener = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            distributorSaw += intent
        }
    }

    @Before
    fun setUp() {
        if (Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        context.registerReceiver(listener, IntentFilter(TestDistributor.SAW), Context.RECEIVER_EXPORTED)
        compose.activityRule.scenario.onActivity { browser = it.browser!! }
        profile = onMain { browser.activeProfile.value!! }
        onMain { browser.setPush(TestDistributor.PACKAGE, setOf(profile.id)) }
        await("push on") { browser.activeProfile.value?.push == true }
    }

    @After
    fun cleanUp() {
        onMain { browser.setPush(null, emptySet()) }
        context.unregisterReceiver(listener)
        manager().cancelAll()
        server.close()
    }

    private fun manager() = context.getSystemService(NotificationManager::class.java)

    /** The sites' notifications on screen, without the summary Android adds once there are several. */
    private fun shown(): List<Notification> = manager().activeNotifications.map { it.notification }
        .filter { it.channelId == "sites" && it.flags and Notification.FLAG_GROUP_SUMMARY == 0 }

    private fun titles() = shown().map { it.extras.getCharSequence(NotificationCompat.EXTRA_TITLE).toString() }.sorted()

    private fun open(url: String): Tab {
        compose.runOnUiThread { browser.openIncomingLink(url) }
        var tab: Tab? = null
        compose.waitUntil(15_000) {
            compose.runOnUiThread { tab = browser.active.value?.selected?.takeIf { it.url == url }?.let(browser::tabFor) }
            tab != null
        }
        Espresso.closeSoftKeyboard()
        await("page on screen") { SessionViews.viewOf(tab!!.session) != null && tab!!.title.isNotEmpty() && tab!!.title != "-" && !tab!!.isLoading }
        return tab!!
    }

    private fun asking() = compose.onAllNodesWithTag("permission-dialog").fetchSemanticsNodes().isNotEmpty()

    /** Taps the page until it asks, and allows its notifications. */
    private fun allow(tab: Tab) {
        repeat(5) {
            if (!asking()) {
                compose.waitUntil(15_000) { onMain { SessionViews.viewOf(tab.session) } != null }
                tapPage(tab)
                runCatching { compose.waitUntil(3_000) { asking() } }
            }
        }
        if (!asking()) throw AssertionError("Not asked; the page's title is ${onMain { tab.title }}")
        Thread.sleep(1_200)
        compose.onNodeWithTag("permission-always").performClick()
    }

    /** The subscription the page sent its server, once it has. */
    private fun subscription(tab: Tab): JSONObject {
        await("subscribed", 30_000) { tab.title == "subscribed" || tab.title.startsWith("error") }
        assertEquals("subscribed", onMain { tab.title })
        // Push reaches the site, so allowing it raised no note about push.
        compose.onNodeWithTag("push-hint-prompt").assertDoesNotExist()
        val sent = server.requests.map { it.first }.first { it.startsWith("/subscribed?") }
        return JSONObject(URLDecoder.decode(sent.substringAfter('?'), "UTF-8"))
    }

    /** Sends [message] for [token] to Okapi's receiver, as the distributor would. */
    private fun deliver(token: String, message: ByteArray, id: String = java.util.UUID.randomUUID().toString()) {
        context.sendBroadcast(
            Intent(UnifiedPush.MESSAGE).setPackage(context.packageName)
                .putExtra(UnifiedPush.EXTRA_TOKEN, token)
                .putExtra(UnifiedPush.EXTRA_MESSAGE, message)
                .putExtra(UnifiedPush.EXTRA_ID, id),
        )
    }

    private fun bytes(base64url: String) = Base64.getUrlDecoder().decode(base64url)

    @Test
    fun aClosedSitesPushShowsItsNotificationAndNothingElseDoes() {
        val tab = open(address("/"))
        allow(tab)
        val subscribed = subscription(tab)
        val endpoint = subscribed.getString("endpoint")
        assertTrue(endpoint, endpoint.startsWith("https://push.okapi.test/"))
        val token = endpoint.substringAfterLast('/')
        // Okapi named itself to the distributor, and passed on the site's key.
        val registered = distributorSaw.first { it.getStringExtra("action") == UnifiedPush.REGISTER }
        assertEquals(context.packageName, registered.getStringExtra("from"))
        assertEquals(serverKey, registered.getStringExtra("vapid"))
        val keys = subscribed.getJSONObject("keys")
        val publicKey = bytes(keys.getString("p256dh"))
        val auth = bytes(keys.getString("auth"))
        fun push(title: String) = PushCrypto.encrypt(JSONObject().put("title", title).put("body", "from $title").toString().toByteArray(), publicKey, auth)

        // Every page of the site closes.
        onMain { browser.closeTab(browser.active.value!!.selected!!.id) }
        await("the page closed") { browser.active.value?.selected?.url != address("/") }

        // Nothing comes from: a token Okapi never made, a message changed on the way, one too
        // large, one encrypted to other keys.
        deliver(java.util.UUID.randomUUID().toString(), push("Unknown token"))
        deliver(token, push("Changed").also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() })
        deliver(token, ByteArray(5_000))
        val other = PushCrypto.newKeys()
        deliver(token, PushCrypto.encrypt("{\"title\":\"Other keys\"}".toByteArray(), other.publicKey, other.authSecret))
        // The real one shows, from the service worker, with its Profile, icon and button.
        val lunch = push("Lunch is ready")
        deliver(token, lunch)
        compose.waitUntil(20_000) { shown().isNotEmpty() }
        val notification = shown().single()
        assertEquals("Lunch is ready", notification.extras.getCharSequence(NotificationCompat.EXTRA_TITLE).toString())
        assertEquals("from Lunch is ready", notification.extras.getCharSequence(NotificationCompat.EXTRA_TEXT).toString())
        assertEquals("$site in ${profile.name}", notification.extras.getCharSequence(NotificationCompat.EXTRA_SUB_TEXT).toString())
        assertNotNull("the site's icon", notification.getLargeIcon())
        assertEquals(listOf("Reply"), notification.actions.orEmpty().map { it.title.toString() })

        // Sent again, it shows nothing; the next one shows.
        deliver(token, lunch)
        deliver(token, push("Dinner is ready"))
        compose.waitUntil(20_000) { shown().size >= 2 }
        Thread.sleep(2_000)
        assertEquals(listOf("Dinner is ready", "Lunch is ready"), titles())

        // A locked Profile's push shows nothing at all.
        compose.runOnUiThread { browser.update(profile.copy(locked = true)) }
        try {
            await("lock saved") { browser.activeProfile.value?.locked == true }
            deliver(token, push("The secret plan"))
            Thread.sleep(4_000)
        } finally {
            compose.runOnUiThread { browser.update(profile.copy(locked = false)) }
        }
        await("lock off") { browser.activeProfile.value?.locked == false }
        assertEquals(listOf("Dinner is ready", "Lunch is ready"), titles())

        // The button reaches the service worker; so does a swipe.
        val byTitle = { title: String -> shown().first { it.extras.getCharSequence(NotificationCompat.EXTRA_TITLE).toString() == title } }
        byTitle("Lunch is ready").actions[0].actionIntent.send()
        await("the button was heard") { server.requests.any { it.first == "/clicked?reply" } }
        // It shows the site in a Tab of its Profile, not the service worker's script.
        await("the site's Tab shows") { browser.active.value?.selected?.url?.let { app.jrny.browser.site.SiteOrigin.of(it) } == app.jrny.browser.site.SiteOrigin.of(address("/")) }
        assertFalse(onMain { browser.active.value!!.selected!!.url!! }.contains("sw.js"))
        byTitle("Dinner is ready").deleteIntent.send()
        await("the swipe was heard") { server.requests.any { it.first == "/closed?Dinner%20is%20ready" } }

        // Push off for the Profile: its subscription ends at the distributor, and a push shows nothing.
        manager().cancelAll()
        onMain { browser.setPush(TestDistributor.PACKAGE, emptySet()) }
        await("unregistered") { distributorSaw.any { it.getStringExtra("action") == UnifiedPush.UNREGISTER && it.getStringExtra("token") == token } }
        deliver(token, push("After push was off"))
        Thread.sleep(4_000)
        assertFalse(titles().toString(), titles().contains("After push was off"))
    }
}
