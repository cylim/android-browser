package app.jrny.browser.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.library.HistoryRange

/** How far back to clear history, one choice a row (SPEC, "Browsing features"). */
@Composable
internal fun HistoryRangeChoice(range: HistoryRange, onChoose: (HistoryRange) -> Unit) {
    Column(Modifier.selectableGroup()) {
        HistoryRange.entries.forEach { option ->
            val label = when (option) {
                HistoryRange.LastHour -> R.string.history_range_hour
                HistoryRange.TodayAndYesterday -> R.string.history_range_days
                HistoryRange.Everything -> R.string.history_range_all
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .selectable(selected = range == option, role = Role.RadioButton) { onChoose(option) }
                    .testTag("range-${option.name}"),
            ) {
                RadioButton(selected = range == option, onClick = null)
                Text(stringResource(label), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
            }
        }
    }
}
