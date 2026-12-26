package app.jrny.browser.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import app.jrny.browser.profile.ProfileColor
import app.jrny.browser.profile.ProfileIcon
import app.jrny.browser.profile.ProfileLook
import app.jrny.browser.profile.ProfileTint

/**
 * A value of the Profile editor's draft. It outlives a window that Android rebuilds, as with
 * "Don't keep activities", when [keep] is true. A locked Profile's draft is never kept: Android
 * would hold it outside the app.
 */
@Composable
internal fun <T : Any> rememberDraft(keep: Boolean, saver: Saver<T, out Any>? = null, init: () -> T): MutableState<T> = when {
    !keep -> remember { mutableStateOf(init()) }
    saver != null -> rememberSaveable(stateSaver = saver) { mutableStateOf(init()) }
    else -> rememberSaveable { mutableStateOf(init()) }
}

/** A [ProfileLook] by the names of its parts; a name this version doesn't know is the default's. */
internal val ProfileLookSaver: Saver<ProfileLook, Any> = listSaver(
    save = { listOf(it.color.name, it.icon.name, it.emoji.orEmpty(), it.tint.name) },
    restore = { (color, icon, emoji, tint) ->
        val defaults = ProfileLook()
        ProfileLook(
            color = ProfileColor.entries.firstOrNull { it.name == color } ?: defaults.color,
            icon = ProfileIcon.entries.firstOrNull { it.name == icon } ?: defaults.icon,
            emoji = emoji.ifEmpty { null },
            tint = ProfileTint.entries.firstOrNull { it.name == tint } ?: defaults.tint,
        )
    },
)

/** What the editor's draft is of, in a window's saved state: "new", or a Profile's id. */
internal const val NEW_PROFILE_DRAFT = ""
