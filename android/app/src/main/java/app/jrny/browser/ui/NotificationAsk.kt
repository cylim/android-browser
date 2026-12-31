package app.jrny.browser.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext

/**
 * Asks Android once a download starts whether Okapi may post notifications, so the person hears
 * how it goes after leaving the app (SPEC, "Browsing features"). Android stops asking by itself
 * once the person refuses twice; the download runs either way. Before Android 13 an app may post
 * notifications until the person turns them off, so nothing is asked.
 */
@Composable
fun rememberNotificationAsk(): () -> Unit {
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LocalNotificationAsk.current?.let { return it }
    return {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

/** The notification ask to use; tests provide one that counts, since Android's dialog is a system one. */
val LocalNotificationAsk = staticCompositionLocalOf<(() -> Unit)?> { null }
