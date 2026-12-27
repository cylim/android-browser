package app.jrny.browser.ui

import android.content.Context
import android.graphics.Rect
import android.text.InputType
import android.util.SparseArray
import android.view.View
import android.view.ViewGroup
import android.view.ViewStructure
import android.view.autofill.AutofillManager
import android.view.autofill.AutofillValue
import android.widget.FrameLayout
import app.jrny.browser.engine.FieldSet
import app.jrny.browser.engine.PageField
import androidx.compose.runtime.compositionLocalOf
import app.jrny.browser.engine.PageFields
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView

/**
 * Holds a window's Compose content and hands the shown page's fields to Android Autofill, so a
 * password manager can fill and save them (SPEC, "Filling forms").
 *
 * Compose describes its own content to Autofill as virtual children, and Android leaves out the
 * real views under a view that does so. The page's GeckoView sits under Compose, so without this
 * Android would ask the password manager to fill a field of the page it never describes. A page
 * whose view has Autofill turned off, a Private Tab's, is left out ([pageAutofill]).
 *
 * The engine describes only a form with a password field. The address, name, phone, card and
 * one-time code fields of any other form, which the page reports ([PageFields]), are described
 * here as virtual children of this view: what each is for and where, never what is typed in
 * them, so a password manager can fill them but is never offered to save them.
 */
class PageAutofillRoot(context: Context) : FrameLayout(context), PageFields.Listener {
    init {
        // Android asks only a view that matters to Autofill to describe itself. A layout that
        // doesn't would be skipped for its children, and this one adds the pages.
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_YES
    }

    /** The page field that Android was last told has the focus, by its virtual id. */
    private var entered: Int? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        PageFields.listen(this)
    }

    override fun onDetachedFromWindow() {
        PageFields.stopListening(this)
        super.onDetachedFromWindow()
    }

    override fun dispatchProvideAutofillStructure(structure: ViewStructure, flags: Int) {
        super.dispatchProvideAutofillStructure(structure, flags)
        val pages = mutableListOf<GeckoView>().also { shownPages(this, it) }
        if (pages.isEmpty()) return
        val sets = pages.mapNotNull { page -> page.session?.let(PageFields::of)?.let { page to it } }
        val first = structure.addChildCount(pages.size + sets.sumOf { it.second.fields.size })
        pages.forEachIndexed { i, page -> page.dispatchProvideAutofillStructure(structure.newChild(first + i), flags) }
        val root = structure.autofillId ?: return
        var next = first + pages.size
        sets.forEach { (page, set) ->
            set.fields.forEachIndexed { i, field ->
                structure.newChild(next++).apply {
                    setAutofillId(root, virtualId(set, i))
                    describe(this, field, set, i == set.focused, boundsIn(page, field))
                }
            }
        }
    }

    private fun describe(node: ViewStructure, field: PageField, set: FieldSet, focused: Boolean, bounds: Rect) {
        node.setClassName(if (field.options.isEmpty()) "android.widget.EditText" else "android.widget.Spinner")
        node.setAutofillHints(field.hints)
        node.setAutofillType(if (field.options.isEmpty()) View.AUTOFILL_TYPE_TEXT else View.AUTOFILL_TYPE_LIST)
        if (field.options.isNotEmpty()) node.setAutofillOptions(field.options.toTypedArray())
        node.setHtmlInfo(
            node.newHtmlInfoBuilder(if (field.options.isEmpty()) "input" else "select")
                .addAttribute("autocomplete", field.token).addAttribute("type", field.kind).build(),
        )
        node.setWebDomain(set.site)
        node.setDimens(bounds.left, bounds.top, 0, 0, bounds.width(), bounds.height())
        node.setVisibility(View.VISIBLE)
        node.setEnabled(true)
        node.setFocusable(true)
        node.setFocused(focused)
        node.setInputType(
            when (field.kind) {
                "tel" -> InputType.TYPE_CLASS_PHONE
                "email" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                "number" -> InputType.TYPE_CLASS_NUMBER
                else -> InputType.TYPE_CLASS_TEXT
            },
        )
        // What is typed in it never reaches the password manager, and it is told the field is private.
        node.setDataIsSensitive(true)
    }

    /** The field's place in this view, from its place in the page's [page] view. */
    private fun boundsIn(page: GeckoView, field: PageField): Rect {
        val here = IntArray(2).also(::getLocationInWindow)
        val there = IntArray(2).also(page::getLocationInWindow)
        return Rect(field.bounds).apply { offset(there[0] - here[0], there[1] - here[1]) }
    }

    override fun fieldsChanged(session: GeckoSession, set: FieldSet?) {
        val page = mutableListOf<GeckoView>().also { shownPages(this, it) }.firstOrNull { it.session == session } ?: return
        val manager = context.getSystemService(AutofillManager::class.java) ?: return
        entered?.let { manager.notifyViewExited(this, it) }
        entered = null
        if (set == null) return
        val id = virtualId(set, set.focused)
        val onScreen = IntArray(2).also(page::getLocationOnScreen)
        manager.notifyViewEntered(this, id, Rect(set.fields[set.focused].bounds).apply { offset(onScreen[0], onScreen[1]) })
        entered = id
    }

    /** The shown pages' field sets, with the field each of this view's virtual ids stands for. */
    private fun field(virtualId: Int): Pair<FieldSet, Int>? {
        val pages = mutableListOf<GeckoView>().also { shownPages(this, it) }
        return pages.firstNotNullOfOrNull { page ->
            page.session?.let(PageFields::of)?.let { set -> set.fields.indices.firstOrNull { virtualId(set, it) == virtualId }?.let { set to it } }
        }
    }

    override fun autofill(values: SparseArray<AutofillValue>) {
        val bySet = mutableMapOf<FieldSet, MutableMap<Int, String>>()
        for (i in 0 until values.size()) {
            val (set, index) = field(values.keyAt(i)) ?: continue
            val value = values.valueAt(i)
            val text = when {
                value.isText -> value.textValue.toString()
                value.isList -> set.fields[index].options.getOrNull(value.listValue)
                else -> null
            } ?: continue
            bySet.getOrPut(set) { mutableMapOf() }[index] = text
        }
        bySet.forEach { (set, filled) -> set.fill(filled) }
    }

    override fun isVisibleToUserForAutofill(virtualId: Int): Boolean = field(virtualId) != null || super.isVisibleToUserForAutofill(virtualId)

    private fun shownPages(view: View, into: MutableList<GeckoView>) {
        if (!view.isShown) return
        if (view is GeckoView) {
            if (view.autofillEnabled) into += view
            return
        }
        if (view is ViewGroup) for (i in 0 until view.childCount) shownPages(view.getChildAt(i), into)
    }

    private companion object {
        /** A page field's virtual id: apart from Compose's, which belong to Compose's own view. */
        fun virtualId(set: FieldSet, index: Int): Int = (1 shl 30) or (set.id shl 8) or index
    }
}

/** Settings → "Password manager in Private Tabs", for the pages under it (SPEC, "Private Tabs"). */
val LocalPrivatePasswordFill = compositionLocalOf { false }

/**
 * Lets the page in [view] take part in Android Autofill. A Private Tab's page takes none:
 * nothing about a Private Tab goes to another app, a password manager included. Unless the
 * person lets the password manager fill there ([privateFill]): then it is handed the page's
 * fields and its site. Not what they hold: Android leaves that out of every fill request, as
 * GeckoView marks no field safe to hand over. And Android never offers to save what is typed
 * in a Private Tab: GeckoView reports no sent sign-in of a private page (AutofillTest).
 */
internal fun pageAutofill(view: GeckoView, private: Boolean, privateFill: Boolean) {
    val takesPart = !private || privateFill
    view.autofillEnabled = takesPart
    view.importantForAutofill = if (takesPart) View.IMPORTANT_FOR_AUTOFILL_AUTO else View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
}
