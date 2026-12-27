package app.jrny.browser.engine

import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestPages.runInPage
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.Tab
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.GeckoRuntimeSettings

/**
 * Each site of each Profile, and of each Private Tab store, gets page processes of its own, and
 * each page process runs as an isolated Android process, apart from the app's files (SPEC,
 * "Profiles"; ADR 0019). The debug build's own extension tells which process shows a page
 * (`src/debug/assets/okapi/test-engine`).
 */
@RunWith(AndroidJUnit4::class)
class ProcessIsolationTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val tabs = mutableListOf<Tab>()

    @After
    fun destroyTabs() {
        onMain { tabs.forEach(Tab::destroy) }
    }

    private class Shown(val pid: Int, val remoteType: String)

    private fun show(profile: WebProfile, url: String): Shown {
        val tab = onMain { Tab(context, profile).also { tabs += it } }
        onMain { tab.load(url) }
        await("$url loaded", 30_000) { !tab.isLoading && tab.title == "page" }
        val answer = JSONObject(runInPage(tab, "browser.runtime.sendMessage({ type: 'test-process' })")!!)
        return Shown(answer.getInt("pid"), answer.getString("remoteType"))
    }

    @Test
    fun theEngineRunsWithSiteIsolationForEverySiteAndIsolatedPageProcesses() {
        val settings = onMain { Engine.runtime(context).settings }
        assertEquals(true, settings.fissionEnabled)
        assertEquals(GeckoRuntimeSettings.STRATEGY_ISOLATE_EVERYTHING, settings.webContentIsolationStrategy)
        assertTrue("page processes start from the app's zygote, as isolated processes", settings.appZygoteProcessEnabled)
    }

    @Test
    fun pagesOfTwoProfilesOrOfPrivateTabsNeverShareAProcessAndNeitherDoTwoSites() {
        val html = "<title>page</title><p>page</p>"
        TestServer(mapOf("/" to html)).use { first ->
            TestServer(mapOf("/" to html), loopback = true).use { second ->
                val a = WebProfile.of(ProfileId("isolation-a"))
                val b = WebProfile.of(ProfileId("isolation-b"))
                val shown = listOf(
                    "A, first site" to show(a, first.url("/")),
                    "B, first site" to show(b, first.url("/")),
                    "A, second site" to show(a, second.url("/")),
                    // A third site: without site isolation the engine keeps a Profile's pages in 2 processes.
                    "A, third site" to show(a, second.url("/").replace("127.0.0.1", "localhost")),
                    "B, second site" to show(b, second.url("/")),
                    "A's Private Tabs, first site" to show(WebProfile.privateOf(ProfileId("isolation-a"), 1), first.url("/")),
                    "B's Private Tabs, first site" to show(WebProfile.privateOf(ProfileId("isolation-b"), 1), first.url("/")),
                    "A's next Private Tabs, first site" to show(WebProfile.privateOf(ProfileId("isolation-a"), 2), first.url("/")),
                )
                val byPid = shown.groupBy({ it.second.pid }, { it.first })
                assertEquals("pages that share a process: ${byPid.values.filter { it.size > 1 }}", shown.size, byPid.size)
                // The engine names each process by the one site and store it may show.
                for ((name, page) in shown) assertTrue("$name: ${page.remoteType}", page.remoteType.startsWith("webIsolated="))

                // A second page of the same site in the same Profile goes to that site's process.
                assertEquals(shown[0].second.pid, show(a, first.url("/")).pid)

                // A page process runs as an isolated process: an Android user of its own, without
                // the app's files or permissions.
                val users = processUsers()
                for ((name, page) in shown) {
                    val uid = users.getValue(page.pid)
                    assertNotEquals("$name runs as the app", Process.myUid(), uid)
                    assertTrue("$name runs as uid $uid, not an isolated one", uid % PER_USER_RANGE in ISOLATED_UIDS)
                }
            }
        }
    }

    private companion object {
        /** Android's uids for each device user, and the ones it gives isolated processes (Process.FIRST_APP_ZYGOTE_ISOLATED_UID to LAST_ISOLATED_UID). */
        const val PER_USER_RANGE = 100_000
        val ISOLATED_UIDS = 90_000..99_999
    }

    /** Each running process's real uid, read from /proc by the shell, which may read them all. */
    private fun processUsers(): Map<Int, Int> =
        ParcelFileDescriptor.AutoCloseInputStream(
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("ps -A -o PID,UID"),
        ).bufferedReader().readLines().drop(1).mapNotNull { line ->
            val (pid, uid) = line.trim().split(Regex("\\s+")).takeIf { it.size >= 2 } ?: return@mapNotNull null
            (pid.toIntOrNull() ?: return@mapNotNull null) to (uid.toIntOrNull() ?: return@mapNotNull null)
        }.toMap()
}
