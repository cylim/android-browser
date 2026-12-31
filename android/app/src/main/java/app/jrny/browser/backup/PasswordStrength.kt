package app.jrny.browser.backup

/**
 * Whether a password for an encrypted file is one people guess first (SPEC, "Backup"). Whoever has
 * the file can try passwords without limit, on their own computer, so [BackupFile.MIN_PASSWORD_LENGTH]
 * alone doesn't do. It only warns: the person may join a sync whose passphrase is set already.
 */
object PasswordStrength {
    /** From this length on, even one word is long enough to be left alone. */
    private const val LONG = 16

    /** One word, with a few digits or signs around it, such as "Password1!" or "123okapi". */
    private val ONE_WORD = Regex("""[^\p{L}\p{M}]{0,4}[\p{L}\p{M}]+[^\p{L}\p{M}]{0,4}""")
    private const val MIN_DIFFERENT = 5

    /** Scripts often written without spaces, so an unbroken run of letters can be many words. */
    private val WORDS_WITHOUT_SPACES = setOf(
        Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA,
        Character.UnicodeScript.HANGUL, Character.UnicodeScript.THAI,
    )

    private fun isOneWord(password: String) = ONE_WORD.matches(password) &&
        password.codePoints().noneMatch { Character.UnicodeScript.of(it) in WORDS_WITHOUT_SPACES }

    fun isEasy(password: String): Boolean = password.length < LONG &&
        (password.none(Char::isLetter) || isOneWord(password) || password.lowercase().toSet().size < MIN_DIFFERENT)
}
