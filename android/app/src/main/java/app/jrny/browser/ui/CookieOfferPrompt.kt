package app.jrny.browser.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.jrny.browser.R

/**
 * A question Okapi asks once, on the Start Page, or over a page for a person who never sees one,
 * and never in a Private Tab. Its two answers are of the same kind and size, so neither is the
 * one the page leans to, and either ends the offer for good. [prefix] names its test tags.
 */
enum class OneTimeOffer(val title: Int, val text: Int, val no: Int, val yes: Int, val prefix: String, val noTag: String, val yesTag: String, val more: Int? = null) {
    /** To hide cookie notices, for an install from before "Hide cookie notices" (SPEC, "Cookie notices"). "Hide them" turns it on. */
    CookieNotices(R.string.cookie_offer_title, R.string.cookie_offer_text, R.string.cookie_offer_keep, R.string.cookie_offer_hide, "cookie", "keep", "hide"),

    /** To turn on "Check for new versions" (SPEC, "About"). */
    Updates(R.string.update_offer_title, R.string.update_offer_text, R.string.update_offer_no, R.string.update_offer_yes, "update", "no", "yes"),

    /** The same in the GitHub build, with a third answer that also turns on "Install new versions" (ADR 0020). Its tag ends in "install". */
    UpdatesAndInstall(R.string.update_offer_title, R.string.update_offer_install_text, R.string.update_offer_no, R.string.update_offer_yes, "update", "no", "yes", R.string.update_offer_install),
}

/**
 * The answers to [offer], each with its label, test tag and action: no and yes, then the third
 * ([OneTimeOffer.more]) when [more] answers it. Its tags start with [where].
 */
fun OneTimeOffer.answers(where: String, answer: (Boolean) -> Unit, more: (() -> Unit)?): List<Triple<Int, String, () -> Unit>> = listOfNotNull(
    Triple(no, "$prefix-$where-$noTag") { answer(false) },
    Triple(yes, "$prefix-$where-$yesTag") { answer(true) },
    this.more?.let { label -> more?.let { Triple(label, "$prefix-$where-install", it) } },
)

/** [offer] as a bar over a page. True answers yes; [more] answers the third, where there is one. */
@Composable
fun OfferPrompt(offer: OneTimeOffer, answer: (Boolean) -> Unit, modifier: Modifier = Modifier, more: (() -> Unit)? = null) {
    Surface(
        color = MaterialTheme.colorScheme.inverseSurface,
        shape = RoundedCornerShape(12.dp),
        shadowElevation = 6.dp,
        // Read out when it appears, as the other bars over a page are.
        modifier = modifier.widthIn(max = 480.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("${offer.prefix}-offer-prompt"),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // The column ends 8dp in for the buttons' own inset; the text keeps 16dp, as at the start.
            Text(stringResource(offer.title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(end = 8.dp).semantics { heading() })
            Text(stringResource(offer.text), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(end = 8.dp))
            val answers = offer.answers("bar", answer, more)
            @Composable
            fun Answer(label: Int, tag: String, onClick: () -> Unit, modifier: Modifier) {
                TextButton(onClick = onClick, modifier = modifier.heightIn(min = 48.dp).testTag(tag)) {
                    Text(stringResource(label), color = MaterialTheme.colorScheme.inversePrimary, textAlign = TextAlign.Center)
                }
            }
            // Two answers side by side; three under each other, all of one width.
            if (answers.size == 2) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    answers.forEach { (label, tag, onClick) -> Answer(label, tag, onClick, Modifier.weight(1f)) }
                }
            } else {
                answers.forEach { (label, tag, onClick) -> Answer(label, tag, onClick, Modifier.fillMaxWidth()) }
            }
        }
    }
}
