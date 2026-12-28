package app.jrny.browser.engine

import android.graphics.Rect
import org.json.JSONObject
import org.mozilla.geckoview.GeckoSession
import java.util.WeakHashMap

/**
 * A field of a form the engine doesn't hand to Android Autofill, by what its autocomplete
 * attribute says it holds ([token]), with its place in the page's view in pixels (SPEC,
 * "Filling forms"). [options] are a list's choices, empty for a text field.
 */
class PageField(val token: String, val kind: String, val bounds: Rect, val options: List<String>) {
    /** Android's hints for the field, which a password manager fills by. */
    val hints: Array<String> get() = PageFields.hintsOf(token)
}

/**
 * The fillable fields of the form the person is in on [site]'s page, with the one that has the
 * focus, or -1. [site] is the page's scheme and host, such as `https://shop.example`. [fill] gives fields their values, by index, while the page is the one shown.
 */
class FieldSet(val site: String, val fields: List<PageField>, val focused: Int, val fill: (Map<Int, String>) -> Unit) {
    /** Tells sets apart, so a field of an old set is never taken for one of a new set. */
    val id: Int = nextId++.and(0xFFFF)

    private companion object {
        var nextId = 1
    }
}

/**
 * The form fields each page's session reports (`assets/okapi/fields.js`), for the window's
 * Autofill root to describe to Android (PageAutofillRoot). The engine itself describes only a
 * form with a password field: GeckoView 162 sends Android a form only on "DOMFormHasPassword"
 * or a field with a datalist, and drops a sign-in form's text fields other than the username
 * (`GeckoViewAutoFillChild.sys.mjs`). Use it on the main thread.
 */
object PageFields {
    /** Hears that a session's fields changed, null for none. */
    fun interface Listener {
        fun fieldsChanged(session: GeckoSession, set: FieldSet?)
    }

    private val sets = WeakHashMap<GeckoSession, FieldSet>()
    private val listeners = WeakHashMap<Listener, Unit>()

    fun of(session: GeckoSession): FieldSet? = sets[session]

    fun report(session: GeckoSession, set: FieldSet?) {
        if (set == null && sets[session] == null) return
        if (set == null) sets.remove(session) else sets[session] = set
        listeners.keys.toList().forEach { it.fieldsChanged(session, set) }
    }

    fun listen(listener: Listener) {
        listeners[listener] = Unit
    }

    fun stopListening(listener: Listener) {
        listeners.remove(listener)
    }

    /**
     * The fields in a "fields" message from the page, or null for one that isn't. Only the
     * words Android has a hint for are kept, and at most [MAX_FIELDS] fields.
     */
    fun parse(message: JSONObject, site: String, fill: (Map<Int, String>) -> Unit): FieldSet? {
        val list = message.optJSONArray("fields") ?: return null
        if (list.length() == 0 || list.length() > MAX_FIELDS) return null
        val fields = (0 until list.length()).map { i ->
            val field = list.optJSONObject(i) ?: return null
            val token = field.optString("token").takeIf { it in HINTS } ?: return null
            val side = field.optJSONArray("bounds")?.takeIf { it.length() == 4 } ?: return null
            val options = field.optJSONArray("options")?.let { o -> (0 until minOf(o.length(), MAX_OPTIONS)).map { o.optString(it).take(200) } }.orEmpty()
            PageField(token, field.optString("kind").take(20), Rect(side.optInt(0), side.optInt(1), side.optInt(2), side.optInt(3)), options)
        }
        val focused = message.optInt("focused", -1).takeIf { it in fields.indices } ?: return null
        return FieldSet(site, fields, focused, fill)
    }

    fun hintsOf(token: String): Array<String> = HINTS[token]?.let { arrayOf(it) } ?: emptyArray()

    private const val MAX_FIELDS = 40
    private const val MAX_OPTIONS = 300

    /**
     * Each autocomplete word fields.js knows, with Android's hint for it, as AndroidX Autofill's
     * HintConstants names them, which password managers know.
     */
    private val HINTS = mapOf(
        "name" to "personName",
        "honorific-prefix" to "personNamePrefix",
        "given-name" to "personGivenName",
        "additional-name" to "personMiddleName",
        "family-name" to "personFamilyName",
        "honorific-suffix" to "personNameSuffix",
        "street-address" to "streetAddress",
        "address-line1" to "streetAddress",
        "address-line2" to "extendedAddress",
        "address-line3" to "extendedAddress",
        "address-level1" to "addressRegion",
        "address-level2" to "addressLocality",
        "address-level3" to "addressLocality",
        "country" to "addressCountry",
        "country-name" to "addressCountry",
        "postal-code" to "postalCode",
        "tel" to "phoneNumber",
        "tel-country-code" to "phoneCountryCode",
        "tel-national" to "phoneNational",
        "email" to "emailAddress",
        // Android has no hint for the name on a card: it is a person's name.
        "cc-name" to "personName",
        "cc-number" to "creditCardNumber",
        "cc-exp" to "creditCardExpirationDate",
        "cc-exp-month" to "creditCardExpirationMonth",
        "cc-exp-year" to "creditCardExpirationYear",
        "cc-csc" to "creditCardSecurityCode",
        "one-time-code" to "smsOTPCode",
    )
}
