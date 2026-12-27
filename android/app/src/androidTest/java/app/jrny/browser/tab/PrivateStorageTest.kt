package app.jrny.browser.tab

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * What a Private Tab's pages store (SPEC, "Private Tabs"). Only site databases (IndexedDB) reach
 * the disk: encrypted, under names that don't say the site, and deleted once no Private Tab is
 * open.
 */
@RunWith(AndroidJUnit4::class)
class PrivateStorageTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val engineFiles = File(context.filesDir, "mozilla")

    @Test
    fun aPrivateTabsSiteDataIsEncryptedOnDiskAndGoesWithTheLastPrivateTab() {
        val marker = "jrny-private-${System.nanoTime()}"
        val page = "<title>working</title><script>" +
            "localStorage.setItem('k','$marker');" +
            "var r=indexedDB.open('$marker',1);" +
            "r.onupgradeneeded=function(){r.result.createObjectStore('s')};" +
            "r.onsuccess=function(){var t=r.result.transaction('s','readwrite');t.objectStore('s').put('$marker','k');" +
            "t.oncomplete=function(){document.title='stored'}};" +
            "r.onerror=function(){document.title='error '+r.error}</script>"
        TestServer(mapOf("/store" to page)).use { server ->
            val started = System.currentTimeMillis()
            val tab = onMain { Tab(context, WebProfile.privateOf(ProfileId("test-private-storage"), 1)) }
            var destroyed = false
            try {
                onMain { tab.load(server.url("/store")) }
                await("page stored its data") { tab.title == "stored" || tab.title.startsWith("error") }
                assertEquals("stored", onMain { tab.title })
                // Give the engine time to write anything it would write.
                Thread.sleep(3_000)
                val written = engineFiles.walkTopDown().filter { it.isFile && it.lastModified() >= started - 1_000 }.toList()

                // Nothing the page stored can be read from the disk, and no file names the site.
                val readable = written.filter { String(it.readBytes(), Charsets.ISO_8859_1).contains(marker) }
                assertEquals("readable on disk", emptyList<File>(), readable)
                val host = server.url("/").substringAfter("://").substringBefore(':')
                assertEquals("named after the site", emptyList<File>(), written.filter { it.path.contains(host) })
                val private = written.filter { it.path.contains("/storage/private/") }
                assertTrue("its database is in the engine's private storage", private.isNotEmpty())

                // Closing the last Private Tab deletes it.
                onMain { tab.destroy() }
                destroyed = true
                await("private storage deleted", timeoutMs = 20_000) { private.none(File::exists) }
            } finally {
                if (!destroyed) onMain { tab.destroy() }
            }
        }
    }

    /**
     * An ended private store's cookies go from the engine's memory, even while another Profile's
     * Private Tab keeps the engine's private cookie store open. GeckoView's own clearing of a
     * store reaches only the cookies on disk, so without Okapi's second pass this count stays at
     * one. No page can reach that store again, so the test reads it through the engine.
     */
    @Test
    fun anEndedPrivateStoresCookiesGoFromMemoryWhileAnotherPrivateTabStaysOpen() {
        TestServer(mapOf("/cookie" to "<title>set</title><script>document.cookie='k=v; max-age=3600'; document.title='set'</script>")).use { server ->
            val ended = WebProfile.privateOf(ProfileId("test-private-cookies"), 1)
            val other = onMain { Tab(context, WebProfile.privateOf(ProfileId("test-private-cookies-other"), 1)) }
            val tab = onMain { Tab(context, ended) }
            var closed = false
            try {
                onMain { other.load(server.url("/cookie")) }
                onMain { tab.load(server.url("/cookie")) }
                await("both set their cookie") { tab.title == "set" && other.title == "set" }
                assertEquals(1, count(ended))
                onMain { tab.destroy() }
                closed = true
                val finished = java.util.concurrent.atomic.AtomicReference<Boolean>()
                onMain { ended.clear(context) { finished.set(it) } }
                await("cleared", timeoutMs = 20_000) { finished.get() != null }
                assertEquals("the engine answered that the wipe finished", true, finished.get())
                assertEquals("cookies left in memory", 0, count(ended))
                // The other Profile's Private Tab keeps its own.
                assertEquals(1, count(other.profile))
            } finally {
                onMain { other.destroy() }
                if (!closed) onMain { tab.destroy() }
            }
        }
    }

    /**
     * An ended private store's network cache goes from the engine's memory too, by the same wipe,
     * while another Profile's Private Tab stays open. The cache is kept in memory for a private
     * store, and no page can reach it again, so the test counts its entries through the engine.
     */
    @Test
    fun anEndedPrivateStoresCacheGoesFromMemoryWhileAnotherPrivateTabStaysOpen() {
        val pages = mapOf(
            "/cached" to "<title>cached</title><img src='/picture' onload=\"document.title='shown'\">",
            "/picture" to "",
            "/other" to "<title>other</title>",
        )
        TestServer(pages).use { server ->
            val ended = WebProfile.privateOf(ProfileId("test-private-cache"), 1)
            val other = onMain { Tab(context, WebProfile.privateOf(ProfileId("test-private-cache-other"), 1)) }
            val tab = onMain { Tab(context, ended) }
            var closed = false
            try {
                onMain { other.load(server.url("/other")) }
                onMain { tab.load(server.url("/cached")) }
                await("both pages loaded") { !tab.isLoading && tab.title.isNotEmpty() && other.title == "other" }
                assertTrue("the store's pages are in the cache", cacheEntries(other, ended).isNotEmpty())
                onMain { tab.destroy() }
                closed = true
                val finished = java.util.concurrent.atomic.AtomicReference<Boolean>()
                onMain { ended.clear(context) { finished.set(it) } }
                await("cleared", timeoutMs = 20_000) { finished.get() != null }
                assertEquals("the engine answered that the wipe finished", true, finished.get())
                assertEquals("cache entries left in memory", emptyList<String>(), cacheEntries(other, ended))
                // The other Profile's Private Tab keeps its own.
                assertTrue(cacheEntries(other, other.profile).isNotEmpty())
            } finally {
                onMain { other.destroy() }
                if (!closed) onMain { tab.destroy() }
            }
        }
    }

    /** The entries the network cache holds for [store], read through the debug extension in [page]. */
    private fun cacheEntries(page: Tab, store: WebProfile): List<String> {
        val contextId = app.jrny.browser.engine.InsecureSites.engineContextId(store.name)
        val found = org.json.JSONArray(app.jrny.browser.TestPages.runInPage(page, "browser.runtime.sendMessage({ type: 'test-cache', contextId: '$contextId', private: ${store.isPrivate} })")!!)
        return List(found.length()) { found.getString(it) }
    }

    private fun count(profile: WebProfile): Int? {
        val found = java.util.concurrent.atomic.AtomicReference<Int?>()
        val answered = java.util.concurrent.CountDownLatch(1)
        onMain { app.jrny.browser.engine.InsecureSites.cookieCount(profile) { found.set(it); answered.countDown() } }
        assertTrue("the engine answered", answered.await(10, java.util.concurrent.TimeUnit.SECONDS))
        return found.get()
    }
}
