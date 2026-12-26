package app.jrny.browser.ui

import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import app.jrny.browser.R

/**
 * The mark beside the connection's when Autoplay kept the page's media from playing by itself
 * (SPEC, "Site permissions and Site settings"). A tap opens the site's settings, where its
 * Autoplay choice is.
 */
@Composable
fun AutoplayBlockedMark(onSiteSettings: () -> Unit) {
    val action = stringResource(R.string.site_settings)
    IconButton(
        onClick = onSiteSettings,
        modifier = Modifier
            .semantics { onClick(label = action) { onSiteSettings(); true } }
            .testTag("autoplay-blocked"),
    ) {
        Icon(JrnyIcons.VolumeOff, stringResource(R.string.autoplay_blocked))
    }
}
