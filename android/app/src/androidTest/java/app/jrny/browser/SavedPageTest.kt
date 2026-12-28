package app.jrny.browser

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.library.SavedPage
import app.jrny.browser.library.SavedPages
import app.jrny.browser.tab.ReaderLook
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.Tab
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * "Save page" (SPEC, "Saved pages"): the page as it was shown, its style and pictures written in,
 * on the reading list, shown when the page can't load, in a copy that runs and loads nothing.
 */
@RunWith(AndroidJUnit4::class)
class SavedPageTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private val servers = mutableListOf<TestServer>()

    @After
    fun closeServers() = servers.forEach(TestServer::close)

    private fun serve(pages: Map<String, String>) = TestServer(pages).also { servers += it }

    private fun browser(): BrowserState {
        var browser: BrowserState? = null
        compose.activityRule.scenario.onActivity { browser = it.browser }
        return browser!!
    }

    private fun selected(): SavedTab {
        compose.waitUntil(10_000) { browser().active.value != null }
        return browser().active.value!!.tabs.single { it.selected }
    }

    private fun shownTab(): Tab {
        val saved = selected()
        var tab: Tab? = null
        compose.runOnUiThread { tab = browser().tabFor(saved) }
        return tab!!
    }

    private fun load(tab: Tab, url: String, title: String) {
        compose.runOnUiThread { tab.load(url) }
        compose.waitUntil(15_000) { !tab.isLoading && tab.url == url && tab.title == title }
        // A Tab that showed a saved copy goes by its title already: the page itself must be there.
        val deadline = System.currentTimeMillis() + 15_000
        while (TestPages.runInPage(tab, "location.href + ' ' + document.readyState")?.contains("$url complete") != true) {
            assertTrue("$url didn't load", System.currentTimeMillis() < deadline)
            Thread.sleep(200)
        }
        compose.waitUntil(15_000) { !tab.isLoading }
    }

    /** Saves the shown page, and says whether it was kept. */
    /** Saves the shown page. The reading list hears of a new row a moment after [save] returns. */
    private fun save(): Boolean {
        var kept: Boolean? = null
        val tab = selected()
        compose.runOnUiThread { browser().savePage(tab) { kept = it } }
        compose.waitUntil(20_000) { kept != null }
        return kept!!
    }

    private val svg = "type:image/svg+xml:<svg xmlns='http://www.w3.org/2000/svg' width='10' height='10'><rect width='10' height='10' fill='red'/></svg>"

    private fun timetable() = serve(
        mapOf(
            "/page" to "<!DOCTYPE html><html lang=en><head><title>timetable</title><link rel=stylesheet href=/style.css>" +
                "<meta http-equiv=refresh content='600;url=/elsewhere'></head><body><table><tr><td>8:15 Central</td></tr></table>" +
                "<img src=/pic.svg alt=map><iframe src=/frame></iframe><script>document.body.dataset.ran = 'yes'</script>" +
                "<a href=/next ping=/ping target=_blank>next</a><input type=password value=secret>" +
                "<div style='background:url(/bg.svg)'>x</div><input type=tel id=card><input type=hidden id=token value=csrf-token>" +
                "<textarea id=note></textarea><button type=submit value=Send>Send</button><div contenteditable id=message><p>Hi</p></div>" +
                // A script keeps the fields' attributes in step with what was typed, as React does,
                // and adds a rule whose text would close its style element.
                "<script>card.setAttribute('value', '4111 1111 1111 1111'); note.textContent = 'a private note';" +
                "message.firstChild.textContent = 'an unsent message';" +
                // Markup written as the text of a raw-text element, which the copy would read as markup.
                "document.body.append(Object.assign(document.createElement('xmp'), { textContent: '</xmp><a href=\"intent://x#Intent;scheme=app;end\">Read more</a>' }));" +
                "document.head.append(Object.assign(document.createElement('style'), " +
                "{ textContent: '.x::after { content: \"</style><meta http-equiv=refresh content=0;url=/escaped>\" }' }))</script></body></html>",
            "/style.css" to "type:text/css:td { color: rgb(1, 2, 3) }",
            "/pic.svg" to svg,
            "/bg.svg" to svg,
            "/frame" to "<title>frame</title>",
        ),
    )

    @Test
    fun aSavedPageKeepsItsStyleAndPicturesAndShowsWhenThePageCantLoad() {
        val server = timetable()
        val url = server.url("/page")
        val tab = shownTab()
        load(tab, url, "timetable")
        assertTrue(save())
        val item = browser().readingList.value.single { it.url == url }
        compose.waitUntil(5_000) { browser().readingList.value.singleOrNull { it.url == url }?.savedPage == true }
        assertEquals("timetable", item.title)

        val page = runBlocking { browser().savedPage(selected().profileId, url) }!!
        val html = page.html("note")
        assertTrue(html.contains("8:15 Central"))
        assertTrue("the style is written in", html.contains("rgb(1, 2, 3)"))
        assertTrue("the pictures are written in", html.contains("src=\"data:image/svg+xml"))
        assertTrue(html.contains("url(&quot;data:image/svg+xml") || html.contains("url(\"data:image/svg+xml"))
        assertTrue("a link keeps its full address", html.contains(server.url("/next")))
        assertTrue("the rule stays, escaped", html.contains("<\\/style><meta"))
        assertTrue("a button keeps its words", html.contains("value=\"Send\""))
        for (gone in listOf("<script", "<iframe", "/frame", "</style><meta", "600;url", "ping", "target=", "secret", "4111", "a private note", "an unsent message", "intent:", "Read more", "csrf-token", "/style.css", "/pic.svg\"")) {
            assertFalse("$gone is left out", html.contains(gone))
        }

        // The site is gone now, as for a device that is offline: the saved page shows over the error.
        servers.forEach(TestServer::close)
        compose.runOnUiThread { tab.reload() }
        compose.waitUntil(20_000) { tab.reader != null }
        assertEquals(url, tab.reader!!.address)
        assertNull(tab.reader!!.article)
        // The Tab goes by the saved page's title, and its card shows a picture of it.
        compose.waitUntil(5_000) { tab.title == "timetable" }
        var pictured = false
        compose.waitUntil(10_000) {
            compose.runOnUiThread { app.jrny.browser.ui.capturePreview(tab, selected(), keep = { _, _, _ -> pictured = true }) }
            Thread.sleep(500)
            pictured
        }
        compose.runOnUiThread { tab.closeReader() }
        compose.runOnUiThread { browser().deleteReading(browser().readingList.value.single { it.url == url }) }
    }

    @Test
    fun theCopyRunsNothingAndLoadsNothingEvenWhenItsMarkupTries() {
        val watch = serve(mapOf("/gone" to "<title>gone</title>"))
        val tab = shownTab()
        // A page that can't load, as the copy shows over.
        val gone = serve(mapOf()).let { it.url("/page").also { _ -> it.close() } }
        compose.runOnUiThread { tab.load(gone) }
        compose.waitUntil(15_000) { !tab.isLoading && tab.loadError != null }
        val hostile = watch.url("/hostile")
        val page = SavedPage(
            title = "hostile",
            head = "<link rel=stylesheet href='$hostile-css'><meta http-equiv=refresh content='0;url=$hostile-refresh'>" +
                "<style>@import url($hostile-import); body { background: url($hostile-background) }</style><base href='$hostile-base/'>",
            content = "<img src='$hostile-img'><script>fetch('$hostile-script')</script><img src=x onerror=\"fetch('$hostile-onerror')\">" +
                "<iframe src='$hostile-frame'></iframe><video src='$hostile-video' autoplay></video><link rel=prefetch href='$hostile-prefetch'>" +
                "<svg><image href='$hostile-svg'/></svg><object data='$hostile-object'></object><img src=relative-hostile>",
        )
        compose.runOnUiThread { tab.showSavedPage(gone, page, ReaderLook("#ffffff", "#000000", "#444444", "#0000ff"), "note") }
        compose.waitUntil(10_000) { tab.reader != null }
        Thread.sleep(4_000)
        assertEquals(listOf<String>(), watch.requests.map { it.first }.filter { "hostile" in it })
        compose.runOnUiThread { tab.closeReader() }
    }

    @Test
    fun theLargestPageKeptStillShows() {
        // A picture written in that takes the copy to just under its limit, which the engine
        // gets as a data: address a third longer still.
        val picture = "data:image/svg+xml;base64," + java.util.Base64.getEncoder().encodeToString(
            ("<svg xmlns='http://www.w3.org/2000/svg' width='10' height='10'><!--" + "x".repeat(SavedPages.MAX_CHARS * 3 / 4 - 200_000) + "--></svg>").toByteArray(),
        )
        val page = SavedPage(head = "<title>large copy</title>", content = "<img src='$picture'><p>end</p>")
        assertTrue(page.html("note").length in (SavedPages.MAX_CHARS - 400_000)..SavedPages.MAX_CHARS)
        var title: String? = null
        val context = compose.activity
        lateinit var view: app.jrny.browser.tab.ReaderView
        compose.runOnUiThread {
            view = app.jrny.browser.tab.ReaderView.openSaved(
                app.jrny.browser.engine.Engine.runtime(context),
                app.jrny.browser.profile.WebProfile.of(selected().profileId),
                "https://example.com/",
                page,
                ReaderLook("#ffffff", "#000000", "#444444", "#0000ff"),
                "note",
            ) {}
            view.session.contentDelegate = object : org.mozilla.geckoview.GeckoSession.ContentDelegate {
                override fun onTitleChange(session: org.mozilla.geckoview.GeckoSession, shown: String?) {
                    title = shown
                }
            }
        }
        try {
            compose.waitUntil(30_000) { title == "large copy" }
        } finally {
            compose.runOnUiThread { view.close() }
        }
    }

    @Test
    fun aPrivateTabSavesNothing() {
        val server = timetable()
        compose.waitUntil(10_000) { browser().active.value != null }
        compose.runOnUiThread { browser().openPrivateTab(browser().active.value!!.profile) }
        compose.waitUntil(10_000) { selected().isPrivate }
        val private = selected()
        load(shownTab(), server.url("/page"), "timetable")
        assertFalse(save())
        assertTrue(browser().readingList.value.none { it.url == server.url("/page") })
        compose.runOnUiThread { browser().closeTab(private.id) }
    }

    @Test
    fun clearBrowsingDataAndTakingThePageOffTheListDeleteItsSavedPage() {
        val server = timetable()
        val url = server.url("/page")
        load(shownTab(), url, "timetable")
        assertTrue(save())
        compose.waitUntil(5_000) { browser().readingList.value.singleOrNull { it.url == url }?.savedPage == true }
        val profile = browser().active.value!!.profile
        val id = browser().readingList.value.single { it.url == url }.id
        val file = java.io.File(compose.activity.noBackupFilesDir, "saved-pages/$id.json")
        assertTrue(file.isFile)

        // Clear browsing data keeps the reading list, without the pages saved on it.
        compose.runOnUiThread { browser().clearBrowsingData(profile, setOf(BrowsingData.SavedPages)) }
        compose.waitUntil(5_000) { !browser().readingList.value.single { it.url == url }.savedPage }
        assertFalse(file.exists())
        assertNull(runBlocking { browser().savedPage(profile.id, url) })

        // Saved again, then taken off the list: the page goes with it.
        assertTrue(save())
        compose.waitUntil(5_000) { browser().readingList.value.singleOrNull { it.url == url }?.savedPage == true }
        compose.runOnUiThread { browser().deleteReading(browser().readingList.value.single { it.url == url }) }
        compose.waitUntil(5_000) { browser().readingList.value.none { it.url == url } }
        compose.waitUntil(5_000) { !file.exists() }
    }
}
