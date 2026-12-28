package app.jrny.browser.window

import app.jrny.browser.profile.Lock
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.Unlocked
import app.jrny.browser.tab.TabId
import app.jrny.browser.tab.WindowSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Two browser windows, one Profile each, sharing the locks and one live-Tab limit (SPEC, "Two browser windows"). */
class BrowserWindowsTest {

    private val personal = ProfileId("1")
    private val work = ProfileId("2")
    private val bank = ProfileId("3")

    private val windows = BrowserWindows<FakeWindow>()

    /** A window whose live Tabs are ids with the Profile each belongs to. */
    private inner class FakeWindow(override var profile: ProfileId?, override val slot: WindowSlot = WindowSlot.First) : ProfileWindow {
        val live = linkedMapOf<TabId, Pair<ProfileId, Long>>()
        var shownTab: TabId? = null
        var locksClosed = 0
        var fronted = 0
        var closed = false

        fun showTab(id: Long, of: ProfileId = profile!!) {
            live[TabId(id)] = of to windows.tick()
            shownTab = TabId(id)
        }

        override val liveCount get() = live.size
        override fun unloadable(keepPlaying: Boolean) = live.filterKeys { it != shownTab }.map { (id, entry) -> entry.second to id }
        override fun unload(id: TabId) {
            live.remove(id)
        }
        override fun unloadForOther(id: TabId) = unload(id)
        override fun locksClosed() {
            locksClosed++
        }
        override fun release(profile: ProfileId) {
            live.entries.removeAll { it.value.first == profile }
        }
        override fun show(profile: ProfileId) {
            this.profile = profile
            windows.claim(this, profile)
        }
        override fun bringToFront() {
            fronted++
        }
        override fun closeWindow() {
            closed = true
        }
    }

    private fun window(profile: ProfileId?) = FakeWindow(profile).also(windows::opened)

    @Test
    fun theLocksCloseOnlyOnceNoWindowIsStarted() {
        val first = window(personal)
        val second = window(work)
        windows.started()
        windows.unlock(setOf(Lock.Profile(work)))
        // The second window starts before the first one stops, as Android moves from one to the other.
        windows.started()
        windows.stopped()
        assertEquals(setOf<Lock>(Lock.Profile(work)), windows.unlocked.locks)
        assertEquals(0, first.locksClosed + second.locksClosed)
        windows.stopped()
        assertEquals(Unlocked.NONE, windows.unlocked)
        assertEquals(1, first.locksClosed)
        assertEquals(1, second.locksClosed)
    }

    @Test
    fun aWindowFloatingInPictureInPictureCountsAsOffScreenForTheLocks() {
        window(personal)
        window(work)
        windows.started()
        windows.started()
        windows.unlock(setOf(Lock.Profile(work)))
        // The first window floats as the person leaves it, then they press Home in the second.
        windows.floated()
        windows.stopped()
        // The floating video keeps its page, so the locks close as a window comes back.
        assertEquals(setOf<Lock>(Lock.Profile(work)), windows.unlocked.locks)
        windows.started()
        assertEquals(Unlocked.NONE, windows.unlocked)
    }

    @Test
    fun theLocksCloseAsAFloatingWindowOpensAgainOrClosesLast() {
        window(personal)
        windows.started()
        windows.unlock(setOf(Lock.Profile(work)))
        windows.floated()
        windows.landed(onScreen = true)
        assertEquals(Unlocked.NONE, windows.unlocked)
        windows.unlock(setOf(Lock.Profile(work)))
        windows.floated()
        // Closing the floating window: no window is left on screen.
        windows.landed(onScreen = false)
        assertEquals(Unlocked.NONE, windows.unlocked)
        windows.started()
        windows.unlock(setOf(Lock.Profile(work)))
        windows.stopped()
        assertEquals(Unlocked.NONE, windows.unlocked)
    }

    @Test
    fun theLimitUnloadsTheTabShownLongestAgoInEitherWindowAndKeepsEachShownTab() {
        val first = window(personal)
        val second = window(work)
        first.showTab(1)
        second.showTab(2)
        first.showTab(3)
        second.showTab(4)
        windows.keepToLimit(limit = 3, elsewhere = 0)
        assertEquals(setOf(TabId(3)), first.live.keys)
        assertEquals(setOf(TabId(2), TabId(4)), second.live.keys)
        // With room for one, each window still keeps the Tab it shows.
        windows.keepToLimit(limit = 1, elsewhere = 0)
        assertEquals(setOf(TabId(3)), first.live.keys)
        assertEquals(setOf(TabId(4)), second.live.keys)
    }

    @Test
    fun aProfileShownInOneWindowIsLiveInNoOther() {
        val first = window(personal)
        val second = window(bank)
        first.showTab(1)
        first.showTab(2, of = work)
        first.showTab(3)
        second.show(work)
        assertTrue(first.live.values.none { it.first == work })
        assertEquals(setOf(TabId(1), TabId(3)), first.live.keys)
    }

    @Test
    fun theActiveProfileGoesToTheWindowThatShowsIt() {
        val first = window(personal)
        val second = window(work)
        windows.activated(personal)
        // The window focused last is the second: the first comes to the front, and shows what it showed.
        windows.activated(personal)
        assertEquals(1, first.fronted)
        assertEquals(personal, first.profile)
        windows.focused(first)
        windows.activated(work)
        assertEquals(1, second.fronted)
        // A Profile no window shows goes to the window focused last, which is still the first.
        windows.activated(bank)
        assertEquals(bank, first.profile)
        assertEquals(work, second.profile)
    }

    @Test
    fun theDatabasesFirstAnswerOnlySaysWhereTheWindowsStart() {
        val first = window(null)
        windows.activated(work)
        assertNull(first.profile)
        assertEquals(work, windows.firstProfile(first, restored = null, listOf(personal, work)))
    }

    @Test
    fun aWindowStartsWithAProfileTheOtherDoesntShowUnlessItWasOpenedForOrShowedIt() {
        window(work)
        val second = window(null)
        windows.activated(work)
        assertEquals(personal, windows.firstProfile(second, restored = null, listOf(personal, work)))
        assertEquals(bank, windows.firstProfile(second, restored = bank, listOf(personal, work, bank)))
        assertNull(windows.firstProfile(second, restored = null, listOf(work)))
        // Its own Profile, or the one it was opened for, even while the other window shows it (ADR 0018).
        assertEquals(work, windows.firstProfile(second, restored = work, listOf(personal, work)))
        assertEquals(personal, windows.firstProfile(second, restored = bank, listOf(personal, work)))
    }

    @Test
    fun aDeletedProfilesWindowShowsAnotherOrCloses() {
        val first = window(personal)
        val second = window(work)
        windows.activated(personal)
        windows.profilesChanged(listOf(personal, bank))
        assertEquals(bank, second.profile)
        windows.profilesChanged(listOf(personal))
        assertTrue(second.closed)
        assertEquals(personal, first.profile)
    }

    @Test
    fun privateTabsEndWithTheWindowThatShowedTheirProfileLast() {
        val first = window(null)
        val second = window(null)
        first.show(personal)
        second.show(work)
        first.show(bank)
        val all = listOf(personal, work, bank)
        // The first window showed Personal and the Bank last; the second still shows Work.
        assertEquals(setOf(personal, bank), windows.endingWith(first, all))
        assertEquals(setOf(work), windows.endingWith(second, all))
        // Once the second shows Personal, it is the one Personal ends with.
        second.show(personal)
        assertEquals(setOf(bank), windows.endingWith(first, all))
        windows.closed(first)
        assertEquals(all.toSet(), windows.endingWith(second, all))
    }
}
