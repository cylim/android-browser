package app.jrny.browser.ui

import androidx.compose.ui.graphics.Color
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

    @Test
    fun theSelectedRowsRingStandsOutFromTheTintedListAtEveryStrength() {
        for (color in ProfileColor.entries) for (tint in ProfileTint.entries) for (dark in listOf(false, true)) {
            val profile = Color(color.argb)
            val list = lerp(if (dark) darkContainer else lightContainer, profile, tint.fraction)
            val ratio = contrast(accentOn(profile, dark), list)
            assertTrue("$color $tint dark=$dark: $ratio", ratio >= 3f)
        }
    }
}
