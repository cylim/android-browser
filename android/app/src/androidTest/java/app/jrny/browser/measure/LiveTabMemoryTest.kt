package app.jrny.browser.measure

import android.app.Instrumentation
import android.content.Context
import android.os.Bundle
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.BrowserServices
import app.jrny.browser.BrowserState
import app.jrny.browser.FakeDownloader
import app.jrny.browser.Repositories
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.data.JrnyDatabase
import app.jrny.browser.icons.SiteIconStore
import app.jrny.browser.rules.LinkWrapperRepository
import app.jrny.browser.settings.SearchSuggestions
import app.jrny.browser.settings.SettingsRepository
import app.jrny.browser.tab.PrivateTabs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Measures the memory the app's processes take with 1 to 5 live Tabs, each showing a Wikipedia
 * article, for the live-Tab limit (SPEC, "Tabs"; issue #45). It runs only when asked, as it needs
 * the internet and takes a few minutes:
 *
 *     adb shell am instrument -w -e measureMemory true \
 *         -e class app.jrny.browser.measure.LiveTabMemoryTest \
 *         app.jrny.browser.test/androidx.test.runner.AndroidJUnitRunner
 *
 * It prints a line per count: the PSS and RSS of every app.jrny.browser process together, from
 * `dumpsys meminfo`, in MB. Pages here aren't drawn, so the shown Tab's drawing surface is missing.
 */
@RunWith(AndroidJUnit4::class)
class LiveTabMemoryTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun measure() {
        assumeTrue("Runs only with -e measureMemory true", InstrumentationRegistry.getArguments().getString("measureMemory") == "true")
        val database = JrnyDatabase.inMemory(context)
        val repositories = Repositories(database)
        val prefs = context.getSharedPreferences("measure-${System.nanoTime()}", Context.MODE_PRIVATE)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        /** What the services do for as long as they live: it ends before the database closes. */
        val servicesScope = kotlinx.coroutines.MainScope()
        val services = BrowserServices(
            context, repositories, FakeDownloader(), PrivateTabs(), SettingsRepository(prefs), LinkWrapperRepository(prefs),
            SearchSuggestions { _, _ -> emptyList() }, SiteIconStore(File(context.cacheDir, "measure-icons")), liveTabLimit = PAGES.size,
            scope = servicesScope,
        )
        runBlocking { repositories.profiles.ensureFirstProfile("Personal") }
        val browser = onMain { BrowserState(context, services, scope) }
        val lines = mutableListOf("live Tabs, PSS MB, RSS MB, page processes (all app.jrny.browser processes)", "0, ${memory()}")
        try {
            await("active Profile") { browser.active.value != null }
            val profile = onMain { browser.active.value!!.profile }
            PAGES.forEachIndexed { index, page ->
                if (index > 0) onMain { browser.openTab(profile) }
                await("Tab ${index + 1} selected") { browser.active.value!!.tabs.size == index + 1 && browser.active.value!!.selected == browser.active.value!!.tabs.last() }
                val tab = onMain { browser.tabFor(browser.active.value!!.selected).also { browser.shown(browser.active.value!!.selected.id) } }
                onMain { tab.load(page) }
                await("$page loaded", 60_000) { !tab.isLoading && "Wikipedia" in tab.title }
                Thread.sleep(SETTLE_MS)
                lines += "${onMain { browser.liveTabCount }}, ${memory()}"
            }
        } finally {
            onMain { browser.destroy() }
            runBlocking { listOf(scope, servicesScope).forEach { it.coroutineContext.job.cancelAndJoin() } }
            database.close()
        }
        instrumentation.sendStatus(0, Bundle().apply { putString(Instrumentation.REPORT_KEY_STREAMRESULT, lines.joinToString("\n", prefix = "\n", postfix = "\n")) })
    }

    /**
     * PSS and RSS of every app.jrny.browser process, in MB, as `dumpsys meminfo` lists them, and
     * how many of them are the engine's page processes.
     */
    private fun memory(): String {
        val dump = shell("dumpsys meminfo")
        fun ours(section: String) = dump.substringAfter(section, "").substringBefore("\n\n").lines()
            .filter { Regex("""app\.jrny\.browser(:|\s|$)""").containsMatchIn(it) }
        fun total(section: String): Long =
            ours(section).sumOf { line -> Regex("""([\d,]+)K:""").find(line)?.groupValues?.get(1)?.replace(",", "")?.toLong() ?: 0L }
        val pages = ours("Total PSS by process:").count { "sandboxed_tab" in it }
        return "${total("Total PSS by process:") / 1024}, ${total("Total RSS by process:") / 1024}, $pages"
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).bufferedReader().readText()

    private companion object {
        val PAGES = listOf("Okapi", "Giraffe", "Zebra", "Mozilla", "Android_(operating_system)").map { "https://en.wikipedia.org/wiki/$it" }
        const val SETTLE_MS = 8_000L
    }
}
