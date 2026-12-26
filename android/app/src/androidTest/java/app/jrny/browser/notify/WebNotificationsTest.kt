package app.jrny.browser.notify

import app.jrny.browser.LeavesTabsAsFound
import app.jrny.browser.TestPages.settle
import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.os.Build
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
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
import app.jrny.browser.site.SiteOrigin
import app.jrny.browser.site.SiteSetting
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
 * Web notifications in the real window (SPEC, "Web notifications"): a site asks once, with the
 * Profile's name, its notifications name the Profile, a tap shows its Tab, a locked Profile's
 * say nothing, a Private Tab gets none, and blocking it in Site settings takes them back.
 */
@RunWith(AndroidJUnit4::class)
class WebNotificationsTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    /**
     * Its title says whether it may show notifications. A tap asks, and shows one once allowed.
     * Clicking the notification puts "clicked" in its title.
     */
    private val page = "<title>-</title><script>document.title = Notification.permission</script>" +
        "<div style='height:100vh' onclick=\"Notification.requestPermission().then(p => { document.title = p; " +
        "if (p === 'granted') new Notification('Lunch is ready', {body: 'Soup in the kitchen', tag: 'lunch'}).onclick = () => { document.title = 'clicked' } })\">tap</div>"
    /**
     * A service worker that opens the page its notification names when the person taps it, and
     * tries to open one when a page messages it, without a tap. Each says how it went.
     */
    private val worker = "script:" +
        "function opened(c){return '' + (c ? 'window' : 'none')}" +
        "self.addEventListener('notificationclick', e => { e.waitUntil(clients.openWindow(e.notification.data)" +
        ".then(c => fetch('/client?' + opened(c)), () => fetch('/client?refused'))) });" +
        "self.addEventListener('message', e => { e.waitUntil(clients.openWindow('/sneaky')" +
        ".then(c => fetch('/sneak?' + opened(c)), () => fetch('/sneak?refused'))) });"
    private val workerPage = "<title>-</title><script>navigator.serviceWorker.register('/sw.js')" +
        ".then(() => navigator.serviceWorker.ready).then(() => { document.title = 'ready' })</script>"
    private val server = TestServer(
        mapOf(
            "/" to page, "/other" to "<title>other</title>", "/worker" to workerPage, "/sw.js" to worker,
            "/opened" to "<title>opened</title>", "/sneaky" to "<title>sneaky</title>",
        ),
        loopback = true,
    )
    private val site = "notify${System.nanoTime()}.localhost"
    private fun address(path: String) = server.url(path).replace("127.0.0.1", site)
    private lateinit var browser: BrowserState

    @Before
    fun setUp() {
        // Before Android 13 notifications need no permission.
        if (Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        compose.activityRule.scenario.onActivity { browser = it.browser!! }
        // The Active Profile loads from the database a moment after the window opens.
        await("the Active Profile") { browser.activeProfile.value != null }
    }

    @After
    fun cleanUp() {
        manager().cancelAll()
        server.close()
    }

    private fun manager() = context.getSystemService(NotificationManager::class.java)

    /** The site's notifications Android shows now. */
    private fun shown(): List<Notification> = manager().activeNotifications.map { it.notification }.filter { it.channelId == "sites" }

    private fun text(notification: Notification, key: String) = notification.extras.getCharSequence(key)?.toString()

    /** Opens [url] as a link from another app does, and returns its Tab once it shows the page. */
    private fun open(url: String, private: Boolean = false): Tab {
        compose.runOnUiThread {
            if (private) browser.openInPrivateTab(browser.activeProfile.value!!, url) else browser.openIncomingLink(url)
        }
        var tab: Tab? = null
        compose.waitUntil(15_000) {
            compose.runOnUiThread { tab = browser.active.value?.selected?.takeIf { it.url == url }?.let(browser::tabFor) }
            tab != null
        }
        Espresso.closeSoftKeyboard()
        // The address shows before the load starts, so the page's own title is what says it ran.
        await("page on screen") { SessionViews.viewOf(tab!!.session) != null && tab!!.title.isNotEmpty() && tab!!.title != "-" && !tab!!.isLoading }
        return tab!!
    }

    private fun asking() = compose.onAllNodesWithTag("permission-dialog").fetchSemanticsNodes().isNotEmpty()

    /** Taps the page as a person would, once its view is on screen. */
    private fun tap(tab: Tab) {
        // The window draws its frames only while the test waits on it.
        compose.waitUntil(15_000) { onMain { SessionViews.viewOf(tab.session) } != null }
        tapPage(tab)
    }

    /**
     * Taps the page, which asks, and answers with [answer]. A tap can land before the page takes
     * taps, so it taps again until the dialog shows.
     */
    private fun ask(tab: Tab, answer: String) {
        repeat(5) {
            if (!asking()) {
                tap(tab)
                runCatching { compose.waitUntil(3_000) { asking() } }
            }
        }
        if (!asking()) throw AssertionError("Not asked; the page's title is ${onMain { tab.title }}")
        compose.onNodeWithText("Let $site show notifications?").assertExists()
        // The button waits a moment before it takes a tap (ArmedButton).
        Thread.sleep(1_200)
        compose.onNodeWithTag(answer).performClick()
    }

    @Test
    fun allowingASitePushDoesntReachLeadsToThePushDialogInOneTap() {
        compose.runOnUiThread { browser.setPush(null, emptySet()) }
        val tab = open(address("/"))
        ask(tab, "permission-always")
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("push-hint-prompt").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("$site can notify you only while one of its pages is open.").assertExists()
        compose.onNodeWithTag("push-hint-action").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("push-dialog").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("push-hint-prompt").assertDoesNotExist()
        // The only distributor installed, the test's, is chosen already: OK is the one tap left.
        val only = onMain { browser.pushDistributors() }.single()
        compose.onNodeWithTag("push-${only.packageName}").assertIsSelected()
        compose.onNodeWithTag("push-save").performClick()
        assertEquals(only.packageName, onMain { browser.settings.value.pushDistributor })
        // The open page still notifies, and its notification is up before the next test starts.
        compose.waitUntil(10_000) { shown().isNotEmpty() }
        compose.runOnUiThread { browser.setPush(null, emptySet()) }
    }

    @Test
    fun anAllowedSiteNotifiesWithItsProfileAndATapShowsItsTab() {
        val profile = browser.activeProfile.value!!
        val tab = open(address("/"))
        assertEquals("default", onMain { tab.title })
        ask(tab, "permission-always")
        compose.waitUntil(10_000) { shown().isNotEmpty() }
        val notification = shown().single()
        assertEquals("Lunch is ready", text(notification, NotificationCompat.EXTRA_TITLE))
        assertEquals("Soup in the kitchen", text(notification, NotificationCompat.EXTRA_TEXT))
        assertEquals("$site in ${profile.name}", text(notification, NotificationCompat.EXTRA_SUB_TEXT))
        // The lock screen shows neither the site nor what it said.
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, notification.visibility)
        assertEquals("A site sent a notification", text(notification.publicVersion, NotificationCompat.EXTRA_TITLE))

        // Another Tab in front; the tap brings the site's Tab back, and its page hears of the click.
        open(address("/other"))
        notification.contentIntent.send()
        await("the site's Tab shows again") { browser.active.value?.selected?.url == address("/") }
        await("the page heard the click") { tab.title == "clicked" }
        compose.waitUntil(5_000) { shown().isEmpty() }

        // The engine keeps the answer: the page knows it may, and isn't asked again.
        onMain { tab.reload() }
        await("granted") { tab.title == "granted" && !tab.isLoading }
        tap(tab)
        compose.waitUntil(10_000) { shown().isNotEmpty() }
        compose.onAllNodesWithTag("permission-dialog").fetchSemanticsNodes().let { assertTrue("asked again", it.isEmpty()) }

        // Blocked in Site settings, its notification goes and the page may no longer show any.
        compose.runOnUiThread { browser.setSiteSetting(profile, SiteOrigin.of(address("/"))!!, SiteSetting.Notifications, false) }
        compose.waitUntil(5_000) { shown().isEmpty() }
        onMain { tab.reload() }
        await("denied", 10_000) { tab.title == "denied" && !tab.isLoading }
    }

    @Test
    fun aLockedProfilesNotificationSaysNothingOfItsSite() {
        val profile = browser.activeProfile.value!!
        val tab = open(address("/"))
        ask(tab, "permission-always")
        compose.waitUntil(10_000) { shown().isNotEmpty() }
        manager().cancelAll()
        compose.runOnUiThread { browser.update(profile.copy(locked = true)) }
        try {
            await("lock saved") { browser.activeProfile.value?.locked == true }
            onMain { tab.reload() }
            await("granted") { tab.title == "granted" && !tab.isLoading }
            // The page shows one by itself, as a chat page does when a message comes.
            app.jrny.browser.TestPages.runInPage(tab, "new Notification('Message from Ana', {body: 'The secret plan'}); true")
            compose.waitUntil(10_000) { shown().isNotEmpty() }
            val notification = shown().single()
            val everything = notification.extras.keySet().joinToString { "${notification.extras.get(it)}" }
            assertEquals("A site in a locked Profile has a notification", text(notification, NotificationCompat.EXTRA_TITLE))
            assertFalse(everything, everything.contains("Ana") || everything.contains("secret") || everything.contains(site) || everything.contains(profile.name))
        } finally {
            compose.runOnUiThread { browser.update(profile.copy(locked = false)) }
        }
    }

    @Test
    fun aNotificationOnScreenSaysNothingOfItsSiteOnceTheLockIsOn() {
        val profile = browser.activeProfile.value!!
        val tab = open(address("/"))
        ask(tab, "permission-always")
        compose.waitUntil(10_000) { shown().isNotEmpty() }
        assertEquals("Lunch is ready", text(shown().single(), NotificationCompat.EXTRA_TITLE))
        compose.runOnUiThread { browser.update(profile.copy(locked = true)) }
        try {
            await("lock saved") { browser.activeProfile.value?.locked == true }
            compose.waitUntil(5_000) { shown().singleOrNull()?.let { text(it, NotificationCompat.EXTRA_TITLE) } == "A site in a locked Profile has a notification" }
            val notification = shown().single()
            val everything = notification.extras.keySet().joinToString { "${notification.extras.get(it)}" }
            assertFalse(everything, everything.contains("Lunch") || everything.contains("Soup") || everything.contains(site) || everything.contains(profile.name))
            assertEquals(null, notification.getLargeIcon())
            assertTrue(notification.actions.isNullOrEmpty())
        } finally {
            compose.runOnUiThread { browser.update(profile.copy(locked = false)) }
        }
    }

    @Test
    fun aPrivateTabIsNeverAskedAndShowsNone() {
        val tab = open(address("/"), private = true)
        repeat(5) { if (onMain { tab.title } != "denied") { tap(tab); runCatching { await("refused", 3_000) { tab.title == "denied" } } } }
        await("refused", 1_000) { tab.title == "denied" }
        settle(compose, 1_000)
        assertTrue(compose.onAllNodesWithTag("permission-dialog").fetchSemanticsNodes().isEmpty())
        assertTrue(shown().map { text(it, NotificationCompat.EXTRA_TITLE) to text(it, NotificationCompat.EXTRA_SUB_TEXT) }.toString(), shown().isEmpty())
    }

    @Test
    fun aServiceWorkerOpensItsPageOnATapInItsOwnProfileAndNeverWithoutOne() {
        val first = browser.activeProfile.value!!
        ask(open(address("/")), "permission-always")
        compose.waitUntil(10_000) { shown().isNotEmpty() }
        manager().cancelAll()
        val page = open(address("/worker"))
        await("the worker runs") { page.title == "ready" }

        // Without a tap on its notification, the worker opens nothing.
        app.jrny.browser.TestPages.runInPage(page, "navigator.serviceWorker.ready.then(r => r.active.postMessage('open')); true")
        await("the worker tried") { server.requests.any { it.first.startsWith("/sneak?") } }
        settle(compose, 1_000)
        assertFalse(server.requests.toString(), server.requests.any { it.first == "/sneaky" })

        fun notify(title: String) {
            app.jrny.browser.TestPages.runInPage(page, "navigator.serviceWorker.ready.then(r => r.showNotification('$title', {tag: '$title', data: '/opened'})); true")
            compose.waitUntil(10_000) { shown().any { text(it, NotificationCompat.EXTRA_TITLE) == title } }
        }
        notify("Open me")
        // Another Profile in front: the tap opens the page in the worker's Profile, shown, and the worker gets its window.
        val other = "Other ${System.nanoTime()}"
        compose.runOnUiThread { browser.create(other, app.jrny.browser.profile.ProfileLook()) }
        await("the other Profile shows") { browser.active.value?.profile?.name == other }
        try {
            shown().single { text(it, NotificationCompat.EXTRA_TITLE) == "Open me" }.contentIntent.send()
            try {
                await("the page opens in the worker's Profile") {
                    browser.active.value?.profile?.id == first.id && browser.active.value?.selected?.url == address("/opened")
                }
            } catch (e: AssertionError) {
                throw AssertionError("${e.message}: the server saw ${server.requests.map { it.first }}, the window shows ${browser.active.value?.profile?.name} at ${browser.active.value?.selected?.url} of ${browser.active.value?.tabs?.map { it.url }}", e)
            }
            await("the worker got its window") { server.requests.any { it.first == "/client?window" } }
            val opened = onMain { browser.tabFor(browser.active.value!!.selected!!) }
            await("its page loaded") { opened.title == "opened" && !opened.isLoading }
            assertEquals(1, server.requests.count { it.first == "/opened" })
            assertFalse(browser.profiles.value.single { it.name == other }.id == browser.active.value?.profile?.id)

            // A Profile with its lock on gets an ordinary Tab, which its lock covers when closed, and the worker no window.
            compose.runOnUiThread { browser.update(first.copy(locked = true)) }
            await("lock saved") { browser.activeProfile.value?.locked == true }
            // The page the worker opened is under its scope, and the worker's page may have unloaded meanwhile.
            manager().cancelAll()
            app.jrny.browser.TestPages.runInPage(opened, "navigator.serviceWorker.ready.then(r => r.showNotification('Open me again', {data: '/opened'})); true")
            // It says only that a site in a locked Profile has one.
            compose.waitUntil(10_000) { shown().isNotEmpty() }
            shown().single().contentIntent.send()
            await("the worker got none") { server.requests.any { it.first == "/client?none" || it.first == "/client?refused" } }
            await("a Tab of the worker's Profile shows the page") {
                browser.active.value?.profile?.id == first.id && browser.active.value?.selected?.url == address("/opened") &&
                    browser.active.value!!.tabs.count { it.url == address("/opened") } == 2
            }
        } finally {
            compose.runOnUiThread { browser.update(first.copy(locked = false)) }
            browser.profiles.value.firstOrNull { it.name == other }?.let { made -> compose.runOnUiThread { browser.delete(made) } }
        }
    }
}
