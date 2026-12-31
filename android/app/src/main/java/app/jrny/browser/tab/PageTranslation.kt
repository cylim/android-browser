package app.jrny.browser.tab

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.TranslationsController.SessionTranslation

/**
 * What the engine says of the shown page's language, and its translation (SPEC, "Translate
 * pages"). Language codes are BCP 47 tags, such as `fr` or `zh-Hans`.
 */
data class TranslationStatus(
    /** The page's language, from its `lang` and its text, or null when the engine can't tell. */
    val page: String?,
    /** The language the person reads, from Android's languages. */
    val person: String?,
    /** True when the engine can translate from [page]. */
    val supported: Boolean,
    /** The languages the page is being translated from and to, or null while it shows as it came. */
    val translation: Pair<String, String>? = null,
    /** True once the translated text shows. */
    val translated: Boolean = false,
    /** True when the last translation failed. */
    val failed: Boolean = false,
) {
    /** True when the page is in another language than the person's, one the engine can translate from. */
    val foreign: Boolean
        get() = supported && page != null && person != null && !sameLanguage(page, person)

    companion object {
        /** True when [a] and [b] name the same language, such as `en` and `en-GB`. */
        fun sameLanguage(a: String, b: String): Boolean =
            a.substringBefore('-').equals(b.substringBefore('-'), ignoreCase = true)
    }
}

/**
 * A Tab's page translation, done on the device by the engine (SPEC, "Translate pages"). The page's
 * text never leaves it. [session] gives the Tab's page session, the only one whose news counts.
 */
class PageTranslation(
    private val session: () -> GeckoSession,
    /** False for a page of a site the Profile never translates, whose offer doesn't show. */
    private val offers: () -> Boolean = { true },
) {
    /** The shown page's languages and translation, or null until the engine has looked at it. */
    var status: TranslationStatus? by mutableStateOf(null)
        private set

    /** True once the engine offers to translate the shown page, until the person answers or the page changes. */
    var offered by mutableStateOf(false)
        private set

    /** True once the person closed the note about the page's translation, until the page changes or is translated again. */
    var noteClosed by mutableStateOf(false)
        private set

    /** Set on every page session: the engine reports the page's languages and its translation here. */
    val delegate = object : SessionTranslation.Delegate {
        override fun onOfferTranslate(session: GeckoSession) {
            if (session == session() && offers()) offered = true
        }

        override fun onTranslationStateChange(session: GeckoSession, state: SessionTranslation.TranslationState?) {
            if (state == null) return
            if (session != session()) return
            val languages = state.detectedLanguages
            val pair = state.requestedTranslationPair
            status = TranslationStatus(
                page = languages?.docLangTag,
                person = languages?.userLangTag,
                supported = languages?.isDocLangTagSupported == true,
                translation = pair?.let { (it.fromLanguage ?: "") to (it.toLanguage ?: "") },
                translated = pair != null && state.hasVisibleChange == true,
                failed = state.error != null,
            )
        }
    }

    /** Translates the page from [from] to [to]. The engine downloads the languages' models it lacks first. */
    fun translate(from: String, to: String): GeckoResult<out Void> {
        offered = false
        noteClosed = false
        val options = SessionTranslation.TranslationOptions.Builder().downloadModel(true).build()
        val page = session()
        val result: GeckoResult<out Void> = page.sessionTranslation?.translate(from, to, options) ?: GeckoResult.fromValue(null)
        // A translation the engine refuses, such as one whose models can't download, says so.
        result.accept({}, { if (page == session()) status = (status ?: TranslationStatus(from, to, true)).copy(failed = true) })
        return result
    }

    /** Shows the page as it came. The engine loads it again to do that. */
    fun showOriginal() {
        session().sessionTranslation?.restoreOriginalPage()
    }

    /** The person answered the offer, or closed it. */
    fun dismissOffer() {
        offered = false
    }

    /** The person closed the note about the translation. */
    fun closeNote() {
        noteClosed = true
    }

    /** A new page starts, or the session was replaced: what was known belongs to the page before. */
    fun reset() {
        status = null
        offered = false
        noteClosed = false
    }
}
