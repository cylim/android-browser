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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.site.Autoplay

/** The words for an [Autoplay] choice, as Settings shows it. */
@Composable
internal fun autoplayLabel(choice: Autoplay): String = stringResource(
    when (choice) {
        Autoplay.AllowAll -> R.string.autoplay_allow_all
        Autoplay.BlockOnCellular -> R.string.autoplay_block_on_cellular
        Autoplay.BlockAudible -> R.string.autoplay_block_audible
        Autoplay.BlockAll -> R.string.autoplay_block_all
    },
)

/**
 * Chooses what plays by itself on sites without an Autoplay choice of their own (SPEC, "Site
 * permissions and Site settings"). A tap on a choice keeps it.
 */
@Composable
internal fun AutoplayDialog(current: Autoplay, onChoose: (Autoplay) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("autoplay-dialog"),
        title = { Text(stringResource(R.string.autoplay)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.autoplay_explanation), style = MaterialTheme.typography.bodyMedium)
                Column(Modifier.selectableGroup().padding(top = 8.dp)) {
                    Autoplay.entries.forEach { option ->
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .selectable(selected = current == option, role = Role.RadioButton) { onChoose(option) }
                                .testTag("autoplay-${option.name}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            RadioButton(selected = current == option, onClick = null)
                            Text(autoplayLabel(option))
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
