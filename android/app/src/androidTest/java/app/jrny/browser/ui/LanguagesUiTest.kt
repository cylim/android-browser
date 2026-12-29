package app.jrny.browser.ui

import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import android.provider.Settings
import android.util.Base64
import androidx.compose.material3.Text
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.intl.LocaleList as ComposeLocales
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.tab.ErrorPages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale
import androidx.compose.ui.res.stringResource
import app.jrny.browser.R

/** Text joined the way each language joins it, the Language row, and right-to-left pages (SPEC, "Languages"). */
@RunWith(AndroidJUnit4::class)
class LanguagesUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun showList(language: String, items: List<String>, or: Boolean = false) = compose.setContent {
        DeviceConfigurationOverride(DeviceConfigurationOverride.Locales(ComposeLocales(language))) {
            Text(if (or) orList(items) else andList(items))
        }
    }

    /** Okapi's text in a device set to [tag], as Android picks it from the APK's folders. */
    private fun textIn(tag: String): String {
        val configuration = android.content.res.Configuration(context.resources.configuration)
        configuration.setLocales(android.os.LocaleList.forLanguageTags(tag))
        return context.createConfigurationContext(configuration).getString(app.jrny.browser.R.string.new_tab)
    }

    @Test
    fun aDeviceInEuropeanOrAnyPortugueseGetsPortuguese() {
        assertEquals("Nova aba", textIn("pt-BR"))
        // Okapi's Portuguese is written for Brazil, and it is still Portuguese, not English, for Portugal and the rest.
        assertEquals("Nova aba", textIn("pt-PT"))
        assertEquals("Nova aba", textIn("pt"))
        assertEquals("Nova aba", textIn("pt-AO"))
        assertEquals("New Tab", textIn("en-GB"))
    }

    @Test
    fun aListIsJoinedTheWayItsLanguageJoinsIt() {
        showList("ja", listOf("A", "B", "C"))
        compose.onNodeWithText("A、B、C").assertExists()
    }

    @Test
    fun aGermanListEndsInUnd() {
        showList("de", listOf("Arbeit", "Privat", "Reisen"))
        compose.onNodeWithText("Arbeit, Privat und Reisen").assertExists()
    }

    @Test
    fun alternativesUseTheLanguagesOr() {
        showList("en", listOf("q", "url"), or = true)
        compose.onNodeWithText("q or url").assertExists()
    }

    /** Before Android 13 the app's own strings join the list: the language's comma, then its "or". */
    @Test
    fun beforeAndroid13AlternativesUseTheLanguagesComma() {
        val joined = mutableMapOf<String, String>()
        compose.setContent {
            for (language in listOf("en", "ar", "ja", "zh-CN")) {
                DeviceConfigurationOverride(DeviceConfigurationOverride.Locales(ComposeLocales(language))) {
                    joined[language] = orListBefore13(
                        listOf("u", "url", "q"),
                        joined = { first, next -> stringResource(R.string.list_joined, first, next) },
                        or = { rest, last -> stringResource(R.string.link_wrapper_parameters_or, rest, last) },
                    )
                }
            }
        }
        compose.waitForIdle()
        assertEquals("u, url or q", joined["en"])
        assertEquals("u، url أو q", joined["ar"])
        assertEquals("u、url または q", joined["ja"])
        assertTrue(joined["zh-CN"], joined["zh-CN"]!!.startsWith("u、url"))
    }

    @Test
    fun theLanguageRowOpensAndroidsLanguageScreenForOkapi() {
        compose.setContent { LanguageRow() }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            compose.onNodeWithTag("setting-language").assertDoesNotExist()
            return
        }
        compose.onNodeWithTag("setting-language").assertExists()
        val screen = Intent(Settings.ACTION_APP_LOCALE_SETTINGS, "package:${context.packageName}".toUri())
        assertNotNull("Android has no language screen for apps", screen.resolveActivity(context.packageManager))
    }

    @Test
    fun theLanguageRowNamesTheLanguageWithoutItsRegion() {
        assertEquals("Deutsch", languageName(Locale.GERMANY))
        assertEquals("Português (Brasil)", languageName(Locale.forLanguageTag("pt-BR")))
    }

    @Test
    fun anErrorPageInArabicIsRightToLeft() {
        val arabic = context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocales(LocaleList(Locale.forLanguageTag("ar"))) })
        val page = ErrorPages.page(arabic, "https://example.com/", ErrorPages.Kind.Offline, dark = false)
        val html = String(Base64.decode(page.substringAfter("base64,"), Base64.DEFAULT))
        assertTrue(html, "<html lang=\"ar\" dir=\"rtl\">" in html)
    }
}
