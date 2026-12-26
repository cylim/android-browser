package app.jrny.browser.tab

import app.jrny.browser.LeavesTabsAsFound
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.MainActivity
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestPages.runInPage
import app.jrny.browser.TestServer
import app.jrny.browser.engine.Translations
import app.jrny.browser.ui.SessionViews
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Translate pages (SPEC, "Translate pages"): the engine finds a page's language, translates it on
 * the device with Mozilla's models, downloaded for that, and shows it as it came again. This
 * needs the network once, for the models; the page itself comes from this device.
 */
@RunWith(AndroidJUnit4::class)
class TranslateTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private fun page(lang: String, title: String, text: String) = "<html lang=\"$lang\"><head><meta charset=\"utf-8\"><title>$title</title></head><body><p id=\"text\">$text</p></body></html>"

    /**
     * Two pages, in French and in Spanish. Each test translates its own language: the engine keeps
     * a language's models loaded for a while after they are deleted, so a second translation from
     * the same language would download nothing.
     */
    private val french = page(
        "fr", "Le marché",
        "Le chat dort sur la table de la cuisine. Demain matin, nous allons au marché pour acheter du pain, " +
            "des pommes et du fromage. Ma sœur préfère les fleurs jaunes, mais mon frère aime les fleurs rouges.",
    )
    private val spanish = page(
        "es", "El mercado",
        "El gato duerme sobre la mesa de la cocina. Mañana por la mañana vamos al mercado a comprar pan, " +
            "manzanas y queso. Mi hermana prefiere las flores amarillas, pero mi hermano quiere las flores rojas.",
    )
    private val italian = page(
        "it", "Il mercato",
        "Il gatto dorme sul tavolo della cucina. Domani mattina andiamo al mercato a comprare il pane, " +
            "le mele e il formaggio. Mia sorella preferisce i fiori gialli, ma mio fratello ama i fiori rossi.",
    )
    private val server = TestServer(mapOf("/" to french, "/es" to spanish, "/it" to italian), loopback = true)

    /**
     * The page's address on a site of its own: the engine offers to translate each site once
     * while the app runs, so each test has its own `*.localhost` name for 127.0.0.1.
     */
    private val site = "translate${System.nanoTime()}.localhost"

    private fun address(path: String) = server.url(path).replace("127.0.0.1", site)

    @After
    fun cleanUp() {
        server.close()
    }

    /**
     * Opens [url] as a link from another app does, and returns its Tab once it shows the page.
     * The engine translates only a page on screen: it starts with what the person can see.
     */
    private fun open(url: String): Tab {
        compose.activityRule.scenario.onActivity { it.browser!!.openIncomingLink(url) }
        var tab: Tab? = null
        compose.waitUntil(15_000) {
            compose.activityRule.scenario.onActivity { activity ->
                val browser = activity.browser!!
                tab = browser.active.value?.selected?.takeIf { it.url == url }?.let(browser::tabFor)
            }
            tab != null
        }
        Espresso.closeSoftKeyboard()
        await("page on screen") { SessionViews.viewOf(tab!!.session) != null }
        return tab!!
    }

    private fun <T> call(timeoutMs: Long = 60_000, block: suspend () -> T): T {
        val done = CountDownLatch(1)
        var result: Result<T>? = null
        onMain { MainScope().launch { result = runCatching { block() }; done.countDown() } }
        if (!done.await(timeoutMs, TimeUnit.MILLISECONDS)) throw AssertionError("The engine didn't answer")
        return result!!.getOrThrow()
    }

    private fun text(tab: Tab): String = runInPage(tab, "document.getElementById('text').textContent").orEmpty()

    /** Waits until the page's text holds [what], and returns it. */
    private fun awaitText(tab: Tab, what: String, timeoutMs: Long = 60_000): String {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val now = text(tab)
            if (now.contains(what, ignoreCase = true)) return now
            if (System.currentTimeMillis() > deadline) throw AssertionError("The page never read \"$what\": $now")
            Thread.sleep(250)
        }
    }

    @Test
    fun aSpanishPageIsTranslatedOnTheDeviceAndShownAsItCameAgain() {
        val tab = open(address("/es"))
        await("the engine finds the page's language", timeoutMs = 60_000) { tab.translation.status?.page != null }
        val status = onMain { tab.translation.status }!!
        assertEquals("es", status.page)
        assertTrue("the engine can translate on this device", call { Translations.supported() })
        assertTrue("Spanish is foreign to a device in English: $status", status.foreign)
        await("the engine offers to translate", timeoutMs = 30_000) { tab.translation.offered }

        // A model kept from an earlier run would hide the download; the engine knows its size first.
        assertTrue(call { Translations.delete(null) })
        val size = call { Translations.downloadSize("es", "en") }
        assertTrue("the engine knows the download's size: $size", (size ?: 0L) > 1_000_000L)

        var error: Throwable? = null
        onMain { tab.translation.translate("es", "en").accept({}, { error = it }) }
        await("the page is translated", timeoutMs = 150_000) { tab.translation.status?.translated == true || error != null }
        assertEquals("the translation's error", null, error)
        val translated = awaitText(tab, "cat")
        assertFalse("translated: $translated", translated.contains("gato duerme"))
        assertEquals("es" to "en", onMain { tab.translation.status?.translation })
        assertFalse("the offer goes once the person translates", onMain { tab.translation.offered })

        // Only the models for Spanish to English came, for this translation.
        assertEquals("nothing more to download", 0L, call { Translations.downloadSize("es", "en") })

        onMain { tab.translation.showOriginal() }
        await("the page reads in Spanish again", timeoutMs = 30_000) { !tab.isLoading && tab.translation.status?.translation == null }
        awaitText(tab, "gato duerme", timeoutMs = 30_000)

        // Deleting every language's models takes them off the device: the next translation downloads them again.
        assertTrue(call { Translations.delete(null) })
        assertTrue("the models are gone", (call { Translations.downloadSize("es", "en") } ?: 0L) > 0L)
    }

    /**
     * The person's way through it: the offer over the page, Translate, which first shows the
     * models' size when they aren't on the device, then the note with Show original, and the page
     * menu's row, which reads Show original while the page is translated.
     */
    @Test
    fun theOfferAsksWithTheDownloadsSizeThenThePageMenuShowsTheOriginal() {
        assertTrue(call { Translations.delete(null) })
        val tab = open(address("/"))
        compose.waitUntil(60_000) { compose.onAllNodesWithTag("translate-offer-prompt").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("This page is in French").assertExists()
        compose.onNodeWithTag("translate-offer-action").performClick()

        // Nothing downloads before the person taps Translate in the dialog, which names the size.
        compose.waitUntil(30_000) { compose.onAllNodesWithTag("translate-size").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("translate-size").assertTextContains("of language models from Mozilla", substring = true)
        compose.onNodeWithTag("translate-from").assertTextContains("French", substring = true)
        compose.onNodeWithTag("translate-to").assertTextContains("English", substring = true)
        assertTrue("nothing downloaded yet", (call { Translations.downloadSize("fr", "en") } ?: 0L) > 1_000_000L)
        compose.onNodeWithTag("confirm-translate").performClick()

        awaitText(tab, "cat", timeoutMs = 150_000)
        compose.waitUntil(30_000) { compose.onAllNodesWithText("Translated from French to English").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-translate").performScrollTo().assertTextContains("Show original").performClick()
        awaitText(tab, "chat dort", timeoutMs = 30_000)

        // Back as it came, the menu offers Translate page again, whose models are on the device now.
        await("the page shows as it came") { !tab.isLoading && tab.translation.status?.translation == null }
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-translate").performScrollTo().assertTextContains("Translate page", substring = true).performClick()
        compose.waitUntil(30_000) { compose.onAllNodesWithTag("translate-size").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("translate-size").assertTextContains("never leaves it", substring = true)
        compose.onNodeWithText("Cancel").performClick()
        assertTrue(call { Translations.delete(null) })
    }

    private fun settings(change: (app.jrny.browser.settings.Settings) -> app.jrny.browser.settings.Settings) =
        compose.activityRule.scenario.onActivity { it.browser!!.updateSettings(change) }

    /**
     * "Always translate Italian", ticked in the dialog: the engine then translates Italian pages as
     * they load, downloading the models itself, and offers them again once it is off.
     */
    @Test
    fun aLanguageAlwaysTranslatedIsTranslatedAsItsPagesLoad() {
        assertTrue(call { Translations.delete(null) })
        try {
            val tab = open(address("/it"))
            await("the engine finds the page's language", timeoutMs = 60_000) { tab.translation.status?.page == "it" }
            compose.onNodeWithTag("page-menu").performClick()
            compose.onNodeWithTag("menu-translate").performScrollTo().performClick()
            compose.waitUntil(30_000) { compose.onAllNodesWithTag("translate-always").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("translate-always").assertTextContains("Always translate Italian", substring = true).performClick()
            compose.onNodeWithText("Cancel").performClick()
            compose.activityRule.scenario.onActivity { assertEquals(setOf("it"), it.browser!!.settings.value.alwaysTranslate) }
            compose.waitUntil(15_000) { call { Translations.languageSetting("it") } == "always" }

            onMain { tab.reload() }
            awaitText(tab, "cat", timeoutMs = 150_000)

            settings { it.copy(alwaysTranslate = emptySet()) }
            compose.waitUntil(15_000) { call { Translations.languageSetting("it") } == "offer" }
        } finally {
            settings { it.copy(alwaysTranslate = emptySet()) }
            assertTrue(call { Translations.delete(null) })
        }
    }

    /**
     * "Never translate <site>", kept with the Profile's Site settings: the engine's offer doesn't
     * show for its pages, the dialog shows it ticked, and unticking it forgets it.
     */
    @Test
    fun aSiteNeverTranslatedGetsNoOfferAndTheDialogUndoesIt() {
        val url = address("/es")
        val origin = app.jrny.browser.site.SiteOrigin.of(url)!!
        compose.activityRule.scenario.onActivity { activity ->
            val browser = activity.browser!!
            browser.setSiteSetting(browser.activeProfile.value!!, origin, app.jrny.browser.site.SiteSetting.Translate, false)
        }
        fun never(): Boolean? {
            var kept: Boolean? = null
            compose.activityRule.scenario.onActivity { activity ->
                kept = activity.browser!!.siteSettings.value?.second?.firstOrNull { it.origin == origin }?.settings?.get(app.jrny.browser.site.SiteSetting.Translate)
            }
            return kept
        }
        compose.waitUntil(10_000) { never() == false }
        try {
            val tab = open(url)
            await("the engine finds the page's language", timeoutMs = 60_000) { tab.translation.status?.page == "es" }
            // The engine offers as it finds the language; a moment more is enough to see none.
            Thread.sleep(3_000)
            assertFalse("a site never translated got the offer", onMain { tab.translation.offered })
            assertTrue(compose.onAllNodesWithTag("translate-offer-prompt").fetchSemanticsNodes().isEmpty())

            compose.onNodeWithTag("page-menu").performClick()
            compose.onNodeWithTag("menu-translate").performScrollTo().performClick()
            compose.waitUntil(30_000) { compose.onAllNodesWithTag("translate-never-site").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("translate-never-site")
                .assertTextContains("Never translate $site", substring = true)
                .assert(androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.ToggleableState, androidx.compose.ui.state.ToggleableState.On))
                .performClick()
            compose.onNodeWithText("Cancel").performClick()
            compose.waitUntil(10_000) { never() == null }
        } finally {
            compose.activityRule.scenario.onActivity { activity ->
                val browser = activity.browser!!
                browser.resetSiteSetting(browser.activeProfile.value!!, origin, app.jrny.browser.site.SiteSetting.Translate)
            }
        }
    }
}
