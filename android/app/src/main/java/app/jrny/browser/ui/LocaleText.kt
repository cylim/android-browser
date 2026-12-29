package app.jrny.browser.ui

import android.icu.text.ListFormatter
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import app.jrny.browser.R
import java.util.Locale

/**
 * Text joined from parts the way the app's language joins them (SPEC, "Languages"): no sentence is
 * built by gluing words in English order, so each language keeps its own commas and "and".
 */

/** The app's language now, which follows Android's per-app language. */
@Composable
private fun locale(): Locale = LocalConfiguration.current.locales[0]

/** [items] as one list in the app's language: "a, b and c" in English, "a、b、c" in Japanese. */
@Composable
fun andList(items: List<String>): String = andList(locale(), items)

/** [andList] for a [locale], outside composition. */
fun andList(locale: Locale, items: List<String>): String = ListFormatter.getInstance(locale).format(items)

/**
 * [items] as alternatives: "a, b or c". Android 13 and later know each language's "or"; before
 * that, the last two are joined by the app's own "or" and the rest by the language's comma.
 */
@Composable
fun orList(items: List<String>): String = when {
    items.size < 2 -> items.joinToString()
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
        ListFormatter.getInstance(locale(), ListFormatter.Type.OR, ListFormatter.Width.WIDE).format(items)
    else -> orListBefore13(
        items,
        joined = { first, next -> stringResource(R.string.list_joined, first, next) },
        or = { rest, last -> stringResource(R.string.link_wrapper_parameters_or, rest, last) },
    )
}

/**
 * [orList] on Android 12 and earlier: [or] joins the last item to the others, which [joined] joins
 * with the language's own comma, as the translations of `list_joined` give it.
 */
@Composable
internal fun orListBefore13(items: List<String>, joined: @Composable (String, String) -> String, or: @Composable (String, String) -> String): String {
    var rest = items.first()
    for (item in items.subList(1, items.size - 1)) rest = joined(rest, item)
    return or(rest, items.last())
}

/** Two details of one row, side by side: "github.com · Switch to Tab". */
@Composable
fun details(vararg parts: String?): String =
    parts.filterNot { it.isNullOrEmpty() }.map { it!! }.reduceOrNull { first, second -> stringResource(R.string.two_details, first, second) }.orEmpty()
