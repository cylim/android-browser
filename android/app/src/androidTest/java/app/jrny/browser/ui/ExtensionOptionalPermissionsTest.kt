package app.jrny.browser.ui

import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import app.jrny.browser.patientComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.engine.Engine
import app.jrny.browser.engine.Extensions
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * An extension's optional permissions and sites (SPEC, "Extensions"): each has a switch in its
 * panel that gives it and takes it back, with the debug build's own test extension
 * (`src/debug/assets/optional-test`).
 */
@RunWith(AndroidJUnit4::class)
class ExtensionOptionalPermissionsTest {

    @get:Rule
    val compose = patientComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** What the person gave the test extension. Call it on the main thread, as [await] does. */
    private fun granted() =
        Extensions.installed.first { it.id == ID }.metaData.let { it.grantedOptionalPermissions.toList() + it.grantedOptionalOrigins }

    @Before
    fun install() {
        val done = CountDownLatch(1)
        onMain { Engine.runtime(context).webExtensionController.installBuiltIn(LOCATION).accept({ done.countDown() }, { done.countDown() }) }
        assertTrue("not installed", done.await(30, TimeUnit.SECONDS))
        await("listed", 30_000) { Extensions.installed.any { it.id == ID } }
    }

    @After
    fun uninstall() {
        val done = CountDownLatch(1)
        onMain {
            Engine.runtime(context).webExtensionController.list().accept({ all ->
                val found = all.orEmpty().firstOrNull { it.id == ID }
                if (found == null) done.countDown() else Engine.runtime(context).webExtensionController.uninstall(found).accept({ done.countDown() }, { done.countDown() })
            }, { done.countDown() })
        }
        done.await(30, TimeUnit.SECONDS)
    }

    /** An extension outside Mozilla's Recommended program, as this test one is, is told as one whose updates no one at Mozilla reviews. */
    @Test
    fun theAddQuestionSaysMozillaDoesntReviewAnExtensionOutsideItsRecommendedProgram() {
        val extension = onMain { Extensions.installed.first { it.id == ID } }
        val ask = app.jrny.browser.engine.ExtensionAsk.Add(
            extension,
            app.jrny.browser.engine.ExtensionPermissions.of(emptyArray(), emptyArray(), emptyArray()),
            Extensions.ADDONS_HOST,
            recommended = extension.metaData.isRecommended,
        ) { _, _ -> }
        compose.setContent { JrnyTheme { AddDialog(ask) } }
        compose.onNodeWithText("Mozilla doesn't review this extension's updates.").assertExists()
    }

    /** Two extensions ask at once, as when both have an update: the second question comes after the first. */
    @Test
    fun aSecondExtensionsQuestionWaitsForTheFirstOnesAnswer() {
        await("uBlock Origin", 60_000) { Extensions.installed.any { it.id != ID } }
        val (first, second) = onMain { Extensions.installed.first { it.id == ID } to Extensions.installed.first { it.id != ID } }
        val answers = mutableListOf<String>()
        fun ask(extension: org.mozilla.geckoview.WebExtension, name: String) = app.jrny.browser.engine.ExtensionAsk.Allow(
            extension, app.jrny.browser.engine.ExtensionPermissions.of(arrayOf("tabs"), emptyArray(), emptyArray()), update = true, endsLimit = false,
        ) { allow ->
            Extensions.askAnswered()
            answers += "$name $allow"
        }
        compose.setContent { JrnyTheme { ExtensionAsks() } }
        onMain {
            assertTrue(Extensions.askNext(ask(first, "first")))
            assertTrue(Extensions.askNext(ask(second, "second")))
            assertFalse("one waiting question for each extension", Extensions.askNext(ask(second, "again")))
        }
        val notNow = compose.onNodeWithText(context.getString(app.jrny.browser.R.string.not_now))
        val allow = compose.onNodeWithText(context.getString(app.jrny.browser.R.string.allow))
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        notNow.performClick()
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        assertEquals(listOf("first false"), answers)
        // Neither answer of the next question takes a tap in its first moment, as a double tap is.
        compose.onNodeWithText(second.metaData.name!!, substring = true).assertExists()
        notNow.performClick()
        allow.performClick()
        assertEquals("a second tap at once", listOf("first false"), answers)
        compose.mainClock.autoAdvance = true
        compose.mainClock.advanceTimeBy(1_000)
        allow.performClick()
        compose.waitUntil(5_000) { answers == listOf("first false", "second true") }
        onMain { assertTrue("no question left", Extensions.ask == null) }
    }

    @Test
    fun eachOptionalPermissionAndSiteIsGivenAndTakenBackWithItsSwitch() {
        compose.setContent {
            JrnyTheme { ExtensionPanel(ID, listOf(TestProfiles.personal, TestProfiles.work), onWorksIn = { _, _ -> }, onBack = {}, onClose = {}, contentPadding = androidx.compose.foundation.layout.PaddingValues()) }
        }
        val navigation = compose.onNodeWithTag("extension-optional-webNavigation")
        val site = compose.onNodeWithTag("extension-optional-https://example.com/*")
        navigation.performScrollTo().assertIsOff()
        site.performScrollTo().assertIsOff()

        navigation.performClick()
        await("navigation given", 15_000) { "webNavigation" in granted() }
        navigation.performScrollTo().assertIsOn()
        site.performClick()
        await("the site given", 15_000) { "https://example.com/*" in granted() }
        site.performScrollTo().assertIsOn()

        navigation.performClick()
        await("navigation taken back", 15_000) { "webNavigation" !in granted() }
        site.performScrollTo().performClick()
        await("the site taken back", 15_000) { granted().isEmpty() }
        navigation.performScrollTo().assertIsOff()
        site.performScrollTo().assertIsOff()

        // With cookies, the extension reads every Profile's, so it can't be kept to some; taken
        // back, the boxes come back.
        compose.onNodeWithTag("extension-profile-${TestProfiles.work.id.value}").performScrollTo()
        compose.onNodeWithTag("extension-optional-cookies").performScrollTo().performClick()
        await("cookies given", 15_000) { "cookies" in granted() }
        compose.onNodeWithTag("extension-cannot-limit").performScrollTo()
        compose.onNodeWithTag("extension-optional-cookies").performScrollTo().performClick()
        await("cookies taken back", 15_000) { granted().isEmpty() }
        compose.onNodeWithTag("extension-profile-${TestProfiles.work.id.value}").performScrollTo()
    }

    /** Cookies for a limited extension: its row says first that the limit ends, and giving them ends it. */
    @Test
    fun givingCookiesToALimitedExtensionEndsItsLimit() {
        val forgotten = java.util.concurrent.CopyOnWriteArrayList<String>()
        val forget = Extensions.forgetLimit
        onMain {
            Extensions.limits = app.jrny.browser.engine.ExtensionLimits(mapOf(ID to setOf(TestProfiles.work.id)))
            Extensions.forgetLimit = { forgotten += it }
        }
        try {
            compose.setContent {
                JrnyTheme { ExtensionPanel(ID, listOf(TestProfiles.personal, TestProfiles.work), onWorksIn = { _, _ -> }, onBack = {}, onClose = {}, contentPadding = androidx.compose.foundation.layout.PaddingValues()) }
            }
            compose.onNodeWithText(context.getString(app.jrny.browser.R.string.extension_allow_ends_limit)).performScrollTo()
            compose.onNodeWithTag("extension-optional-cookies").performScrollTo().performClick()
            await("cookies given", 15_000) { "cookies" in granted() }
            await("the limit forgotten") { forgotten.toList() == listOf(ID) }
        } finally {
            onMain {
                Extensions.limits = app.jrny.browser.engine.ExtensionLimits.NONE
                Extensions.forgetLimit = forget
            }
        }
    }

    private companion object {
        const val ID = "optional-test@okapi.jrny.app"
        const val LOCATION = "resource://android/assets/optional-test/"
    }
}
