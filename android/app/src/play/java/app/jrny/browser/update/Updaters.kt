package app.jrny.browser.update

import android.content.Context
import kotlinx.coroutines.CoroutineScope

/**
 * The Google Play build has no installer of its own (ADR 0020): Google Play brings its new
 * versions, and About only says when one is out.
 */
@Suppress("UNUSED_PARAMETER")
fun appUpdater(context: Context, scope: CoroutineScope, server: String): AppUpdater? = null
