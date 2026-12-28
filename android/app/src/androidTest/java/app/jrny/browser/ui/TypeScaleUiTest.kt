package app.jrny.browser.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The app's type scale: how its text breaks across lines. */
@RunWith(AndroidJUnit4::class)
class TypeScaleUiTest {

    @get:Rule
    val compose = createComposeRule()

    /**
     * A dialog's title breaks between words: "certificate" goes whole onto the next line rather
     * than as "cer-" and "tificate", as the certificate dialog on a phone showed it.
     */
    @Test
    fun aDialogTitleBreaksBetweenWords() {
        val title = "127.0.0.1 has a certificate Okapi doesn't trust"
        compose.setContent {
            JrnyTheme {
                Box(Modifier.width(272.dp)) {
                    Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.testTag("title"))
                }
            }
        }
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag("title").fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        val layout = results.single()
        assertTrue("the title takes more than one line here", layout.lineCount > 1)
        for (line in 0 until layout.lineCount - 1) {
            val end = layout.getLineEnd(line)
            assertTrue("line $line ends inside a word: ${title.substring(0, end)}|", title[end - 1] == ' ' || title[end] == ' ')
        }
    }

    /**
     * At normal text size a dialog's words all fit a line, and none is hyphenated: the Profile's
     * name in the notification ask moves whole to the next line, where the phone showed "Per-sonal".
     */
    @Test
    fun atNormalSizeADialogsTextBreaksBetweenWords() {
        val body = "Its notifications say they come from Personal. They show while one of its pages is open, " +
            "or at any time when push is on for this Profile. Other Profiles ask on their own."
        compose.setContent {
            JrnyTheme {
                Box(Modifier.width(262.dp)) {
                    Text(body, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("body"))
                }
            }
        }
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag("body").fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        val layout = results.single()
        for (line in 0 until layout.lineCount - 1) {
            val end = layout.getLineEnd(line)
            assertTrue("line $line ends inside a word: ${body.substring(0, end)}|", body[end - 1] == ' ' || body[end] == ' ')
        }
    }

    /**
     * At 200% text, English breaks between words, where it showed "an-other" and "An-droid", and
     * German, with its long compounds, hyphenates.
     */
    @Test
    fun largeTextHyphenatesOnlyInALanguageOfLongCompounds() {
        val body = "Another app installs Android updates for another Profile and its downloads"
        var german: androidx.compose.ui.text.style.Hyphens? = null
        compose.setContent {
            val context = androidx.compose.ui.platform.LocalContext.current
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, 2f)) {
                JrnyTheme {
                    Box(Modifier.width(200.dp)) {
                        Text(body, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("body"))
                    }
                }
                val config = android.content.res.Configuration(androidx.compose.ui.platform.LocalConfiguration.current).apply { setLocale(java.util.Locale.GERMAN) }
                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalContext provides context.createConfigurationContext(config)) {
                    JrnyTheme { german = MaterialTheme.typography.bodyMedium.hyphens }
                }
            }
        }
        compose.waitForIdle()
        assertTrue("German at 200% hyphenates: $german", german == androidx.compose.ui.text.style.Hyphens.Auto)
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag("body").fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        val layout = results.single()
        assertTrue("the text takes several lines here", layout.lineCount > 2)
        for (line in 0 until layout.lineCount - 1) {
            val end = layout.getLineEnd(line)
            assertTrue("line $line ends inside a word: ${body.substring(0, end)}|", body[end - 1] == ' ' || body[end] == ' ')
        }
    }
}
