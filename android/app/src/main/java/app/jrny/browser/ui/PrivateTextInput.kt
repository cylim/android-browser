package app.jrny.browser.ui

import android.view.inputmethod.EditorInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputMethodRequest

/**
 * While [private], every text field in [content] asks the keyboard not to learn what is typed in
 * it (`IME_FLAG_NO_PERSONALIZED_LEARNING`): the address field, Find in page, and the dialogs a
 * page opens (SPEC, "Private Tabs"). The engine asks the same for the page's own fields.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PrivateTextInput(private: Boolean, content: @Composable () -> Unit) {
    // Always there, so switching between a Private Tab and another doesn't rebuild the content.
    val isPrivate by rememberUpdatedState(private)
    InterceptPlatformTextInput(
        interceptor = { request, next ->
            if (!isPrivate) return@InterceptPlatformTextInput next.startInputMethod(request)
            next.startInputMethod(
                PlatformTextInputMethodRequest { info ->
                    request.createInputConnection(info).also {
                        info.imeOptions = info.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                    }
                },
            )
        },
        content = content,
    )
}
