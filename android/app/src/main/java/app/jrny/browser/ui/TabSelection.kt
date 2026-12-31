package app.jrny.browser.ui

import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.clickable
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.address.WebAddress
import app.jrny.browser.profile.Profile
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.TabId

/**
 * The Tabs picked in the Tab list or the grid while it selects several at once (SPEC, "Select
 * Tabs"). [ids] is null while it doesn't select. A screen reader hears each Tab's row as a checkbox.
 */
@Stable
class TabSelection {
    var ids: Set<TabId>? by mutableStateOf(null)
        private set

    val active: Boolean get() = ids != null

    /** Starts selecting, with [first] picked. */
    fun start(first: TabId? = null) {
        ids = setOfNotNull(first)
    }

    fun toggle(id: TabId) {
        ids = ids?.let { if (id in it) it - id else it + id }
    }

    /** Picks every one of [all], as "Select all" does. */
    fun selectAll(all: Collection<TabId>) {
        if (ids != null) ids = all.toSet()
    }

    fun end() {
        ids = null
    }

    /** Whether [tab] is picked, or null while nothing is being selected. */
    fun checked(tab: SavedTab): Boolean? = ids?.let { tab.id in it }

    /** Leaves out the picked Tabs that aren't among [present] any more, as after a rebuilt window. */
    fun keepOnly(present: Collection<TabId>) {
        val picked = ids ?: return
        if (!present.containsAll(picked)) ids = picked.intersect(present.toSet())
    }

    companion object {
        /** Keeps the picked Tabs' ids across a rebuilt window, and nothing while not selecting. */
        val Saver: Saver<TabSelection, LongArray> = Saver(
            save = { selection -> selection.ids?.map { it.value }?.toLongArray() },
            restore = { saved -> TabSelection().apply { ids = saved.map(::TabId).toSet() } },
        )
    }
}

/**
 * The Tabs picked, kept when Android rebuilds the window (SPEC, "Select Tabs"). Selecting ends
 * with the [profile] shown: another Profile's list starts with nothing picked.
 */
@Composable
fun rememberTabSelection(profile: ProfileId? = null): TabSelection =
    rememberSaveable(profile?.value, saver = TabSelection.Saver) { TabSelection() }

/** Drops from [selection] the Tabs no longer in [tabs]. */
@Composable
internal fun KeepPickedPresent(selection: TabSelection, tabs: List<SavedTab>) {
    LaunchedEffect(selection, tabs) { selection.keepOnly(tabs.map { it.id }) }
}

/** While selecting, a row's or a card's tap picks it or leaves it, and a screen reader hears a checkbox. */
fun Modifier.selectionToggle(checked: Boolean, onToggle: () -> Unit): Modifier =
    leftOutOfAutofill().toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle() })

/** The check of a row being selected, in the close button's 48dp slot. It is the row's state, not a control of its own. */
@Composable
fun SelectionMark(checked: Boolean, modifier: Modifier = Modifier) {
    Box(modifier.padding(end = LIST_ICON_INSET).width(48.dp), contentAlignment = Alignment.Center) {
        Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.testTag("tab-check"))
    }
}

/**
 * What can be done with the picked Tabs, in place of the Tab Overview's bar or above the Sidebar's
 * list: close them with one "Undo", pin them, move them to a Folder or to another Profile of
 * [others]. "Done" or Back stops selecting. An action that none of the picked Tabs allows is
 * off: a Private Tab can only be closed, and a Pinned Tab is pinned already.
 */
@Composable
fun TabSelectionBar(selection: TabSelection, tabs: TabsUi, others: List<Profile>, modifier: Modifier = Modifier) {
    val picked = tabs.all.filter { selection.checked(it) == true }
    var dialog by remember { mutableStateOf<PinDialog?>(null) }
    var moving by remember { mutableStateOf(false) }
    BackHandler(onBack = selection::end)
    val pinnable = picked.filter { !it.isPrivate && !it.isPinned && WebAddress.isWebAddress(it.url) }
    val groupable = picked.filter { !it.isPrivate && !it.isPinned }
    val movable = picked.filter { !it.isPrivate && WebAddress.isWebAddress(it.url) }
    Column(modifier.fillMaxWidth().testTag("tab-selection-bar")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                pluralStringResource(R.plurals.tabs_selected, picked.size, picked.size),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f).padding(start = LIST_TEXT_INSET).testTag("tabs-selected"),
            )
            // Every Tab in two taps, where the Sidebar has no "Close all Tabs" of its own.
            TextButton(
                onClick = { selection.selectAll(tabs.all.map { it.id }) },
                enabled = picked.size < tabs.all.size,
                modifier = Modifier.testTag("select-all-tabs"),
            ) { Text(stringResource(R.string.select_all)) }
            TextButton(onClick = selection::end, modifier = Modifier.testTag("end-selection")) { Text(stringResource(R.string.done)) }
        }
        Row(horizontalArrangement = Arrangement.SpaceEvenly, modifier = Modifier.fillMaxWidth()) {
            // Each action names itself under its icon, a quarter of the width each.
            @Composable
            fun RowScope.Action(icon: ImageVector, label: Int, tag: String, enabled: Boolean, onClick: () -> Unit) {
                val color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 56.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                        .padding(vertical = 4.dp)
                        .testTag(tag),
                ) {
                    Icon(icon, contentDescription = null, tint = color)
                    Text(
                        stringResource(label),
                        style = MaterialTheme.typography.labelSmall,
                        color = color,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp, start = 2.dp, end = 2.dp),
                    )
                }
            }
            Action(Icons.Filled.Close, R.string.close_tabs, "selection-close", picked.isNotEmpty()) {
                tabs.closeInactive(picked.map { it.id })
                selection.end()
            }
            Action(JrnyIcons.Pin, R.string.pin_tabs, "selection-pin", pinnable.isNotEmpty()) {
                tabs.pinTabs(pinnable)
                selection.end()
            }
            Action(JrnyIcons.Folder, R.string.move_tab_to_folder, "selection-folder", groupable.isNotEmpty()) { dialog = PinDialog.MoveTabs(groupable) }
            Action(Icons.AutoMirrored.Filled.ExitToApp, R.string.move_to_profile, "selection-move", movable.isNotEmpty() && others.isNotEmpty()) { moving = true }
        }
        // Why Move to Profile can't be used, as the page menu says.
        if (others.isEmpty()) {
            Text(
                stringResource(R.string.menu_needs_second_profile),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.fillMaxWidth().padding(horizontal = LIST_TEXT_INSET).testTag("selection-move-reason"),
            )
        }
    }
    dialog?.let { open ->
        PinDialogs(open, tabs.pins, onDialog = { dialog = it }, onDone = {
            dialog = null
            selection.end()
        })
    }
    if (moving) {
        ProfilePickerDialog(
            ProfilePick.Move,
            others,
            onChoose = { target ->
                moving = false
                tabs.moveTabs(movable, target)
                selection.end()
            },
            onDismiss = { moving = false },
            several = movable.size > 1,
        )
    }
}
