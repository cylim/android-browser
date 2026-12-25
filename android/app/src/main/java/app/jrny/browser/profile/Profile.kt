package app.jrny.browser.profile

/**
 * An isolated browsing identity (GLOSSARY): its own web data, Tabs, history, bookmarks and
 * downloads. [id] names its web data store on disk and never changes (ADR 0004); the name and
 * the look are only how the person tells Profiles apart.
 */
data class Profile(
    val id: ProfileId,
    val name: String,
    val color: ProfileColor,
    val icon: ProfileIcon,
    /** An emoji shown on the avatar in the icon's place, or null to show [icon]. */
    val emoji: String? = null,
    val tint: ProfileTint = ProfileTint.Medium,
    /** Whether it opens only with the person's fingerprint, face or screen lock (SPEC, "Locks"). */
    val locked: Boolean = false,
    /** Whether its sites may push notifications while none of their pages is open (SPEC, "Push"). */
    val push: Boolean = false,
    /** Whether its Tabs close and its web data and history go each time Okapi closes (SPEC, "Clear when Okapi closes"). */
    val clearOnClose: Boolean = false,
) {
    val look: ProfileLook get() = ProfileLook(color, icon, emoji, tint)
}

/**
 * How a Profile looks (SPEC, "Profiles"): its color, which also colors the browser while the
 * Profile is active, how strongly it does, and what its avatar shows.
 */
data class ProfileLook(
    val color: ProfileColor = ProfileColor.Teal,
    val icon: ProfileIcon = ProfileIcon.Person,
    val emoji: String? = null,
    val tint: ProfileTint = ProfileTint.Medium,
)

/**
 * The colors a Profile can have. Each is dark enough for a white icon on top, and for text and
 * buttons in its color on a light surface (4.5:1), down to the tone 92 of a dialog in any wallpaper's palette.
 */
enum class ProfileColor(val argb: Long) {
    Blue(0xFF1E5AC8),
    Indigo(0xFF3949AB),
    Purple(0xFF6A1B9A),
    Pink(0xFFAD1457),
    Red(0xFFB71C1C),
    Orange(0xFFB23209),
    Amber(0xFF945500),
    Green(0xFF276C2B),
    Teal(0xFF006B5F),
    Cyan(0xFF006F7A),
    Brown(0xFF6D4C41),
    Slate(0xFF455A64),
    ;

    companion object {
        /** The color called [name], or null for none or a name this version doesn't know, as a backup or another device may give. */
        fun named(name: String?): ProfileColor? = entries.firstOrNull { it.name == name }
    }
}

/**
 * How strongly a Profile's color tints the browser's own surfaces: [fraction] of the way from
 * the plain surface to the color.
 */
enum class ProfileTint(val fraction: Float) { Soft(0.05f), Medium(0.10f), Strong(0.20f) }

/** Rules for the emoji on a Profile's avatar. */
object ProfileEmoji {
    /** Offered in the editor. Any other emoji can be typed. */
    val suggested = listOf(
        "🏠", "💼", "🎓", "🛒", "✈️", "🎮", "🎵", "📚", "💰", "🧪", "🛠️", "🎨",
        "⚽", "🍳", "🌱", "🐶", "🚀", "🧳", "📷", "💡", "❤️", "⭐", "🔒", "🌍",
    )

    /**
     * The one emoji to store from what was typed: its first character as a person sees it, which
     * can be several code points (a flag, a family, a skin tone). Null when there is none, or
     * when it is plain text.
     */
    fun clean(input: String): String? {
        val text = input.trim()
        if (text.isEmpty()) return null
        val breaks = java.text.BreakIterator.getCharacterInstance()
        breaks.setText(text)
        val first = text.substring(0, breaks.next())
        val points = first.codePoints().toArray()
        // A digit under a keycap mark is an emoji. Any other letter or digit, in any script, is text.
        val keycap = KEYCAP in points
        val written = !keycap && points.any(Character::isLetterOrDigit)
        val picture = keycap || points.any { it >= PICTOGRAPHS || it in SYMBOLS || it in SINGLES }
        return first.takeIf { !written && picture && it.length <= MAX_LENGTH }
    }

    private const val KEYCAP = 0x20E3

    /** From here up are the emoji blocks: pictographs, faces, transport, flags' letters. */
    private const val PICTOGRAPHS = 0x1F000

    /** Arrows, technical and miscellaneous symbols and dingbats: where ❤, ⭐ and ⚽ live. */
    private val SYMBOLS = 0x2190..0x2BFF

    /** Emoji that sit alone among other characters: ‼ ⁉ ™ ℹ 〰 〽 ㊗ ㊙. */
    private val SINGLES = setOf(0x203C, 0x2049, 0x2122, 0x2139, 0x3030, 0x303D, 0x3297, 0x3299)

    /** The longest sequence stored: enough for a family of four with skin tones. */
    const val MAX_LENGTH = 32
}

/** The icons a Profile can have. The UI maps each to a Material icon. */
enum class ProfileIcon { Person, Home, Build, Email, ShoppingCart, Star, Favorite, Face }

/** Rules for a Profile's name. */
object ProfileName {
    const val MAX_LENGTH = 40

    /** The name to store, trimmed, or null when [input] can't be a name (blank, or too long). */
    fun clean(input: String): String? = input.trim().takeIf { it.isNotEmpty() && it.length <= MAX_LENGTH }
}
