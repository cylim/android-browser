package app.jrny.browser.handoff

import android.app.Activity
import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry

/**
 * An app that opens `https://applink.okapi.test` links, for tests. It closes at once. Android
 * sends web links only to an app verified or approved for their site, so a test approves it first
 * ([approve]), as a person does in Android's settings.
 */
class TestLinkApp : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        finish()
    }
}

/** Lets [TestLinkApp] open its site's links, as a person allows it in Android's settings. */
fun approve() {
    val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
    automation.executeShellCommand("pm set-app-links-user-selection --user 0 --package app.jrny.browser.test true $SITE").close()
    Thread.sleep(500)
}

/** The site [TestLinkApp] opens. `.test` names no real site, so no page ever loads from it. */
const val SITE = "applink.okapi.test"
