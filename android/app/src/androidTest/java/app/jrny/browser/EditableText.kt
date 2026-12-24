package app.jrny.browser

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher

/**
 * A text field that holds [text], whatever the keyboard marks in it. A keyboard such as Gboard
 * underlines the word it is composing, and the field's EditableText then carries that underline,
 * so comparing it to a plain AnnotatedString fails whenever the keyboard has caught up.
 */
fun hasEditableText(text: String): SemanticsMatcher =
    SemanticsMatcher("EditableText = '$text'") { it.config.getOrNull(SemanticsProperties.EditableText)?.text == text }
