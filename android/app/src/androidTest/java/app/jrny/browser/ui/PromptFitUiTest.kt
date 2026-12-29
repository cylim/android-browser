package app.jrny.browser.ui

import android.icu.text.BreakIterator
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.then
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/**
 * The bars over a page in every language, right to left too, at normal, larger and twice the text
 * size, on a narrow and a common phone: no message or action is cut, and no line breaks inside a
 * word. Where the two don't fit side by side, the action goes under the message.
 */
@RunWith(AndroidJUnit4::class)
class PromptFitUiTest {
    @get:Rule
    val compose = createComposeRule()

    private var language by mutableStateOf("en")
    private var scale by mutableStateOf(1f)
    private var width by mutableStateOf(411)

    @Test
    fun noBarBreaksAWordOrCutsItsTextInAnyLanguage() {
        compose.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(DpSize(width.dp, 800.dp)) then
                    DeviceConfigurationOverride.FontScale(scale) then
                    DeviceConfigurationOverride.Locales(LocaleList(language)),
            ) {
                JrnyTheme {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        IncomingLinkPrompt("Personal", onMove = {}, onDismiss = {})
                        IncomingLinkPrompt("Personal", onMove = {}, onDismiss = {}, byRule = true)
                        SiteRuleOfferPrompt("docs.example.com", "Work", onAlways = {}, onDismiss = {})
                        SiteRuleSavedPrompt("docs.example.com", "Work", onShow = {}, onDismiss = {})
                        MovedPrompt(1, "Work", onUndo = {}, onDismiss = {})
                        MovedPrompt(3, "Work", onUndo = {}, onDismiss = {})
                        UnpinnedPrompt("Example", asPin = false, onUndo = {}, onDismiss = {})
                        DownloadStartedPrompt("report.pdf", onShow = {}, onDismiss = {})
                        OpenedBehindPrompt(onShow = {}, onDismiss = {})
                        HandoffPrompt(link = "maps", appName = "Maps", canOpen = true, onOpen = {}, onDismiss = {})
                        PageNotePrompt(PageNote.PageSaved, onReadingList = {}, onUndoBookmark = {}, onDismiss = {})
                        PageNotePrompt(PageNote.Bookmarked("https://example.com/", "Example"), onReadingList = {}, onUndoBookmark = {}, onDismiss = {})
                        // Notes with no action, the longest of them.
                        PageNotePrompt(PageNote.NotWebAddress, onReadingList = {}, onUndoBookmark = {}, onDismiss = {})
                        HandoffPrompt(link = "maps", appName = null, canOpen = false, onOpen = {}, onDismiss = {})
                    }
                }
            }
        }
        val problems = mutableListOf<String>()
        for (lang in LANGUAGES) for (s in listOf(1f, 1.3f, 2f)) for (w in listOf(360, 411)) {
            compose.runOnIdle {
                language = lang
                scale = s
                width = w
            }
            compose.waitForIdle()
            val texts = compose.onAllNodes(
                hasAnyAncestor(SemanticsMatcher("a bar") { it.config.getOrNull(SemanticsProperties.TestTag)?.endsWith("-prompt") == true }) and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
                useUnmergedTree = true,
            ).fetchSemanticsNodes()
            assertTrue("bars found in $lang", texts.size >= 24)
            for (node in texts) {
                val results = mutableListOf<TextLayoutResult>()
                node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
                val laid = results.single()
                val text = laid.layoutInput.text.text
                val where = "$lang at ${s}x, ${w}dp: \"$text\""
                // Cut: an ellipsis, lines past the most it may have, or a line wider than the text's own place.
                val widest = (0 until laid.lineCount).maxOf { laid.getLineRight(it) - laid.getLineLeft(it) }
                if ((0 until laid.lineCount).any(laid::isLineEllipsized) || laid.multiParagraph.didExceedMaxLines || widest > node.size.width + 1) {
                    problems += "cut (${laid.lineCount} lines, widest $widest in ${node.size.width}): $where"
                }
                val breaks = BreakIterator.getLineInstance(Locale.forLanguageTag(lang)).apply { setText(text) }
                for (line in 0 until laid.lineCount - 1) {
                    val end = laid.getLineEnd(line)
                    if (!breaks.isBoundary(end)) problems += "breaks inside a word at $end: $where"
                }
            }
        }
        assertTrue(problems.distinct().joinToString("\n"), problems.isEmpty())
    }

    private companion object {
        val LANGUAGES = listOf(
            "en", "ar", "de", "es", "fr", "hi", "in", "it", "ja", "ko", "nl", "pl", "pt-BR", "ru", "tr", "vi", "zh-CN", "zh-TW",
        )
    }
}
