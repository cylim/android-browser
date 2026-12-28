package app.jrny.browser.data

import java.util.concurrent.ConcurrentHashMap

/**
 * The closed Tabs an open "Undo" offer of any window still needs, by their closed_tabs row ids.
 * Recently closed keeps its latest [ClosedTabDao.KEEP] and these, so a close in one window can't
 * take away the Tabs the other window's "Undo" brings back, when both show one Profile (SPEC,
 * "Reopen closed Tab"). Held only in memory: both windows run in one process.
 */
object UndoHolds {
    private val held = ConcurrentHashMap.newKeySet<Long>()

    /** Holds [now] in place of [before], which one offer held. */
    fun replace(before: Collection<Long>, now: Collection<Long>) {
        held.removeAll((before - now.toSet()).toSet())
        held.addAll(now)
    }

    /** Every row held now. */
    fun ids(): List<Long> = held.toList()
}
