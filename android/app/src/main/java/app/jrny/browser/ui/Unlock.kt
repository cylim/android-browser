package app.jrny.browser.ui

import android.app.Activity
import android.app.KeyguardManager
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.profile.Lock

/** Asks the person to prove it is them, with their fingerprint, face or screen lock (SPEC, "Locks"). */
interface Authenticator {
    /** Whether the device has a screen lock, without which a lock would keep nobody out. */
    val available: Boolean

    /** Shows Android's prompt titled [title], and runs [onUnlocked] once the person passes it. */
    fun ask(title: String, onUnlocked: () -> Unit)
}

/**
 * Android's own prompt: a fingerprint or face the device knows, or the screen lock's PIN, pattern or password.
 * [confirm] shows the screen lock's own check and runs its callback when the person passes it.
 */
private class PlatformAuthenticator(
    private val context: Context,
    private val confirm: (Intent, () -> Unit) -> Unit,
) : Authenticator {
    private val biometrics = context.getSystemService(BiometricManager::class.java)

    override val available: Boolean get() = if (Build.VERSION.SDK_INT >= 30) {
        biometrics.canAuthenticate(ALLOWED) != BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED
    } else {
        context.getSystemService(KeyguardManager::class.java).isDeviceSecure
    }

    override fun ask(title: String, onUnlocked: () -> Unit) {
        // With the screen lock gone there is nothing to check against, and removing it took the
        // screen lock itself, so whoever holds the device has proved it already.
        if (!available) return onUnlocked()
        if (unlockRoute(Build.VERSION.SDK_INT, BiometricSensor.present(context)) == UnlockRoute.ScreenLock) return askScreenLock(title, onUnlocked)
        BiometricPrompt.Builder(context)
            .setTitle(title)
            .apply {
                // Android 10 takes the same choice, a fingerprint or face or else the screen lock, in this older form.
                if (Build.VERSION.SDK_INT >= 30) setAllowedAuthenticators(ALLOWED) else @Suppress("DEPRECATION") setDeviceCredentialAllowed(true)
            }
            .build()
            .authenticate(
                CancellationSignal(),
                context.mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onUnlocked()

                    // On Android 10 a sensor that is missing or out of use ends the prompt; the screen lock asks instead.
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        if (unlockRouteAfter(Build.VERSION.SDK_INT, errorCode) == UnlockRoute.ScreenLock) askScreenLock(title, onUnlocked)
                    }
                },
            )
    }

    private fun askScreenLock(title: String, onUnlocked: () -> Unit) {
        @Suppress("DEPRECATION")
        val intent = context.getSystemService(KeyguardManager::class.java).createConfirmDeviceCredentialIntent(title, null) ?: return
        confirm(intent, onUnlocked)
    }

    private companion object {
        @SuppressLint("InlinedApi") // Read on Android 11 and later only.
        const val ALLOWED = BIOMETRIC_WEAK or DEVICE_CREDENTIAL
    }
}

/** Which of Android's checks [PlatformAuthenticator] shows. */
internal enum class UnlockRoute {
    /** Android's prompt: a fingerprint, face or iris the device knows, or else the screen lock. */
    Prompt,

    /** The screen lock's own PIN, pattern or password check. */
    ScreenLock,
}

/**
 * Android 10's prompt can't fall back to the screen lock on a device without a fingerprint, face
 * or iris sensor, and fails instead, so there the screen lock asks on its own.
 */
internal fun unlockRoute(sdk: Int, hasBiometricSensor: Boolean): UnlockRoute =
    if (sdk < 30 && !hasBiometricSensor) UnlockRoute.ScreenLock else UnlockRoute.Prompt

/**
 * What follows the prompt's [errorCode]. On Android 10 a sensor that is missing or out of use
 * ends the prompt, and the screen lock asks instead. Any other error, such as the person backing
 * out, leaves the lock closed.
 */
internal fun unlockRouteAfter(sdk: Int, errorCode: Int): UnlockRoute? =
    if (sdk < 30 && errorCode in SENSOR_ERRORS) UnlockRoute.ScreenLock else null

private val SENSOR_ERRORS = setOf(
    BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE,
    BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT,
    BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS,
)

/**
 * Whether the device has a fingerprint, face or iris sensor. Every emulator has a fingerprint
 * sensor, so a device test sets [present] to see an Android 10 phone with only a PIN.
 */
internal object BiometricSensor {
    private val features = listOf(PackageManager.FEATURE_FINGERPRINT, PackageManager.FEATURE_FACE, PackageManager.FEATURE_IRIS)

    @Volatile
    var present: (Context) -> Boolean = { context -> features.any(context.packageManager::hasSystemFeature) }
}

/** The [Authenticator] to use; tests provide one that needs no finger. */
val LocalAuthenticator = staticCompositionLocalOf<Authenticator?> { null }

@Composable
fun rememberAuthenticator(): Authenticator {
    val context = LocalContext.current
    val given = LocalAuthenticator.current
    val passed = remember { arrayOfNulls<() -> Unit>(1) }
    val screenLock = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val then = passed[0]
        passed[0] = null
        if (result.resultCode == Activity.RESULT_OK) then?.invoke()
    }
    return remember(context, given) {
        given ?: PlatformAuthenticator(context) { intent, then ->
            passed[0] = then
            screenLock.launch(intent)
        }
    }
}

/**
 * Covers the whole window while [locks] keep it from showing the Active Profile: no page, title,
 * address or list of it is drawn. "Unlock" asks the person; [profiles] lets them switch to another
 * Profile instead, and [onLeavePrivate], while only Private Tabs are locked, shows the Profile's
 * other Tabs.
 */
@Composable
fun LockedScreen(
    locks: Set<Lock>,
    profiles: ProfilesUi,
    onUnlock: () -> Unit,
    onLeavePrivate: () -> Unit,
) {
    val profileLocked = locks.any { it is Lock.Profile }
    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize().testTag("locked-screen")) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            modifier = Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        ) {
            Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(48.dp))
            Text(
                if (profileLocked) stringResource(R.string.profile_locked, profiles.active.name) else stringResource(R.string.private_tabs_locked),
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
            Button(onClick = onUnlock, modifier = Modifier.heightIn(min = 48.dp).testTag("unlock")) { Text(stringResource(R.string.unlock)) }
            if (profileLocked) {
                if (profiles.all.size > 1) {
                    Text(stringResource(R.string.locked_switch_profile), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ProfileList(profiles, onDone = {}, modifier = Modifier.widthIn(max = 400.dp).fillMaxWidth())
                }
            } else {
                TextButton(onClick = onLeavePrivate, modifier = Modifier.heightIn(min = 48.dp).testTag("leave-private")) {
                    Text(stringResource(R.string.show_other_tabs))
                }
            }
        }
    }
}

/**
 * Keeps the window out of the recent apps' previews while [hidden], as for a Profile with its
 * lock on: the preview is taken as the person leaves, before the lock closes. Android 10 to 12 can't
 * leave out only the preview, so there the window is made secure, which also blocks screenshots
 * (SPEC, "Locks").
 */
@Composable
fun HiddenFromRecents(hidden: Boolean) {
    if (Build.VERSION.SDK_INT < 33) return SecureWindow(hidden)
    val activity = LocalActivity.current ?: return
    DisposableEffect(activity, hidden) {
        activity.setRecentsScreenshotEnabled(!hidden)
        onDispose { activity.setRecentsScreenshotEnabled(true) }
    }
}
