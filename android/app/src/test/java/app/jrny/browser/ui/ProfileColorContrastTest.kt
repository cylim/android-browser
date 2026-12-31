package app.jrny.browser.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.lerp
import app.jrny.browser.profile.ProfileColor
import app.jrny.browser.profile.ProfileTint
import app.jrny.browser.ui.theme.accentOn
import app.jrny.browser.ui.theme.contrast
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every Profile color is readable where the browser uses it (WCAG 2.2, 1.4.3 and 1.4.11). */
class ProfileColorContrastTest {

    /** The surfaces of one theme that accent text sits on: the page, the lists and the dialogs. */
    private data class Palette(val surface: Color, val container: Color, val high: Color) {
        val surfaces = listOf(surface, container, high)
    }

    // Material 3's baseline palettes. The device's own palette is close to these.
    private val baselineLight = Palette(Color(0xFFFEF7FF), Color(0xFFF3EDF7), Color(0xFFECE6F0))
    private val baselineDark = Palette(Color(0xFF141218), Color(0xFF211F26), Color(0xFF2B2930))

    /**
     * Palettes as the device's own makes them from any wallpaper: Material 3's dynamic schemes
     * take the surfaces from tones of one hue with a little chroma, the page, list and dialog at
     * tones 98, 94 and 92 in light and 6, 12 and 17 in dark. Sampled every 15 degrees of hue with
     * up to 16 of chroma, more than the vibrant scheme gives its surfaces.
     */
    private fun wallpaperPalettes(tones: List<Float>): List<Palette> = buildList {
        for (hue in 0 until 360 step 15) for (chroma in listOf(0f, 8f, 16f)) {
            val radians = Math.toRadians(hue.toDouble())
            val (surface, container, high) = tones.map { tone ->
                Color(tone, (chroma * Math.cos(radians)).toFloat(), (chroma * Math.sin(radians)).toFloat(), colorSpace = ColorSpaces.CieLab).convert(ColorSpaces.Srgb)
            }
            add(Palette(surface, container, high))
        }
    }

    private val lightPalettes = wallpaperPalettes(listOf(98f, 94f, 92f)) + baselineLight
    private val darkPalettes = wallpaperPalettes(listOf(6f, 12f, 17f)) + baselineDark

    /** Each Profile color, light and dark, on each palette, with the accent the theme gives it there. */
    private fun everyAccent(check: (color: ProfileColor, dark: Boolean, palette: Palette, accent: Color) -> Unit) {
        for (color in ProfileColor.entries) for ((dark, palettes) in listOf(false to lightPalettes, true to darkPalettes)) for (palette in palettes) {
            check(color, dark, palette, accentOn(Color(color.argb), dark, palette.surfaces))
        }
    }

    /**
     * Accent text and buttons, such as the Tab Overview's "Done", "Select all" in the Sidebar,
     * "Close all" over Inactive Tabs and the Start Page offers' buttons, read at 4.5:1 on every
     * surface and on the list and cards tinted at every strength, for every color, light and dark.
     */
    @Test
    fun accentTextReadsOnEverySurfaceAndEveryTintLightAndDark() {
        everyAccent { color, dark, palette, accent ->
            val behind = palette.surfaces + ProfileTint.entries.map { lerp(palette.container, Color(color.argb), it.fraction) }
            behind.forEach { surface ->
                val ratio = contrast(accent, surface)
                assertTrue("$color dark=$dark on $surface: $ratio", ratio >= 4.5f)
            }
        }
    }

    /** The scorer's case: Cyan and Amber at Strong on Material's light list were 3.9:1. */
    @Test
    fun cyanAndAmberAtStrongReadOnMaterialsLightList() {
        for (color in listOf(ProfileColor.Cyan, ProfileColor.Amber)) {
            val accent = accentOn(Color(color.argb), dark = false, baselineLight.surfaces)
            val ratio = contrast(accent, lerp(baselineLight.container, Color(color.argb), ProfileTint.Strong.fraction))
            assertTrue("$color: $ratio", ratio >= 4.5f)
        }
    }

    /** A color that already reads keeps its own shade in light, and dark keeps the 60% lighter one. */
    @Test
    fun aColorThatAlreadyReadsIsLeftAsItIs() {
        val purple = Color(ProfileColor.Purple.argb)
        val darkPurple = accentOn(purple, dark = true, baselineDark.surfaces)
        assertEquals(lerp(purple, Color.White, 0.6f), darkPurple)
    }

    @Test
    fun accentButtonsTakeWhiteTextInLight() {
        everyAccent { color, dark, _, accent ->
            if (!dark) assertTrue("$color: ${contrast(accent, Color.White)}", contrast(accent, Color.White) >= 4.5f)
        }
    }

    @Test
    fun theRingStandsOutFromTheTintedListAtEveryStrength() {
        everyAccent { color, dark, palette, accent ->
            for (tint in ProfileTint.entries) {
                val ratio = contrast(accent, lerp(palette.container, Color(color.argb), tint.fraction))
                assertTrue("$color $tint dark=$dark on ${palette.container}: $ratio", ratio >= 3f)
            }
        }
    }

    /**
     * The site line and section labels of the Tab list (onSurfaceVariant) on the list tinted at
     * every strength. A wallpaper's palette makes onSurfaceVariant at tone 30 in light and 80 in
     * dark, of one hue with a little chroma, sampled as the surfaces are.
     */
    @Test
    fun secondaryTextIsReadableOnTheTintedListOnAnyWallpaper() {
        val lightText = wallpaperPalettes(listOf(30f, 30f, 30f)).map { it.surface }
        val darkText = wallpaperPalettes(listOf(80f, 80f, 80f)).map { it.surface }
        for (color in ProfileColor.entries) for (tint in ProfileTint.entries) {
            val profile = Color(color.argb)
            for ((palettes, texts) in listOf(lightPalettes to lightText, darkPalettes to darkText)) for (palette in palettes) for (text in texts) {
                val ratio = contrast(text, lerp(palette.container, profile, tint.fraction))
                assertTrue("$color $tint: $text on ${palette.container}: $ratio", ratio >= 4.5f)
            }
        }
    }
}
