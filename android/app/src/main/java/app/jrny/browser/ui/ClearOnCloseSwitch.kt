package app.jrny.browser.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.jrny.browser.R

/** The activity [this] context belongs to, or null. */
internal tailrec fun android.content.Context.findActivity(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** What the Profile editor saves besides the name and the look. */
data class ProfileSwitches(val locked: Boolean, val clearOnClose: Boolean = false)

/**
 * "Clear when Okapi closes" in the Profile editor (SPEC, "Clear when Okapi closes"): what goes and
 * when, and, while it is on, that every site of the Profile signs the person out each time.
 */
@Composable
internal fun ClearOnCloseSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .leftOutOfAutofill().toggleable(value = on, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 8.dp)
            .testTag("profile-clear-on-close"),
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(stringResource(R.string.clear_on_close), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            Text(
                stringResource(R.string.clear_on_close_explanation),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (on) {
                Text(
                    stringResource(R.string.clear_on_close_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 4.dp).testTag("profile-clear-on-close-warning"),
                )
            }
        }
        Switch(checked = on, onCheckedChange = null)
    }
}
