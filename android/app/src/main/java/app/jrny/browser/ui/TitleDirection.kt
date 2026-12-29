package app.jrny.browser.ui

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection

/**
 * A page's or a bookmark's title, laid out in the direction of its own first letter: in a
 * right-to-left window, "/v/p1" still reads "/v/p1", and an Arabic title still reads right to left.
 * The window's direction applies only to a title with no letter at all.
 */
internal fun TextStyle.titleDirection(): TextStyle = copy(textDirection = TextDirection.Content)
