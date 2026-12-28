package app.jrny.browser.tab

/**
 * The realm, the site's own words, in the engine's HTTP sign-in message. The engine writes the
 * message in the device's language, and each language quotes the realm its own way: “…” in
 * English, « … » in French, „…” in Polish, ‘…’ in Dutch, 「…」 in Traditional Chinese, some with
 * words after it. The realm is what stands between the first opening quote and the last closing
 * one, so a realm with quotes of its own stays whole.
 */
object SignInRealm {
    private const val QUOTES = "“”\"«»„‘’「」"
    private val REALM = Regex("[“\"«„‘”「]+[\\s\\u00a0\\u202f]?([\\s\\S]*?)[\\s\\u00a0\\u202f]?[”\"»“’」][^$QUOTES]*$")

    /** The realm in [message], or empty when it names none. */
    fun of(message: String?): String = message?.let { REALM.find(it) }?.groupValues?.get(1).orEmpty()
}
