package app.jrny.browser.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import app.jrny.browser.profile.ProfileColor
import app.jrny.browser.profile.ProfileTint
import app.jrny.browser.ui.theme.accentOn
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every Profile color is readable where the browser uses it (WCAG 2.2, 1.4.3 and 1.4.11). */
class ProfileColorContrastTest {

    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }

    // Material 3's baseline surfaces. The device's own palette is close to these.
    private val lightSurface = Color(0xFFFEF7FF)
    private val lightContainer = Color(0xFFF3EDF7)
    private val darkContainer = Color(0xFF211F26)

    @Test
    fun textAndButtonsInAProfilesColorAreReadableOnALightSurface() {
        for (color in ProfileColor.entries) {
            val accent = accentOn(Color(color.argb), dark = false)
            assertTrue("$color on white: ${contrast(accent, Color.White)}", contrast(accent, Color.White) >= 4.5f)
            assertTrue("$color on the surface: ${contrast(accent, lightSurface)}", contrast(accent, lightSurface) >= 4.5f)
        }
    }

    /**
     * Surfaces as the device's own palette makes them from any wallpaper: Material 3's dynamic
     * schemes take them from tones of one hue with a little chroma. Accent text sits on the light
     * surfaces from tone 92 (dialogs, surfaceContainerHigh) to 98 and the dark ones from 6 to 22,
     * and the Tab list is surfaceContainer, tone 94 or 12, tinted. Sampled every 15 degrees of
     * hue with up to 16 of chroma, more than the vibrant scheme gives its surfaces.
     */
    private fun wallpaperSurfaces(tones: List<Float>): List<Color> = buildList {
        for (tone in tones) for (hue in 0 until 360 step 15) for (chroma in listOf(0f, 8f, 16f)) {
            val radians = Math.toRadians(hue.toDouble())
            add(Color(tone, (chroma * Math.cos(radians)).toFloat(), (chroma * Math.sin(radians)).toFloat(), colorSpace = ColorSpaces.CieLab).convert(ColorSpaces.Srgb))
        }
    }

    private val lightSurfaces = wallpaperSurfaces(listOf(92f, 94f, 96f, 98f))
    private val darkSurfaces = wallpaperSurfaces(listOf(6f, 10f, 12f, 17f, 22f))
    private val lightLists = wallpaperSurfaces(listOf(94f))
    private val darkLists = wallpaperSurfaces(listOf(12f))

    @Test
    fun aProfilesAccentIsReadableOnTheSurfacesOfAnyWallpaperLightOrDark() {
        for (color in ProfileColor.entries) {
            val profile = Color(color.argb)
            for ((dark, surfaces) in listOf(false to lightSurfaces, true to darkSurfaces)) for (surface in surfaces) {
                val ratio = contrast(accentOn(profile, dark), surface)
                assertTrue("$color dark=$dark on $surface: $ratio", ratio >= 4.5f)
            }
        }
    }

    @Test
    fun theRingStandsOutFromTheTintedListOnAnyWallpaper() {
        for (color in ProfileColor.entries) for (tint in ProfileTint.entries) {
            val profile = Color(color.argb)
            for ((dark, surfaces) in listOf(false to lightLists, true to darkLists)) for (surface in surfaces) {
                val ratio = contrast(accentOn(profile, dark), lerp(surface, profile, tint.fraction))
                assertTrue("$color $tint dark=$dark on $surface: $ratio", ratio >= 3f)
            }
        }
    }

    @Test
    fun theSelectedRowsRingStandsOutFromTheTintedListAtEveryStrength() {
        for (color in ProfileColor.entries) for (tint in ProfileTint.entries) for (dark in listOf(false, true)) {
            val profile = Color(color.argb)
            val list = lerp(if (dark) darkContainer else lightContainer, profile, tint.fraction)
            val ratio = contrast(accentOn(profile, dark), list)
            assertTrue("$color $tint dark=$dark: $ratio", ratio >= 3f)
        }
    }

    /**
     * The site line and section labels of the Tab list (onSurfaceVariant) on the list tinted at
     * every strength. A wallpaper's palette makes onSurfaceVariant at tone 30 in light and 80 in
     * dark, of one hue with a little chroma, sampled as the surfaces are.
     */
    @Test
    fun secondaryTextIsReadableOnTheTintedListOnAnyWallpaper() {
        val lightText = wallpaperSurfaces(listOf(30f))
        val darkText = wallpaperSurfaces(listOf(80f))
        for (color in ProfileColor.entries) for (tint in ProfileTint.entries) {
            val profile = Color(color.argb)
            for ((lists, texts) in listOf(lightLists to lightText, darkLists to darkText)) for (surface in lists) for (text in texts) {
                val ratio = contrast(text, lerp(surface, profile, tint.fraction))
                assertTrue("$color $tint: $text on $surface: $ratio", ratio >= 4.5f)
            }
        }
    }
}
