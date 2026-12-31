package app.jrny.browser.autofill

import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.TextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.R
import app.jrny.browser.TestPages
import app.jrny.browser.patientComposeRule
import app.jrny.browser.ui.SwitchRow
import app.jrny.browser.ui.TabSearchField
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Okapi's own fields and switches ask the password manager for nothing (SPEC, "Filling forms"),
 * next to a plain Compose field and switch, which do: so the test sees a request when there is one.
 */
@RunWith(AndroidJUnit4::class)
class OwnFieldsAutofillTest {
    @get:Rule
    val compose = patientComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private var before = ""

    @Before
    fun usePasswordManager() {
        before = CheckoutForms.usePasswordManager()
    }

    /** Okapi's field that finds Tabs, over a plain one. */
    private fun showFields() {
        var text by mutableStateOf("")
        var plain by mutableStateOf("")
        compose.setContent {
            Column {
                TabSearchField(text, { text = it })
                TextField(plain, { plain = it }, modifier = Modifier.testTag("plain-field"))
            }
        }
    }

    @After
    fun restore() {
        CheckoutForms.restore(before)
    }

    /** The fill requests Android made to the test's password manager for this test's window. */
    private fun requests(): Set<String> = CheckoutForms.shell("dumpsys autofill").lines()
        .filter { "s=app.jrny.browser.test " in it && " a={app.jrny.browser/" in it }.toSet()

    @Test
    fun aFieldAsksForNothingWhenItTakesTheFocus() {
        val earlier = requests()
        showFields()
        compose.onNodeWithTag("tab-search").performClick()
        compose.waitForIdle()
        // Android would have asked by now, as it does within a second for the plain field.
        Thread.sleep(3_000)
        assertEquals(emptySet<String>(), requests() - earlier)
        compose.onNodeWithTag("plain-field").performClick()
        TestPages.await("asked for the plain field") { (requests() - earlier).isNotEmpty() }
    }

    /** A switch takes the focus from a keyboard, never from a touch. */
    @Test
    fun aSwitchAsksForNothingWhenItTakesTheFocus() {
        val earlier = requests()
        var on by mutableStateOf(false)
        // The plain switch comes later: on leaving touch mode Android may give either the focus.
        var showPlain by mutableStateOf(false)
        lateinit var inputMode: InputModeManager
        compose.setContent {
            inputMode = LocalInputModeManager.current
            Column {
                SwitchRow(R.string.backup_include_history, on, "own-switch") { on = it }
                if (showPlain) Box(Modifier.size(48.dp).toggleable(on) { on = it }.testTag("plain-switch"))
            }
        }
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithTag("own-switch").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithTag("own-switch").assertIsFocused()
        Thread.sleep(3_000)
        assertEquals(emptySet<String>(), requests() - earlier)
        compose.runOnIdle { showPlain = true }
        compose.onNodeWithTag("plain-switch").performSemanticsAction(SemanticsActions.RequestFocus)
        TestPages.await("asked for the plain switch") { (requests() - earlier).isNotEmpty() }
    }

    /** True when [node] or a node under it reads [label]. */
    private fun reads(node: AccessibilityNodeInfo?, label: String): Boolean =
        node != null && (node.text?.toString() == label || (0 until node.childCount).any { reads(node.getChild(it), label) })

    /** True while Android shows a menu with "Autofill", in whichever window. */
    private fun offersAutofill(): Boolean {
        val label = instrumentation.targetContext.getString(android.R.string.autofill)
        val automation = instrumentation.uiAutomation
        automation.serviceInfo = automation.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        return automation.windows.any { reads(it.root, label) }
    }

    @Test
    fun aFieldsTextMenuOffersNoAutofill() {
        showFields()
        compose.onNodeWithTag("tab-search").performClick()
        compose.onNodeWithTag("tab-search").performTouchInput { longClick() }
        compose.waitForIdle()
        Thread.sleep(2_000)
        assertFalse(offersAutofill())
        compose.onNodeWithTag("plain-field").performClick()
        compose.onNodeWithTag("plain-field").performTouchInput { longClick() }
        val deadline = System.currentTimeMillis() + 5_000
        while (!offersAutofill()) {
            check(System.currentTimeMillis() < deadline) { "The plain field's menu didn't offer it either" }
            Thread.sleep(200)
        }
    }
}
