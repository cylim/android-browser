package app.jrny.browser.ui

import android.Manifest
import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestServer
import app.jrny.browser.stopClockUntilShown
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.site.SiteOrigin
import app.jrny.browser.site.SiteSetting
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.TabId
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.mozilla.geckoview.GeckoSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * What a page asks for, in the browser window (SPEC, "Pages"): a site's ask for the camera, a
 * sign-in, a file field, fullscreen video and the page's own dialogs. Pages come from a server on 127.0.0.1, a secure
 * origin, so they may ask for the camera.
 */
@RunWith(AndroidJUnit4::class)
class PageAsksUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var tab: Tab
    private var server: TestServer? = null

    /** The answers the window asked the Profile to keep: site, settings, allowed. */
    private val remembered = mutableListOf<Triple<SiteOrigin, Set<SiteSetting>, Boolean>>()

    @Before
    fun createTab() {
        // Android's own prompt is a system dialog a test can't answer, so the app already has the camera.
        instrumentation.uiAutomation.grantRuntimePermission(instrumentation.targetContext.packageName, Manifest.permission.CAMERA)
        compose.runOnUiThread {
            tab = Tab(
                instrumentation.targetContext,
                WebProfile.of(ProfileId("test-page-asks")),
                // As BrowserState does for the Tab on screen with nothing remembered: ask the person.
                onPermissionAsk = { tab, ask -> tab.showPermissionAsk(ask) },
            )
        }
    }

    @After
    fun destroy() {
        if (::tab.isInitialized) compose.runOnUiThread { tab.destroy() }
        server?.close()
    }

    private fun serve(html: String, loopback: Boolean = true): String {
        val started = TestServer(mapOf("/page" to html), loopback)
        server = started
        return started.url("/page")
    }

    /** The test's window, for the orientation fullscreen asks for. */
    private var activity: Activity? = null

    /** The Tabs the window closed. */
    private val closed = mutableListOf<TabId>()

    /** How many times the window asked Android for notifications. */
    private var notificationAsks = 0

    private fun show(private: Boolean = false) = compose.setContent {
        activity = LocalActivity.current
        androidx.compose.runtime.CompositionLocalProvider(LocalNotificationAsk provides { notificationAsks++ }) {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(PHONE_PORTRAIT)) {
                JrnyTheme {
                    val shown = SavedTab(TabId(if (private) -1 else 1), TestProfiles.personal.id, tab.url, "", 0, selected = true, isPrivate = private)
                    BrowserWindow(
                        tab,
                        TestTabs.ui(all = listOf(shown), closed = closed),
                        TestProfiles.ui(),
                        siteSettings = SiteSettingsUi(rememberPermission = { origin, settings, allowed -> remembered += Triple(origin, settings, allowed) }),
                    )
                }
            }
        }
    }

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun load(url: String) {
        compose.runOnUiThread { tab.load(url) }
    }

    private fun awaitTitle(title: String) = compose.waitUntil(15_000) { tab.title == title }

    /** Taps the middle of the page, as a person would: a page may open a file field or go fullscreen only on a tap. */
    private fun tapPage() {
        compose.waitForIdle()
        app.jrny.browser.TestPages.tapPage(tab)
    }

    private val askForCamera =
        "<title>asking</title><script>navigator.mediaDevices.getUserMedia({video:true})" +
            ".then(function(s){s.getTracks().forEach(function(t){t.stop()});document.title='granted'}," +
            "function(e){document.title='denied '+e.name})</script>"

    @Test
    fun aSiteEmbeddedInThePageGetsItsCookiesThereOnlyOnceThePersonAllowsIt() {
        // A Profile of its own: the engine keeps an allowed answer, so a rerun would ask nothing.
        compose.runOnUiThread {
            tab.destroy()
            tab = Tab(instrumentation.targetContext, WebProfile.of(ProfileId("test-storage-access-${System.nanoTime()}")))
        }
        // The frame is another site, localhost, on the same server; a tap in it asks.
        val frame = "<body style='margin:0;height:100vh' onclick=\"document.requestStorageAccess()" +
            ".then(function(){parent.postMessage('granted','*')},function(){parent.postMessage('denied','*')})\">tap</body>"
        val started = TestServer(
            mapOf(
                "/page" to "<title>page</title><script>var n=0;onmessage=function(e){document.title=e.data+' '+(++n)}</script>" +
                    "<iframe id=f style='position:fixed;inset:0;width:100%;height:100%;border:0'></iframe>" +
                    "<script>f.src=location.href.replace('127.0.0.1','localhost').replace('/page','/frame')</script>",
                "/frame" to frame,
                "/first" to "<title>first</title><body style='height:100vh'>first</body>",
            ),
            loopback = true,
        )
        server = started
        show()
        // The engine asks only for a site the person has used as a page of its own, as when they
        // signed in there once.
        load(started.url("/first").replace("127.0.0.1", "localhost"))
        awaitTitle("first")
        tapPage()
        Thread.sleep(500)
        load(started.url("/page"))
        awaitTitle("page")
        Thread.sleep(1_000)

        tapPage()
        compose.waitUntil(15_000) { exists("storage-access-dialog") }
        compose.onNodeWithText("Let localhost use its cookies on 127.0.0.1?").assertExists()
        compose.onNodeWithTag("storage-access-block").performClick()
        awaitTitle("denied 1")

        tapPage()
        compose.waitUntil(15_000) { exists("storage-access-dialog") }
        compose.onNodeWithTag("storage-access-allow").performClick()
        awaitTitle("granted 2")
    }

    @Test
    fun aPrivateTabsStorageAccessNeverReachesDisk() {
        // Names new on each run, so the engine's file holds none yet. Each *.localhost name is a site of its own.
        val run = System.nanoTime()
        val embedded = "okapi-embedded-$run.localhost"
        val frame = "<body style='margin:0;height:100vh' onclick=\"document.requestStorageAccess()" +
            ".then(function(){parent.postMessage('granted','*')},function(){parent.postMessage('denied','*')})\">tap</body>"
        val started = TestServer(
            mapOf(
                "/first" to "<title>first</title><body style='height:100vh'>first</body>",
                "/page" to "<title>page</title><script>var n=0;onmessage=function(e){document.title=e.data+' '+(++n)}</script>" +
                    "<iframe id=f style='position:fixed;inset:0;width:100%;height:100%;border:0'></iframe>" +
                    "<script>f.src=location.href.replace(location.hostname,'$embedded').replace('/page','/frame')</script>",
                "/frame" to frame,
            ),
            loopback = true,
        )
        server = started
        val id = ProfileId("test-storage-access-disk-$run")
        val ask = { asking: Tab, it: app.jrny.browser.tab.PermissionAsk -> asking.showPermissionAsk(it) }
        val private = compose.runOnUiThread {
            tab.destroy()
            Tab(instrumentation.targetContext, WebProfile.privateOf(id, 1), onPermissionAsk = ask)
        }
        val normal = compose.runOnUiThread { Tab(instrumentation.targetContext, WebProfile.of(id), onPermissionAsk = ask) }
        val shown = androidx.compose.runtime.mutableStateOf(private)
        tab = private
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(PHONE_PORTRAIT)) {
                JrnyTheme {
                    val showing = shown.value
                    val saved = SavedTab(TabId(if (showing == private) -1 else 1), TestProfiles.personal.id, showing.url, "", 0, selected = true, isPrivate = showing == private)
                    BrowserWindow(showing, TestTabs.ui(all = listOf(saved)), TestProfiles.ui())
                }
            }
        }
        try {
            for ((into, top) in listOf(private to "okapi-top-private-$run.localhost", normal to "okapi-top-normal-$run.localhost")) {
                compose.runOnUiThread {
                    tab = into
                    shown.value = into
                }
                // The engine asks only for a site the person has used as a page of its own.
                load(started.url("/first").replace("127.0.0.1", embedded))
                awaitTitle("first")
                tapPage()
                Thread.sleep(500)
                load(started.url("/page").replace("127.0.0.1", top))
                awaitTitle("page")
                Thread.sleep(1_000)
                tapPage()
                compose.waitUntil(15_000) { exists("storage-access-dialog") }
                compose.onNodeWithTag("storage-access-allow").performClick()
                awaitTitle("granted 1")
            }
            // The engine writes its permissions in moments; the Profile's own answer shows it did.
            compose.waitUntil(20_000) { permissionFiles().any { "okapi-top-normal-$run" in it } }
            assertTrue("A Private Tab's storage access was written to disk", permissionFiles().none { "okapi-top-private-$run" in it })
        } finally {
            compose.runOnUiThread { private.destroy() }
        }
    }

    /** The text of the engine's permission database and its write-ahead log, read as bytes. */
    private fun permissionFiles(): List<String> = instrumentation.targetContext.filesDir.walkTopDown()
        .filter { it.isFile && it.name.startsWith("permissions.sqlite") }
        .map { String(it.readBytes(), Charsets.ISO_8859_1) }
        .toList()

    @Test
    fun allowOnceGivesTheCameraAndKeepsNothing() {
        show()
        load(serve(askForCamera))
        compose.waitUntil(15_000) { exists("permission-dialog") }
        compose.onNodeWithText("camera", substring = true).assertExists()
        compose.onNodeWithTag("permission-allow-once").performClick()
        awaitTitle("granted")
        assertEquals(emptyList<Any>(), remembered)
        val origin = SiteOrigin.of(tab.url)!!
        assertTrue(compose.runOnUiThread { tab.isAllowedOnce(origin, SiteSetting.Camera) })
    }

    /** Allowing the camera asks Android for the recording notification's permission once, not on each later grant. */
    @Test
    fun theCameraAsksForNotificationsOnce() {
        val settings = (instrumentation.targetContext.applicationContext as app.jrny.browser.JrnyApplication).services.settings
        settings.recordingNoticeAsked = false
        val started = TestServer(mapOf("/a" to askForCamera, "/b" to askForCamera), loopback = true)
        server = started
        show()
        load(started.url("/a"))
        compose.waitUntil(15_000) { exists("permission-dialog") }
        compose.onNodeWithTag("permission-allow-once").performClick()
        awaitTitle("granted")
        compose.waitForIdle()
        assertEquals(1, notificationAsks)

        // Another site asks, the person allows it too, and Android isn't asked again.
        val other = started.url("/b").replace("127.0.0.1", "localhost")
        load(other)
        compose.waitUntil(15_000) { tab.url == other && exists("permission-dialog") }
        compose.onNodeWithTag("permission-allow-once").performClick()
        compose.waitUntil(15_000) { tab.url == other && tab.title == "granted" }
        compose.waitForIdle()
        assertEquals("Android was asked for notifications again", 1, notificationAsks)
    }

    @Test
    fun alwaysAllowIsKeptInTheProfile() {
        show()
        load(serve(askForCamera))
        compose.waitUntil(15_000) { exists("permission-dialog") }
        compose.onNodeWithTag("permission-always").performClick()
        awaitTitle("granted")
        assertEquals(listOf(Triple(SiteOrigin.of(tab.url)!!, setOf(SiteSetting.Camera), true)), remembered)
    }

    /** A page can raise its ask under a finger about to tap: a tap the moment it shows does nothing. */
    @Test
    fun aSitesAskTakesNoTapTheMomentItShows() {
        show()
        load(serve(askForCamera))
        compose.stopClockUntilShown("permission-always")
        compose.onNodeWithTag("permission-always").performClick()
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithTag("permission-dialog").assertExists()
        assertEquals(emptyList<Any>(), remembered)

        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithTag("permission-always").performClick()
        compose.mainClock.autoAdvance = true
        awaitTitle("granted")
        assertEquals(listOf(Triple(SiteOrigin.of(tab.url)!!, setOf(SiteSetting.Camera), true)), remembered)
    }

    @Test
    fun blockRefusesTheSiteAndIsKept() {
        show()
        load(serve(askForCamera))
        compose.waitUntil(15_000) { exists("permission-dialog") }
        compose.onNodeWithTag("permission-block").performClick()
        awaitTitle("denied NotAllowedError")
        assertEquals(listOf(Triple(SiteOrigin.of(tab.url)!!, setOf(SiteSetting.Camera), false)), remembered)
    }

    @Test
    fun aPrivateTabOffersNoAlwaysAndKeepsNothing() {
        show(private = true)
        load(serve(askForCamera))
        compose.waitUntil(15_000) { exists("permission-dialog") }
        compose.onNodeWithTag("permission-always").assertDoesNotExist()
        // Two answers fit side by side on a phone.
        val allow = compose.onNodeWithTag("permission-allow-once").getUnclippedBoundsInRoot()
        val block = compose.onNodeWithTag("permission-block").getUnclippedBoundsInRoot()
        assertEquals(allow.top.value, block.top.value, 0.5f)
        compose.onNodeWithTag("permission-block").performClick()
        awaitTitle("denied NotAllowedError")
        assertEquals(emptyList<Any>(), remembered)
    }

    @Test
    fun aSignInGoesToTheSiteAndIsntKept() {
        show()
        load(serve("auth:ana:s3cret:<title>secret page</title>", loopback = false))
        compose.waitUntil(15_000) { exists("http-auth-dialog") }
        compose.onNodeWithText("Test realm", substring = true).assertExists()
        // Over plain http, the dialog says the password goes out readable. It is the page's own site.
        compose.onNodeWithTag("http-auth-unencrypted").assertExists()
        compose.onNodeWithTag("http-auth-other-site").assertDoesNotExist()
        compose.onNodeWithTag("http-auth-failed").assertDoesNotExist()

        // A wrong password brings the dialog back, saying so.
        app.jrny.browser.typeInSignIn("http-auth-username", "ana")
        app.jrny.browser.typeInSignIn("http-auth-password", "wrong")
        // Sign in takes no tap for half a second after the dialog shows.
        Thread.sleep(700)
        compose.onNodeWithTag("http-auth-sign-in").performClick()
        compose.waitUntil(15_000) { exists("http-auth-failed") }
        compose.waitForIdle()
        app.jrny.browser.typeInSignIn("http-auth-username", "ana")
        app.jrny.browser.typeInSignIn("http-auth-password", "s3cret")
        // Sign in takes no tap for half a second after the dialog shows.
        Thread.sleep(700)
        compose.onNodeWithTag("http-auth-sign-in").performClick()
        awaitTitle("secret page")
        assertNull(compose.runOnUiThread { tab.httpAuth })
    }

    @Test
    fun aSignInFromAFrameOfAnotherSiteNamesBothSites() {
        // Another host: 127.0.0.1, inside a page from the network address.
        TestServer(mapOf("/frame" to "auth:ana:s3cret:<title>frame</title>"), loopback = true).use { other ->
            show()
            load(serve("<title>outer</title><iframe src='${other.url("/frame")}'></iframe>", loopback = false))
            compose.waitUntil(15_000) { exists("http-auth-dialog") }
            val outer = compose.runOnUiThread { tab.displayHost }
            // The dialog names the page's site; the address field names it too, under the dialog.
            compose.onNodeWithTag("http-auth-other-site").assertTextContains(outer, substring = true)
            compose.onNodeWithText("Cancel").performClick()
        }
    }

    @Test
    fun aSlowScriptAsksAndWaitLetsItRunAndStopEndsIt() {
        show()
        // Busy for a minute and a half, past the engine's 20 seconds: the page stops responding.
        load(serve("<title>busy</title><script>setTimeout(function(){var t=Date.now();while(Date.now()-t<90000){}document.title='done'},500)</script>"))
        compose.waitUntil(40_000) { exists("slow-script-dialog") }
        val site = compose.runOnUiThread { tab.displayHost }
        compose.onNodeWithText("$site is slowing down Okapi").assertExists()

        // Wait lets it run: the engine asks again once it still runs 10 seconds later.
        compose.onNodeWithTag("slow-script-wait").performClick()
        compose.waitUntil(5_000) { !exists("slow-script-dialog") }
        compose.waitUntil(30_000) { exists("slow-script-dialog") }

        // Stop ends it: the page responds again, and the script never finished.
        compose.onNodeWithTag("slow-script-stop").performClick()
        compose.waitUntil(5_000) { !exists("slow-script-dialog") }
        assertEquals("1", app.jrny.browser.TestPages.runInPage(tab, "1", timeoutMs = 10_000))
        assertEquals("busy", compose.runOnUiThread { tab.title })
    }

    @Test
    fun cancellingTheSignInShowsTheSitesOwnRefusal() {
        show()
        load(serve("auth:ana:s3cret:<title>secret page</title>", loopback = false))
        compose.waitUntil(15_000) { exists("http-auth-dialog") }
        compose.onNodeWithText("Cancel").performClick()
        awaitTitle("unauthorized")
    }

    /** A field for other files opens Android's picker at once, and the page hears its answer. */
    @Test
    fun aFileFieldForTextOpensThePickerAtOnce() {
        val picker = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().addMonitor(
            android.content.IntentFilter(android.content.Intent.ACTION_GET_CONTENT).apply {
                addCategory(android.content.Intent.CATEGORY_OPENABLE)
                addDataType("*/*")
            },
            android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_CANCELED, null),
            true,
        )
        try {
            show()
            load(
                serve(
                    "<title>upload</title><input id=f type=file accept='text/plain' style='position:fixed;inset:0;width:100%;height:100%'>" +
                        "<script>f.oncancel = () => { document.title = 'cancelled' }</script>",
                ),
            )
            awaitTitle("upload")
            tapPage()
            compose.waitUntil(15_000) { picker.hits == 1 }
            awaitTitle("cancelled")
        } finally {
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().removeMonitor(picker)
        }
    }

    @Test
    fun aFileFieldForImagesOffersThePickerAndTheCameraButNoVideo() {
        show()
        load(
            serve(
                "<title>upload</title><input id=f type=file accept='image/*' style='position:fixed;inset:0;width:100%;height:100%'>" +
                    "<script>f.oncancel = () => { document.title = 'cancelled' }</script>",
            ),
        )
        awaitTitle("upload")
        tapPage()
        compose.waitUntil(15_000) { exists("file-source-dialog") }
        compose.onNodeWithTag("file-source-files").assertExists()
        compose.onNodeWithTag("file-source-photo").assertExists()
        compose.onNodeWithTag("file-source-video").assertDoesNotExist()

        // Cancelling answers the page, so the field can be used again. The page hears it a moment
        // later: until then the engine still counts the field's picker as open and ignores a tap.
        compose.onNodeWithText("Cancel").performClick()
        assertNull(compose.runOnUiThread { tab.fileChooser })
        awaitTitle("cancelled")
        tapPage()
        compose.waitUntil(15_000) { exists("file-source-dialog") }
        compose.onNodeWithText("Cancel").performClick()
    }

    /** A page whose file field shows the name and the text of the file it gets, as its title. */
    private fun fileField(): String = serve(
        "<title>upload</title><input id=f type=file accept='image/*' style='position:fixed;inset:0;width:100%;height:100%'>" +
            "<script>f.onchange = async () => { const file = f.files[0]; document.title = file ? 'got ' + file.name + ': ' + await file.text() : 'none' };" +
            "f.oncancel = () => { document.title = 'none' }</script>",
    )

    /** A file in the app's own cache, as the camera app leaves a photo there. */
    private fun cacheFile(folder: String, name: String, text: String): File =
        File(File(instrumentation.targetContext.cacheDir, folder).apply { mkdirs() }, name).apply { writeText(text) }

    @Test
    fun aFileAnotherAppSharesReachesThePageWithItsName() {
        // The picker hands over a content: address, which GeckoView can't read by itself.
        val shared = cacheFile("captures", "note.txt", "hello upload")
        val address = FileProvider.getUriForFile(instrumentation.targetContext, "${instrumentation.targetContext.packageName}.files", shared)
        show()
        load(fileField())
        awaitTitle("upload")
        tapPage()
        compose.waitUntil(15_000) { exists("file-source-dialog") }
        compose.runOnUiThread { tab.answerFileChooser(listOf(address)) }
        awaitTitle("got note.txt: hello upload")

        // The copy stays while its page may still send it, and goes once a later page has loaded.
        val copies = File(instrumentation.targetContext.cacheDir, "uploads")
        val copy = copies.walk().single { it.name == "note.txt" }
        compose.runOnUiThread { tab.load(server!!.url("/page")) }
        awaitTitle("upload")
        compose.waitUntil(5_000) { !copy.exists() && !copy.parentFile!!.exists() }
        assertTrue("the shared file itself stays", shared.exists())
    }

    @Test
    fun aPhotoTheCameraTookReachesThePage() {
        val photo = cacheFile("captures", "photo-1.jpg", "a photo")
        show()
        load(fileField())
        awaitTitle("upload")
        tapPage()
        compose.waitUntil(15_000) { exists("file-source-dialog") }
        compose.runOnUiThread { tab.answerFileChooser(listOf(Uri.fromFile(photo))) }
        awaitTitle("got photo-1.jpg: a photo")
    }

    @Test
    fun aPickerAppCantHandThePageOkapisOwnFiles() {
        // A file of the app's own data, as a picker app might name it.
        val own = File(instrumentation.targetContext.filesDir, "secret.txt").apply { writeText("not for pages") }
        try {
            show()
            load(fileField())
            awaitTitle("upload")
            tapPage()
            compose.waitUntil(15_000) { exists("file-source-dialog") }
            compose.runOnUiThread { tab.answerFileChooser(listOf(Uri.fromFile(own))) }
            awaitTitle("none")
        } finally {
            own.delete()
        }
    }

    @Test
    fun aFileThatCantBeHandedLeavesThePageTheOthers() {
        val own = File(instrumentation.targetContext.filesDir, "secret.txt").apply { writeText("not for pages") }
        val photo = cacheFile("captures", "photo-2.jpg", "a photo")
        try {
            show()
            load(
                serve(
                    "<title>upload</title><input id=f type=file multiple style='position:fixed;inset:0;width:100%;height:100%'>" +
                        "<script>f.onchange = () => { document.title = 'got ' + f.files.length + ' ' + f.files[0].name }</script>",
                ),
            )
            awaitTitle("upload")
            tapPage()
            compose.waitUntil(15_000) { exists("file-source-dialog") }
            // The page gets the one it can read; a message says 1 of 2 went.
            compose.runOnUiThread { tab.answerFileChooser(listOf(Uri.fromFile(photo), Uri.fromFile(own))) }
            awaitTitle("got 1 photo-2.jpg")
        } finally {
            own.delete()
        }
    }

    /**
     * A page with a video drawn from a canvas, shaped like the screen is held now: tall on a phone
     * in portrait, wide on a tablet in landscape. Asking for the orientation the screen already
     * has changes nothing, so the test's window isn't rebuilt by a rotation. A tap makes
     * [fullscreen] (a script expression for an element) fullscreen.
     */
    private fun videoPage(fullscreen: String = "v"): String {
        val (width, height) = if (landscape) 200 to 100 else 100 to 200
        // Named "video" once the video knows its size: a slow emulator can take longer than
        // Okapi waits to measure it, and then the screen rightly turns to landscape.
        return serve(
            "<title>loading</title><canvas id=c width=$width height=$height></canvas>" +
                "<video id=v muted autoplay playsinline style='position:fixed;inset:0;width:100%;height:100%'></video>" +
                "<script>var c=document.getElementById('c');(function draw(){c.getContext('2d').fillRect(0,0,$width,$height);requestAnimationFrame(draw)})();" +
                "var v=document.getElementById('v');v.srcObject=c.captureStream();" +
                "v.onloadedmetadata=v.onresize=function(){if(v.videoWidth>0)document.title='video'};" +
                "v.onclick=function(){$fullscreen.requestFullscreen()}</script>",
        )
    }

    private val landscape get() = instrumentation.targetContext.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    /** Taps the page until it is fullscreen. A page that has only just loaded may not take touches yet: a person would tap again. */
    private fun tapUntilFullscreen() {
        awaitTitle("video")
        repeat(5) {
            if (!exists("fullscreen-video")) {
                tapPage()
                runCatching { compose.waitUntil(3_000) { exists("fullscreen-video") } }
            }
        }
        compose.waitUntil(15_000) { exists("fullscreen-video") }
    }

    @Test
    fun aVideoGoesFullscreenTurnedToItsShapeAndBackEndsIt() {
        show()
        load(videoPage())
        tapUntilFullscreen()
        val expected = if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        compose.waitUntil(15_000) { activity?.requestedOrientation == expected }

        // Back as the system sends it. Android's own "Viewing full screen" hint can hold the
        // window's focus, which a key event would wait for.
        compose.runOnUiThread { (activity as ComponentActivity).onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(15_000) { !exists("fullscreen-video") }
        assertNull(compose.runOnUiThread { tab.fullscreen })
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, activity?.requestedOrientation)
    }

    @Test
    fun aPageFullscreenNamesItsSite() {
        // Any element can go fullscreen, the whole page too, and draw a fake browser in it.
        show()
        load(videoPage(fullscreen = "document.documentElement"))
        tapUntilFullscreen()
        compose.onNodeWithText("127.0.0.1 is full screen").assertExists()
        compose.onNodeWithText("Go back to leave full screen").assertExists()
        // It goes after a few seconds, so it doesn't hide the page for long.
        compose.mainClock.advanceTimeBy(5_000)
        compose.waitUntil(5_000) { !exists("fullscreen-notice") }
        assertTrue(exists("fullscreen-video"))
        compose.runOnUiThread { tab.exitFullscreen() }
    }

    /**
     * A page whose tap makes a drawing fullscreen, with no video in it, as a game does. With
     * [lock], it then locks the screen to that orientation and names itself by the answer.
     * Named "video" from the start, for [tapUntilFullscreen].
     */
    private fun gamePage(lock: String? = null): String {
        // Outside fullscreen, as after it ends, the page tries again: "left refused" when it can't.
        fun locking(name: String) = if (lock == null) "document.title='$name'" else
            "screen.orientation.lock('$lock').then(function(){document.title='$name locked'},function(e){document.title='$name refused'})"
        return serve(
            "<title>video</title><div id=g style='position:fixed;inset:0;background:#363'></div>" +
                "<script>document.onfullscreenchange=function(){if(document.fullscreenElement){${locking("in")}}else{${locking("left")}}};" +
                "document.getElementById('g').onclick=function(){document.getElementById('g').requestFullscreen()}</script>",
        )
    }

    /** Lets Okapi measure what is fullscreen: it asks the page a few times, 250 ms apart. */
    private fun letItMeasure() {
        repeat(8) {
            compose.mainClock.advanceTimeBy(500)
            Thread.sleep(250)
        }
        compose.waitForIdle()
    }

    @Test
    fun aFullscreenElementWithoutAVideoKeepsTheOrientation() {
        show()
        load(gamePage())
        tapUntilFullscreen()
        letItMeasure()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, activity?.requestedOrientation)
        compose.runOnUiThread { tab.exitFullscreen() }
    }

    /**
     * The whole page fullscreen, with a small wide clip somewhere in it: the page is what shows,
     * so the screen keeps its orientation (SPEC, "Fullscreen"). Named "video" once the clip knows its size.
     */
    @Test
    fun aPageFullscreenWithASmallVideoInItKeepsTheOrientation() {
        show()
        load(
            serve(
                "<title>loading</title><canvas id=c width=320 height=180></canvas>" +
                    "<div id=g style='position:fixed;inset:0;background:#363'><video id=v muted autoplay playsinline style='width:160px;height:90px'></video></div>" +
                    "<script>var c=document.getElementById('c');(function draw(){c.getContext('2d').fillRect(0,0,320,180);requestAnimationFrame(draw)})();" +
                    "var v=document.getElementById('v');v.srcObject=c.captureStream();" +
                    "v.onloadedmetadata=v.onresize=function(){if(v.videoWidth>0)document.title='video'};" +
                    "document.getElementById('g').onclick=function(){document.documentElement.requestFullscreen()}</script>",
            ),
        )
        tapUntilFullscreen()
        letItMeasure()
        // The answer can take seconds on a slow emulator: a turn would come within them.
        repeat(16) {
            if (activity?.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
                compose.mainClock.advanceTimeBy(500)
                Thread.sleep(250)
            }
        }
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, activity?.requestedOrientation)
        compose.runOnUiThread { tab.exitFullscreen() }
    }

    @Test
    fun aFullscreenPageLocksTheOrientationUntilFullscreenEnds() {
        show()
        // The orientation the screen has already, so the test's window isn't rebuilt by a rotation.
        val (lock, expected) = if (landscape) "landscape-primary" to ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else "portrait-primary" to ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        load(gamePage(lock))
        tapUntilFullscreen()
        awaitTitle("in locked")
        letItMeasure()
        assertEquals(expected, activity?.requestedOrientation)

        compose.runOnUiThread { (activity as ComponentActivity).onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(15_000) { !exists("fullscreen-video") }
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, activity?.requestedOrientation)
        // Outside fullscreen a lock is refused.
        awaitTitle("left refused")
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, activity?.requestedOrientation)
    }

    @Test
    fun aShownPageWhoseProcessAndroidEndedLoadsAgainByItself() {
        show()
        // Each load names itself anew, so the test sees that the page loaded again.
        load(serve("<title>page</title><script>document.title='loaded '+performance.timeOrigin</script>"))
        compose.waitUntil(15_000) { tab.title.startsWith("loaded ") }
        val before = tab.title
        val first = compose.runOnUiThread { tab.session }
        // Without a crash report the engine takes this for Android ending the process (TabTest).
        compose.runOnUiThread {
            first.load(GeckoSession.Loader().uri("about:crashcontent").flags(GeckoSession.LOAD_FLAGS_BYPASS_LOAD_URI_DELEGATE))
        }
        compose.waitUntil(15_000) { tab.session !== first }
        // The page view recomposes with the new session on the next frame, and the test's clock
        // doesn't move by itself while a page draws.
        compose.mainClock.advanceTimeByFrame()
        compose.waitUntil(15_000) { tab.title.startsWith("loaded ") && tab.title != before }
        compose.onNodeWithText("This page stopped working.").assertDoesNotExist()
    }

    /**
     * Ends the page's content process with Gecko's own address for it, and waits for the Tab's
     * new session. The first end counts as Android ending it, and the page loads again by itself;
     * a second one right after it counts as a crash (TabTest).
     */
    private fun endPageProcess() {
        val dying = compose.runOnUiThread { tab.session }
        compose.runOnUiThread {
            dying.load(GeckoSession.Loader().uri("about:crashcontent").flags(GeckoSession.LOAD_FLAGS_BYPASS_LOAD_URI_DELEGATE))
        }
        compose.waitUntil(15_000) { tab.session !== dying }
        // The page view takes the new session on the next frame.
        compose.mainClock.advanceTimeByFrame()
    }

    @Test
    fun aPageWhoseProcessDiesInFullscreenLeavesItAndSaysWhatHappened() {
        show()
        load(videoPage())
        tapUntilFullscreen()
        endPageProcess()
        // The window leaves fullscreen and its orientation, and the page loads again in the layout.
        compose.waitUntil(15_000) { !exists("fullscreen-video") }
        assertNull(compose.runOnUiThread { tab.fullscreen })
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, activity?.requestedOrientation)
        tapUntilFullscreen()

        // Again at once: a crash, which the page's place says, with its site and a way on.
        endPageProcess()
        compose.waitUntil(5_000) { tab.crashed }
        compose.waitUntil(15_000) { !exists("fullscreen-video") }
        compose.onNodeWithTag("page-crashed").assertIsDisplayed()
        compose.onNodeWithTag("page-crashed-site").assertTextContains("127.0.0.1")
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, activity?.requestedOrientation)
        compose.onNodeWithText("Reload").performClick()
        compose.waitUntil(15_000) { !tab.crashed }
        awaitTitle("video")
    }

    @Test
    fun aPageWhoseProcessDiesWithAQuestionOpenDropsItAndCloseTabClosesTheTab() {
        show()
        load(serve("<title>before</title><script>onload=function(){setTimeout(function(){alert('Hello there');document.title='after'},0)}</script>"))
        compose.waitUntil(15_000) { exists("page-alert") }
        endPageProcess()
        // The question went with the page, which loads again and asks again.
        assertNull(compose.runOnUiThread { tab.prompt })
        compose.waitUntil(15_000) { exists("page-alert") }

        endPageProcess()
        compose.waitUntil(5_000) { tab.crashed }
        compose.waitUntil(5_000) { !exists("page-alert") }
        assertNull(compose.runOnUiThread { tab.prompt })
        compose.onNodeWithTag("page-crashed").assertIsDisplayed()
        compose.onNodeWithTag("page-crashed-close").assertTextContains("Close Tab").performClick()
        assertEquals(listOf(TabId(1)), closed.toList())
    }

    @Test
    fun anAlertNamesItsSiteAndOkLetsThePageGoOn() {
        show()
        load(serve("<title>before</title><script>onload=function(){setTimeout(function(){alert('Hello there');document.title='after'},0)}</script>"))
        compose.waitUntil(15_000) { exists("page-alert") }
        compose.onNodeWithText("127.0.0.1 says").assertExists()
        compose.onNodeWithText("Hello there").assertExists()
        compose.onNodeWithTag("page-prompt-ok").performClick()
        awaitTitle("after")
        assertNull(compose.runOnUiThread { tab.prompt })
    }

    @Test
    fun anAlertFromAFrameOfAnotherSiteNamesThatSite() {
        // Another host: 127.0.0.1, inside a page from the network address.
        TestServer(mapOf("/frame" to "<script>setTimeout(function(){alert('From the frame')},300)</script>"), loopback = true).use { other ->
            show()
            load(serve("<title>outer</title><iframe src='${other.url("/frame")}'></iframe>", loopback = false))
            compose.waitUntil(15_000) { exists("page-alert") }
            compose.onNodeWithText("From the frame").assertExists()
            compose.onNodeWithText("127.0.0.1 says").assertExists()
            compose.onNodeWithText("${compose.runOnUiThread { tab.displayHost }} says").assertDoesNotExist()
            compose.onNodeWithTag("page-prompt-ok").performClick()
        }
    }

    /** A page can raise a question under a finger about to tap the page: its OK takes no tap the moment it shows (SPEC, "Page dialogs"). */
    @Test
    fun aQuestionsOkTakesNoTapTheMomentItShows() {
        show()
        load(serve("<title>before</title><script>onload=function(){setTimeout(function(){document.title='answered '+confirm('Pay?')},0)}</script>"))
        compose.stopClockUntilShown("page-prompt-ok")
        compose.onNodeWithTag("page-prompt-ok").performClick()
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithTag("page-confirm").assertExists()

        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithTag("page-prompt-ok").performClick()
        compose.mainClock.autoAdvance = true
        awaitTitle("answered true")
    }

    @Test
    fun aQuestionsAnswerReachesThePage() {
        show()
        load(serve("<title>before</title><script>onload=function(){setTimeout(function(){document.title='answered '+confirm('Leave?')},0)}</script>"))
        compose.waitUntil(15_000) { exists("page-confirm") }
        compose.onNodeWithTag("page-prompt-cancel").performClick()
        awaitTitle("answered false")
    }

    @Test
    fun alertsInARowOfferToStopThemAndTheBoxStopsThem() {
        show()
        load(serve("<title>before</title><script>onload=function(){setTimeout(function(){for(var i=0;i<5;i++)alert('Call support');document.title='after'},0)}</script>"))
        // The first two have no box: a page may show a dialog or two.
        repeat(2) {
            compose.waitUntil(15_000) { exists("page-alert") }
            compose.onNodeWithTag("page-stop-dialogs").assertDoesNotExist()
            compose.onNodeWithTag("page-prompt-ok").performClick()
        }
        compose.waitUntil(15_000) { exists("page-alert") && exists("page-stop-dialogs") }
        compose.onNodeWithTag("page-stop-dialogs").performClick()
        compose.onNodeWithTag("page-prompt-ok").performClick()
        // The other two are dismissed at once, and the page runs on.
        awaitTitle("after")
        assertNull(compose.runOnUiThread { tab.prompt })
        assertTrue(!exists("page-alert"))
    }

    @Test
    fun aRestoredPagesFirstDialogOffersToStopThem() {
        // After the app restarts, the page that trapped the person comes back with its Tab.
        show()
        val page = serve("<title>trap</title><script>onload=function(){(function nag(){alert('Call support');setTimeout(nag,0)})()}</script>")
        compose.runOnUiThread { tab.restore(page, "trap", 0) }
        compose.waitUntil(15_000) { exists("page-alert") && exists("page-stop-dialogs") }
        compose.onNodeWithTag("page-stop-dialogs").performClick()
        compose.onNodeWithTag("page-prompt-ok").performClick()
        compose.waitForIdle()
        Thread.sleep(1_000)
        assertTrue(!exists("page-alert"))
        // The page can still be left: its loop doesn't hold the Tab.
        load(server!!.url("/page") + "?again")
        compose.waitUntil(15_000) { tab.url?.endsWith("?again") == true && !tab.isLoading }
    }

    private companion object {
        val PHONE_PORTRAIT = DpSize(411.dp, 891.dp)
    }
}
