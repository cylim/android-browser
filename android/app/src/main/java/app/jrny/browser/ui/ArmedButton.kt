package app.jrny.browser.ui

import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo

/**
 * The button that says yes to a question a page can raise when it chooses: a site permission, a
 * download, another app, an extension. A page can raise one under a finger that was about to tap
 * the page, so the button takes no tap until [ARM_MS] after it appears, or after its window gets
 * focus back (SPEC, "Page dialogs"). [question] is what it answers: a new one waits again.
 *
 * It looks and reads as any button the whole time, so nothing flickers. With TalkBack on, a tap
 * only moves the focus, and the person hears the button before they choose it: no wait then.
 */
@Composable
fun ArmedButton(question: Any?, onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val armed = rememberArmed(question)
    TextButton(onClick = { if (armed) onClick() }, modifier = modifier, content = content)
}

/**
 * False until [ARM_MS] after the caller appears for [question], and again after its window
 * loses focus, until [ARM_MS] after it has it back. Counted in frames, so tests that drive the
 * clock see the wait in their own time.
 */
@Composable
internal fun rememberArmed(question: Any?, focused: Boolean = LocalWindowInfo.current.isWindowFocused): Boolean {
    val context = LocalContext.current
    val talkBack = remember { context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true }
    var armed by remember(question) { mutableStateOf(false) }
    LaunchedEffect(question, focused) {
        armed = false
        if (!focused) return@LaunchedEffect
        val start = withFrameMillis { it }
        while (withFrameMillis { it } - start < ARM_MS) Unit
        armed = true
    }
    return armed || talkBack
}

/** How long a question's yes waits, as Chromium's permission prompts do. */
private const val ARM_MS = 500L
