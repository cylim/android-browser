package app.jrny.browser.tab

import android.util.Log
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.toArgb
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.readAtMost
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestPages.page
import app.jrny.browser.TestPages.runInPage
import app.jrny.browser.TestPages.titled
import app.jrny.browser.TestServer
import app.jrny.browser.engine.Darkness
import app.jrny.browser.engine.Engine
import app.jrny.browser.engine.PageSettings
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.site.SiteOrigin
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Runs on a device or emulator. Uses `data:` pages, so it needs no network. */
@RunWith(AndroidJUnit4::class)
class TabTest {

    private val tabs = mutableListOf<Tab>()

    @After
    fun destroyTabs() = onMain { tabs.forEach(Tab::destroy) }

    @Test
    fun aTabUsesItsProfilesWebData() {
        val tab = newTab("test-binding")
        assertEquals("jrny-profile-test-binding", onMain { tab.session.settings.contextId })
        assertFalse(onMain { tab.session.settings.usePrivateMode })
    }

    /**
     * A page that isn't on screen has a script that runs too long stopped, without a question,
     * so it can't keep the device busy unseen (SPEC, "Page dialogs"). This Tab has no page view.
     */
    @Test
    fun aSlowScriptInATabNotOnScreenIsStoppedWithoutAsking() {
        // Busy for two minutes, past the engine's 20 seconds, from just after the load. A message
        // starts it, as a timer in a Tab not on screen can wait far longer than asked.
        val busy = "<title>busy</title><script>onmessage=function(){var t=Date.now();while(Date.now()-t<120000){}document.title='done'};" +
            "onload=function(){postMessage('go','*')}</script>"
        TestServer(mapOf("/busy" to busy)).use { server ->
            val tab = newTab("test-slow-script")
            onMain { tab.load(server.url("/busy")) }
            awaitPage(tab, server.url("/busy"), "busy")
            // Stopped, the page answers again long before the script's two minutes are up.
            assertEquals("1", runInPage(tab, "1", timeoutMs = 60_000))
            assertEquals("busy", onMain { tab.title })
            assertNull(onMain { tab.slowScript })
        }
    }

    @Test
    fun profilesDontSeeEachOthersCookies() {
        TestServer(mapOf("/set" to "set-cookie:jrny_test=a", "/echo" to "echo-cookies")).use { server ->
            val a = newTab("test-iso-a")
            val b = newTab("test-iso-b")
            onMain { a.load(server.url("/set")) }
            awaitPage(a, server.url("/set"), "cookie set")
            onMain { a.load(server.url("/echo")) }
            awaitPage(a, server.url("/echo"), "cookies: jrny_test=a")
            onMain { b.load(server.url("/echo")) }
            await("B asked") { !b.isLoading && b.url == server.url("/echo") && b.title.startsWith("cookies:") }
            assertEquals("B sees A's cookie", "cookies:", onMain { b.title.trim() })
        }
    }

    @Test
    fun profilesDontSeeEachOthersStorageDatabasesOrServiceWorkers() {
        // 127.0.0.1 is a secure origin, where a page may register a service worker.
        val pages = mapOf(
            "/sw.js" to "script:self.addEventListener('fetch',function(){})",
            "/store" to "<title>storing</title><script>" +
                "localStorage.setItem('k','a');" +
                "var open=indexedDB.open('okapi-iso');open.onupgradeneeded=function(){open.result.createObjectStore('s')};" +
                "open.onsuccess=function(){navigator.serviceWorker.register('/sw.js').then(function(){return navigator.serviceWorker.ready})" +
                ".then(function(){document.title='stored'},function(e){document.title='failed '+e})}</script>",
            "/check" to "<title>checking</title><script>" +
                "Promise.all([indexedDB.databases(),navigator.serviceWorker.getRegistrations()]).then(function(r){" +
                "document.title='seen '+JSON.stringify([localStorage.getItem('k'),r[0].map(function(d){return d.name}),r[1].length])})</script>",
        )
        TestServer(pages, loopback = true).use { server ->
            val a = newTab("test-iso-store-a")
            val b = newTab("test-iso-store-b")
            onMain { a.load(server.url("/store")) }
            awaitPage(a, server.url("/store"), "stored")
            // Profile A sees what it stored, so the check below can see it.
            onMain { a.load(server.url("/check")) }
            awaitPage(a, server.url("/check"), "seen [\"a\",[\"okapi-iso\"],1]")

            onMain { b.load(server.url("/check")) }
            await("B checked") { !b.isLoading && b.url == server.url("/check") && b.title.startsWith("seen ") }
            assertEquals("seen [null,[],0]", onMain { b.title })
        }
    }

    @Test
    fun loadGoBackGoForwardAndReload() {
        val tab = newTab("test-nav")
        val one = titled("one")
        val two = titled("two")

        onMain { tab.load(one) }
        awaitPage(tab, one, "one navigate")
        assertFalse(onMain { tab.canGoBack })

        onMain { tab.load(two) }
        awaitPage(tab, two, "two navigate")
        assertTrue(onMain { tab.canGoBack })
        assertFalse(onMain { tab.canGoForward })

        onMain { tab.goBack() }
        awaitHistoryStep(tab, one, "one")
        assertTrue(onMain { tab.canGoForward })

        onMain { tab.goForward() }
        awaitHistoryStep(tab, two, "two")

        // The page itself reports a reload, so this fails if reload() does nothing.
        onMain { tab.reload() }
        awaitPage(tab, two, "two reload")
    }

    @Test
    fun theAddressIsSetAsSoonAsALoadStarts() {
        val tab = newTab("test-address")
        assertEquals(null, onMain { tab.url })
        val one = titled("one")
        assertEquals(one, onMain { tab.load(one); tab.url })
    }

    @Test
    fun linksToOtherSchemesDontLoad() {
        val tab = newTab("test-schemes")
        val start = page(
            "<title>start</title><script>" +
                "setTimeout(function(){location.href='mailto:someone@example.com'},0);" +
                "setTimeout(function(){location.href='intent://example.com#Intent;scheme=https;end'},100);" +
                "setTimeout(function(){document.title='done'},300)</script>",
        )
        onMain { tab.load(start) }
        awaitPage(tab, start, "done")
        Thread.sleep(500)
        // Had either link loaded, the Tab would show an error page at that address.
        assertEquals(start, onMain { tab.url })
        assertFalse(onMain { tab.crashed })
    }

    @Test
    fun httpPagesLoad() {
        // A browser must load the http:// pages people ask for, though Okapi's own connections
        // refuse http:// (network_security_config.xml): the engine doesn't go through that.
        TestServer(mapOf("/" to "<title>http ok</title>")).use { server ->
            val tab = newTab("test-http")
            val address = server.url("/")
            onMain { tab.load(address) }
            try {
                await("http page loaded") { !tab.isLoading && tab.url == address && tab.title == "http ok" }
            } catch (e: AssertionError) {
                val state = onMain { "url=${tab.url} title=${tab.title} loading=${tab.isLoading}" }
                throw AssertionError("${e.message}: $state")
            }
        }
    }

    @Test
    fun pageConsoleOutputStaysOutOfTheSystemLog() {
        val tab = newTab("test-console")
        val nonce = System.nanoTime().toString()
        // The page puts the nonce together itself, so it is only in what it logs, not in its address.
        val start = page("<script>console.log('jrny-console-'+'${nonce.reversed()}'.split('').reverse().join(''));document.title='logged'</script>")
        onMain { tab.load(start) }
        awaitPage(tab, start, "logged")
        // A line the test writes itself proves this process can read its own log.
        Log.i("JrnyTabTest", "jrny-control-$nonce")
        Thread.sleep(500)

        val log = readOwnLog()
        assertTrue("the test can read its own log", log.contains("jrny-control-$nonce"))
        assertFalse("page console output was logged", log.contains("jrny-console-$nonce"))
    }

    @Test
    fun aPageThatDiesAgainRightAfterComingBackWaitsForAReload() {
        val visits = java.util.Collections.synchronizedList(mutableListOf<String>())
        val tab = onMain {
            Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-crash")), onVisited = { visits += it })
                .also { tabs += it }
        }
        val zero = titled("zero")
        val one = titled("one")
        onMain { tab.load(zero) }
        awaitPage(tab, zero, "zero navigate")
        onMain { tab.load(one) }
        awaitPage(tab, one, "one navigate")
        // The engine describes the pages a moment after they load.
        await("both pages described") { tab.sessionState?.size == 2 }

        // Gecko's own address for crashing the page's content process. Without a crash report,
        // the engine can't tell it from Android ending the process, so it stands for both: the
        // page comes back once shown. (Ending the processes from the test instead leaves the
        // engine unable to start new ones for the tests after it.)
        // A find bar open on the page that died closes with it, both after a kill and a crash.
        fun crash() {
            onMain { tab.findInPage.open(); tab.findInPage.find("one") }
            assertNotNull(onMain { tab.findInPage.state })
            val dying = onMain { tab.session }
            onMain { dying.load(GeckoSession.Loader().uri("about:crashcontent").flags(GeckoSession.LOAD_FLAGS_BYPASS_LOAD_URI_DELEGATE)) }
            await("content process gone") { tab.session !== dying }
            assertNull(onMain { tab.findInPage.state })
            // The dead session lets go of the Tab: GeckoView keeps a session it showed for good.
            assertNull(onMain { dying.contentDelegate })
            assertNull(onMain { dying.navigationDelegate })
            assertNull(onMain { dying.promptDelegate })
        }
        crash()
        assertFalse(onMain { tab.crashed })
        onMain { tab.showing() }
        awaitHistoryStep(tab, one, "one")
        // The page comes back with the page before it.
        await("Back works after the page came back") { tab.canGoBack }

        // Dying again so soon, it is a crash: the Tab waits for the person, so it can't loop.
        crash()
        assertTrue(onMain { tab.crashed })
        onMain { tab.showing() }
        assertFalse(onMain { tab.isLoading })

        // The reload brings the same page back in the new session, with its title kept meanwhile,
        // and the page before it.
        val title = onMain { tab.title }
        onMain { tab.reload() }
        assertEquals(title, onMain { tab.title })
        awaitHistoryStep(tab, one, "one")
        assertFalse(onMain { tab.crashed })
        await("Back works after the reload") { tab.canGoBack }
        // It is the same visit as before, not a new one.
        assertEquals(listOf(zero, one), visits.toList())
    }

    @Test
    fun aWindowClosedBeforeTheEngineOpensItIsNotClosedAgainLater() {
        var closeAsks = 0
        val window = onMain {
            Tab(
                InstrumentationRegistry.getInstrumentation().targetContext,
                WebProfile.of(ProfileId("test-window")),
                onCloseWindow = { closeAsks++ },
                window = page("<p>never handed to the engine</p>"),
            )
        }
        assertTrue(onMain { window.opening })
        onMain { window.destroy() }
        // Past the 2 seconds a window waits for the engine to open its session.
        Thread.sleep(3_000)
        assertEquals(0, onMain { closeAsks })
    }

    @Test
    fun printLaysThePageOutAsAPdf() {
        val tab = newTab("test-print")
        val page = page("<title>receipt</title><h1>Receipt</h1>")
        onMain { tab.load(page) }
        awaitPage(tab, page, "receipt")
        val start = java.util.concurrent.CompletableFuture<ByteArray?>()
        // Read off the main thread: the engine writes the PDF as it is read.
        onMain { tab.print { pdf -> Thread { start.complete(pdf?.use { it.readAtMost(5) }) }.start() } }
        assertEquals("%PDF-", start.get(30, java.util.concurrent.TimeUnit.SECONDS)?.decodeToString())
    }

    @Test
    fun aPagesOwnPrintButtonHandsOverThePageAsAPdfButNotAgainRightAfterTheDialogCloses() {
        val tab = newTab("test-window-print")
        val page = page("<title>receipt</title><script>onload=function(){setTimeout(function(){print()},0)}</script>")
        onMain { tab.load(page) }
        await("asked to print") { tab.pagePrint != null }
        // The window opens the print dialog with the engine's PDF; the person closes it.
        val asked = onMain { tab.takePagePrint()!! }
        assertEquals("%PDF-", asked.pdf.readAtMost(5).decodeToString())
        onMain {
            asked.finish(printed = true)
            tab.printEnded()
        }
        // The page asks again at once, as one that loops would: that is refused for a while.
        onMain { tab.reload() }
        await("reloaded") { !tab.isLoading && tab.title == "receipt" }
        Thread.sleep(1_000)
        assertNull(onMain { tab.pagePrint })
    }

    @Test
    fun aPageThatFailsToLoadKeepsItsAddressAndTakesNoTitleFromTheErrorPage() {
        val tab = newTab("test-load-failure")
        val one = titled("one")
        onMain { tab.load(one) }
        awaitPage(tab, one, "one navigate")

        // Nothing listens on this port. Okapi's error page shows, and its title isn't the page's.
        val unreachable = "http://127.0.0.1:9/"
        onMain { tab.load(unreachable) }
        await("load failed") { !tab.isLoading && tab.url == unreachable }
        Thread.sleep(300)
        assertEquals("", onMain { tab.title })
        assertEquals(unreachable, onMain { tab.url })

        // The next page that loads has its title again.
        val two = titled("two")
        onMain { tab.load(two) }
        awaitPage(tab, two, "two navigate")
    }

    @Test
    fun anErrorPageFollowsTheAppsDarkThemeWithPagesNotDarkened() {
        val tab = newTab("test-error-dark")
        // The error pages the Tab gives the engine, read where it hands them over.
        val shown = java.util.Collections.synchronizedList(mutableListOf<String>())
        onMain {
            val navigation = tab.session.navigationDelegate!!
            tab.session.navigationDelegate = java.lang.reflect.Proxy.newProxyInstance(
                GeckoSession.NavigationDelegate::class.java.classLoader,
                arrayOf(GeckoSession.NavigationDelegate::class.java),
            ) { _, method, args ->
                val result = method.invoke(navigation, *(args ?: emptyArray()))
                if (method.name == "onLoadError") (result as GeckoResult<*>?)?.accept { page -> shown += page as String }
                result
            } as GeckoSession.NavigationDelegate
        }
        fun background(): String {
            val html = String(android.util.Base64.decode(shown.last().substringAfter(";base64,"), android.util.Base64.DEFAULT))
            return Regex("html,body\\{[^}]*background:(#[0-9a-f]+)").find(html)!!.groupValues[1]
        }

        // The app's own background, light or dark, as Android 12 and later color it.
        fun surface(dark: Boolean) = String.format(java.util.Locale.ROOT, "#%06x", app.jrny.browser.ui.theme.appColors(InstrumentationRegistry.getInstrumentation().targetContext, dark).surface.toArgb() and 0xFFFFFF)

        // Dark theme, pages not darkened: the error page is dark, as the app around it.
        onMain { tab.dark = Darkness(theme = true) }
        onMain { tab.load("http://127.0.0.1:9/dark") }
        await("dark error page") { shown.size == 1 }
        assertEquals(surface(dark = true), background())

        onMain { tab.dark = Darkness() }
        onMain { tab.load("http://127.0.0.1:9/light") }
        await("light error page") { shown.size == 2 }
        assertEquals(surface(dark = false), background())
    }

    @Test
    fun onlyPagesThePersonGoesToCountAsVisits() {
        val visits = java.util.Collections.synchronizedList(mutableListOf<String>())
        val tab = onMain {
            Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-visits")), onVisited = { visits += it })
                .also { tabs += it }
        }
        val one = titled("one")
        val two = titled("two")

        // A saved page coming back is not a visit, and neither is reloading it. The saved title
        // differs from the page's, so the wait below ends only once the page has really loaded.
        onMain { tab.restore(one, "saved", 0) }
        awaitPage(tab, one, "one navigate")
        onMain { tab.reload() }
        awaitPage(tab, one, "one reload")
        assertEquals(emptyList<String>(), visits.toList())

        // Going to a page is a visit. Going back to the one before, and forward again, is not.
        onMain { tab.load(two) }
        awaitPage(tab, two, "two navigate")
        onMain { tab.goBack() }
        awaitHistoryStep(tab, one, "one")
        onMain { tab.goForward() }
        awaitHistoryStep(tab, two, "two")
        assertEquals(listOf(two), visits.toList())
    }

    @Test
    fun aFileIsOfferedAndThePageBeforeItStays() {
        val pages = mapOf("/page" to "<title>page</title><a id=f href=/file>file</a>", "/file" to "download:../notes 2026.txt:hello")
        TestServer(pages).use { server ->
            val tab = newTab("test-download")
            onMain { tab.load(server.url("/page")) }
            awaitPage(tab, server.url("/page"), "page")

            runInPage(tab, "document.getElementById('f').click()")
            await("file offered") { tab.download != null }
            val offered = onMain { tab.download!! }
            assertEquals(server.url("/file"), offered.url)
            // The site's name for the file, without the folders it tried to add.
            assertTrue(offered.fileName, offered.fileName.endsWith("notes 2026.txt") && "/" !in offered.fileName)
            assertEquals(5L, offered.size)
            assertEquals(server.url("/page"), offered.page)
            assertTrue(offered.supported)

            // The Tab still shows the page, not a load that never ends.
            await("page stays") { !tab.isLoading && tab.url == server.url("/page") && tab.title == "page" }
            onMain { tab.dismissDownload() }
            assertEquals(null, onMain { tab.download })

            // Typing the file's address offers it too. The Tab goes back to the page it shows, and
            // no page is named as the one that linked the file.
            onMain { tab.load(server.url("/file")) }
            await("file offered again") { tab.download != null }
            assertEquals(null, onMain { tab.download!!.page })
            await("page still stays") { !tab.isLoading && tab.url == server.url("/page") && tab.title == "page" }
        }
    }

    @Test
    fun aFileInANewTabLeavesTheTabEmpty() {
        TestServer(mapOf("/file" to "download:notes.txt:hello")).use { server ->
            val tab = newTab("test-download-new-tab")
            onMain { tab.load(server.url("/file")) }
            await("file offered") { tab.download != null }
            await("no page") { !tab.isLoading && tab.url == null }
        }
    }

    @Test
    fun aNewAddressWithinTheSamePageIsAVisitWithThatPagesTitle() {
        // As a site does when it swaps in its preferred address, or an app page moves on.
        val pages = mapOf("/app" to "<title>App</title><button id=go onclick=\"history.pushState({}, '', '/app/next')\">go</button>")
        TestServer(pages).use { server ->
            val visits = java.util.Collections.synchronizedList(mutableListOf<String>())
            val seen = java.util.Collections.synchronizedList(mutableListOf<Pair<String, String>>())
            val tab = onMain {
                Tab(
                    InstrumentationRegistry.getInstrumentation().targetContext,
                    WebProfile.of(ProfileId("test-same-page")),
                    onVisited = { visits += it },
                    onPageSeen = { url, title -> seen += url to title },
                ).also { tabs += it }
            }
            onMain { tab.load(server.url("/app")) }
            awaitPage(tab, server.url("/app"), "App")

            runInPage(tab, "document.getElementById('go').click()")
            await("moved on") { tab.url == server.url("/app/next") }
            assertEquals("App", onMain { tab.title })
            assertEquals(listOf(server.url("/app"), server.url("/app/next")), visits.toList())
            assertTrue(seen.toList().toString(), seen.contains(server.url("/app/next") to "App"))
        }
    }

    @Test
    fun aDesktopSiteGetsTheDesktopAgentAndAMobileOneTheTabsOwn() {
        TestServer(mapOf("/agent" to "echo-agent")).use { server ->
            val url = server.url("/agent")
            val site = app.jrny.browser.site.SiteOrigin.of(url)!!
            val tab = onMain {
                Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-desktop")), desktopFor = { it == site })
                    .also { tabs += it }
            }
            onMain { tab.load(url) }
            await("desktop agent") { !tab.isLoading && tab.title.startsWith("agent: ") }
            val desktop = onMain { tab.title }
            assertTrue(desktop, "X11; Linux x86_64" in desktop && "Android" !in desktop)
            assertTrue(onMain { tab.desktopSite })

            // Turned off for the site: the page loads again with the Tab's own agent.
            onMain { tab.setDesktopSite(site, false) }
            await("mobile agent") { !tab.isLoading && "Android" in tab.title }
            assertFalse(onMain { tab.desktopSite })
        }
    }

    @Test
    fun pagesTextFollowsAndroidsFontSize() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        // Each command ends before the next starts.
        fun shell(command: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command),
        ).use { it.readBytes() }
        try {
            onMain { Engine.applyPageSettings(context, PageSettings(textZoom = null, safeBrowsing = true, dark = false)) }
            shell("settings put system font_scale 1.5")
            await("engine follows font scale") { Engine.runtime(context).settings.fontSizeFactor == 1.5f }
        } finally {
            // Android applies it a moment later. The next test's window must not open at 1.5.
            // Android 10 at times drops a change that comes within a moment of the one before,
            // and then kept 1.5 for every test after this one, so it is written again until it holds.
            val back = (1..8).any {
                shell("settings put system font_scale 1.0")
                runCatching { await("Android's font size is back", 2_000) { context.resources.configuration.fontScale == 1f } }.isSuccess
            }
            assertTrue("Android's font size is back", back)
            onMain { Engine.applyPageSettings(context, PageSettings(textZoom = 100, safeBrowsing = true, dark = false)) }
        }
        // A size of the person's own, again: Android's font size no longer reaches pages.
        assertEquals(1f, onMain { Engine.runtime(context).settings.fontSizeFactor })
    }

    @Test
    fun textSizeReachesEveryPage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        try {
            onMain { Engine.applyPageSettings(context, PageSettings(textZoom = 150, safeBrowsing = true, dark = false)) }
            assertEquals(1.5f, onMain { Engine.runtime(context).settings.fontSizeFactor })
        } finally {
            onMain { Engine.applyPageSettings(context, PageSettings(textZoom = 100, safeBrowsing = true, dark = false)) }
        }
    }

    @Test
    fun darkPagesDarkenOnlyAPageWithoutADarkTheme() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pages = mapOf(
            "/light" to "<title>light</title><body style='background:#fff'><p>text</p></body>",
            "/themed" to "<title>themed</title><style>body{background:#fff}@media (prefers-color-scheme: dark){body{background:#111}}</style><p>text</p>",
        )
        val darkened = "getComputedStyle(document.documentElement).filter.indexOf('invert')>=0"
        TestServer(pages).use { server ->
            try {
                onMain { Engine.applyPageSettings(context, PageSettings(textZoom = 100, safeBrowsing = true, dark = true)) }
                val tab = newTab("test-dark")
                onMain { tab.dark = Darkness(theme = true, pages = true) }
                onMain { tab.load(server.url("/light")) }
                awaitPage(tab, server.url("/light"), "light")
                awaitInPage("light page darkened", tab, darkened, "true")

                // A page with a dark theme of its own shows that, untouched.
                onMain { tab.load(server.url("/themed")) }
                awaitPage(tab, server.url("/themed"), "themed")
                Thread.sleep(800)
                assertEquals("false", runInPage(tab, darkened))

                // Turned off, the light page is light again.
                onMain { tab.load(server.url("/light")) }
                awaitPage(tab, server.url("/light"), "light")
                awaitInPage("darkened again", tab, darkened, "true")
                onMain { tab.dark = Darkness(theme = true) }
                awaitInPage("light again", tab, darkened, "false")
            } finally {
                onMain { Engine.applyPageSettings(context, PageSettings(textZoom = 100, safeBrowsing = true, dark = false)) }
            }
        }
    }

    @Test
    fun darkPagesLeaveAPageDarkThroughAWrapper() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        // A web app styled dark on a root element, with no background on <html> or <body> and no color-scheme.
        val pages = mapOf(
            "/wrapped" to "<title>wrapped</title><style>body{margin:0;background:transparent}#app{background:#111;color:#eee;min-height:100vh}</style>" +
                "<div id=app><p>text</p><p style='background:#fff;color:#000'>a light card</p></div>",
            // The same wrapper, light, and dark only where the page itself says it may be: so the wrapper is what was read.
            "/light-wrapped" to "<title>light-wrapped</title><meta name=color-scheme content='light dark'><style>body{margin:0}#app{background:#fafafa;min-height:100vh}</style>" +
                "<div id=app><p>text</p></div>",
        )
        val darkened = "getComputedStyle(document.documentElement).filter.indexOf('invert')>=0"
        TestServer(pages).use { server ->
            try {
                onMain { Engine.applyPageSettings(context, PageSettings(textZoom = 100, safeBrowsing = true, dark = true)) }
                val tab = newTab("test-dark-wrapper")
                onMain { tab.dark = Darkness(theme = true, pages = true) }
                // A light wrapper is darkened, so the page was looked at.
                onMain { tab.load(server.url("/light-wrapped")) }
                awaitPage(tab, server.url("/light-wrapped"), "light-wrapped")
                awaitInPage("light wrapper darkened", tab, darkened, "true")
                onMain { tab.load(server.url("/wrapped")) }
                awaitPage(tab, server.url("/wrapped"), "wrapped")
                Thread.sleep(800)
                assertEquals("false", runInPage(tab, darkened))
            } finally {
                onMain { Engine.applyPageSettings(context, PageSettings(textZoom = 100, safeBrowsing = true, dark = false)) }
            }
        }
    }

    @Test
    fun aSitesOwnChoiceOfDarkPagesWinsOverSettingsWhileTheThemeIsDark() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val darkened = "getComputedStyle(document.documentElement).filter.indexOf('invert')>=0"
        TestServer(mapOf("/light" to "<title>light</title><body style='background:#fff'><p>text</p></body>")).use { server ->
            val origin = SiteOrigin.of(server.url("/light"))!!
            val choices = mutableMapOf<SiteOrigin, Boolean>()
            try {
                onMain { Engine.applyPageSettings(context, PageSettings(textZoom = 100, safeBrowsing = true, dark = true)) }
                val tab = onMain {
                    Tab(context, WebProfile.of(ProfileId("test-dark-site")), darkChoiceFor = { choices[it] }).also { tabs += it }
                }
                onMain { tab.dark = Darkness(theme = true, pages = true) }
                onMain { tab.load(server.url("/light")) }
                awaitPage(tab, server.url("/light"), "light")
                awaitInPage("darkened as Settings say", tab, darkened, "true")
                // Off for this site: the open page is light again at once.
                onMain { choices[origin] = false; tab.darkChoicesChanged() }
                awaitInPage("light for this site", tab, darkened, "false")
                // On for this site while Settings say off: darkened, but only in the dark theme.
                onMain { choices[origin] = true; tab.dark = Darkness(theme = true, pages = false) }
                awaitInPage("darkened for this site", tab, darkened, "true")
                onMain { tab.dark = Darkness(theme = false, pages = false) }
                awaitInPage("light in the light theme", tab, darkened, "false")
            } finally {
                onMain { Engine.applyPageSettings(context, PageSettings(textZoom = 100, safeBrowsing = true, dark = false)) }
            }
        }
    }

    @Test
    fun darkPagesDarkenALightFrameByItsOwnColors() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pages = mapOf(
            "/framed" to "<title>framed</title><body style='background:#fff'><iframe id=light src='/light'></iframe><iframe id=themed src='/themed'></iframe></body>",
            "/light" to "<body style='background:#fff'><p>light frame</p></body>",
            "/themed" to "<style>body{background:#fff}@media (prefers-color-scheme: dark){body{background:#111}}</style><p>themed frame</p>",
        )
        fun darkened(frame: String) = "getComputedStyle(document.getElementById('$frame').contentDocument.documentElement).filter.indexOf('invert')>=0"
        TestServer(pages).use { server ->
            try {
                onMain { Engine.applyPageSettings(context, PageSettings(textZoom = 100, safeBrowsing = true, dark = true)) }
                val tab = newTab("test-dark-frames")
                onMain { tab.dark = Darkness(theme = true, pages = true) }
                onMain { tab.load(server.url("/framed")) }
                awaitPage(tab, server.url("/framed"), "framed")
                awaitInPage("page darkened", tab, "getComputedStyle(document.documentElement).filter.indexOf('invert')>=0", "true")
                // The light frame darkens itself. The page turns the frame back, so it isn't turned light again.
                awaitInPage("light frame darkened", tab, darkened("light"), "true")
                assertEquals("false", runInPage(tab, darkened("themed")))

                onMain { tab.dark = Darkness(theme = true) }
                awaitInPage("frame light again", tab, darkened("light"), "false")
            } finally {
                onMain { Engine.applyPageSettings(context, PageSettings(textZoom = 100, safeBrowsing = true, dark = false)) }
            }
        }
    }

    @Test
    fun darkPagesTurnBackStyleSheetImagesAndFollowALateTheme() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pages = mapOf(
            // A background image from a style sheet, as most sites set their pictures and logos.
            "/picture" to "<title>picture</title><style>body{background:#fff}#p{width:50px;height:50px;background-image:url(data:image/gif;base64,R0lGODlhAQABAIAAAP///wAAACwAAAAAAQABAAACAkQBADs=)}</style><div id=p></div>",
            // A page that turns to its dark theme once its script has run, a second after it loads.
            // A shop that keeps adding tiles with pictures, past 600, and gives one a picture by a class.
            "/tiles" to "<title>tiles</title><style>body{background:#fff}.t{width:4px;height:4px;background-image:url(data:image/gif;base64,R0lGODlhAQABAIAAAP///wAAACwAAAAAAQABAAACAkQBADs=)}.later{width:4px;height:4px}.later.on{background-image:url(data:image/gif;base64,R0lGODlhAQABAIAAAP///wAAACwAAAAAAQABAAACAkQBADs=)}</style>" +
                "<div class=later id=c></div><script>function add(n){for(let i=0;i<n;i++){const d=document.createElement('div');d.className='t';document.body.appendChild(d)}}" +
                "add(300);let k=0;const more=setInterval(function(){add(100);if(++k==4){clearInterval(more);document.body.lastChild.id='last';document.getElementById('c').classList.add('on')}},300)</script>",
            "/late" to "<title>late</title><style>body{background:#fff}html.dark body{background:#111}</style><p>text</p>" +
                "<script>setTimeout(function(){document.documentElement.classList.add('dark')},1500)</script>",
        )
        val darkened = "getComputedStyle(document.documentElement).filter.indexOf('invert')>=0"
        TestServer(pages).use { server ->
            try {
                onMain { Engine.applyPageSettings(context, PageSettings(textZoom = 100, safeBrowsing = true, dark = true)) }
                val tab = newTab("test-dark-late")
                onMain { tab.dark = Darkness(theme = true, pages = true) }
                onMain { tab.load(server.url("/picture")) }
                awaitPage(tab, server.url("/picture"), "picture")
                awaitInPage("picture page darkened", tab, darkened, "true")
                awaitInPage("its picture turned back", tab, "getComputedStyle(document.getElementById('p')).filter.indexOf('invert')>=0", "true")
                // The page can read the mark on its picture, but it names no browser.
                assertEquals("false", runInPage(tab, NAMES_OKAPI))

                onMain { tab.load(server.url("/tiles")) }
                awaitPage(tab, server.url("/tiles"), "tiles")
                val turnedBack = { id: String -> "(function(){var e=document.getElementById('$id');return !!e&&getComputedStyle(e).filter.indexOf('invert')>=0})()" }
                awaitInPage("the 700th tile turned back", tab, turnedBack("last"), "true")
                awaitInPage("a picture a class gave turned back", tab, turnedBack("c"), "true")

                onMain { tab.load(server.url("/late")) }
                awaitPage(tab, server.url("/late"), "late")
                awaitInPage("light at first", tab, darkened, "true")
                awaitInPage("its own dark theme once it has one", tab, darkened, "false")
            } finally {
                onMain { Engine.applyPageSettings(context, PageSettings(textZoom = 100, safeBrowsing = true, dark = false)) }
            }
        }
    }

    @Test
    fun safeBrowsingStopsAListedSiteAndOffLetsItThrough() {
        // Mozilla's test address, which the engine's own test lists name as phishing. Those lists
        // are seeded on the device at start, so no list needs downloading.
        val trap = "https://itisatrap.org/firefox/its-a-trap.html"
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val tab = newTab("test-safe-browsing")
        onMain { tab.load(trap) }
        await("the dangerous site page", 30_000) { tab.loadError == ErrorPages.Kind.Dangerous }
        assertEquals(trap, onMain { tab.url })
        try {
            onMain { Engine.applyPageSettings(context, PageSettings(textZoom = 100, safeBrowsing = false, dark = false)) }
            onMain { tab.load(trap) }
            // The site's own page, or with no network an error of another kind.
            await("let through with Safe Browsing off", 30_000) { !tab.isLoading && tab.loadError != ErrorPages.Kind.Dangerous }
        } finally {
            onMain { Engine.applyPageSettings(context, PageSettings(textZoom = 100, safeBrowsing = true, dark = false)) }
        }
    }

    /**
     * "Details" and "Visit anyway" on a dangerous site's page let it through for that one load:
     * the next load of the same address is stopped again, so nothing was remembered.
     */
    @Test
    fun aDangerousSiteIsLetThroughForOneVisitOnly() {
        val trap = "https://itisatrap.org/firefox/its-a-trap.html"
        val tab = newTab("test-safe-browsing-once")
        onMain { tab.load(trap) }
        await("the dangerous site page", 30_000) { tab.loadError == ErrorPages.Kind.Dangerous }
        onMain { tab.showDangerDetails() }
        val asked = onMain { tab.dangerAsk }
        assertEquals(DangerousSite.Danger.Deceptive, asked?.danger)
        assertEquals("itisatrap.org", asked?.host)
        onMain { tab.visitDangerousOnce() }
        // The site's own page, or with no network an error of another kind.
        await("let through once", 30_000) { !tab.isLoading && tab.loadError != ErrorPages.Kind.Dangerous }
        // While its page shows, the Tab still says Safe Browsing reported it, and the next page doesn't.
        assertEquals(if (onMain { tab.loadError } == null) "itisatrap.org" else null, onMain { tab.visitedDanger?.host })
        TestServer(mapOf("/next" to "<title>next</title>")).use { server ->
            onMain { tab.load(server.url("/next")) }
            await("the next page", 30_000) { !tab.isLoading && tab.title == "next" }
            assertEquals(null, onMain { tab.visitedDanger })
        }
        onMain { tab.load(trap) }
        await("stopped again", 30_000) { tab.loadError == ErrorPages.Kind.Dangerous }
    }

    /** A site that sends the Tab around in a loop is told as that, with a way to clear its cookies (SPEC, "Error pages"). */
    @Test
    fun aSiteThatRedirectsInALoopIsToldSo() {
        TestServer(mapOf("/loop" to "redirect:/loop")).use { server ->
            val tab = newTab("test-redirect-loop")
            onMain { tab.load(server.url("/loop")) }
            await("the error page", 30_000) { tab.loadError != null && !tab.isLoading }
            assertEquals(ErrorPages.Kind.RedirectLoop, onMain { tab.loadError })
        }
    }

    @Test
    fun pageAddressesStayOutOfTheSystemLog() {
        val nonce = System.nanoTime().toString()
        TestServer(mapOf("/jrny-page-$nonce" to "<title>logged?</title><a id='go' href='/jrny-next-$nonce'>next</a>", "/jrny-next-$nonce" to "<title>next</title>")).use { server ->
            val tab = newTab("test-log-addresses")
            onMain { tab.load(server.url("/jrny-page-$nonce")) }
            awaitPage(tab, server.url("/jrny-page-$nonce"), "logged?")
            runInPage(tab, "document.getElementById('go').click()")
            awaitPage(tab, server.url("/jrny-next-$nonce"), "next")
            // A page that fails to load, too.
            val unreachable = "http://127.0.0.1:9/jrny-failed-$nonce"
            onMain { tab.load(unreachable) }
            await("load failed") { !tab.isLoading && tab.url == unreachable }
        }
        Log.i("JrnyTabTest", "jrny-control-$nonce")
        Thread.sleep(500)

        val log = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "brief")).inputStream.bufferedReader().readText()
        assertTrue("the test can read its own log", log.contains("jrny-control-$nonce"))
        // Release builds strip debug and verbose lines, GeckoView's too (proguard-rules.pro), and
        // GeckoView's debug lines do name pages. What release keeps, Info and above, never does.
        val kept = log.lines().filter { it.length > 1 && it[1] == '/' && it[0] in "IWEF" }
        val named = kept.filter { "jrny-page-$nonce" in it || "jrny-next-$nonce" in it || "jrny-failed-$nonce" in it }
        assertEquals(emptyList<String>(), named)
    }

    @Test
    fun aPageThatFailedLoadsOnceItWorksWhenTriedAgain() {
        // The page sends the browser round in circles, so it fails, until the site is mended.
        val pages = java.util.concurrent.ConcurrentHashMap(mapOf("/flaky" to "redirect:/flaky"))
        TestServer(pages).use { server ->
            val tab = newTab("test-try-again")
            val address = server.url("/flaky")
            // The engine gives up after many rounds. The server can see every round before the Tab
            // hears that the page started, on a slow device, so the start comes first, then the end.
            // The start is caught as the Tab records it, however short the load and however late
            // this thread looks.
            val started = java.util.concurrent.atomic.AtomicBoolean(false)
            val watch = Snapshot.registerGlobalWriteObserver { if (tab.isLoading) started.set(true) }
            try {
                onMain { tab.load(address) }
                await("load started") { started.get() }
            } finally {
                watch.dispose()
            }
            await("load failed") { server.requests.size >= 15 && !tab.isLoading && tab.url == address }
            Thread.sleep(500)
            assertEquals("", onMain { tab.title })
            assertFalse(onMain { tab.isLoading })

            pages["/flaky"] = "<title>works now</title>"
            onMain { tab.reload() }
            awaitPage(tab, address, "works now")
        }
    }

    @Test
    fun aDataPageThePersonOpensIsNoErrorPage() {
        val visits = java.util.Collections.synchronizedList(mutableListOf<String>())
        val tab = onMain {
            Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-data-page")), onVisited = { visits += it })
                .also { tabs += it }
        }
        // Written as Okapi's error pages were once written.
        val mine = "data:text/html;charset=utf-8;base64," + java.util.Base64.getEncoder().encodeToString("<title>mine</title>".toByteArray())
        onMain { tab.load(mine) }
        awaitPage(tab, mine, "mine")
        await("a visit") { visits.contains(mine) }
    }

    @Test
    fun desktopSiteFollowsALinkAndAFormToTheSite() {
        TestServer(mapOf("/agent" to "echo-agent", "/agent?q=sent" to "echo-agent")).use { desktop ->
            val site = app.jrny.browser.site.SiteOrigin.of(desktop.url("/"))!!
            val start = "<title>start</title><a id='go' href='${desktop.url("/agent")}'>link</a>" +
                "<form id='form' action='${desktop.url("/agent")}'><input name='q' value='sent'></form>"
            TestServer(mapOf("/start" to start)).use { mobile ->
                val tab = onMain {
                    Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-desktop-follow")), desktopFor = { it == site })
                        .also { tabs += it }
                }
                onMain { tab.load(mobile.url("/start")) }
                awaitPage(tab, mobile.url("/start"), "start")
                assertFalse(onMain { tab.desktopSite })

                // A link the page follows to the site.
                runInPage(tab, "document.getElementById('go').click()")
                await("desktop agent after a link") { !tab.isLoading && tab.title.startsWith("agent: ") }
                assertTrue(onMain { tab.title }, "X11; Linux x86_64" in onMain { tab.title })
                assertTrue(onMain { tab.desktopSite })

                // A form the page sends to the site.
                onMain { tab.load(mobile.url("/start")) }
                awaitPage(tab, mobile.url("/start"), "start")
                assertFalse(onMain { tab.desktopSite })
                runInPage(tab, "document.getElementById('form').submit()")
                await("desktop agent after a form") { !tab.isLoading && tab.url == desktop.url("/agent?q=sent") && tab.title.startsWith("agent: ") }
                assertTrue(onMain { tab.title }, "X11; Linux x86_64" in onMain { tab.title })
            }
        }
    }

    @Test
    fun aSitesCookieReachesTheDiskSoItOutlivesTheApp() {
        val name = "jrny_keep_${System.nanoTime()}"
        TestServer(mapOf("/set" to "set-cookie:$name=1")).use { server ->
            val tab = newTab("test-cookie-disk")
            onMain { tab.load(server.url("/set")) }
            awaitPage(tab, server.url("/set"), "cookie set")
        }
        // Android may end the app at any moment: a sign-in must be on disk soon, not only in memory.
        val engineFiles = java.io.File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "mozilla")
        await("cookie written to disk", timeoutMs = 30_000) {
            engineFiles.walkTopDown().filter { it.isFile && it.name.startsWith("cookies.sqlite") }
                .any { String(it.readBytes(), Charsets.ISO_8859_1).contains(name) }
        }
    }

    @Test
    fun oneQuestionAtATime() {
        val page = "<title>asking</title><script>" +
            "navigator.geolocation.getCurrentPosition(function(){},function(){});" +
            "setTimeout(function(){alert('also');document.title='alert returned'},1000)</script>"
        TestServer(mapOf("/ask" to page), loopback = true).use { server ->
            val tab = onMain {
                Tab(
                    InstrumentationRegistry.getInstrumentation().targetContext,
                    WebProfile.of(ProfileId("test-one-question")),
                    onPermissionAsk = { tab, ask -> tab.showPermissionAsk(ask) },
                ).also { tabs += it }
            }
            onMain { tab.load(server.url("/ask")) }
            await("location asked") { tab.permissionAsk != null }
            // The alert that comes while the site's ask is open is dismissed: the page goes on.
            await("alert dismissed") { tab.title == "alert returned" }
            assertEquals(null, onMain { tab.prompt })
            onMain { tab.permissionAsk?.deny(); tab.closePermissionAsk() }
        }
    }

    @Test
    fun aFileFetchedFromThePageGoesAsThePageWouldAskForIt() {
        TestServer(mapOf("/page" to "<title>page</title>", "/file.txt" to "hello")).use { server ->
            val tab = newTab("test-page-fetch")
            onMain { tab.load(server.url("/page")) }
            awaitPage(tab, server.url("/page"), "page")
            val done = java.util.concurrent.CountDownLatch(1)
            var file: app.jrny.browser.engine.PageFile? = null
            onMain { kotlinx.coroutines.MainScope().launch { file = tab.fetchFromPage(server.url("/file.txt")); done.countDown() } }
            assertTrue("fetched", done.await(20, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals("hello", String(file!!.bytes))
            // Sites that only serve their images to their own pages see the site that asked.
            assertEquals(server.url("/"), server.referrers.last { it.first == "/file.txt" }.second)
        }
    }

    /** Waits until [script], run in [tab]'s page, gives [expected]. */
    private fun awaitInPage(what: String, tab: Tab, script: String, expected: String, timeoutMs: Long = 15_000) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (runInPage(tab, script) != expected) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("Timed out waiting for: $what")
            Thread.sleep(100)
        }
    }

    /**
     * A frame of another site that sends the page elsewhere without a tap, as a frame-buster does.
     * The engine holds the move back and asks (`onRedirectPrompt`): the page stays, a notice names
     * where it would go, "Open" lets it go there, and dismissing it keeps the page.
     */
    @Test
    fun aFrameOfAnotherSiteThatSendsThePageAwayWithoutATapIsHeldUntilThePersonSaysOpen() {
        TestServer(
            mapOf(
                "/shop" to "<title>shop</title><iframe id=f></iframe><script>document.getElementById('f').src='http://pay.localhost:'+location.port+'/bust'</script>",
                "/bust" to "<script>setTimeout(function(){top.location='http://127.0.0.1:'+location.port+'/away'},500)</script>",
                "/away" to "<title>away</title>",
            ),
            loopback = true,
        ).use { server ->
            val tab = newTab("test-frame-bust")
            for (open in listOf(false, true)) {
                onMain { tab.load(server.url("/shop")) }
                awaitPage(tab, server.url("/shop"), "shop")
                await("the move held, open=$open", 10_000) { tab.blockedPopup?.redirect == true }
                val held = onMain { tab.blockedPopup!! }
                assertEquals(server.url("/away"), held.target)
                assertEquals("127.0.0.1", held.site.host)
                assertEquals(server.url("/shop"), onMain { tab.url })
                assertFalse("asked for /away: ${server.requests}", server.requests.any { it.first == "/away" })
                if (open) {
                    onMain { tab.showBlockedPopup() }
                    awaitPage(tab, server.url("/away"), "away")
                } else {
                    onMain { tab.dismissBlockedPopup() }
                    Thread.sleep(2_000)
                    assertEquals(server.url("/shop"), onMain { tab.url })
                    assertFalse(server.requests.any { it.first == "/away" })
                }
            }
        }
    }

    /** Whether any element of the page has an attribute whose name says "okapi". */
    private val NAMES_OKAPI = "[...document.querySelectorAll('*')].some(e => [...e.attributes].some(a => a.name.indexOf('okapi') >= 0))"

    private fun newTab(profileId: String): Tab = onMain {
        Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId(profileId)))
            .also { tabs += it }
    }

    /**
     * Waits for Back or Forward to show [url] again, the page named [name]: as it was, from the
     * back-forward cache (with the title it had), or loaded again ("back_forward").
     */
    private fun awaitHistoryStep(tab: Tab, url: String, name: String) = try {
        await("$name again at $url") { !tab.isLoading && tab.url == url && tab.title.startsWith("$name ") }
    } catch (e: AssertionError) {
        throw AssertionError("${e.message}, but the Tab has " + onMain { "title=${tab.title} loading=${tab.isLoading} url=${tab.url}" })
    }

    private fun awaitPage(tab: Tab, url: String, title: String) = try {
        await("$title at $url") { !tab.isLoading && tab.url == url && tab.title == title }
    } catch (e: AssertionError) {
        throw AssertionError("${e.message}, but the Tab has " + onMain { "title=${tab.title} loading=${tab.isLoading} url=${tab.url}" })
    }

    private fun readOwnLog(): String =
        Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "raw")).inputStream.bufferedReader().readText()
}
