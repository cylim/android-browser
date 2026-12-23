package app.jrny.browser.profile

import org.junit.Assert.assertEquals
import org.junit.Test

/** When the window is covered and what must be unlocked first (SPEC, "Locks"). */
class UnlockedTest {

    private val work = ProfileId("2")
    private val personal = ProfileId("1")

    @Test
    fun aProfileWithoutItsLockAndANormalTabAreNeverCovered() {
        assertEquals(emptySet<Lock>(), Unlocked.NONE.covering(work, profileLocked = false, privateShown = false, lockPrivate = true))
        assertEquals(emptySet<Lock>(), Unlocked.NONE.covering(work, profileLocked = false, privateShown = true, lockPrivate = false))
    }

    @Test
    fun aLockedProfileStaysCoveredUntilItIsUnlockedAndAgainAfterTheAppIsLeft() {
        val locked = Unlocked.NONE.covering(work, profileLocked = true, privateShown = false, lockPrivate = false)
        assertEquals(setOf(Lock.Profile(work)), locked)
        val unlocked = Unlocked.NONE.with(locked)
        assertEquals(emptySet<Lock>(), unlocked.covering(work, profileLocked = true, privateShown = false, lockPrivate = false))
        // Unlocking one Profile opens no other.
        assertEquals(setOf(Lock.Profile(personal)), unlocked.covering(personal, profileLocked = true, privateShown = false, lockPrivate = false))
        // Leaving the app starts again from nothing unlocked.
        assertEquals(locked, Unlocked.NONE.covering(work, profileLocked = true, privateShown = false, lockPrivate = false))
    }

    @Test
    fun aPrivateTabOfALockedProfileNeedsBothLocksAndOneUnlockOpensThem() {
        val both = Unlocked.NONE.covering(work, profileLocked = true, privateShown = true, lockPrivate = true)
        assertEquals(setOf(Lock.Profile(work), Lock.PrivateTabs), both)
        assertEquals(emptySet<Lock>(), Unlocked.NONE.with(both).covering(work, profileLocked = true, privateShown = true, lockPrivate = true))
        // Private Tabs unlocked in one Profile are unlocked in every Profile.
        assertEquals(emptySet<Lock>(), Unlocked.NONE.with(both).covering(personal, profileLocked = false, privateShown = true, lockPrivate = true))
    }

    @Test
    fun exportingOrDeletingNeedsEveryLockedProfileItReadsUnlocked() {
        assertEquals(setOf(Lock.Profile(work), Lock.Profile(personal)), Unlocked.NONE.before(listOf(work, personal)))
        assertEquals(setOf(Lock.Profile(personal)), Unlocked.NONE.with(setOf(Lock.Profile(work))).before(listOf(work, personal)))
        assertEquals(emptySet<Lock>(), Unlocked.NONE.before(emptyList()))
    }
}
