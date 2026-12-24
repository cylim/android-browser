package app.jrny.browser.push

/**
 * How many push messages may wake the engine (SPEC, "Push"): [perSubscription] a minute for each
 * subscription, and [total] a minute for all. A flood beyond them is dropped, whoever sends it,
 * so it can't keep the engine and the battery busy. [now] gives milliseconds on a clock that
 * only goes forward.
 */
class PushLimits(
    private val now: () -> Long,
    private val perSubscription: Int = 20,
    private val total: Int = 60,
) {
    private val times = mutableMapOf<String, ArrayDeque<Long>>()
    private val all = ArrayDeque<Long>()

    /** Counts a message for [token], or returns false when one more is over a limit. */
    @Synchronized
    fun take(token: String): Boolean {
        val at = now()
        fun ArrayDeque<Long>.trim() { while (isNotEmpty() && first() <= at - MINUTE) removeFirst() }
        all.trim()
        val mine = times.getOrPut(token) { ArrayDeque() }.apply { trim() }
        times.entries.removeAll { it.value.isEmpty() && it.key != token }
        if (all.size >= total || mine.size >= perSubscription) return false
        all.addLast(at)
        mine.addLast(at)
        return true
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
