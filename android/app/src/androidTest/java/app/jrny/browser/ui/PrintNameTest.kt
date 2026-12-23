package app.jrny.browser.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.R
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestPages.page
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.Tab
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The name a printed page gets in Android's print service, which shows it in its notification,
 * on the lock screen too: a Private Tab's page is never named there (SPEC, "Private Tabs").
 */
@RunWith(AndroidJUnit4::class)
class PrintNameTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun aPrivateTabsPageIsPrintedUnnamedAndANormalTabsByItsTitle() {
        val private = titled(WebProfile.privateOf(ProfileId("test-print-name"), 1))
        val normal = titled(WebProfile.of(ProfileId("test-print-name")))
        try {
            assertEquals(context.getString(R.string.print_private_name), onMain { Sharing.printName(context, private) })
            assertEquals("Bank statement", onMain { Sharing.printName(context, normal) })
        } finally {
            onMain {
                private.destroy()
                normal.destroy()
            }
        }
    }

    private fun titled(profile: WebProfile): Tab {
        val tab = onMain { Tab(context, profile).also { it.load(page("<title>Bank statement</title>")) } }
        await("titled") { tab.title == "Bank statement" }
        return tab
    }
}
