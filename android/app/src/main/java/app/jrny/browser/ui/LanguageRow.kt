package app.jrny.browser.ui

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import app.jrny.browser.R

/**
 * The Settings row that opens Android's language screen for Okapi (SPEC, "Languages"), with the
 * language the app shows now. Android 10 to 12 have no per-app language, so there the row is left out and
 * Okapi follows the device's language.
 */
@Composable
internal fun LanguageRow() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    Link(
        title = R.string.language,
        explanation = stringResource(R.string.language_explanation),
        value = languageName(locale),
        tag = "setting-language",
    ) {
        context.startActivity(Intent(Settings.ACTION_APP_LOCALE_SETTINGS, "package:${context.packageName}".toUri()))
    }
}

/**
 * A language's own name, without its region where Okapi has one translation for it: "Deutsch", not
 * "Deutsch (Deutschland)". Chinese and Portuguese keep theirs, as Okapi has two of one and one region of the other.
 */
internal fun languageName(locale: java.util.Locale): String {
    val name = if (locale.language in REGIONAL) locale.getDisplayName(locale) else locale.getDisplayLanguage(locale)
    return name.replaceFirstChar { it.titlecase(locale) }
}

private val REGIONAL = setOf("zh", "pt")
