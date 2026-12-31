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
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.modifier.filterTextContextMenuComponents
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.semantics.contentDataType
import androidx.compose.ui.semantics.semantics
import app.jrny.browser.engine.PageFields
import org.mozilla.geckoview.Autofill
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
 * Okapi's own screen around the page isn't described at all: a password manager has nothing to
 * fill in it, and would be handed its text, such as the page's whole address, with a sign-in the
 * person agrees to save. The passwords Okapi itself asks for, a backup's and sync's, are in
 * dialogs, which are windows of their own.
 *
 * The engine describes only a form with a password field. The address, name, phone, card and
 * one-time code fields of any other form, which the page reports ([PageFields]), are described
 * here as virtual children of this view: what each is for and where, never what is typed in
 * them, so a password manager can fill them but is never offered to save them. Never a
 * Private Tab's, whatever "Password manager in Private Tabs" says: that is for its sign-ins.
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
        // This view alone, not what is under it, as super would describe. Android ends the app
        // over a view described without its id.
        structure.setAutofillId(autofillId)
        onProvideAutofillStructure(structure, flags)
        val pages = mutableListOf<GeckoView>().also { shownPages(this, it) }
        if (pages.isEmpty()) return
        val sets = pagesWithFields().mapNotNull { page -> page.session?.let(PageFields::of)?.let { page to it } }
        val first = structure.addChildCount(pages.size + sets.sumOf { it.second.fields.size })
        pages.forEachIndexed { i, page -> page.dispatchProvideAutofillStructure(structure.newChild(first + i), flags) }
        var next = first + pages.size
        sets.forEach { (page, set) ->
            set.fields.forEachIndexed { i, field ->
                structure.newChild(next++).apply {
                    setAutofillId(this@PageAutofillRoot.autofillId, virtualId(set, i))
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
        val page = pagesWithFields().firstOrNull { it.session == session } ?: return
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
        return pagesWithFields().firstNotNullOfOrNull { page ->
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

    /** The shown pages whose fields of their own Okapi describes: never a Private Tab's. */
    private fun pagesWithFields(): List<GeckoView> =
        mutableListOf<GeckoView>().also { shownPages(this, it) }.filter { it.session?.settings?.usePrivateMode == false }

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

/**
 * Leaves one of Okapi's own fields or switches out of Android Autofill: an address, a search or
 * a setting is nothing a password manager fills. Without it Android asks the password manager
 * each time a text field takes the focus, or a switch does from a keyboard, in a Private Tab too.
 * And when a slow one answers only after the person left the field, Android 10 drops every later
 * request of the window, the page's forms included. "Autofill" goes from the field's text menu
 * as well, since it asks whatever the field says of itself.
 *
 * It goes before `toggleable`, whose own word on Autofill it overrides (OwnFieldsTest).
 */
internal fun Modifier.leftOutOfAutofill(): Modifier =
    semantics { contentDataType = ContentDataType.None }
        .filterTextContextMenuComponents { it.key != TextContextMenuKeys.AutofillKey }

/** Settings → "Password manager in Private Tabs", for the pages under it (SPEC, "Private Tabs"). */
val LocalPrivatePasswordFill = compositionLocalOf { false }

/**
 * Lets the page in [view] take part in Android Autofill. A Private Tab's page takes none:
 * nothing about a Private Tab goes to another app, a password manager included. Unless the
 * person lets the password manager fill there ([privateFill]): then it is handed the page's
 * fields and its site. Not what they hold: Android leaves that out of every fill request, as
 * GeckoView marks no field safe to hand over. And Android is never told what is typed there or
 * that a sign-in was sent, so it never offers to save it ([FillOnly]).
 */
internal fun pageAutofill(view: GeckoView, private: Boolean, privateFill: Boolean) {
    val takesPart = !private || privateFill
    // The view puts its own delegate back only where none is set.
    releaseFillOnly(view)
    view.autofillEnabled = takesPart
    val session = view.session
    if (private && privateFill && session != null) session.autofillDelegate?.let { session.autofillDelegate = FillOnly(it) }
    view.importantForAutofill = if (takesPart) View.IMPORTANT_FOR_AUTOFILL_AUTO else View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
}

/**
 * Hands Android a Private Tab's fields to fill, and nothing more: not what the person types in
 * them, and not that the form was sent, which would have Android offer to save the sign-in.
 * GeckoView does tell it both for a private page (AutofillTest).
 */
internal class FillOnly(val view: Autofill.Delegate) : Autofill.Delegate {
    override fun onSessionStart(session: GeckoSession) = view.onSessionStart(session)

    override fun onSessionCommit(session: GeckoSession, node: Autofill.Node, data: Autofill.NodeData) = view.onSessionCancel(session)

    override fun onSessionCancel(session: GeckoSession) = view.onSessionCancel(session)

    override fun onNodeAdd(session: GeckoSession, node: Autofill.Node, data: Autofill.NodeData) = view.onNodeAdd(session, node, data)

    override fun onNodeRemove(session: GeckoSession, node: Autofill.Node, data: Autofill.NodeData) = view.onNodeRemove(session, node, data)

    override fun onNodeUpdate(session: GeckoSession, node: Autofill.Node, data: Autofill.NodeData) {}

    override fun onNodeFocus(session: GeckoSession, node: Autofill.Node, data: Autofill.NodeData) = view.onNodeFocus(session, node, data)

    override fun onNodeBlur(session: GeckoSession, node: Autofill.Node, data: Autofill.NodeData) = view.onNodeBlur(session, node, data)
}

/** Takes [FillOnly] off [view]'s session, as the view itself takes off and puts back only its own delegate. */
internal fun releaseFillOnly(view: GeckoView) {
    val session = view.session ?: return
    (session.autofillDelegate as? FillOnly)?.let { session.autofillDelegate = it.view }
}
