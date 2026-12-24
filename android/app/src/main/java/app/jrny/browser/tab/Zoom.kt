package app.jrny.browser.tab

/**
 * The zoom levels a site can have, in percent (SPEC, "Zoom"): Chrome's, from 50% to 300%. The
 * engine's full zoom scales the whole page, its text, pictures and layout, which reflows to fit.
 */
object Zoom {
    const val DEFAULT = 100

    val LEVELS = listOf(50, 67, 75, 80, 90, 100, 110, 125, 150, 175, 200, 250, 300)

    /** The level after [percent], or null at the largest. */
    fun larger(percent: Int): Int? = LEVELS.firstOrNull { it > percent }

    /** The level before [percent], or null at the smallest. */
    fun smaller(percent: Int): Int? = LEVELS.lastOrNull { it < percent }

    /** True for a level a site can keep. */
    fun isLevel(percent: Int?): Boolean = percent != null && percent in LEVELS
}
