package app.jrny.browser.engine

import kotlinx.coroutines.suspendCancellableCoroutine
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.TranslationsController.RuntimeTranslation
import kotlin.coroutines.resume

/** A language the engine can translate, with its name in the person's language. */
data class TranslationLanguage(val code: String, val name: String)

/** One language's models on the device: [downloaded] or not, and their [size] in bytes. */
data class LanguageModel(val language: TranslationLanguage, val downloaded: Boolean, val size: Long)

/**
 * The engine's translations, shared by every Profile (SPEC, "Translate pages", ADR 0012). The
 * engine translates on the device with Mozilla's models, which it downloads from Remote Settings
 * only for a translation the person asked for, or a language they download here. Each call needs
 * the engine started ([Engine.runtime]) and answers null when the engine can't do it.
 */
object Translations {
    /** True when this device's engine can translate: it needs WebAssembly with SIMD. */
    suspend fun supported(): Boolean = RuntimeTranslation.isTranslationsEngineSupported().await() == true

    /** The languages pages can be translated from and to, sorted by name. */
    suspend fun languages(): Pair<List<TranslationLanguage>, List<TranslationLanguage>>? {
        val support = RuntimeTranslation.listSupportedLanguages().await() ?: return null
        fun of(list: List<org.mozilla.geckoview.TranslationsController.Language>?) =
            list.orEmpty().map { TranslationLanguage(it.code, it.localizedDisplayName ?: it.code) }.sortedBy { it.name }
        return of(support.fromLanguages) to of(support.toLanguages)
    }

    /** How many bytes translating [from] to [to] downloads first, 0 when the models are here. */
    suspend fun downloadSize(from: String, to: String): Long? = RuntimeTranslation.checkPairDownloadSize(from, to).await()

    /** Each language's models, downloaded or not, sorted by name. */
    suspend fun models(): List<LanguageModel>? = RuntimeTranslation.listModelDownloadStates().await()
        ?.mapNotNull { model ->
            val language = model.language ?: return@mapNotNull null
            LanguageModel(TranslationLanguage(language.code, language.localizedDisplayName ?: language.code), model.isDownloaded == true, model.size)
        }
        ?.sortedBy { it.language.name }

    /**
     * Makes the engine translate pages in [languages] as they load, and offer the others again,
     * whatever it held before: so it can run any number of times and ends the same.
     */
    fun translateAlways(languages: Set<String>) {
        RuntimeTranslation.getLanguageSettings().accept { held ->
            held.orEmpty().forEach { (language, setting) ->
                if (setting == RuntimeTranslation.ALWAYS && language !in languages) RuntimeTranslation.setLanguageSettings(language, RuntimeTranslation.OFFER)
            }
            languages.forEach { if (held?.get(it) != RuntimeTranslation.ALWAYS) RuntimeTranslation.setLanguageSettings(it, RuntimeTranslation.ALWAYS) }
        }
    }

    /** The engine's setting for [language]: `always`, `offer` or `never`. */
    suspend fun languageSetting(language: String): String? = RuntimeTranslation.getLanguageSetting(language).await()

    /** Downloads [code]'s models, which the person asked for. True once they are on the device. */
    suspend fun download(code: String): Boolean = manage(RuntimeTranslation.DOWNLOAD, code)

    /** Deletes [code]'s models, or every language's for null. */
    suspend fun delete(code: String?): Boolean = manage(RuntimeTranslation.DELETE, code)

    private suspend fun manage(operation: String, code: String?): Boolean {
        val options = RuntimeTranslation.ModelManagementOptions.Builder()
            .operation(operation)
            .operationLevel(if (code == null) RuntimeTranslation.ALL else RuntimeTranslation.LANGUAGE)
            .apply { if (code != null) languageToManage(code) }
            .build()
        return suspendCancellableCoroutine { done ->
            RuntimeTranslation.manageLanguageModel(options).accept({ done.resume(true) }, { done.resume(false) })
        }
    }
}

/** The result's value, or null when it fails. */
internal suspend fun <T> GeckoResult<T>.await(): T? = suspendCancellableCoroutine { done ->
    accept({ done.resume(it) }, { done.resume(null) })
}
