package app.jrny.browser.ui

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.SavedFileNotice
import app.jrny.browser.address.WebAddress
import app.jrny.browser.download.FetchedImage
import app.jrny.browser.profile.Profile
import app.jrny.browser.tab.PressedItem
import app.jrny.browser.tab.SavedTab
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** What the link and image menu and the page menu can do with a link or an image. */
class LinksUi(
    /** Opens the address as a new Tab behind the shown one, in its Profile (a Private Tab from a Private Tab). */
    val openInNewTab: (String) -> Unit = {},
    /** Opens the address in a new Private Tab and shows it, or null where there are none (a Custom Tab). */
    val openInPrivateTab: ((String) -> Unit)? = {},
    /** Opens the address as a new Tab in that Profile, which becomes the Active Profile. */
    val openInProfile: (Profile, String) -> Unit = { _, _ -> },
    /** The image at the address, with the cookies of the shown Tab's store, or null. */
    val fetchImage: suspend (String) -> FetchedImage? = { null },
    /** The Tab "Open in new Tab" just opened, to offer showing it, or null. */
    val openedBehind: SavedTab? = null,
    val dismissOpenedBehind: () -> Unit = {},
    /** What became of a file Okapi tried to save for the shown Tab, or null. */
    val pageFileSaved: SavedFileNotice? = null,
    val dismissPageFileSaved: () -> Unit = {},
    /** Desktop site on or off for the shown page's site, or null where it can't be set. */
    val setDesktopSite: ((Boolean) -> Unit)? = null,
    /** "Always allow" on the shown Tab's blocked pop-up: the Profile lets the site open pop-ups (SPEC, "New windows"). */
    val allowPopups: (() -> Unit)? = null,
    /** Zooms the shown page's site (SPEC, "Zoom"). */
    val setZoom: ((Int) -> Unit)? = null,
    /** Pins a shortcut with the name given to the shown page, in its Profile, or null where there can be none (a Private Tab). */
    val addToHomeScreen: ((String) -> Unit)? = null,
    /** Saves the shown page as a PDF in Downloads (SPEC, "Share, Copy link and Print"). */
    val savePdf: () -> Unit = {},
    /** The devices the shown page can be sent to as a Tab, none where it can't (SPEC, "Sync"). */
    val sendToDevice: List<app.jrny.browser.sync.SyncDevice> = emptyList(),
    /** Sends the shown page to that device; then runs the second with its name. */
    val send: (app.jrny.browser.sync.SyncDevice, () -> Unit) -> Unit = { _, _ -> },
    /** The Tabs one action just closed, while "Undo" is offered, or none. */
    val justClosed: List<app.jrny.browser.tab.ClosedTab> = emptyList(),
    val undoClose: () -> Unit = {},
    val dismissJustClosed: () -> Unit = {},
    /** What the bar at start says of a newer version or an old engine (SPEC, "About"). */
    val update: app.jrny.browser.engine.UpdateNotice = app.jrny.browser.engine.UpdateNotice.None,
    val dismissUpdate: () -> Unit = {},
    /** While the cookie notice offer is due over a page: answers it, true to hide them (SPEC, "uBlock Origin"). */
    val cookieOffer: ((Boolean) -> Unit)? = null,
    /** While the offer to turn on "Check for new versions" is due over a page: answers it, true to turn it on (SPEC, "About"). */
    val updateOffer: ((Boolean) -> Unit)? = null,
    /** That offer's third answer, to install new versions too, in the GitHub build only (ADR 0020). */
    val updateOfferInstall: (() -> Unit)? = null,
    /** Okapi's installer of its own new versions, for the bar at start, in the GitHub build only (ADR 0020). */
    val selfUpdate: SelfUpdateUi? = null,
    /** Whether the bar that says nothing saves a sign-in shows, once ever (SPEC, "Browsing features"). */
    val signInNotice: Boolean = false,
    /** A normal Tab's page sent a sign-in form while Android has no password manager. */
    val signedInWithoutManager: () -> Unit = {},
    val dismissSignInNotice: () -> Unit = {},
    /** The name of the Pinned Tab just unpinned, while "Undo" is offered, or null. */
    val justUnpinned: String? = null,
    /** True when [justUnpinned] went by "Unpin", false when the person removed its bookmark. */
    val unpinnedAsPin: Boolean = false,
    val undoUnpin: () -> Unit = {},
    val dismissJustUnpinned: () -> Unit = {},
    /** The name of the Folder just deleted, while "Undo" is offered, or null. [dismissJustUnpinned] ends its offer too. */
    val justDeletedFolder: String? = null,
    val undoDeleteFolder: () -> Unit = {},
    /** How many bookmarks were just deleted together in the Bookmarks panel, while "Undo" is offered, or 0. [dismissJustUnpinned] ends its offer too. */
    val justDeletedBookmarks: Int = 0,
    val undoDeleteBookmarks: () -> Unit = {},
    /** How many Tabs a Move just took to the shown Profile, and its name, while "Undo" is offered, or null. */
    val justMoved: Pair<Int, String>? = null,
    val undoMove: () -> Unit = {},
    val dismissJustMoved: () -> Unit = {},
    /** Called once an "Undo" bar is on screen: its time counts from then. */
    val undoShown: () -> Unit = {},
    /** What an action of the page menu just did, while it is told over the page, or null. */
    val note: PageNote? = null,
    /** Tells [note] over the page, in place of the one told before. */
    val showNote: (PageNote) -> Unit = {},
    val dismissNote: () -> Unit = {},
    val undoBookmark: (PageNote.Bookmarked) -> Unit = {},
)

/**
 * The menu for a link, an image, or a video or audio the person holds on the page (SPEC, "Link and
 * image menu"). It
 * names what was held, then offers what can be done with it. A Private Tab ([private]) opens
 * links only in Private Tabs and never in another Profile. [canUseOtherProfile] is false with one
 * Profile.
 */
@Composable
fun LinkMenu(
    item: PressedItem,
    private: Boolean,
    canUseOtherProfile: Boolean,
    links: LinksUi,
    /** Offers the file at the address for download, as if the page had. */
    onSaveFile: (String) -> Unit,
    onPickProfile: (String) -> Unit,
    onDismiss: () -> Unit,
    /** Where fetching an image for Copy or Share runs: it outlives the menu, which closes at once. */
    scope: CoroutineScope,
) {
    val context = LocalContext.current
    val link = item.link
    val image = item.image
    val media = item.media
    val webLink = link?.takeIf(WebAddress::isWebAddress)
    val label = stringResource(R.string.link)
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("link-menu"),
        title = {
            Text(
                link ?: image?.takeUnless { it.startsWith("data:") } ?: media?.address ?: stringResource(R.string.image),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("link-menu-address"),
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                fun act(action: () -> Unit): () -> Unit = {
                    onDismiss()
                    action()
                }
                if (webLink != null) {
                    MenuRow(Icons.Filled.Add, R.string.open_in_new_tab, "link-new-tab", act { links.openInNewTab(webLink) })
                    val openInPrivateTab = links.openInPrivateTab
                    if (!private && openInPrivateTab != null) {
                        MenuRow(JrnyIcons.Private, R.string.open_in_private_tab, "link-private-tab", act { openInPrivateTab(webLink) })
                        if (canUseOtherProfile) MenuRow(Icons.Filled.AccountCircle, R.string.open_in_profile, "link-open-in", act { onPickProfile(webLink) })
                    }
                }
                if (link != null) {
                    // An email address or phone number is copied as one, as it would be pasted, not as a link.
                    when (val contact = ContactLink.of(link)) {
                        is ContactLink.Email -> MenuRow(JrnyIcons.ContentCopy, R.string.copy_email_address, "link-copy", act { Sharing.copyText(context, label, contact.text, private) })
                        is ContactLink.Phone -> MenuRow(JrnyIcons.ContentCopy, R.string.copy_phone_number, "link-copy", act { Sharing.copyText(context, label, contact.text, private) })
                        null -> MenuRow(JrnyIcons.ContentCopy, R.string.copy_link, "link-copy", act { Sharing.copyAddress(context, label, link, private) })
                    }
                    MenuRow(Icons.Filled.Share, R.string.share_link, "link-share", act { Sharing.shareAddress(context, link, null) })
                    item.linkText?.let { text ->
                        MenuRow(JrnyIcons.ContentCopy, R.string.copy_link_text, "link-copy-text", act { Sharing.copyText(context, label, text, private) })
                    }
                }
                // Only a web address can be fetched as a download: a data: or blob: link can't.
                if (webLink != null) MenuRow(JrnyIcons.Download, R.string.download_link, "link-download", act { onSaveFile(webLink) })
                if (media != null) {
                    if (link != null) HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    val video = media.video
                    MenuRow(JrnyIcons.OpenInNew, if (video) R.string.open_video_in_new_tab else R.string.open_audio_in_new_tab, "media-new-tab", act { links.openInNewTab(media.address) })
                    MenuRow(JrnyIcons.Download, if (video) R.string.save_video else R.string.save_audio, "media-save", act { onSaveFile(media.address) })
                    MenuRow(
                        JrnyIcons.ContentCopy,
                        if (video) R.string.copy_video_address else R.string.copy_audio_address,
                        "media-copy",
                        act { Sharing.copyAddress(context, label, media.address, private) },
                    )
                }
                if (image != null) {
                    if (link != null) HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    if (WebAddress.isWebAddress(image)) {
                        MenuRow(JrnyIcons.OpenInNew, R.string.open_image_in_new_tab, "image-new-tab", act { links.openInNewTab(image) })
                    }
                    MenuRow(JrnyIcons.Download, R.string.save_image, "image-save", act { onSaveFile(image) })
                    // An image that can't be had, such as one its site refuses to hand over, says so.
                    fun withImage(use: (FetchedImage) -> Unit) = act {
                        scope.launch {
                            links.fetchImage(image)?.let(use) ?: Toast.makeText(context, R.string.image_not_available, Toast.LENGTH_LONG).show()
                        }
                    }
                    MenuRow(JrnyIcons.ContentCopy, R.string.copy_image, "image-copy", withImage { Sharing.copyImage(context, it, private) })
                    MenuRow(Icons.Filled.Share, R.string.share_image, "image-share", withImage { Sharing.shareImage(context, it) })
                }
            }
        },
        confirmButton = {},
    )
}

@Composable
private fun MenuRow(icon: ImageVector, label: Int, tag: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp)
            .testTag(tag),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(label), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 16.dp))
    }
}
