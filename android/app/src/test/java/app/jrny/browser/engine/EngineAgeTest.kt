package app.jrny.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class EngineAgeTest {

    private val built = EngineAge.builtAt("20261218144139")

    @Test
    fun theBuildIdNamesATimeInUtc() {
        assertEquals(Instant.parse("2026-12-18T14:41:39Z"), built)
        assertNull(EngineAge.builtAt("not a date"))
        assertNull(EngineAge.builtAt("20261340000000"))
        assertNull(EngineAge.builtAt(""))
    }

    @Test
    fun anEngineIsOldFourWeeksAfterItsBuild() {
        assertFalse(EngineAge.isOld(built, Instant.parse("2026-12-30T00:00:00Z")))
        assertFalse(EngineAge.isOld(built, Instant.parse("2027-01-15T14:41:39Z")))
        assertTrue(EngineAge.isOld(built, Instant.parse("2027-01-16T00:00:00Z")))
        // An unknown build date never tells the person to update.
        assertFalse(EngineAge.isOld(null, Instant.parse("2030-01-01T00:00:00Z")))
    }

    @Test
    fun theBarShowsAtMostOnceAWeekWhileTheEngineIsOld() {
        val now = Instant.parse("2027-02-01T12:00:00Z")
        assertTrue(EngineAge.noticeDue(built, now, dismissedAt = null))
        assertFalse(EngineAge.noticeDue(built, now, dismissedAt = Instant.parse("2027-01-28T12:00:00Z")))
        assertTrue(EngineAge.noticeDue(built, now, dismissedAt = Instant.parse("2027-01-25T12:00:00Z")))
        assertFalse(EngineAge.noticeDue(built, Instant.parse("2026-12-20T00:00:00Z"), dismissedAt = null))
    }

    @Test
    fun thisAppsOwnEngineHasABuildDate() {
        assertTrue(EngineAge.builtAt != null)
    }
}
