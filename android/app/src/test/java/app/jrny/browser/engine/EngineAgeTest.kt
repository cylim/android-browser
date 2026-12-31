package app.jrny.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

class EngineAgeTest {

    private val built = EngineAge.builtAt("20261218144139")
    private val own = AppVersion(0, 1, 0)

    @Test
    fun theBuildIdNamesATimeInUtc() {
        assertEquals(Instant.parse("2026-12-18T14:41:39Z"), built)
        assertNull(EngineAge.builtAt("not a date"))
        assertNull(EngineAge.builtAt("20261340000000"))
        assertNull(EngineAge.builtAt(""))
    }

    @Test
    fun anEngineIsOldThreeWeeksAndADayAfterItsBuild() {
        assertFalse(EngineAge.isOld(built, Instant.parse("2026-12-30T00:00:00Z")))
        assertFalse(EngineAge.isOld(built, Instant.parse("2027-01-09T14:41:39Z")))
        assertTrue(EngineAge.isOld(built, Instant.parse("2027-01-09T14:41:40Z")))
        // An unknown build date never tells the person to update.
        assertFalse(EngineAge.isOld(null, Instant.parse("2030-01-01T00:00:00Z")))
    }

    @Test
    fun mozillasLongestGapBetweenBuildsSince2022NeverMakesTheEngineOld() {
        // 133.0 was built 2024-12-09 15:03:45, the next release build, 134.0, 2024-12-30 15:17:26.
        val before = EngineAge.builtAt("20241209150345")
        assertFalse(EngineAge.isOld(before, EngineAge.builtAt("20241230151726")!!))
    }

    @Test
    fun theBarForAnOldEngineShowsAtMostOnceAWeek() {
        val now = Instant.parse("2027-02-01T12:00:00Z")
        assertEquals(UpdateNotice.EngineOld, UpdateNotice.bar(UpdateNotice.EngineOld, null, dismissedAt = null, now))
        assertEquals(UpdateNotice.None, UpdateNotice.bar(UpdateNotice.EngineOld, null, dismissedAt = Instant.parse("2027-01-28T12:00:00Z"), now))
        assertEquals(UpdateNotice.EngineOld, UpdateNotice.bar(UpdateNotice.EngineOld, null, dismissedAt = Instant.parse("2027-01-25T12:00:00Z"), now))
        assertEquals(UpdateNotice.None, UpdateNotice.bar(UpdateNotice.None, null, null, now))
    }

    @Test
    fun theBarForANewerVersionShowsUntilDismissedForThatVersion() {
        val now = Instant.parse("2027-02-01T12:00:00Z")
        val newer = UpdateNotice.Newer("0.2.0", newerEngine = true)
        // A bar for an old engine dismissed today doesn't hide news of a new version.
        assertEquals(newer, UpdateNotice.bar(newer, dismissedVersion = null, dismissedAt = now, now))
        assertEquals(UpdateNotice.None, UpdateNotice.bar(newer, dismissedVersion = "0.2.0", dismissedAt = null, now))
        assertEquals(UpdateNotice.Newer("0.3.0", false), UpdateNotice.bar(UpdateNotice.Newer("0.3.0", false), dismissedVersion = "0.2.0", dismissedAt = null, now))
    }

    @Test
    fun withoutTheCheckOnlyTheEnginesAgeSpeaks() {
        val newer = KnownRelease(answeredAt = 0, version = "9.0.0", newerEngine = true)
        val old = Instant.parse("2027-02-01T00:00:00Z")
        assertEquals(UpdateNotice.EngineOld, UpdateNotice.of(checking = false, newer, own, built, old))
        assertEquals(UpdateNotice.None, UpdateNotice.of(checking = false, newer, own, built, Instant.parse("2026-12-20T00:00:00Z")))
    }

    @Test
    fun theCheckNamesANewerVersionWithOrWithoutANewerEngine() {
        val now = Instant.parse("2026-12-20T00:00:00Z")
        assertEquals(UpdateNotice.Newer("0.2.0", true), UpdateNotice.of(true, KnownRelease(now.toEpochMilli(), "0.2.0", true), own, built, now))
        assertEquals(UpdateNotice.Newer("0.1.1", false), UpdateNotice.of(true, KnownRelease(now.toEpochMilli(), "0.1.1", false), own, built, now))
        // Once this app is that version or later, the stored answer says nothing.
        assertEquals(UpdateNotice.None, UpdateNotice.of(true, KnownRelease(now.toEpochMilli(), "0.1.0", true), own, built, now))
        assertEquals(UpdateNotice.None, UpdateNotice.of(true, KnownRelease(now.toEpochMilli(), "not a version", true), own, built, now))
    }

    @Test
    fun anAnswerOfNoNewerVersionNeverHidesAnOldEngine() {
        val old = Instant.parse("2027-02-01T00:00:00Z")
        // No release yet, or the latest is this version, answered today.
        assertEquals(UpdateNotice.EngineOld, UpdateNotice.of(true, KnownRelease(old.toEpochMilli()), own, built, old))
        assertEquals(UpdateNotice.EngineOld, UpdateNotice.of(true, KnownRelease(old.toEpochMilli(), "0.1.0", true), own, built, old))
        // Before the first answer, the age speaks.
        assertEquals(UpdateNotice.EngineOld, UpdateNotice.of(true, null, own, built, old))
    }

    @Test
    fun aVersionReadyToInstallComesFirstAndItsBarIsDismissedApart() {
        val now = Instant.parse("2027-02-01T00:00:00Z")
        val ready = UpdateNotice.of(true, KnownRelease(now.toEpochMilli(), "0.2.0", true), own, built, now, ready = "0.2.0")
        assertEquals(UpdateNotice.Ready("0.2.0"), ready)
        // Dismissed while it was only out, the bar still says once that it is ready.
        assertEquals(ready, UpdateNotice.bar(ready, dismissedVersion = "0.2.0", dismissedAt = null, now))
        assertEquals(UpdateNotice.None, UpdateNotice.bar(ready, dismissedVersion = UpdateNotice.readyKey("0.2.0"), dismissedAt = null, now))
    }

    @Test
    fun aVersionJustInstalledIsSaidFirstWhateverWasDismissed() {
        val now = Instant.parse("2027-02-01T00:00:00Z")
        val installed = UpdateNotice.of(true, KnownRelease(now.toEpochMilli(), "0.2.0", true), own, built, now, installed = "0.2.0")
        assertEquals(UpdateNotice.Installed("0.2.0"), installed)
        assertEquals(installed, UpdateNotice.bar(installed, dismissedVersion = UpdateNotice.readyKey("0.2.0"), dismissedAt = now, now))
    }

    @Test
    fun thisAppsOwnEngineHasABuildDate() {
        assertTrue(EngineAge.builtAt != null)
    }
}
