package app.jrny.browser.ui

import android.app.role.RoleManager
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.jrny.browser.R

/**
 * The Settings row for the default browser (SPEC, "Incoming Links"). While Okapi isn't the default, it
 * shows Android's own dialog that makes it the default. Once it is, or where Android has no such
 * dialog, it opens Android's default apps screen, where the person can choose another browser.
 */
@Composable
internal fun DefaultBrowserRow() {
    val context = LocalContext.current
    val roles = remember { context.getSystemService(RoleManager::class.java) }
    val canAsk = remember { roles?.isRoleAvailable(RoleManager.ROLE_BROWSER) == true }
    var isDefault by remember { mutableStateOf(roles?.isRoleHeld(RoleManager.ROLE_BROWSER) == true) }
    // Both screens come back here, so the row says what the person chose there.
    val open = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        isDefault = roles?.isRoleHeld(RoleManager.ROLE_BROWSER) == true
    }
    Link(
        title = R.string.default_browser,
        explanation = stringResource(if (isDefault) R.string.default_browser_on else R.string.default_browser_off),
        value = "",
        tag = "setting-default-browser",
    ) {
        val intent = roles?.takeIf { canAsk && !isDefault }?.createRequestRoleIntent(RoleManager.ROLE_BROWSER)
            ?: Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
        runCatching { open.launch(intent) }
    }
}
