package app.jrny.browser.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput

/**
 * A row of the Tab list under a mouse (SPEC, "Mouse"): the pointer turns to a hand over it, the
 * right button opens [onMenu], as holding the row does, and the middle button runs [onMiddle],
 * which closes a Tab. Each acts once the button is let go over the row, as a click does. The
 * row's own click, and the hover highlight it draws, stay as they are; the left button and touch
 * pass through untouched.
 */
fun Modifier.mouseActions(onMenu: (() -> Unit)?, onMiddle: (() -> Unit)?): Modifier =
    pointerHoverIcon(PointerIcon.Hand).pointerInput(onMenu, onMiddle) {
        awaitEachGesture {
            val press = awaitPointerEvent(PointerEventPass.Initial)
            if (press.type != PointerEventType.Press) return@awaitEachGesture
            val action = when {
                press.buttons.isSecondaryPressed -> onMenu
                press.buttons.isTertiaryPressed -> onMiddle
                else -> null
            } ?: return@awaitEachGesture
            // Kept from the row's click, which would take it for a tap.
            press.changes.forEach { it.consume() }
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
                if (event.changes.none { it.pressed }) {
                    if (event.changes.all { it.position.x in 0f..size.width.toFloat() && it.position.y in 0f..size.height.toFloat() }) action()
                    return@awaitEachGesture
                }
            }
        }
    }
