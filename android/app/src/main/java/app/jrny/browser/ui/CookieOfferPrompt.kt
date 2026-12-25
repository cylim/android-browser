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
 * The Start Page's offer to hide cookie notices (SPEC, "uBlock Origin, installed by default"),
 * as a bar over a page, for a person who never sees a Start Page. As there, "Keep them" and "Hide
 * them" are buttons of the same kind and size, and either answer ends the offer for good.
 */
@Composable
fun CookieOfferPrompt(answer: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.inverseSurface,
        shape = RoundedCornerShape(12.dp),
        shadowElevation = 6.dp,
        // Read out when it appears, as the other bars over a page are.
        modifier = modifier.widthIn(max = 480.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("cookie-offer-prompt"),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.cookie_offer_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.cookie_offer_text), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    Triple(R.string.cookie_offer_keep, "cookie-bar-keep", false),
                    Triple(R.string.cookie_offer_hide, "cookie-bar-hide", true),
                ).forEach { (label, tag, hide) ->
                    TextButton(onClick = { answer(hide) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(tag)) {
                        Text(stringResource(label), color = MaterialTheme.colorScheme.inversePrimary, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}
