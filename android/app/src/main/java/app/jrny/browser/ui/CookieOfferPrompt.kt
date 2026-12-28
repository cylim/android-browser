package app.jrny.browser.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
enum class OneTimeOffer(val title: Int, val text: Int, val no: Int, val yes: Int, val prefix: String, val noTag: String, val yesTag: String) {
    /** To hide cookie notices, for an install from before "Hide cookie notices" (SPEC, "Cookie notices"). "Hide them" turns it on. */
    CookieNotices(R.string.cookie_offer_title, R.string.cookie_offer_text, R.string.cookie_offer_keep, R.string.cookie_offer_hide, "cookie", "keep", "hide"),

    /** To turn on "Check for new versions" (SPEC, "About"). */
    Updates(R.string.update_offer_title, R.string.update_offer_text, R.string.update_offer_no, R.string.update_offer_yes, "update", "no", "yes"),
}

/** [offer] as a bar over a page. True answers yes. */
@Composable
fun OfferPrompt(offer: OneTimeOffer, answer: (Boolean) -> Unit, modifier: Modifier = Modifier) {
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    Triple(offer.no, "${offer.prefix}-bar-${offer.noTag}", false),
                    Triple(offer.yes, "${offer.prefix}-bar-${offer.yesTag}", true),
                ).forEach { (label, tag, yes) ->
                    TextButton(onClick = { answer(yes) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(tag)) {
                        Text(stringResource(label), color = MaterialTheme.colorScheme.inversePrimary, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}
