package app.jrny.browser.ui

import android.app.Activity
import android.app.Instrumentation
import android.app.role.RoleManager
import android.content.IntentFilter
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.R
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Settings' row for the default browser (SPEC, "Incoming Links"). */
@RunWith(AndroidJUnit4::class)
class DefaultBrowserUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun whileOkapiIsntTheDefaultTheRowAsksAndroidToMakeItSo() {
        val roles = context.getSystemService(RoleManager::class.java)
        assumeFalse("Okapi is already the default browser here", roles.isRoleHeld(RoleManager.ROLE_BROWSER))
        // Android's dialog is answered here, so no other app's screen covers the test.
        val dialog = instrumentation.addMonitor(
            IntentFilter("android.app.role.action.REQUEST_ROLE"),
            Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null),
            true,
        )
        try {
            compose.setContent { DefaultBrowserRow() }
            compose.onNodeWithText(context.getString(R.string.default_browser_off)).assertExists()
            compose.onNodeWithTag("setting-default-browser").performClick()
            compose.waitUntil(5_000) { dialog.hits > 0 }
            assertEquals(1, dialog.hits)
            // Still not the default, and the row still says so.
            compose.onNodeWithText(context.getString(R.string.default_browser_off)).assertExists()
        } finally {
            instrumentation.removeMonitor(dialog)
        }
    }
}
