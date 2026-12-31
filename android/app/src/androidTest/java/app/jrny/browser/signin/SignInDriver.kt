package app.jrny.browser.signin

import app.jrny.browser.closeKeyboard
import app.jrny.browser.PatientActivityRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.jrny.browser.BrowserState
import app.jrny.browser.MainActivity
import app.jrny.browser.TestPages
import app.jrny.browser.profile.Profile
import app.jrny.browser.profile.ProfileLook
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.TabId
import app.jrny.signin.SignInSite
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/** Where a test signs in: a Profile's own Tab, or [private], a Private Tab of [profile]. */
data class Place(val profile: Profile, val private: TabId? = null) {
    override fun toString() = profile.name + if (private != null) " (Private Tab)" else ""
}

/**
 * Drives the real app's window, as a person would, against the sign-in test [site]: it makes
 * Profiles, switches between them through the Profile list, fills and sends a site's forms, and
 * reads the status page, which says which Account each kind of storage holds.
 */
class SignInDriver(
    private val compose: PatientActivityRule<MainActivity>,
    val site: SignInSite,
) {
    private val nonce = System.nanoTime().toString().takeLast(6)

    /** The Profiles this driver made, to delete after the test. */
    val made = mutableListOf<Profile>()

    /** Who signed in where, so no request may carry the Accounts of two Places. */
    val accountsOf = mutableMapOf<Place, MutableSet<String>>()

    fun browser(): BrowserState {
        var browser: BrowserState? = null
        compose.activityRule.scenario.onActivity { browser = it.browser }
        return browser!!
    }

    private fun active(): Profile? = browser().activeProfile.value

    /** The Profile the app made at its first start, which every test shares. */
    fun firstProfile(): Profile {
        compose.waitUntil(15_000) { browser().active.value != null }
        return browser().profiles.value.first()
    }

    /** Makes a Profile named [name] and shows it, as the Profile list's "New profile" does. */
    fun newProfile(name: String): Place {
        val full = "$name $nonce"
        compose.runOnUiThread { browser().create(full, ProfileLook()) }
        compose.waitUntil(15_000) { active()?.name == full && browser().active.value?.profile?.name == full }
        return Place(active()!!).also { made += it.profile }
    }

    /** Opens a Private Tab of [profile] and shows it. */
    fun newPrivateTab(profile: Profile): Place {
        show(Place(profile))
        compose.runOnUiThread { browser().openPrivateTab(profile) }
        compose.waitUntil(10_000) { selected().isPrivate }
        return Place(profile, selected().id)
    }

    private fun selected(): SavedTab = browser().active.value!!.tabs.single { it.selected }

    /** Shows [place]: its Profile through the Profile list, then its Tab. */
    fun show(place: Place) {
        if (active()?.id != place.profile.id) {
            closeKeyboard()
            compose.waitForIdle()
            if (compose.onAllNodesWithTag("profile-switcher").fetchSemanticsNodes().isNotEmpty()) {
                compose.onNodeWithTag("profile-switcher").performClick()
            } else {
                compose.onNodeWithTag("profile-avatar").performClick()
            }
            compose.onNodeWithTag("profile-row-${place.profile.id.value}").performClick()
            compose.waitUntil(10_000) { browser().active.value?.profile?.id == place.profile.id }
        }
        val tab = place.private ?: browser().active.value!!.tabs.first { !it.isPrivate }.id
        if (selected().id != tab) {
            compose.runOnUiThread { browser().selectTab(place.profile, tab) }
            compose.waitUntil(10_000) { selected().id == tab }
        }
    }

    /** The Tab on screen, live. */
    fun tab(): Tab {
        val saved = selected()
        var tab: Tab? = null
        compose.runOnUiThread { tab = browser().tabFor(saved) }
        return tab!!
    }

    /** Loads [url] in [place]'s Tab and waits until a page whose title [done] accepts has loaded. */
    fun load(place: Place, url: String, done: (String) -> Boolean = { true }): Tab {
        show(place)
        val tab = tab()
        compose.runOnUiThread { tab.load(url) }
        // The Tab shows a typed address at once, so only the page itself says it has come.
        try {
            compose.waitUntil(20_000) { !tab.isLoading && done(tab.title) && run(tab, "location.href") == "\"$url\"" }
        } catch (e: Throwable) {
            // Says whether the page never came, came at another address or is still loading.
            val href = runCatching { run(tab, "location.href") }.getOrNull()
            throw AssertionError(
                "$url didn't load in $place in 20 s: the Tab shows ${tab.url}, titled \"${tab.title}\", " +
                    "loading=${tab.isLoading}, crashed=${tab.crashed}, the page is at $href",
                e,
            )
        }
        return tab
    }

    /** Starts loading [url], which redirects, in [place]'s Tab. The caller waits for the page it ends on. */
    fun open(place: Place, url: String): Tab {
        show(place)
        val tab = tab()
        compose.runOnUiThread { tab.load(url) }
        return tab
    }

    /** Taps [opener]'s page until it opens a window, as a person would tap again, and returns that window's Tab. */
    fun openWindowFrom(opener: Tab): Tab {
        val openerId = selected().id
        repeat(5) {
            if (selected().id == openerId) {
                compose.waitForIdle()
                TestPages.tapPage(opener)
                runCatching { compose.waitUntil(3_000) { selected().id != openerId } }
            }
        }
        compose.waitUntil(10_000) { selected().id != openerId }
        return tab()
    }

    /** Taps the middle of [tab]'s page. */
    fun tap(tab: Tab) {
        compose.waitForIdle()
        TestPages.tapPage(tab)
    }

    /**
     * Taps [tab]'s page, whose frame then asks for its site's cookies (SPEC, "Data protection"),
     * and answers once Allow takes taps. Taps again, as a person would, when nothing asks: a frame
     * that just loaded can miss a tap its page gets.
     */
    fun answerStorageAccess(tab: Tab, allow: Boolean) {
        fun asks() = compose.onAllNodesWithTag("storage-access-dialog").fetchSemanticsNodes().isNotEmpty()
        repeat(3) {
            if (!asks()) {
                tap(tab)
                runCatching { compose.waitUntil(8_000, ::asks) }
            }
        }
        if (!asks()) throw AssertionError("The frame in ${tab.url} never asked for its cookies")
        if (allow) Thread.sleep(700)
        compose.onNodeWithTag(if (allow) "storage-access-allow" else "storage-access-block").performClick()
    }

    /** Answers the HTTP sign-in dialog with [account] and its password. */
    fun answerHttpSignIn(account: String) {
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("http-auth-dialog").fetchSemanticsNodes().isNotEmpty() }
        app.jrny.browser.typeInSignIn("http-auth-username", account)
        app.jrny.browser.typeInSignIn("http-auth-password", "$account-password")
        Thread.sleep(700)
        compose.onNodeWithTag("http-auth-sign-in").performClick()
    }

    /** Waits until [tab] shows a page titled [title]. */
    fun awaitTitle(tab: Tab, title: String, timeoutMs: Long = 20_000) {
        try {
            compose.waitUntil(timeoutMs) { !tab.isLoading && tab.title == title }
        } catch (e: Throwable) {
            throw AssertionError("Expected the title \"$title\", but the page at ${tab.url} is titled \"${tab.title}\". The server last saw: ${site.store.seen.takeLast(8)}", e)
        }
    }

    /** Fills [fields] of the form [form] on [tab]'s page and sends it. A field set to "on" is a ticked checkbox. */
    fun submit(tab: Tab, form: String, vararg fields: Pair<String, String>) {
        val fill = fields.joinToString("") { (name, value) ->
            "var e=f.elements['$name'];if(e.type==='checkbox')e.checked=${value == "on"};else e.value='$value';"
        }
        val sent = TestPages.runInPage(tab, "var f=document.getElementById('$form');$fill f.requestSubmit();true")
        if (sent != "true") throw AssertionError("The form $form wasn't sent on ${tab.url}: the page answered $sent")
    }

    /** Runs [script] in [tab]'s page and returns its result as JSON. */
    fun run(tab: Tab, script: String): String? = TestPages.runInPage(tab, script)

    private var probes = 0

    /**
     * A name for one load of [host]'s status page. It holds this run's [nonce]: after a restart a
     * Tab opens its last address again, which must not look like a load of the new run.
     */
    private fun nextProbe(host: String) = "${host.substringBefore('.')}-$nonce-${++probes}"

    /**
     * What the status page of [host] says in [place], loaded afresh, as each kind of storage and
     * the Account it holds ("" for none), and the Accounts the server saw from that load on: the
     * page's own request and those its scripts made with their tokens.
     */
    fun status(place: Place, host: String): Pair<Map<String, String>, Set<String>> {
        val probe = nextProbe(host)
        val tab = load(place, site.url(host, "/?probe=$probe"))
        val rows = readStatus(tab)
        val seen = site.store.seen.toList()
        val start = seen.indexOfFirst { it.probe == probe }
        if (start < 0 || seen.count { it.probe == probe } != 1) throw AssertionError("The server didn't see $probe once. It saw: ${seen.takeLast(8)}")
        // The page and its scripts ask only their own host. Another Tab that loads again when shown,
        // such as one of APP while FORUM is checked, isn't this load.
        return rows to seen.drop(start).filter { it.host == host }.flatMap { it.accounts }.toSet()
    }

    /**
     * The session cookies [place] sends to [host], as the server saw them on a fresh load of its
     * status page. The server ignores another site's session ids, so only this shows a cookie
     * that went where it shouldn't, or one the browser kept after the site dropped it.
     */
    fun sessionCookiesSent(place: Place, host: String): Set<String> {
        val probe = nextProbe(host)
        load(place, site.url(host, "/?probe=$probe"))
        return site.store.seen.single { it.probe == probe }.cookies intersect COOKIES
    }

    /** Reads the status page [tab] shows, once its own checks are done. */
    fun readStatus(tab: Tab): Map<String, String> {
        compose.waitUntil(20_000) { !tab.isLoading && run(tab, "document.body && document.body.dataset.ready") == "\"1\"" }
        val json = run(tab, "try{var o={};document.querySelectorAll('[data-kind]').forEach(function(r){var td=r.querySelector('td');o[r.dataset.kind]=td.className==='error'?'error: '+td.textContent:(td.dataset.account||'')});JSON.stringify(o)}catch(e){'ERR '+e}")
        val rows = JSONObject(org.json.JSONTokener(json!!).nextValue() as String)
        return rows.keys().asSequence().associateWith { rows.getString(it) }
    }

    /**
     * Checks that [place] is signed in to [host] as [account] by exactly [kinds] of storage, and by
     * nothing else, and that the server saw only that Account. A null [account] is signed out.
     */
    fun assertSignedIn(place: Place, host: String, account: String?, kinds: Set<String>) {
        val (rows, seen) = status(place, host)
        val expected = rows.keys.associateWith { if (account != null && it in kinds) account else "" }
        assertEquals("What $host's status page says in $place", expected, rows)
        assertEquals("The Accounts the server saw on $host's status page in $place", setOfNotNull(account), seen)
    }

    /** Remembers that [account] signs in in [place], for [assertNoRequestMixedPlaces]. */
    fun signsIn(place: Place, account: String) {
        accountsOf.getOrPut(place) { mutableSetOf() } += account
    }

    /** No request the server saw carried the sessions or tokens of two Places. */
    fun assertNoRequestMixedPlaces() {
        site.store.seen.filter { it.accounts.isNotEmpty() }.forEach { seen ->
            assertTrue("$seen carries Accounts of more than one Place: $accountsOf", accountsOf.values.any { it.containsAll(seen.accounts) })
        }
    }

    /** Runs [check] until it passes, for what the engine does in the background, such as clearing a store. */
    fun eventually(timeoutMs: Long = 15_000, check: () -> Unit) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            try {
                return check()
            } catch (e: AssertionError) {
                if (System.currentTimeMillis() > deadline) throw e
                Thread.sleep(500)
            }
        }
    }

    /** Deletes the Profiles this driver made. */
    fun deleteMade() {
        made.forEach { profile -> compose.runOnUiThread { browser().delete(profile) } }
    }
}

/** The session cookies' kinds on the status page. */
val COOKIES = setOf("sid", "__Host-sid", "strict_sid", "none_sid")

/** The token stores' kinds on the status page. */
val TOKENS = setOf("local", "idb", "sw")
