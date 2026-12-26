package app.jrny.browser.ui

import android.widget.EditText
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The username and password fields of a site's sign-in, as the HTTP sign-in dialog shows them. */
@RunWith(AndroidJUnit4::class)
class SiteFieldUiTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun thePasswordsPlaceholderIsInTheSameFaceAsTheUsernames() {
        val fields = arrayOfNulls<EditText>(2)
        compose.setContent {
            JrnyTheme {
                Column {
                    SiteField("https://example.com", password = false, private = false, label = "Username", tag = "username", onCreated = { fields[0] = it })
                    SiteField("https://example.com", password = true, private = false, label = "Password", tag = "password", onCreated = { fields[1] = it })
                }
            }
        }
        compose.waitForIdle()
        compose.runOnUiThread { assertEquals(fields[0]!!.typeface, fields[1]!!.typeface) }
    }
}
