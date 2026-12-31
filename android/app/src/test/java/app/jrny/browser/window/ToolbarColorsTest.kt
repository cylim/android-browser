package app.jrny.browser.window

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolbarColorsTest {

    @Test
    fun aLightBarGetsBlackTextAndADarkOneWhite() {
        assertEquals(ToolbarColors.BLACK, ToolbarColors.contentOn(0xFFFFEB3B.toInt()))
        assertEquals(ToolbarColors.WHITE, ToolbarColors.contentOn(0xFF1A237E.toInt()))
    }

    @Test
    fun theTextOnAnyBarIsReadable() {
        // Every grey and every primary, and the mid tones where the choice flips.
        val colors = (0..255 step 5).map { 0xFF000000.toInt() or (it shl 16) or (it shl 8) or it } +
            listOf(0xFFFF0000, 0xFF00FF00, 0xFF0000FF, 0xFF777777, 0xFF808080).map { it.toInt() }
        for (color in colors) {
            val text = ToolbarColors.contentOn(color)
            // 4.5 is WCAG's minimum for text; black or white always reaches it against an opaque color.
            assertTrue("%08x".format(color), ToolbarColors.contrast(text, color) >= 4.5)
        }
    }

    @Test
    fun aSeeThroughColorIsMadeOpaque() {
        assertEquals(0xFF123456.toInt(), ToolbarColors.opaque(0x00123456))
        assertEquals(0xFF123456.toInt(), ToolbarColors.opaque(0x80123456.toInt()))
    }
}
