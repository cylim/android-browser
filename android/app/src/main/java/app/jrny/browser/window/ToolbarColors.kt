package app.jrny.browser.window

import kotlin.math.pow

/**
 * Keeps a caller's toolbar color readable (SPEC, "Custom Tabs"): the color is made opaque, so the
 * page can't show through the bar, and the bar's text and icons are black or white, whichever
 * stands out more against it (WCAG contrast).
 */
object ToolbarColors {
    const val BLACK = 0xFF000000.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()

    fun opaque(color: Int): Int = color or BLACK

    /** Black or white for text on [background]. */
    fun contentOn(background: Int): Int =
        if (contrast(BLACK, background) >= contrast(WHITE, background)) BLACK else WHITE

    /** The WCAG contrast ratio of two opaque colors, from 1 to 21. */
    fun contrast(a: Int, b: Int): Double {
        val (light, dark) = listOf(luminance(a), luminance(b)).sortedDescending()
        return (light + 0.05) / (dark + 0.05)
    }

    private fun luminance(color: Int): Double {
        fun channel(shift: Int): Double {
            val c = (color shr shift and 0xFF) / 255.0
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }
}
