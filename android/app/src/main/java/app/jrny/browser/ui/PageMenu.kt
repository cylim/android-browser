package app.jrny.browser.ui

import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Switch
import androidx.compose.ui.draw.scale
import androidx.compose.material.icons.filled.Share
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import org.mozilla.geckoview.WebExtension
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.SavedFileNotice
import app.jrny.browser.address.WebAddress
import app.jrny.browser.download.DownloadRequest
import app.jrny.browser.profile.Profile
import app.jrny.browser.tab.Tab
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch

/** Which action the Profile picker is choosing a Profile for (SPEC, "Tabs"). */
enum class ProfilePick { Move, OpenIn }

/**
 * The page menu behind the "More" button, for the shown Tab (SPEC, "Page menu"): a row of icons
 * (Forward, Bookmark this page, Share, Reload), then what can be done with the page, with its
 * Profile, and in the browser. [showForward] puts Forward in the row, for a Bottom Bar too narrow
 * for its own button.
 */
@Composable
fun PageMenu(
    tab: Tab,
    tabs: TabsUi,
    profiles: ProfilesUi,
    library: LibraryUi,
    showForward: Boolean,
    onPick: (ProfilePick) -> Unit,
    onPanel: (Panel) -> Unit,
    onSetDefaultBrowser: (() -> Unit)?,
    onFind: () -> Unit = {},
    /** Desktop site on or off for the page's site, or null where it can't be set. */
    onDesktopSite: ((Boolean) -> Unit)? = null,
    /** Zooms the page's site to a percentage, or null where it can't be set (SPEC, "Zoom"). */
    onZoom: ((Int) -> Unit)? = null,
    /** Opens Translate page, or null where the page can't be translated (SPEC, "Translate pages"). */
    onTranslate: (() -> Unit)? = null,
    /** Add to Home screen, or null where it isn't offered: a Private Tab, or a launcher without pinned shortcuts. */
    onAddToHome: (() -> Unit)? = null,
    /** Saves the page as a PDF in Downloads. */
    onSavePdf: () -> Unit = {},
    /** Listen, or null where it isn't offered: a Private Tab or a Profile with a lock, whose text stays in Okapi (SPEC, "Listen"). */
    onListen: (() -> Unit)? = null,
    /** Send to device, or null where it isn't offered: no other device syncs, a Private Tab, or a Profile with a lock (SPEC, "Sync"). */
    onSendToDevice: (() -> Unit)? = null,
    /** The extensions with a button for this page, in the order to list them, each with its button. */
    extensions: List<Pair<WebExtension, WebExtension.Action>> = emptyList(),
    /** Opens an extension's popup for the page. */
    onExtension: (WebExtension) -> Unit = {},
    /** Opens the home page in the shown Tab, or null while Settings has none (SPEC, "Home page"). */
    onHome: (() -> Unit)? = null,
) {
    var open by remember { mutableStateOf(false) }
    var readerOptions by remember { mutableStateOf(false) }
    if (readerOptions) ReaderOptionsDialog(LocalReaderStyle.current, LocalSetReaderStyle.current, onDismiss = { readerOptions = false })
    var qrCodeOf by remember { mutableStateOf<String?>(null) }
    qrCodeOf?.let { QrCodeDialog(it, onDismiss = { qrCodeOf = null }) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val private = tabs.selected.isPrivate
    // Move and Open in Profile need a web page's address to carry and another Profile to carry it
    // to. A Private Tab stays private, so it offers neither.
    val canUseOtherProfile = WebAddress.isWebAddress(tab.url) && profiles.all.size > 1 && !private
    // Only a web page can be shared, copied, printed or bookmarked.
    val url = tab.url?.takeIf(WebAddress::isWebAddress)
    val linkLabel = stringResource(R.string.link)
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.testTag("page-menu")) {
            Icon(Icons.Filled.MoreVert, stringResource(R.string.more))
        }
        // It opens at its top each time, with Find in page in sight, not where it was left.
        val scroll = rememberScrollState()
        LaunchedEffect(open) { if (open) scroll.scrollTo(0) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, scrollState = scroll, shape = RoundedCornerShape(12.dp)) {
            @Composable
            fun Item(label: Int, icon: ImageVector, tag: String, enabled: Boolean = true, hint: Int? = null, onClick: () -> Unit) {
                DropdownMenuItem(
                    text = {
                        if (hint == null) {
                            Text(stringResource(label))
                        } else {
                            Column {
                                Text(stringResource(label))
                                Text(stringResource(hint), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    },
                    leadingIcon = { Icon(icon, contentDescription = null) },
                    enabled = enabled,
                    onClick = {
                        open = false
                        onClick()
                    },
                    modifier = Modifier.testTag(tag),
                )
            }

            /** A switch: it shows a state and changes it. The item carries the state, so a screen reader says "on" or "off". */
            @Composable
            fun SwitchItem(label: Int, icon: ImageVector, tag: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
                DropdownMenuItem(
                    text = { Text(stringResource(label)) },
                    leadingIcon = { Icon(icon, contentDescription = null) },
                    trailingIcon = { Switch(checked = checked, onCheckedChange = null, modifier = Modifier.scale(0.8f)) },
                    enabled = enabled,
                    onClick = {
                        open = false
                        onChange(!checked)
                    },
                    modifier = Modifier
                        .semantics {
                            toggleableState = ToggleableState(checked)
                            role = Role.Switch
                        }
                        .testTag(tag),
                )
            }

            @Composable
            fun RowIcon(label: String, icon: ImageVector, tag: String, enabled: Boolean = true, onClick: () -> Unit) {
                IconButton(
                    onClick = {
                        open = false
                        onClick()
                    },
                    enabled = enabled,
                    modifier = Modifier.testTag(tag),
                ) { Icon(icon, label) }
            }

            @Composable
            fun Section(label: Int) {
                HorizontalDivider()
                Text(
                    stringResource(label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp).semantics { heading() },
                )
            }

            // The icons' centers sit 24dp in, on the same line as the items' icons below.
            Row {
                if (showForward) {
                    RowIcon(stringResource(R.string.forward), Icons.AutoMirrored.Filled.ArrowForward, "menu-forward", enabled = tab.canGoForward, onClick = tab::goForward)
                }
                val bookmarked = library.isBookmarked(tab.url)
                RowIcon(
                    stringResource(if (bookmarked) R.string.remove_bookmark else R.string.bookmark_page),
                    if (bookmarked) Icons.Filled.Star else JrnyIcons.StarBorder,
                    "menu-bookmark",
                    enabled = url != null,
                ) { library.toggleBookmark(url!!, tab.pageTitle.orEmpty()) }
                RowIcon(stringResource(R.string.share), Icons.Filled.Share, "menu-share", enabled = url != null) {
                    Sharing.shareAddress(context, url!!, tab.pageTitle)
                }
                RowIcon(stringResource(R.string.reload), Icons.Filled.Refresh, "menu-reload", onClick = tab::reload)
            }
            // What a person opens the menu for most, above the page tools, so a phone shows it unscrolled.
            if (onHome != null) Item(R.string.homepage, Icons.Filled.Home, "menu-home", onClick = onHome)
            Item(R.string.history, JrnyIcons.History, "menu-history") { onPanel(Panel.History) }
            Item(R.string.downloads, JrnyIcons.Download, "menu-downloads") { onPanel(Panel.Downloads) }
            Item(R.string.settings, Icons.Filled.Settings, "menu-settings") { onPanel(Panel.Settings) }

            Section(R.string.menu_page)
            Item(R.string.copy_link, JrnyIcons.ContentCopy, "menu-copy-link", enabled = url != null) {
                Sharing.copyAddress(context, linkLabel, url!!, private)
            }
            Item(R.string.qr_code, JrnyIcons.QrCode, "menu-qr-code", enabled = url != null) { qrCodeOf = url }
            Item(R.string.find_in_page, Icons.Filled.Search, "menu-find", enabled = url != null, onClick = onFind)
            if (onListen != null) {
                val article = tab.readerable || tab.reader?.article?.say?.isNotEmpty() == true
                // Greyed out on a page with no article, which says why.
                Item(
                    R.string.listen, JrnyIcons.Headphones, "menu-listen",
                    enabled = url != null && article && tab.listen == null,
                    hint = R.string.listen_articles_only.takeIf { url != null && !article },
                    onClick = onListen,
                )
            }
            // Here, as in Firefox, so the address field keeps its room for the site (SPEC, "Reader view").
            if (tab.reader != null) Item(R.string.reader_options, JrnyIcons.TextFormat, "menu-reader-options") { readerOptions = true }
            // Never for a Private Tab, whose pages stay off the disk (SPEC, "Reading list").
            val reading = library.isOnReadingList(url)
            Item(if (reading) R.string.reading_list_remove_page else R.string.reading_list_add, JrnyIcons.ReadingList, "menu-reading-list-add", enabled = url != null && !private) {
                library.toggleReading(url!!, tab.pageTitle.orEmpty())
            }
            Item(R.string.save_page, JrnyIcons.DownloadForOffline, "menu-save-page", enabled = url != null && !private, onClick = library.savePage)
            // Whether the site gets its desktop version.
            SwitchItem(R.string.site_setting_desktop, JrnyIcons.Desktop, "menu-desktop-site", tab.desktopSite, enabled = url != null && onDesktopSite != null) {
                onDesktopSite?.invoke(it)
            }
            ZoomControl(tab.zoom, onZoom?.takeIf { url != null })
            // A translated page offers its original instead.
            if (tab.translation.status?.translation != null) {
                Item(R.string.translate_show_original, JrnyIcons.Translate, "menu-translate") { tab.translation.showOriginal() }
            } else {
                Item(R.string.translate_page, JrnyIcons.Translate, "menu-translate", enabled = url != null && onTranslate != null) { onTranslate?.invoke() }
            }
            // The way out when the engine's list breaks a site (SPEC, "Fingerprinters and cryptominers").
            SwitchItem(R.string.block_fingerprinters, JrnyIcons.Shield, "menu-fingerprinters", tab.blocksFingerprinters, enabled = url != null) {
                tab.blockFingerprinters(it)
            }
            Item(R.string.print, JrnyIcons.Print, "menu-print", enabled = url != null) {
                Sharing.print(context, tab)
            }
            Item(R.string.save_as_pdf, JrnyIcons.PictureAsPdf, "menu-save-pdf", enabled = url != null, onClick = onSavePdf)
            // Never in a Private Tab, whose window Android keeps out of screenshots too.
            if (!private) {
                Item(R.string.share_as_image, JrnyIcons.PhotoCamera, "menu-share-image", enabled = url != null && tab.reader == null) {
                    scope.launch {
                        when (PageImage.share(context, tab)) {
                            PageImage.Failure.TooLarge -> Toast.makeText(context, R.string.page_too_large_for_image, Toast.LENGTH_LONG).show()
                            PageImage.Failure.Failed -> Toast.makeText(context, R.string.page_image_failed, Toast.LENGTH_LONG).show()
                            null -> Unit
                        }
                    }
                }
            }
            if (onSendToDevice != null) Item(R.string.send_to_device, JrnyIcons.Devices, "menu-send-to-device", enabled = url != null, onClick = onSendToDevice)
            if (onAddToHome != null) {
                // A page whose manifest asks for a window of its own is installed as a web app (SPEC, "Web apps").
                Item(if (tab.webApp != null) R.string.install_app else R.string.add_to_home_screen, Icons.Filled.Home, "menu-add-to-home", enabled = url != null, onClick = onAddToHome)
            }

            Section(R.string.extensions)
            extensions.forEach { (extension, button) ->
                DropdownMenuItem(
                    text = { Text(nameOf(extension)) },
                    leadingIcon = { ExtensionIcon(extension, 24.dp) },
                    // The badge the extension shows for this page, such as uBlock Origin's count of what it blocked.
                    trailingIcon = button.badgeText?.takeIf { it.isNotEmpty() }?.let { badge -> { ExtensionBadge(badge, button, extension.id) } },
                    enabled = url != null && button.enabled != false,
                    onClick = {
                        open = false
                        onExtension(extension)
                    },
                    modifier = Modifier.testTag("menu-extension-${extension.id}"),
                )
            }
            Item(R.string.manage_extensions, JrnyIcons.Extension, "menu-extensions") { onPanel(Panel.Extensions) }

            Section(R.string.menu_profile)
            // Greyed, the items say why: a Private Tab stays private, and with one Profile they wait for another.
            val needsProfile = when {
                private -> R.string.menu_not_in_private_tab
                profiles.all.size < 2 -> R.string.menu_needs_second_profile
                else -> null
            }
            Item(R.string.move_to_profile, Icons.AutoMirrored.Filled.ExitToApp, "menu-move", enabled = canUseOtherProfile, hint = needsProfile) {
                onPick(ProfilePick.Move)
            }
            Item(R.string.open_in_profile, Icons.Filled.AccountCircle, "menu-open-in", enabled = canUseOtherProfile, hint = needsProfile) {
                onPick(ProfilePick.OpenIn)
            }

            Section(R.string.menu_browser)
            Item(R.string.new_tab, Icons.Filled.Add, "menu-new-tab", onClick = tabs.open)
            Item(R.string.new_private_tab, JrnyIcons.Private, "menu-new-private-tab", onClick = tabs.openPrivate)
            Item(R.string.bookmarks, Icons.Filled.Star, "menu-bookmarks") { onPanel(Panel.Bookmarks) }
            Item(R.string.reading_list, JrnyIcons.ReadingList, "menu-reading-list") { onPanel(Panel.ReadingList) }
            if (onSetDefaultBrowser != null) {
                Item(R.string.set_default_browser, Icons.Filled.CheckCircle, "menu-default-browser", onClick = onSetDefaultBrowser)
            }
            // Closing the window is when "Clear when Okapi closes" clears (SPEC): a way to do it on purpose.
            if (profiles.all.any { it.clearOnClose }) {
                Item(R.string.close_okapi, Icons.Filled.Close, "menu-close-okapi") { context.findActivity()?.finishAndRemoveTask() }
            }
        }
    }
}

/**
 * Chooses the Profile to Move the Tab to, or to open its page in. For a Move it says first what
 * is lost (ADR 0003), so choosing a Profile is the confirmation. Rows are 56dp with the avatar in
 * a 48dp slot, like the Profile list's.
 */
@Composable
fun ProfilePickerDialog(
    pick: ProfilePick,
    others: List<Profile>,
    onChoose: (Profile) -> Unit,
    onDismiss: () -> Unit,
    /** Whether several Tabs move, which the text then says. */
    several: Boolean = false,
) {
    val move = pick == ProfilePick.Move
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("profile-picker"),
        title = { Text(stringResource(if (move) R.string.move_to_profile_title else R.string.open_in_profile_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(if (move && several) R.string.move_tabs_to_profile_body else if (move) R.string.move_to_profile_body else R.string.open_in_profile_body))
                // Rows reach 8dp past the text on both sides, so each avatar's 32dp circle, centered
                // in its 48dp slot, starts on the same line as the title and the text above.
                Column(Modifier.padding(top = 16.dp).bleed(AVATAR_INSET)) {
                    others.forEach { profile ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(role = Role.Button) { onChoose(profile) }
                                .testTag("pick-profile-${profile.id.value}"),
                        ) {
                            ProfileAvatar(profile)
                            Text(
                                profile.name,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(start = 4.dp, end = 16.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** How far an avatar's 32dp circle sits inside its 48dp slot. */
internal val AVATAR_INSET = 8.dp

/** Lets the content be [by] wider than its place on each side. */
internal fun Modifier.bleed(by: Dp): Modifier = layout { measurable, constraints ->
    val extra = by.roundToPx()
    val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = constraints.maxWidth + 2 * extra))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra, 0) }
}

/**
 * Shown over a page an Incoming Link just opened: which Profile it opened in, whether a Site Rule
 * sent it there ([byRule]), and a one-tap "Move to Profile…" (SPEC, "Incoming Links").
 */
@Composable
fun IncomingLinkPrompt(profileName: String, onMove: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier, byRule: Boolean = false, covered: Boolean = false) {
    PagePrompt(
        text = stringResource(
            when {
                // [profileName] is then the Profile a Site Rule sends this address to.
                covered -> R.string.address_covered_by_rule
                byRule -> R.string.incoming_link_opened_by_rule
                else -> R.string.incoming_link_opened_in
            },
            profileName,
        ),
        action = stringResource(R.string.move_to_profile),
        onAction = onMove,
        onDismiss = onDismiss,
        tag = "incoming-link",
        modifier = modifier,
    )
}

/**
 * Shown once an Incoming Link was moved to another Profile: offers the Site Rule that sends the
 * links for [site] there from now on (SPEC, "Site Rules").
 */
@Composable
fun SiteRuleOfferPrompt(site: String, profileName: String, onAlways: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    PagePrompt(
        text = stringResource(R.string.always_open_offer, site, profileName),
        action = stringResource(R.string.always),
        onAction = onAlways,
        onDismiss = onDismiss,
        tag = "site-rule-offer",
        modifier = modifier,
    )
}

/** Shown once that rule is made: what it does now, and the way to the Site Rules. */
@Composable
fun SiteRuleSavedPrompt(site: String, profileName: String, onShow: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    PagePrompt(
        text = stringResource(R.string.rule_saved_prompt, site, profileName),
        action = stringResource(R.string.site_rules),
        onAction = onShow,
        onDismiss = onDismiss,
        tag = "site-rule-saved",
        modifier = modifier,
    )
}

/**
 * Shown over the page once a download has started: the file's name, and a way to the Downloads
 * list, or, once it is [done], that it is downloaded and "Open".
 */
@Composable
fun DownloadStartedPrompt(fileName: String, onShow: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier, done: Boolean = false) {
    PagePrompt(
        text = stringResource(if (done) R.string.notification_download_done else R.string.downloading_file, fileName),
        action = stringResource(if (done) R.string.scan_open else R.string.show),
        onAction = onShow,
        onDismiss = onDismiss,
        tag = "download-started",
        modifier = modifier,
    )
}

/**
 * Shown under a page that opened a link for another app (SPEC, "Links to other apps"): the app it
 * would open, when Android names it, and "Open". Nothing leaves the browser before "Open". When
 * no app can open it, it says so instead, and when the link names its app, offers "Find the app"
 * in an app store on the device. A page can raise it, so "Open" waits a moment, for
 * each [link] ([ArmedButton]).
 */
@Composable
fun HandoffPrompt(
    link: Any,
    appName: String?,
    canOpen: Boolean,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onFindApp: () -> Unit = {},
) {
    val inStore = !canOpen && (link as? app.jrny.browser.handoff.AppLink)?.inStore == true
    // With nothing to do, it is a note, and goes by itself, longer when the person asked Android for more time.
    if (!canOpen && !inStore) {
        val accessibility = androidx.compose.ui.platform.LocalAccessibilityManager.current
        LaunchedEffect(link) {
            kotlinx.coroutines.delay(accessibility?.calculateRecommendedTimeoutMillis(HANDOFF_NOTE_MS, containsIcons = true, containsText = true, containsControls = true) ?: HANDOFF_NOTE_MS)
            onDismiss()
        }
    }
    PagePrompt(
        text = when {
            !canOpen -> stringResource(R.string.handoff_none)
            appName != null -> stringResource(R.string.handoff_offer_named, appName)
            else -> stringResource(R.string.handoff_offer)
        },
        action = when {
            canOpen -> stringResource(R.string.open_app)
            inStore -> stringResource(R.string.find_app)
            else -> null
        },
        onAction = if (canOpen) onOpen else onFindApp,
        onDismiss = onDismiss,
        tag = "handoff",
        question = link,
        modifier = modifier,
    )
}

/** How long "No app on this device can open this link." shows, at least. */
private const val HANDOFF_NOTE_MS = 8_000L

/** Shown once a Tab, or Tabs closed together, closed, with "Undo" to open them again in their places (SPEC, "Reopen closed Tab"). */
@Composable
fun JustClosedPrompt(closed: List<app.jrny.browser.tab.ClosedTab>, onUndo: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val title = closed.singleOrNull()?.title
    PagePrompt(
        text = when {
            title == null -> pluralStringResource(R.plurals.tabs_closed, closed.size, closed.size)
            title.isBlank() -> stringResource(R.string.tab_closed_untitled)
            else -> stringResource(R.string.tab_closed, title)
        },
        action = stringResource(R.string.undo),
        onAction = onUndo,
        onDismiss = onDismiss,
        tag = "tab-closed",
        modifier = modifier,
    )
}

/** Shown once a Move took [count] Tabs to the Profile [profile], with "Undo" to bring them back (SPEC, "Tabs"). */
@Composable
fun MovedPrompt(count: Int, profile: String, onUndo: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    PagePrompt(
        text = if (count == 1) stringResource(R.string.tab_moved, profile) else pluralStringResource(R.plurals.tabs_moved, count, count, profile),
        action = stringResource(R.string.undo),
        onAction = onUndo,
        onDismiss = onDismiss,
        tag = "tab-moved",
        modifier = modifier,
    )
}

/** Shown once a Pinned Tab was unpinned, with "Undo" to pin it again in its place (SPEC, "Pinned Tabs"). */
@Composable
fun UnpinnedPrompt(name: String, asPin: Boolean, onUndo: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    PagePrompt(
        // In the words of what the person tapped: "Unpin", or the star's "Remove bookmark".
        text = stringResource(if (asPin) R.string.unpinned else R.string.bookmark_removed, name),
        action = stringResource(R.string.undo),
        onAction = onUndo,
        onDismiss = onDismiss,
        tag = "unpinned",
        modifier = modifier,
    )
}

/** Shown once a Folder is deleted, with "Undo", which puts it back with what it held (SPEC, "Tabs in Folders"). */
@Composable
fun FolderDeletedPrompt(name: String, onUndo: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    PagePrompt(
        text = stringResource(R.string.folder_deleted, name),
        action = stringResource(R.string.undo),
        onAction = onUndo,
        onDismiss = onDismiss,
        tag = "folder-deleted",
        modifier = modifier,
    )
}

/** Shown once several bookmarks picked together were deleted, [count] of them, with "Undo". */
@Composable
fun BookmarksDeletedPrompt(count: Int, onUndo: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    PagePrompt(
        text = stringResource(R.string.bookmarks_removed_count, count),
        action = stringResource(R.string.undo),
        onAction = onUndo,
        onDismiss = onDismiss,
        tag = "bookmarks-deleted",
        modifier = modifier,
    )
}

/** Shown once "Open in new Tab" opened a link behind the shown Tab, with a way to it. */
@Composable
fun OpenedBehindPrompt(onShow: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    PagePrompt(
        text = stringResource(R.string.opened_in_new_tab),
        action = stringResource(R.string.show),
        onAction = onShow,
        onDismiss = onDismiss,
        tag = "opened-behind",
        modifier = modifier,
    )
}

/**
 * Shown at start while the engine is old, at most once a week, or once a newer version is out, until
 * dismissed, with a way to the newest version (SPEC, "About").
 */
@Composable
fun UpdatePrompt(notice: app.jrny.browser.engine.UpdateNotice, onGet: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier, action: String? = stringResource(R.string.get_newest_version)) {
    PagePrompt(
        text = updateText(notice) ?: stringResource(R.string.engine_old_prompt),
        action = action,
        onAction = onGet,
        onDismiss = onDismiss,
        tag = when (notice) {
            is app.jrny.browser.engine.UpdateNotice.Newer -> "newer-version"
            is app.jrny.browser.engine.UpdateNotice.Ready -> "update-ready"
            is app.jrny.browser.engine.UpdateNotice.Installed -> "update-installed"
            else -> "engine-old"
        },
        modifier = modifier,
    )
}

/** Shown once a file the page made was saved to the Downloads folder, or couldn't be. */
@Composable
fun PageFileSavedPrompt(notice: SavedFileNotice, onShow: (() -> Unit)?, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    PagePrompt(
        text = listOfNotNull(
            // The reason first: a long name can't push it out of the bar.
            if (notice.noRoom) stringResource(R.string.download_no_space) else null,
            stringResource(if (notice.saved) R.string.page_file_saved else R.string.page_file_failed, notice.fileName),
        ).joinToString("\n"),
        action = if (notice.saved && onShow != null) stringResource(R.string.show) else null,
        onAction = { onShow?.invoke() },
        onDismiss = onDismiss,
        tag = "page-file",
        modifier = modifier,
    )
}

/**
 * A short message floating over the page with one action and a close button. Text starts 16dp
 * in and takes a second line when it needs one; the close icon ends 16dp in. The action is an
 * [ArmedButton], for the [question] a page raised or else for the bar. A screen reader reads it out once it shows.
 */
@Composable
internal fun PagePrompt(text: String, action: String?, onAction: () -> Unit, onDismiss: () -> Unit, tag: String, modifier: Modifier = Modifier, question: Any? = null) {
    Surface(
        color = MaterialTheme.colorScheme.inverseSurface,
        shape = RoundedCornerShape(12.dp),
        shadowElevation = 6.dp,
        // Read out when it appears, as a snackbar is, without taking the screen reader's focus.
        modifier = modifier.widthIn(max = 480.dp).semantics { liveRegion = LiveRegionMode.Polite; paneTitle = text }.testTag("$tag-prompt"),
    ) {
        BoxWithConstraints {
            // When the two don't fit side by side, the action gets a line of its own, under the
            // message, so neither is cut inside a word.
            val fit = promptFit(text, action, constraints.maxWidth)
            val stacked = fit.stacked
            val actionButton: @Composable () -> Unit = {
                if (action != null) {
                    val label: @Composable RowScope.() -> Unit = { Text(action, color = MaterialTheme.colorScheme.inversePrimary, maxLines = if (stacked) Int.MAX_VALUE else 1) }
                    // A bar can take another's place under a finger that was about to tap the one
                    // before, such as a tap meant for "Undo" as its time ran out: its action waits a
                    // moment, as a page's question does.
                    ArmedButton(question ?: (tag to text), onClick = onAction, modifier = Modifier.padding(start = 8.dp).testTag("$tag-action"), content = label)
                }
            }
            val close: @Composable () -> Unit = {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, stringResource(R.string.dismiss))
                }
            }
            if (stacked) {
                Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp)) {
                    Text(text, style = fit.style, modifier = Modifier.padding(end = 12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.align(Alignment.End)) {
                        actionButton()
                        close()
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 56.dp).padding(start = 16.dp, end = 4.dp)) {
                    Text(
                        text,
                        style = fit.style,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false).padding(vertical = 8.dp),
                    )
                    actionButton()
                    close()
                }
            }
        }
    }
}

/**
 * Asks before a file is downloaded: its name, the site it comes from and its size. A page can't
 * start a download by itself. A file Okapi can't read only gets an explanation.
 */
@Composable
fun DownloadDialog(request: DownloadRequest, onDownload: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    // A file the page made comes from the page's site: a blob: address carries it, and a data:
    // one was offered by the page it was linked from.
    val site = WebAddress.hostOf(request.url)
        .ifEmpty { WebAddress.hostOf(request.url.removePrefix("blob:")) }
        .ifEmpty { WebAddress.hostOf(request.page) }
        .ifEmpty { request.url.substringBefore(':') }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("download-dialog"),
        title = { Text(stringResource(R.string.download_title, request.fileName)) },
        text = {
            Column {
                Text(
                    if (request.size > 0) {
                        stringResource(R.string.download_from_with_size, site, Formatter.formatShortFileSize(context, request.size))
                    } else {
                        stringResource(R.string.download_from, site)
                    },
                )
                Text(
                    stringResource(if (request.supported) R.string.download_destination else R.string.download_unsupported),
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            if (request.supported) {
                ArmedButton(request, onClick = onDownload, modifier = Modifier.testTag("confirm-download")) { Text(stringResource(R.string.download)) }
            } else {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) }
            }
        },
        dismissButton = {
            if (request.supported) TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

/**
 * An extension's badge for the page, in the extension's colors when it gave both, so its count
 * reads as it does in Firefox, and otherwise in the app's.
 */
@Composable
private fun ExtensionBadge(text: String, button: WebExtension.Action, id: String) {
    val background = button.badgeBackgroundColor
    val foreground = button.badgeTextColor
    val own = background != null && foreground != null
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (own) androidx.compose.ui.graphics.Color(background!!) else MaterialTheme.colorScheme.secondaryContainer,
        contentColor = if (own) androidx.compose.ui.graphics.Color(foreground!!) else MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.testTag("menu-extension-badge-$id"),
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, maxLines = 1, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
    }
}
