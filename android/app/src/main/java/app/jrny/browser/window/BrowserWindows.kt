package app.jrny.browser.window

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.jrny.browser.profile.Lock
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.Unlocked
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.TabId
import app.jrny.browser.tab.TabList
import app.jrny.browser.tab.WindowSlot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What [BrowserWindows] needs of one browser window. */
interface ProfileWindow {
    /** The Profile the window shows, or null until it is known. */
    val profile: ProfileId?

    /** Which window it is: its Tabs carry it while both windows show one Profile (ADR 0018). */
    val slot: WindowSlot

    /** How many of its Tabs are live. */
    val liveCount: Int

    /**
     * Its live Tabs that may unload to keep to the limit, each with the [BrowserWindows.tick] it
     * was last shown at. Never its shown Tab. With [keepPlaying], not a Tab playing sound either.
     */
    fun unloadable(keepPlaying: Boolean): List<Pair<Long, TabId>>

    fun unload(id: TabId)

    /** Every lock closed: what they cover unloads. */
    fun locksClosed()

    /** [profile] shows in another window now, and not here: its live Tabs here unload, so no Tab is live twice. */
    fun release(profile: ProfileId)

    /** [id] is to be live in another window: it unloads here, if it is live, keeping its pages for that window. */
    fun unloadForOther(id: TabId)

    /** Shows [profile], which a link, a notification or the person sent to this window. */
    fun show(profile: ProfileId)

    /** Brings the window to the front, beside the other one in split screen. */
    fun bringToFront()

    /** Closes the window: its Profile is gone, and every other Profile shows in the other window. */
    fun closeWindow()
}

/**
 * The browser windows open now, at most two (SPEC, "Two browser windows"; ADR 0018). Each shows
 * one Profile, and both may show the same one: then each lists only its own Tabs ([listFor]), and
 * has its own selected Tab, so each Tab has one window and one writer.
 *
 * What the windows share is here: the locks the person opened, which close only once no window is
 * started; the order the Tabs were shown in, for one live-Tab limit; which window was focused
 * last, where a link or a Profile that no window shows goes. Use it on the main thread.
 */
class BrowserWindows<W : ProfileWindow> {
    /** The open windows, the one focused last at the end. */
    private val open = mutableListOf<W>()

    private var started = 0

    private var shownCount = 0L

    /** Which window showed each Profile last, for what ends with a window (SPEC, "Private Tabs"). */
    private val lastWindowOf = mutableMapOf<ProfileId, W>()

    private val _active = MutableStateFlow<ProfileId?>(null)

    /** The Active Profile as the database last said, or null until it has. */
    val active: StateFlow<ProfileId?> = _active.asStateFlow()

    private val _deleted = MutableStateFlow<Set<ProfileId>>(emptySet())

    /**
     * The Profiles being deleted, from the moment the person deletes one until its rows, pages and
     * windows are gone: no window lists or loads a Tab of theirs in that time.
     */
    val deleted: StateFlow<Set<ProfileId>> = _deleted.asStateFlow()

    fun deleting(profile: ProfileId) {
        _deleted.value += profile
    }

    /** [profile]'s rows, pages and windows are gone, or it was kept as the last Profile. */
    fun doneDeleting(profile: ProfileId) {
        _deleted.value -= profile
    }

    /** What the person has unlocked since they came back to the app, in every window (SPEC, "Locks"). */
    var unlocked: Unlocked by mutableStateOf(Unlocked.NONE)
        private set

    /** Grows with each window opened or closed and each Profile a window takes, for the screens to read again. */
    var changes by mutableIntStateOf(0)
        private set

    private val _layout = MutableStateFlow(0)

    /** [changes] as a flow, for a window's Tab list to follow which windows show its Profile. */
    val layout: StateFlow<Int> = _layout.asStateFlow()

    private fun changed() {
        changes++
        _layout.value++
    }

    /** The open windows, the one focused last at the end. */
    val all: List<W> get() = open.toList()

    val focusedLast: W? get() = open.lastOrNull()

    /** A count that grows each time a Tab is shown in any window, to tell which was shown longest ago. */
    fun tick(): Long = ++shownCount

    /** A new window is focused, as it opens in front. */
    fun opened(window: W) {
        open -= window
        open += window
        changed()
    }

    fun closed(window: W) {
        open -= window
        lastWindowOf.values.removeAll { it === window }
        changed()
    }

    fun focused(window: W) {
        if (open.remove(window)) open += window
    }

    /** The window that shows [profile], the one focused last of two that do, if one does. */
    fun showing(profile: ProfileId): W? = open.lastOrNull { it.profile == profile }

    /** Where [profile] goes: the window that shows it, else the one focused last. */
    fun windowFor(profile: ProfileId): W? = showing(profile) ?: focusedLast

    /** Whether both windows show [profile]. */
    fun shared(profile: ProfileId): Boolean = open.count { it.profile == profile } > 1

    /** The Tab list of [window], showing [profile] (ADR 0018). */
    fun listOf(window: W, profile: ProfileId): TabList = TabList(profile, window.slot, shared = window.profile == profile && shared(profile))

    /**
     * The Tab list where a Tab of [profile] goes that no window's own action opened, such as a
     * link, a notification or a sent Tab: [asking]'s while it shows the Profile, else the list of
     * the window [windowFor] picks, the first window's when none is open.
     */
    fun listFor(profile: ProfileId, asking: W? = null): TabList {
        val window = asking?.takeIf { it.profile == profile } ?: windowFor(profile)
        return if (window == null) TabList.alone(profile, WindowSlot.First) else listOf(window, profile)
    }

    /** The window whose Tab list has [tab], if one shows its Profile. */
    fun lister(tab: SavedTab): W? = open.filter { it.profile == tab.profileId }.let { showers ->
        if (showers.size > 1) showers.firstOrNull { it.slot == tab.slot } else showers.firstOrNull()
    }

    /** [id] is to be live in [window]: every other window lets go of it first, so no page is live in two views. */
    fun goingLive(window: W, id: TabId) = open.filter { it !== window }.forEach { it.unloadForOther(id) }

    /** Windows floating in picture-in-picture: Android only pauses them, though the person left them. */
    private var floating = 0

    /** The person left every window while one floated: the locks close as a window comes back. */
    private var lockOnReturn = false

    /** A window became visible. */
    fun started() {
        started++
        if (lockOnReturn) lockAll()
    }

    /** A window left the screen. Once none is left, the person has left the app, and every lock closes. */
    fun stopped() {
        started = maxOf(0, started - 1)
        left()
    }

    /** A window floats in picture-in-picture: it counts as off screen (SPEC, "Locks"). It left the screen [fromScreen]. */
    fun floated(fromScreen: Boolean = true) {
        floating++
        if (fromScreen) stopped()
    }

    /** A floating window opened again, [onScreen], or closed. */
    fun landed(onScreen: Boolean) {
        floating = maxOf(0, floating - 1)
        if (onScreen) started() else left()
    }

    /**
     * No window on screen: every lock closes. A floating window keeps its page on screen, so then
     * they close as soon as a window comes back.
     */
    private fun left() {
        if (started > 0) return
        if (floating > 0) lockOnReturn = true else lockAll()
    }

    fun lockAll() {
        lockOnReturn = false
        unlocked = Unlocked.NONE
        open.toList().forEach { it.locksClosed() }
    }

    /** The person proved it is them: [locks] stay open in every window until they leave the app. */
    fun unlock(locks: Set<Lock>) {
        unlocked = unlocked.with(locks)
    }

    /**
     * [window] shows [profile] now: every other window that doesn't show it too lets go of its live
     * Tabs, which it may still keep from when it showed [profile] itself.
     */
    fun claim(window: W, profile: ProfileId) {
        lastWindowOf[profile] = window
        open.filter { it !== window && it.profile != profile }.forEach { it.release(profile) }
        changed()
    }

    /**
     * The database made [profile] the Active Profile: a link, a notification or a Tab moved there.
     * The first answer is where the windows start. Then the window that shows it comes to the
     * front, or the window focused last shows it.
     */
    fun activated(profile: ProfileId) {
        val first = _active.value == null
        _active.value = profile
        if (first) return
        val shower = showing(profile)
        when {
            shower == null -> focusedLast?.show(profile)
            shower !== focusedLast -> shower.bringToFront()
        }
    }

    /**
     * The Profile [window] starts with: [restored], the one it showed before Android rebuilt it or
     * the one it was opened for, even while the other window shows it too (ADR 0018). Else the
     * Active Profile, else the first of [profiles], each only while no other window shows it. Null
     * when every Profile shows elsewhere.
     */
    fun firstProfile(window: W, restored: ProfileId?, profiles: List<ProfileId>): ProfileId? {
        restored?.takeIf { it in profiles }?.let { return it }
        val elsewhere = open.filter { it !== window }.mapNotNullTo(mutableSetOf()) { it.profile }
        return listOfNotNull(_active.value).plus(profiles).firstOrNull { it in profiles && it !in elsewhere }
    }

    /** The Profiles are now [profiles]: a window whose Profile was deleted shows another, or closes. */
    fun profilesChanged(profiles: List<ProfileId>) {
        if (profiles.isEmpty()) return
        for (window in open.toList()) {
            val shown = window.profile ?: continue
            if (shown in profiles) continue
            lastWindowOf.remove(shown)
            firstProfile(window, null, profiles)?.let(window::show) ?: window.closeWindow()
        }
    }

    /**
     * The Profiles whose Private Tabs, and "Clear when Okapi closes", end as [window] closes, of
     * [profiles]: all of them with the last window. Otherwise those it showed last that the other
     * window doesn't show, since that window may still need the rest (SPEC, "Private Tabs").
     */
    fun endingWith(window: W, profiles: Collection<ProfileId>): Set<ProfileId> {
        val others = open.filter { it !== window }
        if (others.isEmpty()) return profiles.toSet()
        val shownElsewhere = others.mapNotNullTo(mutableSetOf()) { it.profile }
        return profiles.filterTo(mutableSetOf()) { lastWindowOf[it] === window && it !in shownElsewhere }
    }

    /**
     * Unloads the Tabs shown longest ago, in any window, until at most [limit] are live, less the
     * [elsewhere] pages Custom Tab and web app windows keep. Each window's shown Tab stays, and so
     * does any Tab its window keeps ([ProfileWindow.unloadable]).
     */
    fun keepToLimit(limit: Int, elsewhere: Int, keepPlaying: Boolean = false) {
        while (open.sumOf { it.liveCount } > maxOf(1, limit - elsewhere)) {
            val (window, id) = open.flatMap { window -> window.unloadable(keepPlaying).map { (at, id) -> Triple(at, window, id) } }
                .minByOrNull { it.first }?.let { it.second to it.third } ?: break
            window.unload(id)
        }
    }
}
