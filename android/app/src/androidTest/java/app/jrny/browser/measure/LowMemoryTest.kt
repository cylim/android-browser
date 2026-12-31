package app.jrny.browser.measure

import android.app.ActivityManager
import android.app.Instrumentation
import android.content.Context
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.BrowserServices
import app.jrny.browser.BrowserState
import app.jrny.browser.FakeDownloader
import app.jrny.browser.LiveTabLimit
import app.jrny.browser.Repositories
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestPages.runInPage
import app.jrny.browser.TestServer
import app.jrny.browser.data.JrnyDatabase
import app.jrny.browser.engine.Engine
import app.jrny.browser.icons.SiteIconStore
import app.jrny.browser.rules.LinkWrapperRepository
import app.jrny.browser.settings.SearchSuggestions
import app.jrny.browser.settings.SettingsRepository
import app.jrny.browser.tab.PrivateTabs
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.TabId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * What happens when memory runs short with the live-Tab limit reached (SPEC, "Tabs"; issue #45;
 * docs/research/live-tab-memory.md). It runs only when asked, on a device or emulator of the
 * size to look at:
 *
 *     adb shell am instrument -w -e measureMemory true \
 *         -e class app.jrny.browser.measure.LowMemoryTest \
 *         app.jrny.browser.test/androidx.test.runner.AndroidJUnitRunner
 *
 * It opens as many Tabs as the device's limit allows, each with a page that keeps about
 * [HEAVY_MB] MB of script data and a large drawn canvas, on three sites in turn, so each has a
 * page process of its own. Then one more Tab opens a page that takes 16 MB more every quarter
 * second, as a runaway web app does, in a Private Tab, while Android's memory killer acts. It prints the memory
 * of every app.jrny.browser process at each step, the time each page took to load, which page
 * processes ended, and whether each Tab came back when shown again. The test process is the
 * app's own, so Android keeps it as a foreground app the whole time.
 */
@RunWith(AndroidJUnit4::class)
class LowMemoryTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val lines = mutableListOf<String>()

    @Test
    fun measure() {
        assumeTrue("Runs only with -e measureMemory true", InstrumentationRegistry.getArguments().getString("measureMemory") == "true")
        val activities = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo().also(activities::getMemoryInfo)
        val limit = LiveTabLimit.forDevice(context)
        val runtime = onMain { Engine.runtime(context) }
        lines += "Android ${android.os.Build.VERSION.SDK_INT}, MemTotal ${info.totalMem / 1_048_576} MB, low-RAM ${activities.isLowRamDevice}, limit $limit, threshold ${info.threshold / 1_048_576} MB"
        lines += onMain {
            "fission ${runtime.settings.fissionEnabled}, strategy ${runtime.settings.webContentIsolationStrategy}, " +
                "isolated ${runtime.settings.isolatedProcessEnabled}, zygote ${runtime.settings.appZygoteProcessEnabled}"
        }
        val database = JrnyDatabase.inMemory(context)
        val repositories = Repositories(database)
        val prefs = context.getSharedPreferences("measure-${System.nanoTime()}", Context.MODE_PRIVATE)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        /** What the services do for as long as they live: it ends before the database closes. */
        val servicesScope = kotlinx.coroutines.MainScope()
        val services = BrowserServices(
            context, repositories, FakeDownloader(), PrivateTabs(), SettingsRepository(prefs), LinkWrapperRepository(prefs),
            SearchSuggestions { _, _ -> emptyList() }, SiteIconStore(File(context.cacheDir, "measure-icons")), liveTabLimit = limit,
            scope = servicesScope,
        )
        runBlocking { repositories.profiles.ensureFirstProfile("Personal") }
        val browser = onMain { BrowserState(context, services, scope) }
        val pages = mapOf("/heavy" to HEAVY, "/grow" to GROW)
        TestServer(pages).use { network ->
            TestServer(pages, loopback = true).use { loopback ->
                val sites = listOf(network.url("/heavy"), loopback.url("/heavy"), loopback.url("/heavy").replace("127.0.0.1", "localhost"))
                try {
                    lines += "start: ${memory()}"
                    await("active Profile") { browser.active.value != null }
                    val profile = onMain { browser.active.value!!.profile }
                    val opened = mutableListOf<Pair<TabId, Int>>()
                    repeat(limit) { index ->
                        val tab = open(browser, profile, first = index == 0)
                        val started = SystemClock.elapsedRealtime()
                        onMain { tab.load(sites[index % sites.size]) }
                        await("heavy page ${index + 1}", 90_000) { !tab.isLoading && tab.title.startsWith("heavy") }
                        val loaded = SystemClock.elapsedRealtime() - started
                        val pid = pidOf(tab)
                        opened += onMain { browser.active.value!!.selected.id } to pid
                        Thread.sleep(SETTLE_MS)
                        lines += "Tab ${index + 1} loaded in $loaded ms, pid $pid, live ${onMain { browser.liveTabCount }}: ${memory()}"
                    }
                    // A Private Tab, so its page has a process of its own on the first site.
                    val grower = open(browser, profile, first = false, private = true)
                    onMain { grower.load(network.url("/grow")) }
                    await("growing page", 90_000) { !grower.isLoading && grower.title.startsWith("grow") }
                    val growerPid = pidOf(grower)
                    lines += "growing page in pid $growerPid"
                    val end = SystemClock.elapsedRealtime() + GROW_MS
                    var lastAlive = alive()
                    lines += "page processes: ${lastAlive.joinToString()}"
                    var step = 0
                    while (SystemClock.elapsedRealtime() < end) {
                        Thread.sleep(1_000)
                        val now = alive()
                        val ended = lastAlive - now
                        if (ended.isNotEmpty()) {
                            lines += "ended at ${onMain { grower.title }}: ${ended.joinToString()} (grower ${growerPid in ended}), live ${onMain { browser.liveTabCount }}, available ${available()} MB"
                        }
                        lastAlive = now
                        if (++step % 10 == 0) lines += "  ${onMain { grower.title }}, available ${available()} MB, page processes ${now.size}"
                        if (growerPid !in now || onMain { grower.title }.contains("done")) break
                    }
                    Thread.sleep(SETTLE_MS)
                    lines += "after growing (${onMain { grower.title }}), grower crashed ${onMain { grower.crashed }}, live ${onMain { browser.liveTabCount }}: ${memory()}"
                    val left = alive()
                    lines += "page processes left: ${left.joinToString()}"
                    // Each Tab shown again: does its page come back, in which process, and how fast?
                    for ((index, entry) in opened.withIndex()) {
                        val (id, pid) = entry
                        val wasLive = onMain { browser.isLive(id) }
                        val started = SystemClock.elapsedRealtime()
                        val tab = onMain {
                            val saved = browser.active.value!!.tabs.first { it.id == id }
                            browser.selectTab(profile, id)
                            browser.tabFor(saved).also { browser.shown(id) }
                        }
                        val reloading = runCatching { await("Tab ${index + 1} loading", 3_000) { tab.isLoading } }.isSuccess
                        val back = runCatching {
                            await("Tab ${index + 1} back", 90_000) { !tab.isLoading && tab.title.startsWith("heavy") }
                        }.isSuccess
                        val now = pidOf(tab)
                        lines += "Tab ${index + 1}: was live $wasLive, its process ${if (pid in left) "alive" else "gone"}, " +
                            "reloaded $reloading, back $back in ${SystemClock.elapsedRealtime() - started} ms, pid $now, crashed ${onMain { tab.crashed }}"
                    }
                    lines += "end: ${memory()}"
                } finally {
                    instrumentation.sendStatus(0, Bundle().apply { putString(Instrumentation.REPORT_KEY_STREAMRESULT, lines.joinToString("\n", prefix = "\n", postfix = "\n")) })
                    onMain { browser.destroy() }
                    runBlocking { listOf(scope, servicesScope).forEach { it.coroutineContext.job.cancelAndJoin() } }
                    database.close()
                }
            }
        }
    }

    private fun open(browser: BrowserState, profile: app.jrny.browser.profile.Profile, first: Boolean, private: Boolean = false): Tab {
        val before = onMain { browser.active.value!!.tabs.size }
        if (private) onMain { browser.openPrivateTab(profile) } else if (!first) onMain { browser.openTab(profile) }
        val count = if (first) 1 else before + 1
        await("Tab $count selected") { browser.active.value!!.tabs.size == count && browser.active.value!!.selected == browser.active.value!!.tabs.last() }
        return onMain { browser.tabFor(browser.active.value!!.selected).also { browser.shown(browser.active.value!!.selected.id) } }
    }

    private fun pidOf(tab: Tab): Int = runCatching {
        JSONObject(runInPage(tab, "browser.runtime.sendMessage({ type: 'test-process' })")!!).optInt("pid", -1)
    }.getOrDefault(-1)

    /** The pids of the engine's page processes that run now. */
    private fun alive(): Set<Int> = shell("ps -A -o PID,NAME").lines()
        .filter { "app.jrny.browser:" in it && "Tab" in it || "sandboxed_tab" in it }
        .mapNotNull { it.trim().split(Regex("\\s+")).firstOrNull()?.toIntOrNull() }.toSet()

    /** Every app.jrny.browser process's PSS in MB, as `dumpsys meminfo` lists them, and their total. */
    private fun memory(): String {
        val dump = shell("dumpsys meminfo")
        val ours = dump.substringAfter("Total PSS by process:", "").substringBefore("\n\n").lines()
            .filter { Regex("""app\.jrny\.browser""").containsMatchIn(it) }
        val each = ours.mapNotNull { line ->
            val kb = Regex("""([\d,]+)K:""").find(line)?.groupValues?.get(1)?.replace(",", "")?.toLong() ?: return@mapNotNull null
            val name = line.substringAfter("K: ").substringBefore(" (pid").replace("app.jrny.browser", "").replace("_disable_art_image_", "").substringBefore(":org.")
            val pid = Regex("""pid (\d+)""").find(line)?.groupValues?.get(1)
            "${name.ifEmpty { "main" }}/$pid ${kb / 1024}"
        }
        val total = ours.sumOf { Regex("""([\d,]+)K:""").find(it)?.groupValues?.get(1)?.replace(",", "")?.toLong() ?: 0L } / 1024
        return "total $total MB, available ${available()} MB [${each.joinToString()}]"
    }

    /** MemAvailable from /proc/meminfo, in MB. */
    private fun available(): Long = shell("cat /proc/meminfo").lines().first { it.startsWith("MemAvailable") }.filter(Char::isDigit).toLong() / 1024

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).bufferedReader().readText()

    private companion object {
        const val HEAVY_MB = 128
        const val SETTLE_MS = 6_000L
        const val GROW_MS = 120_000L

        /**
         * Fills a buffer with random bytes, 64 KB at a time, the most `getRandomValues` takes. Data
         * that repeats would shrink in Android's compressed swap and ask less of the memory killer.
         */
        const val RANDOM = "function random(n){const a=new Uint8Array(n);for(let o=0;o<n;o+=65536)crypto.getRandomValues(a.subarray(o,o+65536));return a}"

        /** About [HEAVY_MB] MB of script data, and a canvas of 2048 by 2048 drawn once (16 MB more). */
        val HEAVY = "<title>loading</title><canvas id=c width=2048 height=2048></canvas><script>$RANDOM;" +
            "const keep=[];for(let i=0;i<${HEAVY_MB / 8};i++)keep.push(random(8<<20));" +
            "const g=document.getElementById('c').getContext('2d');g.fillStyle='#386';g.fillRect(0,0,2048,2048);" +
            "window.keep=keep;onload=()=>{document.title='heavy'}</script>"

        /** Takes 16 MB more each quarter second, up to 4 GB, and says how much in its title. */
        val GROW = "<title>loading</title><script>$RANDOM;" +
            "const keep=[];onload=()=>{document.title='grow 0';const t=setInterval(()=>{" +
            "keep.push(random(16<<20));" +
            "document.title='grow '+keep.length*16+(keep.length*16>=4096?' done':'');" +
            "if(keep.length*16>=4096)clearInterval(t)},250)}</script>"
    }
}
