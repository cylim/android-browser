package app.jrny.browser.ui.theme

import android.content.Context
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import app.jrny.browser.profile.ProfileTint
import app.jrny.browser.settings.ThemeChoice

/** Whether [this] choice means dark right now: its own answer, or the device's. */
@Composable
fun ThemeChoice.isDark(): Boolean = when (this) {
    ThemeChoice.System -> isSystemInDarkTheme()
    ThemeChoice.Light -> false
    ThemeChoice.Dark -> true
}

/**
 * The colors of the browser while a Profile with [color] is active: the app's own, with the
 * accents taken from the Profile, so the selected choices, switches, buttons and links are in
 * its color too, as [accentOn] makes it readable on the app's surfaces tinted at any strength.
 */
@Composable
fun ProfileTheme(color: Color, content: @Composable () -> Unit) {
    val base = MaterialTheme.colorScheme
    val dark = base.surface.luminance() < 0.5f
    val accent = animateColorAsState(color, tween(250), label = "profile accent").value
    val colors = if (dark) {
        base.copy(
            primary = accentOn(accent, dark = true, base.accentSurfaces()),
            onPrimary = lerp(accent, Color.Black, 0.55f),
            primaryContainer = lerp(base.surface, accent, 0.4f),
            onPrimaryContainer = lerp(accent, Color.White, 0.85f),
            secondaryContainer = lerp(base.surface, accent, 0.28f),
            onSecondaryContainer = lerp(accent, Color.White, 0.88f),
            inversePrimary = accent,
        )
    } else {
        base.copy(
            primary = accentOn(accent, dark = false, base.accentSurfaces()),
            onPrimary = Color.White,
            primaryContainer = lerp(base.surface, accent, 0.18f),
            onPrimaryContainer = lerp(accent, Color.Black, 0.45f),
            secondaryContainer = lerp(base.surface, accent, 0.12f),
            onSecondaryContainer = lerp(accent, Color.Black, 0.5f),
            inversePrimary = lerp(accent, Color.White, 0.6f),
        )
    }
    MaterialTheme(colorScheme = colors, content = content)
}

/**
 * Material's type scale, at large text in a language of long compound words (German, Dutch,
 * Polish, Russian, Turkish) with words that do not fit on a line hyphenated, so a long German or
 * Dutch word at 200% font size breaks between syllables and not after whatever letter reached the
 * edge. Other languages break between words. At normal text sizes every word fits a line, and
 * the engine would still hyphenate one that fits whole on the next, such as a Profile's name in a
 * dialog ("Per-sonal"): there text breaks between words. Headlines, such as a dialog's title,
 * always break between words, as do labels, of menu items and buttons: their few long lines would
 * otherwise hyphenate a word that fits whole on the next line.
 */
private fun wrapping(hyphenate: Boolean): Typography = Typography().run {
    fun TextStyle.wraps() = copy(hyphens = if (hyphenate) Hyphens.Auto else Hyphens.None, lineBreak = LineBreak.Paragraph)
    fun TextStyle.heads() = copy(hyphens = Hyphens.None, lineBreak = LineBreak.Heading)
    Typography(
        displayLarge.heads(), displayMedium.heads(), displaySmall.heads(),
        headlineLarge.heads(), headlineMedium.heads(), headlineSmall.heads(),
        titleLarge.wraps(), titleMedium.wraps(), titleSmall.wraps(),
        bodyLarge.wraps(), bodyMedium.wraps(), bodySmall.wraps(),
        // Labels of menu items and buttons are a few words: a word that fits on the next line moves whole.
        labelLarge.heads(), labelMedium.heads(), labelSmall.heads(),
    )
}

private val Wrapping = wrapping(hyphenate = false)
private val LargeWrapping = wrapping(hyphenate = true)

/** From this text scale on, words that don't fit a line are hyphenated, in the languages that need it. */
private const val HYPHENATE_FROM_SCALE = 1.3f

/**
 * The browser's accent for a Profile's [color], for text and buttons on the app's surfaces
 * [behind] ([accentSurfaces]) and on each of them tinted by the Profile at its strongest, as the
 * Tab list, the Tab Overview and the Start Page's cards are: on a light surface the color as it
 * is, on a dark one lightened by 60%, and either taken on toward black or white in small steps
 * until it reads at 4.5:1 on all of them (WCAG 2.2, 1.4.3).
 */
fun accentOn(color: Color, dark: Boolean, behind: List<Color>): Color {
    val all = behind + behind.map { lerp(it, color, ProfileTint.Strong.fraction) }
    val toward = if (dark) Color.White else Color.Black
    var share = if (dark) 0.6f else 0f
    while (share < 1f) {
        val accent = lerp(color, toward, share)
        if (all.all { contrast(accent, it) >= MIN_TEXT_CONTRAST }) return accent
        share += 0.02f
    }
    return toward
}

/** The surfaces the browser puts accent text on: pages and lists, and dialogs. */
fun ColorScheme.accentSurfaces(): List<Color> = listOf(surface, surfaceContainer, surfaceContainerHigh)

/** WCAG's contrast ratio of two colors, from 1 to 21. */
fun contrast(a: Color, b: Color): Float {
    val (darker, lighter) = listOf(a.luminance(), b.luminance()).sorted()
    return (lighter + 0.05f) / (darker + 0.05f)
}

/** What WCAG 1.4.3 asks of text under 18 points. */
const val MIN_TEXT_CONTRAST = 4.5f

/**
 * The app's colors, from the device's own palette, light or dark as [theme] says. Android 10 and
 * 11 have no palette for apps, so there they are Okapi's own, from the cream and brown of its mark.
 */
@Composable
fun JrnyTheme(theme: ThemeChoice = ThemeChoice.System, content: @Composable () -> Unit) {
    val large = androidx.compose.ui.platform.LocalDensity.current.fontScale >= HYPHENATE_FROM_SCALE
    val typography = if (large && LocalContext.current.resources.getBoolean(app.jrny.browser.R.bool.hyphenate_large_text)) LargeWrapping else Wrapping
    MaterialTheme(colorScheme = appColors(LocalContext.current, theme.isDark()), typography = typography, content = content)
}

/** The colors [JrnyTheme] gives the app, for what is drawn outside Compose too, such as Okapi's error pages. */
fun appColors(context: Context, dark: Boolean): ColorScheme = when {
    Build.VERSION.SDK_INT < 31 -> if (dark) OkapiDark else OkapiLight
    dark -> dynamicDarkColorScheme(context)
    else -> dynamicLightColorScheme(context)
}

private val OkapiLight = lightColorScheme(
    primary = Color(0xFF6D4C35), onPrimary = Color.White,
    primaryContainer = Color(0xFFF5DCC6), onPrimaryContainer = Color(0xFF3B2A1E),
    secondary = Color(0xFF6F5B4B), onSecondary = Color.White,
    secondaryContainer = Color(0xFFF5EFE4), onSecondaryContainer = Color(0xFF3B2A1E),
    background = Color(0xFFFFFBF8), onBackground = Color(0xFF1F1A16),
    surface = Color(0xFFFFFBF8), onSurface = Color(0xFF1F1A16),
    surfaceVariant = Color(0xFFF1E6DB), onSurfaceVariant = Color(0xFF50443B),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFBF3EC),
    surfaceContainer = Color(0xFFF5EDE5), surfaceContainerHigh = Color(0xFFEFE7DF),
    surfaceContainerHighest = Color(0xFFE9E1D9),
    outline = Color(0xFF82746A), outlineVariant = Color(0xFFD4C4B8),
)

private val OkapiDark = darkColorScheme(
    primary = Color(0xFFE3BFA3), onPrimary = Color(0xFF3F2A1A),
    primaryContainer = Color(0xFF57402D), onPrimaryContainer = Color(0xFFF5DCC6),
    secondary = Color(0xFFDAC2B0), onSecondary = Color(0xFF3D2E22),
    secondaryContainer = Color(0xFF54443A), onSecondaryContainer = Color(0xFFF5EFE4),
    background = Color(0xFF18120E), onBackground = Color(0xFFEDE0D7),
    surface = Color(0xFF18120E), onSurface = Color(0xFFEDE0D7),
    surfaceVariant = Color(0xFF50443B), onSurfaceVariant = Color(0xFFD4C4B8),
    surfaceContainerLowest = Color(0xFF120D0A), surfaceContainerLow = Color(0xFF201A16),
    surfaceContainer = Color(0xFF251E19), surfaceContainerHigh = Color(0xFF302823),
    surfaceContainerHighest = Color(0xFF3B332D),
    outline = Color(0xFF9D8E83), outlineVariant = Color(0xFF50443B),
)
