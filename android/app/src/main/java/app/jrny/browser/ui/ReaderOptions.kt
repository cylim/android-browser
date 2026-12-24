package app.jrny.browser.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.settings.ReaderBackground
import app.jrny.browser.settings.ReaderFont
import app.jrny.browser.settings.ReaderStyle

/** How Reader view shows articles in this window, from Settings (SPEC, "Reader view"). */
val LocalReaderStyle = staticCompositionLocalOf { ReaderStyle() }

/** Changes Reader view's style, as Settings keep it; nothing where there are no Settings to keep it. */
val LocalSetReaderStyle = staticCompositionLocalOf<(ReaderStyle) -> Unit> { {} }

/** "Reader view options", shown beside Reader view's button while Reader view shows. */
@Composable
fun ReaderOptionsButton() {
    var open by remember { mutableStateOf(false) }
    IconButton(onClick = { open = true }, modifier = Modifier.testTag("reader-options")) {
        Icon(JrnyIcons.TextFormat, stringResource(R.string.reader_options))
    }
    if (open) ReaderOptionsDialog(LocalReaderStyle.current, LocalSetReaderStyle.current, onDismiss = { open = false })
}

/**
 * Reader view's font, text size and background. Each choice shows at once in the article behind
 * the dialog, and Settings keep it for every Profile.
 */
@Composable
fun ReaderOptionsDialog(style: ReaderStyle, onChange: (ReaderStyle) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("reader-options-dialog"),
        title = { Text(stringResource(R.string.reader_options)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OptionsHeading(R.string.reader_font)
                Column(Modifier.selectableGroup()) {
                    listOf(ReaderFont.Serif to R.string.reader_font_serif, ReaderFont.Sans to R.string.reader_font_sans).forEach { (font, label) ->
                        ChoiceRow(stringResource(label), style.font == font, "reader-font-${font.name}") { onChange(style.copy(font = font)) }
                    }
                }
                OptionsHeading(R.string.text_size)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(
                        onClick = { onChange(style.copy(size = (style.size - ReaderStyle.SIZE_STEP).coerceAtLeast(ReaderStyle.MIN_SIZE))) },
                        enabled = style.size > ReaderStyle.MIN_SIZE,
                        modifier = Modifier.testTag("reader-smaller"),
                    ) { Icon(JrnyIcons.ZoomOut, stringResource(R.string.reader_smaller)) }
                    Text(
                        stringResource(R.string.percent, style.size),
                        style = MaterialTheme.typography.bodyLarge,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f).testTag("reader-size"),
                    )
                    IconButton(
                        onClick = { onChange(style.copy(size = (style.size + ReaderStyle.SIZE_STEP).coerceAtMost(ReaderStyle.MAX_SIZE))) },
                        enabled = style.size < ReaderStyle.MAX_SIZE,
                        modifier = Modifier.testTag("reader-larger"),
                    ) { Icon(JrnyIcons.ZoomIn, stringResource(R.string.reader_larger)) }
                }
                OptionsHeading(R.string.reader_background)
                Column(Modifier.selectableGroup()) {
                    listOf(
                        ReaderBackground.App to R.string.reader_background_app,
                        ReaderBackground.Light to R.string.theme_light,
                        ReaderBackground.Sepia to R.string.reader_background_sepia,
                        ReaderBackground.Dark to R.string.theme_dark,
                    ).forEach { (background, label) ->
                        ChoiceRow(stringResource(label), style.background == background, "reader-background-${background.name}") { onChange(style.copy(background = background)) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("reader-options-done")) { Text(stringResource(R.string.done)) } },
    )
}

@Composable
private fun OptionsHeading(label: Int) {
    Text(
        stringResource(label),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() },
    )
}

/** A radio button row of at least 48dp, chosen by a tap anywhere on it. */
@Composable
private fun ChoiceRow(label: String, selected: Boolean, tag: String, onSelect: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .testTag(tag),
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 16.dp))
    }
}
