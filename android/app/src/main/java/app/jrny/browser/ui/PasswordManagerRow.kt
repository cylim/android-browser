package app.jrny.browser.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.autofill.AutofillManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.jrny.browser.R

/**
 * The name of the password manager Android fills pages with, its Autofill service, or null when
 * none is chosen (SPEC, "Browsing features").
 */
internal fun passwordManager(context: Context): String? {
    val component = context.getSystemService(AutofillManager::class.java)?.autofillServiceComponentName ?: return null
    val packages = context.packageManager
    return runCatching { packages.getServiceInfo(component, 0).loadLabel(packages).toString() }.getOrNull()?.takeIf { it.isNotBlank() }
        ?: component.packageName
}

/**
 * Android's own list of password managers. Android 14 and later keep it on the "Passwords,
 * passkeys and accounts" page. Earlier, the request to set an Autofill service shows every one,
 * and choosing one sets it.
 */
internal fun passwordManagers(context: Context): Intent {
    val action = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) Settings.ACTION_CREDENTIAL_PROVIDER else Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE
    return Intent(action, Uri.parse("package:${context.packageName}"))
}

/** Opens Android's list of password managers, or Android's settings where it has none. */
internal fun choosePasswordManager(context: Context) {
    try {
        context.startActivity(passwordManagers(context))
    } catch (_: ActivityNotFoundException) {
        context.startActivity(Intent(Settings.ACTION_SETTINGS))
    }
}

/**
 * The Settings row that names the password manager, and says so when there is none, since Okapi
 * keeps no passwords itself. It reads Android's choice again each time Okapi comes back, as from
 * Android's settings.
 */
@Composable
internal fun PasswordManagerRow() {
    val context = LocalContext.current
    var manager by remember { mutableStateOf(passwordManager(context)) }
    LifecycleResumeEffect(Unit) {
        manager = passwordManager(context)
        onPauseOrDispose {}
    }
    Link(
        title = R.string.password_manager,
        explanation = stringResource(if (manager == null) R.string.password_manager_none_explanation else R.string.password_manager_explanation),
        value = manager ?: stringResource(R.string.password_manager_none),
        tag = "setting-password-manager",
        onClick = { choosePasswordManager(context) },
    )
}
