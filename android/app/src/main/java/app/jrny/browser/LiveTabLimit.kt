package app.jrny.browser

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context

/**
 * How many Tabs stay live at once, across all Profiles, set from the device's memory, and how
 * many stay when Android warns that memory runs short (SPEC, "Tabs"). Each live Tab keeps a page
 * in the engine, which takes far more memory than the rest of the app.
 */
object LiveTabLimit {
    /** The most Tabs ever live at once, on a device with 6 GB of memory or more. */
    const val MOST = 5

    /** The limit for this device. */
    fun forDevice(context: Context): Int {
        val activities = context.getSystemService(ActivityManager::class.java)
        val memory = ActivityManager.MemoryInfo().also(activities::getMemoryInfo)
        return of(memory.totalMem, activities.isLowRamDevice)
    }

    /**
     * The limit for [totalBytes] of memory, as Android reports it: a little under what the device
     * is sold with, so a 4 GB phone reports about 3.7 GB. [lowRam] is Android's own mark for a
     * device short of memory.
     */
    fun of(totalBytes: Long, lowRam: Boolean): Int = when {
        lowRam || totalBytes < 2_200_000_000L -> 2
        totalBytes < 3_200_000_000L -> 3
        totalBytes < 4_800_000_000L -> 4
        else -> MOST
    }

    /**
     * How many live Tabs Android's memory warning [level] leaves of [limit], or null to leave them
     * all: the shown one only when memory is critically short or the app has gone to the
     * background, where Android ends apps first; half when memory runs low.
     */
    fun afterWarning(level: Int, limit: Int): Int? = when {
        level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> 1
        level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> (limit + 1) / 2
        else -> null
    }
}
