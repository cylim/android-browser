package app.jrny.browser.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.jrny.browser.R
import app.jrny.browser.profile.Profile
import app.jrny.browser.push.Distributor

/**
 * Whether a site [profile] allows can notify it while all the site's pages are closed: a
 * distributor is chosen and still installed, and the Profile takes push and has no lock (SPEC, "Push").
 */
fun pushReaches(profile: Profile, chosen: String?, installed: List<Distributor>): Boolean =
    chosen != null && installed.any { it.packageName == chosen } && profile.push && !profile.locked

/**
 * Shown once the person allowed [site] notifications in a Profile push doesn't reach: they show
 * only while one of its pages is open, and "Turn on push" opens the Push dialog at once.
 */
@Composable
fun PushHintPrompt(site: String, onTurnOn: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    PagePrompt(
        text = stringResource(R.string.push_hint, site),
        action = stringResource(R.string.push_turn_on),
        onAction = onTurnOn,
        onDismiss = onDismiss,
        tag = "push-hint",
        modifier = modifier,
    )
}
