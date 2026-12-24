package app.jrny.browser.ui

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.view.ViewStructure
import android.widget.FrameLayout
import org.mozilla.geckoview.GeckoView

/**
 * Holds a window's Compose content and hands the shown page's fields to Android Autofill, so a
 * password manager can fill and save them (SPEC, "Browsing features").
 *
 * Compose describes its own content to Autofill as virtual children, and Android leaves out the
 * real views under a view that does so. The page's GeckoView sits under Compose, so without this
 * Android would ask the password manager to fill a field of the page it never describes. A page
 * whose view has Autofill turned off, a Private Tab's, is left out ([pageAutofill]).
 */
class PageAutofillRoot(context: Context) : FrameLayout(context) {
    init {
        // Android asks only a view that matters to Autofill to describe itself. A layout that
        // doesn't would be skipped for its children, and this one adds the pages.
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_YES
    }

    override fun dispatchProvideAutofillStructure(structure: ViewStructure, flags: Int) {
        super.dispatchProvideAutofillStructure(structure, flags)
        val pages = mutableListOf<GeckoView>().also { shownPages(this, it) }
        if (pages.isEmpty()) return
        val first = structure.addChildCount(pages.size)
        pages.forEachIndexed { i, page -> page.dispatchProvideAutofillStructure(structure.newChild(first + i), flags) }
    }

    private fun shownPages(view: View, into: MutableList<GeckoView>) {
        if (!view.isShown) return
        if (view is GeckoView) {
            if (view.autofillEnabled) into += view
            return
        }
        if (view is ViewGroup) for (i in 0 until view.childCount) shownPages(view.getChildAt(i), into)
    }
}

/**
 * Lets the page in [view] take part in Android Autofill, unless it is a Private Tab's: nothing
 * about a Private Tab goes to another app, a password manager included.
 */
internal fun pageAutofill(view: GeckoView, private: Boolean) {
    view.autofillEnabled = !private
    view.importantForAutofill = if (private) View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS else View.IMPORTANT_FOR_AUTOFILL_AUTO
}
