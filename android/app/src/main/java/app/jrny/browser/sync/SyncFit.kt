package app.jrny.browser.sync

/**
 * What of [items] goes in this device's file when all of it would make the file too large (SPEC,
 * "Sync"): everything but the visits, and the newest visits that still fit. The rest stays on the
 * device. A thing missing from a file deletes nothing on another device ([SyncMerge]), so those
 * visits only don't reach the others. [fits] says whether a file of the items given is small enough.
 */
internal object SyncFit {
    /** The items written and how many visits stay out, or null when even no visit fits. */
    fun newestVisits(items: Map<SyncKey, Pair<String, Stamp>>, fits: (Map<SyncKey, Pair<String, Stamp>>) -> Boolean): Pair<Map<SyncKey, Pair<String, Stamp>>, Int>? {
        if (fits(items)) return items to 0
        val (visits, rest) = items.entries.partition { it.key.kind == SyncMerge.VISIT }
        val newest = visits.sortedByDescending { SyncItems.visitedAt(it.value.first) ?: Long.MIN_VALUE }
        fun first(count: Int) = rest.associate { it.key to it.value } + newest.take(count).associate { it.key to it.value }
        // The largest count that fits, found to within a percent: each look writes the file's JSON once.
        var fitting = 0
        var tooMany = newest.size
        if (!fits(first(0))) return null
        val close = maxOf(1, newest.size / 100)
        while (tooMany - fitting > close) {
            val middle = (fitting + tooMany) / 2
            if (fits(first(middle))) fitting = middle else tooMany = middle
        }
        return first(fitting) to newest.size - fitting
    }
}
