package app.jrny.browser.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.profile.ProfileColor

/**
 * A Folder's color as its marks show it: the Profile color itself on a light theme, and lightened
 * on a dark one, so the mark stands out from the dark list as it does from the light one.
 */
@Composable
fun folderMarkColor(color: ProfileColor): Color =
    if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) lerp(color.color, Color.White, 0.45f) else color.color

/**
 * The color of a Folder along the start edge of a row or card of its Tabs and Pinned Tabs, so
 * which group each belongs to shows at a glance (SPEC, "Tabs in Folders"). Nothing for none.
 */
fun Modifier.folderMark(color: ProfileColor?): Modifier = if (color == null) this else composed {
    val mark = folderMarkColor(color)
    drawWithContent {
        drawContent()
        val width = FOLDER_MARK_WIDTH.toPx()
        val x = if (layoutDirection == LayoutDirection.Rtl) size.width - width else 0f
        drawRect(mark, topLeft = Offset(x, 0f), size = Size(width, size.height))
    }
}

/**
 * Chooses a Folder's color among the Profile colors, or none, which [current] is now. A choice is
 * taken at once. A screen reader hears them as one group, each by its color's name.
 */
@Composable
fun FolderColorDialog(current: ProfileColor?, onChoose: (ProfileColor?) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("folder-color-dialog"),
        title = { Text(stringResource(R.string.folder_color_title)) },
        text = {
            Column {
                ChoiceGrid(listOf<ProfileColor?>(null) + ProfileColor.entries, columns = 5) { option ->
                    Choice(
                        selected = option == current,
                        label = if (option == null) stringResource(R.string.folder_no_color) else stringResource(R.string.profile_color_option, stringResource(nameOf(option))),
                        onClick = { onChoose(option) },
                        modifier = Modifier.testTag("folder-color-${option?.name ?: "none"}"),
                    ) {
                        if (option == null) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.size(36.dp).border(BorderStroke(1.dp, MaterialTheme.colorScheme.outline), CircleShape),
                            ) { Icon(Icons.Filled.Close, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                        } else {
                            Box(Modifier.size(36.dp).clip(CircleShape).background(option.color))
                        }
                    }
                }
                // The chosen color by its name, as some look alike.
                Text(
                    if (current == null) stringResource(R.string.folder_no_color) else stringResource(R.string.profile_color_option, stringResource(nameOf(current))),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 16.dp).testTag("folder-color-name"),
                )
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** How wide a Folder's color runs along a row's or a card's start edge. */
private val FOLDER_MARK_WIDTH = 4.dp
