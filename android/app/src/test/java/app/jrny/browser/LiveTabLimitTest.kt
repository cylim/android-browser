package app.jrny.browser

import android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
import android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE
import android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
import android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
import android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE
import android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveTabLimitTest {
    private val gb = 1_000_000_000L

    @Test
    fun moreMemoryKeepsMoreTabsLive() {
        // What phones sold with 2, 3, 4, 6, 8 and 12 GB report.
        assertEquals(listOf(2, 3, 4, 5, 5, 5), listOf(1_900_000_000L, 2_800_000_000L, 3_700_000_000L, 5_600_000_000L, 7_500_000_000L, 11_500_000_000L).map { LiveTabLimit.of(it, lowRam = false) })
    }

    @Test
    fun aDeviceAndroidMarksLowOnMemoryKeepsTwo() {
        assertEquals(2, LiveTabLimit.of(8 * gb, lowRam = true))
    }

    @Test
    fun aCriticalWarningOrTheBackgroundKeepsOnlyTheShownTab() {
        listOf(TRIM_MEMORY_RUNNING_CRITICAL, TRIM_MEMORY_BACKGROUND, TRIM_MEMORY_COMPLETE).forEach {
            assertEquals(1, LiveTabLimit.afterWarning(it, 5))
        }
    }

    @Test
    fun runningLowKeepsHalf() {
        assertEquals(3, LiveTabLimit.afterWarning(TRIM_MEMORY_RUNNING_LOW, 5))
        assertEquals(1, LiveTabLimit.afterWarning(TRIM_MEMORY_RUNNING_LOW, 2))
    }

    @Test
    fun milderNoticesUnloadNothing() {
        assertNull(LiveTabLimit.afterWarning(TRIM_MEMORY_RUNNING_MODERATE, 5))
        assertNull(LiveTabLimit.afterWarning(TRIM_MEMORY_UI_HIDDEN, 5))
    }
}
