package app.jrny.browser.ui

import android.content.ClipData
import android.content.ClipDescription
import android.view.DragEvent
import android.view.View
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import app.jrny.browser.address.SharedText
import app.jrny.browser.address.WebAddress

/**
 * A link or text dragged onto Okapi from another app, in split screen or a window (SPEC, "Drag
 * and drop"). Only the dragged text is read: a dragged file or `content:` address is never
 * opened.
 */
object LinkDrop {
    private val TEXT = listOf(ClipDescription.MIMETYPE_TEXT_PLAIN, ClipDescription.MIMETYPE_TEXT_URILIST, ClipDescription.MIMETYPE_TEXT_HTML)

    /** True when what is dragged is text or a link. */
    fun accepts(mimeTypes: Collection<String>): Boolean = mimeTypes.any { type -> TEXT.any { ClipDescription.compareMimeTypes(type, it) } }

    /** The dragged text, or the dragged item's address when it is a web address. */
    fun textOf(clip: ClipData?): String? {
        val item = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0) ?: return null
        val text = item.text?.toString() ?: item.uri?.takeIf { WebAddress.isWebScheme(it.scheme) }?.toString()
        return text?.trim()?.ifEmpty { null }
    }

    /** The web address a drop is, when it is just that: a link, not text that holds one. */
    fun linkOf(clip: ClipData?): String? =
        textOf(clip)?.takeIf { text -> text.none(Char::isWhitespace) }?.let { (SharedText.of(it) as? SharedText.Link)?.url }

    /**
     * For the page's view: a link dropped on the page opens in its Tab. Anything else, such as a
     * phrase dropped into one of the page's fields, goes on to the page.
     */
    fun pageListener(onLink: (String) -> Unit) = View.OnDragListener { _, event ->
        event.action == DragEvent.ACTION_DROP && linkOf(event.clipData)?.also(onLink) != null
    }
}

/** Takes text or a link dropped here, and hands it to [onDrop] as if typed. */
@Composable
fun Modifier.textDropTarget(onDrop: (String) -> Unit): Modifier {
    val drop by rememberUpdatedState(onDrop)
    val target = remember {
        object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent): Boolean {
                val text = LinkDrop.textOf(event.toAndroidDragEvent().clipData) ?: return false
                drop(text)
                return true
            }
        }
    }
    return dragAndDropTarget(shouldStartDragAndDrop = { LinkDrop.accepts(it.mimeTypes()) }, target = target)
}
