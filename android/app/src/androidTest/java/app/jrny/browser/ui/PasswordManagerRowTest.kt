package app.jrny.browser.ui

import android.content.pm.PackageManager
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.autofill.TestPasswordManager
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The Settings row that names the password manager, or says there is none (SPEC, "Browsing features"). */
@RunWith(AndroidJUnit4::class)
class PasswordManagerRowTest {

    @get:Rule
    val compose = createComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private var before = ""

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).bufferedReader().readText().trim()

    @Before
    fun remember() {
        before = shell("settings get secure autofill_service")
    }

    @After
    fun restore() {
        shell(if (before.isEmpty() || before == "null") "settings delete secure autofill_service" else "settings put secure autofill_service $before")
    }

    @Test
    fun withNoneChosenItSaysSoAndLeadsToAndroidsList() {
        shell("settings delete secure autofill_service")
        compose.waitUntil(10_000) { passwordManager(instrumentation.targetContext) == null }
        compose.setContent { JrnyTheme { PasswordManagerRow() } }
        compose.onNodeWithText("None").assertExists()
        compose.onNodeWithText("None is chosen, so sign-ins aren't saved. Okapi keeps no passwords. Tap to choose one in Android's settings.").assertExists()
        val context = instrumentation.targetContext
        assertNotNull(
            "Android has no list of password managers for ${passwordManagers(context).action}",
            context.packageManager.resolveActivity(passwordManagers(context), PackageManager.MATCH_DEFAULT_ONLY),
        )
    }

    @Test
    fun aChosenOneIsNamed() {
        shell("settings put secure autofill_service app.jrny.browser.test/${TestPasswordManager::class.java.name}")
        // Android's Autofill service hears of the change a moment later.
        compose.waitUntil(10_000) { passwordManager(instrumentation.targetContext) != null }
        compose.setContent { JrnyTheme { PasswordManagerRow() } }
        compose.onNodeWithTag("setting-password-manager").assertExists()
        compose.onNodeWithText("Test password manager").assertExists()
        compose.onNodeWithText("None").assertDoesNotExist()
        // It says where people would look for it: addresses and cards are filled, never saved.
        compose.onNodeWithText("It fills addresses and cards too, but Okapi doesn't hand it what is typed in them, so it can't save them.", substring = true).assertExists()
    }
}
