package app.jrny.browser.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.View
import android.view.ViewStructure
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView

/**
 * A username or password field of a sign-in that a site asks for, outside its page: the HTTP
 * sign-in (SPEC, "HTTP sign-in"). It is one of Android's own text fields, not a Compose one,
 * because only a real view can tell Autofill the site ([site], with its scheme), as a page's
 * field does, so the person's password manager offers the login saved for that site and saves a
 * new one under it.
 *
 * Compose describes its own fields to Autofill as virtual children, and Android then leaves out
 * the real views under it. So a dialog that holds these fields must have no Compose text field.
 *
 * In a Private Tab ([private]) the field takes no part in Autofill and the keyboard learns
 * nothing from it: nothing about a Private Tab goes to another app (SPEC, "Private Tabs").
 */
@Composable
internal fun SiteField(
    site: String,
    password: Boolean,
    private: Boolean,
    label: String,
    tag: String,
    onCreated: (EditText) -> Unit,
    modifier: Modifier = Modifier,
    onGo: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val text = colors.onSurface.toArgb()
    val hint = colors.onSurfaceVariant.toArgb()
    val outline = colors.outline.toArgb()
    val focused = colors.primary.toArgb()
    val size = MaterialTheme.typography.bodyLarge.fontSize.value
    val go by rememberUpdatedState(onGo)
    AndroidView(
        factory = { context ->
            SiteEditText(context, site).apply {
                this.tag = tag
                isSingleLine = true
                inputType = if (password) {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                } else {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                }
                // A password type gives the field a monospace face: its placeholder and dots are in the body's, as the username's are.
                typeface = android.graphics.Typeface.DEFAULT
                imeOptions = (if (onGo != null) EditorInfo.IME_ACTION_GO else EditorInfo.IME_ACTION_NEXT) or
                    (if (private) EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING else 0)
                if (private) {
                    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                } else {
                    setAutofillHints(if (password) View.AUTOFILL_HINT_PASSWORD else View.AUTOFILL_HINT_USERNAME)
                    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
                }
                setOnEditorActionListener { _, action, _ ->
                    val run = go.takeIf { action == EditorInfo.IME_ACTION_GO } ?: return@setOnEditorActionListener false
                    run()
                    true
                }
                this.hint = label
                onCreated(this)
            }
        },
        update = { field ->
            field.setTextColor(text)
            field.setHintTextColor(hint)
            field.setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            field.background = outlined(field.context, outline, focused)
            field.backgroundTintList = null
            field.highlightColor = (focused and 0x00FFFFFF) or 0x66000000
            field.textCursorDrawable?.setTintList(ColorStateList.valueOf(focused))
        },
        modifier = modifier.fillMaxWidth().testTag(tag),
    )
    if (private) {
        // The dialog's window is the Private Tab's too: none of it goes to the password manager.
        val root = LocalView.current.rootView
        DisposableEffect(root) {
            val before = root.importantForAutofill
            root.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            onDispose { root.importantForAutofill = before }
        }
    }
}

/** An outlined box like Material's text fields: 1dp in [outline], 2dp in [focused] with the focus. 56dp high, 16dp in. */
private fun outlined(context: Context, outline: Int, focused: Int): StateListDrawable {
    val dp = context.resources.displayMetrics.density
    fun box(color: Int, width: Float) = GradientDrawable().apply {
        cornerRadius = 4 * dp
        setStroke((width * dp).toInt(), color)
    }
    return StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), box(focused, 2f))
        addState(intArrayOf(), box(outline, 1f))
    }
}

/** A text field that tells Autofill which site it signs in to. */
@SuppressLint("ViewConstructor")
private class SiteEditText(context: Context, private val site: String) : EditText(context) {
    init {
        val dp = context.resources.displayMetrics.density
        minHeight = (56 * dp).toInt()
        setPadding((16 * dp).toInt(), (8 * dp).toInt(), (16 * dp).toInt(), (8 * dp).toInt())
        textAlignment = TEXT_ALIGNMENT_VIEW_START
    }

    override fun onProvideAutofillStructure(structure: ViewStructure, flags: Int) {
        super.onProvideAutofillStructure(structure, flags)
        structure.setWebDomain(site)
    }
}
