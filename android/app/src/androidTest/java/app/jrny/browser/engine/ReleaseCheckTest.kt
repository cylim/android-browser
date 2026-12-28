package app.jrny.browser.engine

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestServer
import app.jrny.browser.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.WebRequest
import java.time.Duration
import java.time.Instant

/**
 * "Check for new versions" (ADR 0016), against a server on the device standing in for GitHub. It
 * listens on 127.0.0.1: Okapi's own connections refuse http:// anywhere else.
 */
@RunWith(AndroidJUnit4::class)
class ReleaseCheckTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = "release-check-test"
    private val preferences = context.getSharedPreferences(file, Context.MODE_PRIVATE)

    @After
    fun forget() {
        preferences.edit().clear().commit()
        context.deleteSharedPreferences(file)
    }

    private val latest = """{"tag_name":"v9.1.0","draft":false,"prerelease":false,"body":"## Security\n\nGeckoView 999.0.29991231235959"}"""

    private fun ask(server: TestServer, path: String) = runBlocking { HttpReleaseList(context, server.url(path)).ask() }

    @Test
    fun theRequestCarriesNoCookieAndNoIdentifier() {
        TestServer(mapOf("/set" to "set-cookie:id=person-1", "/seen" to "echo-cookies", "/latest" to latest), loopback = true).use { github ->
            // The engine's own store has a cookie for this server now, which a plain request sends.
            runBlocking {
                withContext(Dispatchers.Main) {
                    val executor = GeckoWebExecutor(Engine.runtime(context))
                    executor.fetch(WebRequest(github.url("/set"))).await()
                    executor.fetch(WebRequest(github.url("/seen"))).await()
                }
            }
            assertEquals("id=person-1", github.requests.single { it.first == "/seen" }.second)

            assertEquals(ReleaseAnswer.Latest(AppVersion(9, 1, 0), newerEngine = true), ask(github, "/latest"))
            val sent = github.headers.single { it.first == "/latest" }.second
            assertEquals(sent.toString(), "", github.requests.single { it.first == "/latest" }.second)
            assertEquals(sent.toString(), listOf("User-Agent: Okapi"), sent.filter { it.startsWith("User-Agent:", ignoreCase = true) })
            assertEquals(sent.toString(), listOf("Accept-Language: en"), sent.filter { it.startsWith("Accept-Language:", ignoreCase = true) })
            // Nothing else that could tell this device or person apart.
            val names = sent.map { it.substringBefore(':').lowercase() }.toSet()
            assertTrue(sent.toString(), names.none { it in setOf("cookie", "referer", "origin", "authorization", "if-none-match", "if-modified-since") || it.startsWith("x-") })
        }
    }

    @Test
    fun noReleaseARateLimitAndAHostileAnswerAreToldApart() {
        TestServer(
            mapOf(
                "/limited" to "status:429:7200:{\"message\":\"API rate limit exceeded\"}",
                "/broken" to "status:500:0:oops",
                "/hostile" to """{"tag_name":"<b>v9</b>","body":"GeckoView 999.0.29991231235959"}""",
                "/huge" to """{"tag_name":"v9.1.0","body":"${"x".repeat(ReleaseList.MAX_BYTES)}"}""",
                "/moved" to "redirect:/latest",
                "/latest" to latest,
            ),
            loopback = true,
        ).use { github ->
            assertEquals(ReleaseAnswer.NoRelease, ask(github, "/missing"))
            assertEquals(ReleaseAnswer.Limited(Duration.ofSeconds(7200)), ask(github, "/limited"))
            assertEquals(ReleaseAnswer.Unreadable, ask(github, "/broken"))
            assertEquals(ReleaseAnswer.Unreadable, ask(github, "/hostile"))
            assertEquals(ReleaseAnswer.Unreadable, ask(github, "/huge"))
            // It follows no redirect.
            assertEquals(ReleaseAnswer.Unreadable, ask(github, "/moved"))
            assertEquals(listOf("/missing", "/limited", "/broken", "/hostile", "/huge", "/moved"), github.requests.map { it.first })
        }
        // Nothing listening.
        assertEquals(ReleaseAnswer.Unreadable, runBlocking { HttpReleaseList(context, "http://127.0.0.1:9/latest").ask() })
        // Okapi's own connections refuse http to another host.
        assertEquals(ReleaseAnswer.Unreadable, runBlocking { HttpReleaseList(context, "http://example.com/latest").ask() })
    }

    @Test
    fun aVersionThisCopyBecameIsNoLongerNewer() {
        val store = SettingsRepository(preferences)
        val file = ReleaseAsset(105_045_705, "ab".repeat(32))
        // The answer of the day before, kept while that version downloaded and was installed.
        store.knownRelease = KnownRelease(1_798_000_000_000, "0.2.0", newerEngine = true, asset = file)
        fun known(own: AppVersion) = ReleaseCheck(SettingsRepository(preferences), { error("asked") }, { true }, own).known.value
        // Still 0.1.0: the version and its file stand.
        assertEquals(KnownRelease(1_798_000_000_000, "0.2.0", newerEngine = true, asset = file), known(AppVersion(0, 1, 0)))
        // Now 0.2.0, or newer, as after an update by hand: no newer version, and so no file to download, until the next answer.
        assertEquals(KnownRelease(1_798_000_000_000, newerEngine = true), known(AppVersion(0, 2, 0)))
        assertEquals(KnownRelease(1_798_000_000_000, newerEngine = true), known(AppVersion(0, 3, 0)))
    }

    @Test
    fun itAsksOnlyWhileOnAtMostOnceADayAndNeverOffline() {
        val store = SettingsRepository(preferences)
        var online = true
        val answers = ArrayDeque<ReleaseAnswer>()
        var asked = 0
        val check = ReleaseCheck(store, ask = { asked++; answers.removeFirst() }, online = { online }, own = AppVersion(0, 1, 0))
        val start = Instant.parse("2027-01-10T08:00:00Z")
        fun at(hours: Long) = runBlocking { withContext(Dispatchers.Main) { check.askIfDue(start + Duration.ofHours(hours)) } }

        // Off at first: it asks nothing.
        at(0)
        assertEquals(0, asked)
        assertNull(check.known.value)

        store.update { it.copy(checkForUpdates = true) }
        answers += ReleaseAnswer.Latest(AppVersion(0, 2, 0), newerEngine = true)
        at(0)
        assertEquals(1, asked)
        assertEquals(KnownRelease(start.toEpochMilli(), "0.2.0", true), check.known.value)
        // Once that day.
        at(23)
        assertEquals(1, asked)

        // Offline the next day, it waits for the network, then asks.
        online = false
        at(25)
        assertEquals(1, asked)
        online = true
        answers += ReleaseAnswer.Limited(Duration.ofDays(3))
        at(26)
        assertEquals(2, asked)
        // A limit of three days holds it back that long, and the last answer stays.
        at(26 + 71)
        assertEquals(2, asked)
        assertEquals("0.2.0", check.known.value?.version)

        // An unreadable answer changes nothing it knew, and waits its day too.
        answers += ReleaseAnswer.Unreadable
        at(26 + 72)
        assertEquals(3, asked)
        assertEquals("0.2.0", check.known.value?.version)
        at(26 + 72 + 23)
        assertEquals(3, asked)

        // This app is the latest: it says so, without a version.
        answers += ReleaseAnswer.Latest(AppVersion(0, 1, 0), newerEngine = false)
        at(26 + 72 + 24)
        assertEquals(4, asked)
        assertEquals(KnownRelease((start + Duration.ofHours(26 + 72 + 24)).toEpochMilli()), check.known.value)

        // Kept across a restart of the app.
        assertEquals(check.known.value, ReleaseCheck(SettingsRepository(preferences), { error("asked") }, { true }, AppVersion(0, 1, 0)).known.value)

        // Turned off, it asks nothing again.
        store.update { it.copy(checkForUpdates = false) }
        at(24 * 30)
        assertEquals(4, asked)
    }
}
