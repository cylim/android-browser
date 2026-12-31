package app.jrny.browser.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.ripple
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.jrny.browser.R
import app.jrny.browser.profile.Profile
import app.jrny.browser.profile.ProfileColor
import app.jrny.browser.profile.ProfileEmoji
import app.jrny.browser.profile.ProfileIcon
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.ProfileLook
import app.jrny.browser.profile.ProfileTint
import app.jrny.browser.profile.ProfileName

/** Everything the layouts need to show and change Profiles. */
class ProfilesUi(
    val all: List<Profile>,
    val active: Profile,
    /** Deleted Profiles whose web data is wiped at the next cold start (SPEC, "Profiles"). */
    val pendingDeletions: Int,
    val switchTo: (Profile) -> Unit,
    /** Opens the Profile editor: for [Profile], to change it; for null, to create one. */
    val edit: (Profile?) -> Unit,
    /** Puts the Profiles in this order: the list's and the swipe's. */
    val reorder: (List<Profile>) -> Unit = {},
    /** The Profile the other browser window shows: its row says so, and a tap brings that window to the front. */
    val elsewhere: ProfileId? = null,
    /** Whether the other browser window is on screen: its row says so only then, as the person can see it. */
    val elsewhereOnScreen: Boolean = true,
    /** Opens a Profile in a new browser window, or in the other one; null where this window has no room (SPEC, "Two browser windows"). */
    val openInWindow: ((Profile) -> Unit)? = null,
) {
    /** The Profile after the active one, or before it with [step] -1, for swiping. Null at either end. */
    fun neighbour(step: Int): Profile? {
        // By id: a rename can reach the list before it reaches the Active Profile.
        val index = all.indexOfFirst { it.id == active.id }
        return if (index < 0) null else all.getOrNull(index + step)
    }
}

/**
 * The Profiles to switch between, each with an edit button, then "New Profile". Shared by the
 * Sidebar's menu and the Bottom Bar's Profile sheet. Rows are 56dp; avatars sit in 48dp slots
 * 4dp in, so they line up with the avatars around them. A long press on a row offers "Move up"
 * and "Move down", and "Open in new window" where there is room, for the Profile on screen too
 * while no other window is open. While there is room and one window, a row under "New Profile"
 * opens the second window too. The other window's Profile says it is there, the one on screen too,
 * whose Tabs that window lists. [onDone] runs after any choice.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProfileList(profiles: ProfilesUi, onDone: () -> Unit, modifier: Modifier = Modifier) {
    val moreActions = stringResource(R.string.more_actions)
    Column(modifier.testTag("profile-list")) {
        profiles.all.forEachIndexed { index, profile ->
            val active = profile.id == profiles.active.id
            var menu by remember { mutableStateOf(false) }
            fun moved(by: Int): (() -> Unit)? =
                if (index + by !in profiles.all.indices) null else ({ profiles.reorder(profiles.all.toMutableList().apply { add(index + by, removeAt(index)) }) })
            // The Profile on screen opens in a new window too, beside this one (ADR 0018), and
            // while the other window shows it too, the item brings that window to the front.
            val window = profiles.openInWindow?.takeIf { if (active) profiles.elsewhere == null || profiles.elsewhere == profile.id else profile.id != profiles.elsewhere }
            val hasMenu = profiles.all.size > 1 || window != null
            Box {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .semantics { selected = active }
                        .combinedClickable(
                            role = Role.Button,
                            onLongClickLabel = if (hasMenu) moreActions else null,
                            onLongClick = if (hasMenu) ({ menu = true }) else null,
                        ) {
                            profiles.switchTo(profile)
                            onDone()
                        }
                        .padding(start = 4.dp, end = 4.dp)
                        .testTag("profile-row-${profile.id.value}"),
                ) {
                    ProfileAvatar(profile)
                    Column(Modifier.weight(1f).padding(start = 4.dp)) {
                        Text(profile.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        // The other window's Profile, the one on screen too: its Tabs there are listed only there.
                        if (profile.id == profiles.elsewhere) {
                            Text(
                                stringResource(if (profiles.elsewhereOnScreen) R.string.in_other_window else R.string.in_window_off_screen),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("profile-elsewhere-${profile.id.value}"),
                            )
                        }
                    }
                    if (active) {
                        Icon(
                            Icons.Filled.Check,
                            contentDescription = stringResource(R.string.active_profile),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 12.dp),
                        )
                    }
                    IconButton(onClick = { profiles.edit(profile); onDone() }) {
                        Icon(Icons.Filled.Edit, stringResource(R.string.edit_profile_named, profile.name))
                    }
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, shape = RoundedCornerShape(12.dp)) {
                    if (window != null) {
                        DropdownMenuItem(
                            text = { Text(stringResource(if (profiles.elsewhere != null) R.string.open_in_other_window else R.string.open_in_new_window)) },
                            onClick = {
                                menu = false
                                window(profile)
                                onDone()
                            },
                            modifier = Modifier.testTag("profile-open-window"),
                        )
                    }
                    listOf(Triple(R.string.move_up, "profile-up", moved(-1)), Triple(R.string.move_down, "profile-down", moved(1))).forEach { (text, tag, action) ->
                        if (action != null) DropdownMenuItem(
                            text = { Text(stringResource(text)) },
                            onClick = {
                                menu = false
                                action()
                            },
                            modifier = Modifier.testTag(tag),
                        )
                    }
                }
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .clickable(role = Role.Button) {
                    profiles.edit(null)
                    onDone()
                }
                .padding(start = 4.dp, end = 16.dp)
                .testTag("new-profile"),
        ) {
            Box(Modifier.size(AVATAR_SLOT), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Add, contentDescription = null)
            }
            Text(stringResource(R.string.new_profile), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 4.dp))
        }
        // A second window shows, not only behind a hold: the first other Profile, or the one on
        // screen when there is none, as Ctrl+N opens (SPEC, "Two browser windows").
        val newWindow = profiles.openInWindow?.takeIf { profiles.elsewhere == null }
        if (newWindow != null) {
            val first = profiles.all.firstOrNull { it.id != profiles.active.id } ?: profiles.active
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clickable(role = Role.Button) {
                        newWindow(first)
                        onDone()
                    }
                    .padding(start = 4.dp, end = 16.dp)
                    .testTag("profile-new-window"),
            ) {
                Box(Modifier.size(AVATAR_SLOT), contentAlignment = Alignment.Center) {
                    Icon(JrnyIcons.OpenInNew, contentDescription = null)
                }
                Column(Modifier.padding(start = 4.dp)) {
                    Text(stringResource(R.string.open_in_new_window), style = MaterialTheme.typography.bodyLarge)
                    Text(first.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (profiles.pendingDeletions > 0) {
            Text(
                pluralStringResource(R.plurals.profiles_pending_removal, profiles.pendingDeletions, profiles.pendingDeletions),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag("pending-removal"),
            )
        }
    }
}

/**
 * Creates a Profile ([profile] null) or changes one: its name, its look and its lock. The look is
 * the Profile's theme: its color, how strongly that colors the browser, and an icon or an emoji
 * for its avatar. A Profile being changed can also be deleted, unless it's the last one
 * ([canDelete] false). Taking a Profile's lock off runs through [unlockFirst], which asks the
 * person; the lock can be turned on only while the device has a screen lock ([canLock]).
 */
@Composable
fun ProfileEditorDialog(
    profile: Profile?,
    canDelete: Boolean,
    onSave: (name: String, look: ProfileLook, switches: ProfileSwitches) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
    canLock: Boolean = true,
    unlockFirst: (then: () -> Unit) -> Unit = { it() },
) {
    // The draft outlives a rebuilt window, unless it is a locked Profile's (SPEC, "Profiles").
    val keep = profile?.locked != true
    var name by rememberDraft(keep) { profile?.name.orEmpty() }
    var look by rememberDraft(keep, ProfileLookSaver) { profile?.look ?: ProfileLook() }
    var locked by rememberDraft(keep) { profile?.locked == true }
    var clearOnClose by rememberDraft(keep) { profile?.clearOnClose == true }
    // What is typed for an emoji of one's own. The avatar takes its first emoji.
    var typedEmoji by rememberDraft(keep) { profile?.emoji?.takeIf { it !in ProfileEmoji.suggested }.orEmpty() }
    var confirmDelete by remember { mutableStateOf(false) }
    val cleanName = ProfileName.clean(name)

    @Composable
    fun Heading(text: Int) = Text(
        stringResource(text),
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        // The dialog lays itself out in the whole window and keeps clear of the system bars and
        // the keyboard itself. Left to the platform, a landscape tablet's keyboard covers the
        // lower half of the dialog, Create and Cancel included. The choices scroll in what is left.
        // It also takes the window's width less 8dp each side, up to Material's 560dp, so a row of
        // 6 choices gives each its 48dp from a 360dp-wide phone up.
        properties = DialogProperties(decorFitsSystemWindows = false, usePlatformDefaultWidth = false),
        modifier = Modifier.safeDrawingPadding().padding(horizontal = 8.dp, vertical = 8.dp).testTag("profile-editor"),
        icon = { ProfileBadge(look.color, look.icon, 56.dp, look.emoji) },
        title = {
            DialogHidesStatusBar()
            Text(stringResource(if (profile == null) R.string.new_profile else R.string.edit_profile))
        },
        text = {
            // A line shows at each edge the choices scroll past, as in Material's scrolling dialogs,
            // so the emoji row and the switches below the fold are seen to be there.
            val scroll = rememberScrollState()
            Column {
                if (scroll.canScrollBackward) HorizontalDivider(Modifier.testTag("profile-editor-above"))
                Column(Modifier.weight(1f, fill = false).verticalScroll(scroll)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(ProfileName.MAX_LENGTH) },
                        label = { Text(stringResource(R.string.profile_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().leftOutOfAutofill().testTag("profile-name-field"),
                    )
                    // What a second Profile keeps apart, and what it can't (SPEC, "Profiles").
                    if (profile == null) {
                        Text(
                            stringResource(R.string.new_profile_linkable),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp).testTag("new-profile-linkable"),
                        )
                    }
                    // What the avatar shows comes first, so its icons and emoji are seen without scrolling.
                    Heading(R.string.profile_icon)
                    ChoiceGrid(ProfileIcon.entries) { option ->
                        Choice(
                            selected = look.emoji == null && option == look.icon,
                            label = stringResource(R.string.profile_icon_option, stringResource(nameOf(option))),
                            onClick = {
                                look = look.copy(icon = option, emoji = null)
                                typedEmoji = ""
                            },
                            modifier = Modifier.testTag("icon-${option.name}"),
                        ) { ProfileBadge(look.color, option, CHOICE_BADGE) }
                    }
                    Heading(R.string.profile_emoji)
                    ChoiceGrid(ProfileEmoji.suggested) { option ->
                        Choice(
                            selected = look.emoji == option,
                            label = stringResource(R.string.profile_emoji_option, option),
                            onClick = {
                                look = look.copy(emoji = option)
                                typedEmoji = ""
                            },
                            modifier = Modifier.testTag("emoji-$option"),
                        ) { ProfileBadge(look.color, look.icon, CHOICE_BADGE, option) }
                    }
                    OutlinedTextField(
                        value = typedEmoji,
                        onValueChange = { typed ->
                            typedEmoji = typed.take(ProfileEmoji.MAX_LENGTH)
                            // Cleared, the avatar goes back to its icon. Plain text changes nothing.
                            val emoji = ProfileEmoji.clean(typed)
                            if (emoji != null || typed.isBlank()) look = look.copy(emoji = emoji)
                        },
                        label = { Text(stringResource(R.string.profile_own_emoji)) },
                        supportingText = if (typedEmoji.isNotBlank() && ProfileEmoji.clean(typedEmoji) == null) {
                            { Text(stringResource(R.string.profile_own_emoji_not_one)) }
                        } else {
                            null
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp).leftOutOfAutofill().testTag("profile-emoji-field"),
                    )
                    Heading(R.string.profile_color)
                    ChoiceGrid(ProfileColor.entries) { option ->
                        Choice(
                            selected = option == look.color,
                            label = stringResource(R.string.profile_color_option, stringResource(nameOf(option))),
                            onClick = { look = look.copy(color = option) },
                            modifier = Modifier.testTag("color-${option.name}"),
                        ) { ProfileBadge(option, look.icon, CHOICE_BADGE, look.emoji) }
                    }
                    Heading(R.string.profile_tint)
                    // How much of the color the Sidebar takes, shown as it will look. A label too long for
                    // its third of the row, at a large font size, wraps, and the three grow alike.
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.height(IntrinsicSize.Min).selectableGroup()) {
                        ProfileTint.entries.forEach { option ->
                            val label = stringResource(
                                when (option) {
                                    ProfileTint.Soft -> R.string.profile_tint_soft
                                    ProfileTint.Medium -> R.string.profile_tint_medium
                                    ProfileTint.Strong -> R.string.profile_tint_strong
                                },
                            )
                            val selected = option == look.tint
                            Surface(
                                color = profileTint(look.color, option),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(
                                    if (selected) 2.dp else 1.dp,
                                    if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .selectable(selected = selected, role = Role.RadioButton) { look = look.copy(tint = option) }
                                    .testTag("tint-${option.name}"),
                            ) {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                                    Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .leftOutOfAutofill().toggleable(value = locked, enabled = canLock || locked, role = Role.Switch) { on ->
                                if (on) locked = true else unlockFirst { locked = false }
                            }
                            .testTag("profile-lock"),
                    ) {
                        Column(Modifier.weight(1f).padding(end = 16.dp)) {
                            // A dialog's text is grey: a row the person can use takes the full text color, one they can't the disabled one.
                            Text(
                                stringResource(R.string.lock_profile),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (canLock || locked) 1f else 0.38f),
                            )
                            Text(
                                stringResource(if (canLock || locked) R.string.lock_profile_explanation else R.string.lock_needs_screen_lock),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = locked, onCheckedChange = null, enabled = canLock || locked)
                    }
                    ClearOnCloseSwitch(clearOnClose) { clearOnClose = it }
                    if (profile != null) {
                        Spacer(Modifier.height(16.dp))
                        TextButton(
                            onClick = { confirmDelete = true },
                            enabled = canDelete,
                            // Its text lines up with the text above: the button's own padding reaches past it.
                            modifier = Modifier.offset(x = (-12).dp).testTag("delete-profile"),
                        ) {
                            Text(stringResource(R.string.delete_profile), color = if (canDelete) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (!canDelete) {
                            Text(
                                stringResource(R.string.last_profile_cannot_be_deleted),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (scroll.canScrollForward) HorizontalDivider(Modifier.testTag("profile-editor-more"))
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(cleanName!!, look, ProfileSwitches(locked, clearOnClose)) },
                enabled = cleanName != null,
                modifier = Modifier.testTag("save-profile"),
            ) { Text(stringResource(if (profile == null) R.string.create else R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )

    if (confirmDelete && profile != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.delete_profile_title, profile.name)) },
            text = { Text(stringResource(R.string.delete_profile_body, profile.name)) },
            confirmButton = {
                TextButton(onClick = onDelete, modifier = Modifier.testTag("confirm-delete")) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/**
 * The choices in rows of [columns], each in a cell of the same width, so the colors, icons and
 * emoji form one grid whatever the dialog's width. A last row with fewer keeps the cells' places.
 * A screen reader hears them as one group of choices, with each one's place in it.
 */
@Composable
internal fun <T> ChoiceGrid(options: List<T>, columns: Int = 6, choice: @Composable (T) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.selectableGroup()) {
        options.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { option -> Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { choice(option) } }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** The badge inside a choice: 4dp inside the choice's ring. */
private val CHOICE_BADGE = 36.dp

/** A color's name, as a screen reader says it, in the person's language. */
internal fun nameOf(color: ProfileColor): Int = when (color) {
    ProfileColor.Blue -> R.string.color_blue
    ProfileColor.Indigo -> R.string.color_indigo
    ProfileColor.Purple -> R.string.color_purple
    ProfileColor.Pink -> R.string.color_pink
    ProfileColor.Red -> R.string.color_red
    ProfileColor.Orange -> R.string.color_orange
    ProfileColor.Amber -> R.string.color_amber
    ProfileColor.Green -> R.string.color_green
    ProfileColor.Teal -> R.string.color_teal
    ProfileColor.Cyan -> R.string.color_cyan
    ProfileColor.Brown -> R.string.color_brown
    ProfileColor.Slate -> R.string.color_slate
}

/** What an icon shows, as a screen reader says it, in the person's language. */
private fun nameOf(icon: ProfileIcon): Int = when (icon) {
    ProfileIcon.Person -> R.string.icon_person
    ProfileIcon.Home -> R.string.icon_home
    ProfileIcon.Build -> R.string.icon_wrench
    ProfileIcon.Email -> R.string.icon_envelope
    ProfileIcon.ShoppingCart -> R.string.icon_shopping_cart
    ProfileIcon.Star -> R.string.icon_star
    ProfileIcon.Favorite -> R.string.icon_heart
    ProfileIcon.Face -> R.string.icon_face
}

/** A 44dp choice with a ring when selected, in a 48dp touch target. */
@Composable
internal fun Choice(
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    // The touch target is the 48dp square; the ring and the ripple are the 44dp circle in it.
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(48.dp)
            .semantics { contentDescription = label }
            .selectable(selected, interactionSource = null, indication = ripple(bounded = false, radius = 22.dp), role = Role.RadioButton, onClick = onClick),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .then(if (selected) Modifier.border(BorderStroke(2.dp, MaterialTheme.colorScheme.onSurface), CircleShape) else Modifier),
        ) { content() }
    }
}
