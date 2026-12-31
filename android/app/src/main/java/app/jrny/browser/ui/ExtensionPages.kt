package app.jrny.browser.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.SecureFlagPolicy
import app.jrny.browser.R
import app.jrny.browser.engine.ExtensionAsk
import app.jrny.browser.engine.ExtensionLimits
import app.jrny.browser.engine.ExtensionNotice
import app.jrny.browser.engine.ExtensionPermissions
import app.jrny.browser.engine.Extensions
import app.jrny.browser.profile.Profile
import app.jrny.browser.profile.ProfileId
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtension.InstallException.ErrorCodes
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * An extension's popup for the shown Tab, in a sheet over the page (SPEC, "Extensions"). The
 * sheet doesn't follow drags, which belong to the popup's own page.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExtensionPopup(window: Any?, private: Boolean, profiles: List<Profile>) {
    val popup = Extensions.popup?.takeIf { Extensions.shownIn(window) } ?: return
    ModalBottomSheet(
        onDismissRequest = Extensions::closePopup,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetGesturesEnabled = false,
        // The sheet is a window of its own: over a Private Tab it can't be captured either.
        properties = ModalBottomSheetProperties(securePolicy = if (private) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit),
        modifier = Modifier.testTag("extension-popup"),
        dragHandle = { SheetHandle() },
    ) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text(nameOf(popup.extension), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(
                worksIn(popup.extension, profiles),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            // uBlock Origin keeps one list of trusted sites for all the Profiles it works in (SPEC, "uBlock Origin").
            if (Extensions.isContentBlocker(popup.extension.id)) {
                Text(
                    stringResource(R.string.content_blocker_trust_shared),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp).testTag("extension-popup-trust-shared"),
                )
            }
        }
        SessionHost(popup.session, Modifier.fillMaxWidth().fillMaxHeight(POPUP_HEIGHT))
    }
}

/**
 * An extension's own page, such as its settings, in the page's place. Back shows the page it was
 * opened from, and Close closes them all.
 */
@Composable
fun ExtensionPagePanel(window: Any?, contentPadding: PaddingValues, profiles: List<Profile>) {
    val page = Extensions.pages.lastOrNull()?.takeIf { Extensions.shownIn(window) } ?: return
    PanelFrame(
        tag = "panel-ExtensionPage",
        title = nameOf(page.extension),
        subtitle = worksIn(page.extension, profiles),
        onClose = Extensions::closePages,
        onBack = Extensions::closePage,
    ) {
        SessionHost(page.session, Modifier.padding(contentPadding))
    }
}

/** Every installed extension, with a switch each, and ways to find, add and update them (SPEC, "Extensions"). */
@Composable
fun ExtensionsPanel(
    profiles: List<Profile>,
    active: Profile,
    /** The Profile the other browser window shows, if there is one. */
    other: Profile? = null,
    onOpen: (WebExtension) -> Unit,
    onFindMore: () -> Unit,
    onBack: () -> Unit,
    onClose: () -> Unit,
    contentPadding: PaddingValues,
) {
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file ->
        if (file != null) Extensions.installFile(file)
    }
    PanelFrame(
        tag = "panel-Extensions",
        title = stringResource(R.string.extensions),
        subtitle = null,
        onBack = onBack,
        onClose = onClose,
        action = {
            TextButton(onClick = { Extensions.checkUpdates() }, enabled = !Extensions.checkingUpdates, modifier = Modifier.testTag("check-extension-updates")) {
                Text(stringResource(if (Extensions.checkingUpdates) R.string.checking_for_updates else R.string.check_for_updates))
            }
        },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(contentPadding)) {
            Text(
                stringResource(R.string.extensions_every_profile),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = PANEL_TEXT_INSET, vertical = 8.dp),
            )
            Link(R.string.find_extensions, stringResource(R.string.find_extensions_explanation), "", "find-extensions", onClick = onFindMore)
            Link(R.string.install_from_file, stringResource(R.string.install_from_file_explanation), "", "install-extension-file") {
                pickFile.launch(arrayOf("application/x-xpinstall", "application/zip", "application/octet-stream"))
            }
            Section(R.string.extensions)
            if (Extensions.installed.isEmpty()) {
                Text(
                    stringResource(R.string.extensions_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = PANEL_TEXT_INSET, vertical = 12.dp),
                )
            }
            Extensions.installed.forEach { extension -> ExtensionRow(extension, profiles, active, other, onOpen = { onOpen(extension) }) }
        }
    }
}

@Composable
private fun ExtensionRow(extension: WebExtension, profiles: List<Profile>, active: Profile, other: Profile?, onOpen: () -> Unit) {
    // The person's own switch. The gate may keep an extension that is on out of the shown Profile.
    val on = Extensions.isOnForPerson(extension)
    val here = Extensions.limits.allows(extension.id, active.id)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onOpen)
            .padding(horizontal = PANEL_TEXT_INSET, vertical = 8.dp)
            .testTag("extension-${extension.id}"),
    ) {
        ExtensionIcon(extension, 32.dp)
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text(nameOf(extension), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                when {
                    !on -> stringResource(R.string.extension_off)
                    !here -> stringResource(R.string.extension_not_here, active.name, worksIn(extension, profiles))
                    // The gate keeps it off while the other window shows a Profile it doesn't work in.
                    other != null && !extension.metaData.enabled && !Extensions.limits.allows(extension.id, other.id) ->
                        stringResource(R.string.extension_paused_other_window, other.name)
                    Extensions.limits.isLimited(extension.id) -> worksIn(extension, profiles)
                    else -> stringResource(R.string.version, extension.metaData.version.orEmpty())
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("extension-state-${extension.id}"),
            )
            if (extension.id in Extensions.updatesWaiting) {
                Text(
                    stringResource(R.string.extension_update_waiting),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("extension-update-waiting-${extension.id}"),
                )
            }
        }
        Switch(
            checked = on,
            onCheckedChange = { Extensions.setEnabled(extension, it) },
            modifier = Modifier.leftOutOfAutofill().testTag("extension-switch-${extension.id}"),
        )
    }
}

/** One extension: what it is, what it can do, and its switches, settings and removal. */
@Composable
fun ExtensionPanel(
    id: String,
    profiles: List<Profile>,
    onWorksIn: (WebExtension, Set<ProfileId>?) -> Unit,
    onBack: () -> Unit,
    onClose: () -> Unit,
    contentPadding: PaddingValues,
) {
    val extension = Extensions.installed.firstOrNull { it.id == id }
    // Removed meanwhile, here or by the engine: back to the list.
    LaunchedEffect(extension == null) { if (extension == null) onBack() }
    extension ?: return
    val meta = extension.metaData
    var confirmRemove by remember(id) { mutableStateOf(false) }
    PanelFrame(
        tag = "panel-Extension",
        title = nameOf(extension),
        subtitle = stringResource(R.string.version, meta.version.orEmpty()),
        onBack = onBack,
        onClose = onClose,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(contentPadding)) {
            Row(Modifier.padding(horizontal = PANEL_TEXT_INSET, vertical = 8.dp), verticalAlignment = Alignment.Top) {
                ExtensionIcon(extension, 48.dp)
                Column(Modifier.padding(start = 16.dp)) {
                    meta.description?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    meta.creatorName?.takeIf { it.isNotBlank() }?.let {
                        Text(stringResource(R.string.extension_by, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Toggle(R.string.extension_on, worksIn(extension, profiles), Extensions.isOnForPerson(extension), "extension-enabled") { Extensions.setEnabled(extension, it) }
            // The engine's own lists are no fallback for the Content blocker (SPEC, "uBlock Origin, installed by default").
            if (Extensions.isContentBlocker(id)) {
                Text(
                    stringResource(R.string.content_blocker_off_note),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = PANEL_TEXT_INSET, vertical = 8.dp).testTag("content-blocker-off-note"),
                )
            }
            Toggle(R.string.extension_private_tabs, stringResource(R.string.extension_private_tabs_explanation), meta.allowedInPrivateBrowsing, "extension-private-tabs") {
                Extensions.setInPrivateTabs(extension, it)
            }
            WorksIn(extension, profiles) { onWorksIn(extension, it) }
            if (meta.optionsPageUrl != null && meta.enabled) {
                Link(R.string.extension_settings, "", "", "extension-settings") { Extensions.openSettings(extension) }
            }
            Section(R.string.extension_permissions)
            val permissions = meta.requiredPermissions + meta.grantedOptionalPermissions
            PermissionList(
                ExtensionPermissions.of(
                    meta.requiredPermissions,
                    meta.requiredOrigins,
                    meta.requiredDataCollectionPermissions + meta.grantedOptionalDataCollectionPermissions,
                ),
                Modifier.padding(horizontal = PANEL_TEXT_INSET),
            )
            OptionalPermissions(extension)
            if ("cookies" in permissions) {
                Text(
                    stringResource(R.string.extension_cookies_note),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = PANEL_TEXT_INSET, vertical = 8.dp).testTag("extension-cookies-note"),
                )
            }
            TextButton(
                onClick = { confirmRemove = true },
                modifier = Modifier.padding(horizontal = PANEL_ICON_INSET, vertical = 16.dp).testTag("extension-remove"),
            ) { Text(stringResource(R.string.extension_remove), color = MaterialTheme.colorScheme.error) }
        }
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            modifier = Modifier.testTag("extension-remove-dialog"),
            title = { Text(stringResource(R.string.extension_remove_title, nameOf(extension))) },
            text = {
                val body = stringResource(R.string.extension_remove_body)
                Text(if (Extensions.isContentBlocker(id)) body + "\n\n" + stringResource(R.string.content_blocker_off_note) else body)
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = false
                    Extensions.remove(extension)
                }, modifier = Modifier.testTag("extension-remove-confirm")) { Text(stringResource(R.string.extension_remove)) }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/**
 * What extensions ask: to be added, or allowed more; what their pages ask, as a page's dialogs;
 * a file to import, from Android's file picker; and where to save a file they made. Also what
 * the person should hear: an extension added or refused, and updates done.
 */
@Composable
fun ExtensionAsks() {
    PagePrompts(Extensions.prompt, Extensions::closePrompt)
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { Extensions.answerFileField(it) }
    val field = Extensions.fileField
    LaunchedEffect(field) { if (field != null) pick.launch(arrayOf("text/plain", "application/json")) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { Extensions.saveFile(it) }
    val file = Extensions.fileToSave
    LaunchedEffect(file) { if (file != null) save.launch(file.fileName) }

    when (val ask = Extensions.ask) {
        // Each question gets a dialog of its own, so nothing of the one before carries over.
        is ExtensionAsk.Add -> key(ask) { AddDialog(ask) }
        is ExtensionAsk.Allow -> key(ask) { AllowDialog(ask) }
        null -> Unit
    }
    Extensions.notice?.let { NoticeDialog(it) }
}

@Composable
internal fun AddDialog(ask: ExtensionAsk.Add) {
    var privateTabs by remember(ask) { mutableStateOf(false) }
    // A second tap or Back meant for the question before doesn't refuse this one unseen.
    val seen = rememberArmed(ask, focused = true)
    val refuse = { if (seen) ask.answer(false, false) }
    AlertDialog(
        onDismissRequest = refuse,
        modifier = Modifier.testTag("extension-add-dialog"),
        icon = { ExtensionIcon(ask.extension, 40.dp) },
        title = { Text(stringResource(R.string.add_extension_title, nameOf(ask.extension))) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ExtensionSource(ask.source)
                if (!ask.recommended) {
                    Text(
                        stringResource(R.string.extension_not_reviewed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp).testTag("extension-not-reviewed"),
                    )
                }
                PermissionList(ask.permissions)
                val note = if (ask.permissions.permissions.contains(ExtensionLimits.COOKIES)) R.string.extension_every_profile_cookies else R.string.extension_every_profile
                Text(stringResource(note), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp))
                Text(stringResource(R.string.extension_one_store), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp).testTag("extension-add-one-store"))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(top = 8.dp).clickable { privateTabs = !privateTabs }.testTag("extension-add-private"),
                ) {
                    Checkbox(checked = privateTabs, onCheckedChange = null)
                    Text(stringResource(R.string.extension_private_tabs), modifier = Modifier.padding(start = 8.dp))
                }
            }
        },
        confirmButton = {
            ArmedButton(ask, onClick = { ask.answer(true, privateTabs) }, modifier = Modifier.testTag("extension-add-confirm")) { Text(stringResource(R.string.add_extension)) }
        },
        dismissButton = { TextButton(onClick = refuse) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * Where an extension to add comes from (SPEC, "Extensions"): addons.mozilla.org, or a warning
 * that names the other site, or says it isn't from a site.
 */
@Composable
private fun ExtensionSource(source: String?) {
    val (text, warn) = when (source) {
        Extensions.ADDONS_HOST -> stringResource(R.string.extension_from_addons) to false
        null -> stringResource(R.string.extension_from_file) to true
        else -> stringResource(R.string.extension_from_site, source) to true
    }
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = if (warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 8.dp).testTag("extension-source"),
    )
}

@Composable
private fun AllowDialog(ask: ExtensionAsk.Allow) {
    val name = nameOf(ask.extension)
    val seen = rememberArmed(ask, focused = true)
    val refuse = { if (seen) ask.answer(false) }
    AlertDialog(
        onDismissRequest = refuse,
        modifier = Modifier.testTag("extension-allow-dialog"),
        icon = { ExtensionIcon(ask.extension, 40.dp) },
        title = { Text(stringResource(if (ask.update) R.string.extension_update_title else R.string.extension_optional_title, name)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                PermissionList(ask.permissions)
                if (ask.endsLimit) {
                    Text(stringResource(R.string.extension_allow_ends_limit), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp).testTag("extension-allow-ends-limit"))
                }
            }
        },
        confirmButton = { ArmedButton(ask, onClick = { ask.answer(true) }) { Text(stringResource(R.string.allow)) } },
        dismissButton = { TextButton(onClick = refuse) { Text(stringResource(R.string.not_now)) } },
    )
}

@Composable
private fun NoticeDialog(notice: ExtensionNotice) {
    val (title, body) = when (notice) {
        is ExtensionNotice.Added -> stringResource(R.string.extension_added, nameOf(notice.extension)) to null
        is ExtensionNotice.Failed -> {
            val title = notice.name?.let { stringResource(R.string.extension_failed, it) } ?: stringResource(R.string.extension_failed_unnamed)
            title to stringResource(failureReason(notice.code))
        }
        is ExtensionNotice.Updated -> when {
            notice.count == 0 && notice.waiting == 0 -> stringResource(R.string.extensions_up_to_date) to null
            notice.count == 0 -> pluralStringResource(R.plurals.extensions_update_waiting, notice.waiting, notice.waiting) to null
            else -> pluralStringResource(R.plurals.extensions_updated, notice.count, notice.count) to
                notice.waiting.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.extensions_update_waiting, it, it) }
        }
        is ExtensionNotice.SaveFailed -> stringResource(R.string.extension_save_failed, notice.name) to stringResource(R.string.extension_save_failed_body)
        ExtensionNotice.UpdateCheckFailed -> stringResource(R.string.extensions_update_failed) to stringResource(R.string.extensions_update_failed_body)
    }
    AlertDialog(
        onDismissRequest = Extensions::dismissNotice,
        modifier = Modifier.testTag("extension-notice"),
        title = { Text(title) },
        text = body?.let { { Text(it) } },
        confirmButton = { TextButton(onClick = Extensions::dismissNotice) { Text(stringResource(R.string.ok)) } },
    )
}

/** Why GeckoView refused an extension, in the person's words. */
private fun failureReason(code: Int?): Int = when (code) {
    ErrorCodes.ERROR_SIGNEDSTATE_REQUIRED -> R.string.extension_failed_unsigned
    ErrorCodes.ERROR_INCOMPATIBLE, ErrorCodes.ERROR_UNSUPPORTED_ADDON_TYPE, ErrorCodes.ERROR_UNEXPECTED_ADDON_TYPE -> R.string.extension_failed_incompatible
    ErrorCodes.ERROR_BLOCKLISTED, ErrorCodes.ERROR_SOFT_BLOCKED -> R.string.extension_failed_blocked
    ErrorCodes.ERROR_NETWORK_FAILURE, ErrorCodes.ERROR_INCORRECT_HASH -> R.string.extension_failed_network
    else -> R.string.extension_failed_file
}

/** What an extension can do, one line each: the sites first, then the permissions that matter. */
@Composable
private fun PermissionList(asked: ExtensionPermissions, modifier: Modifier = Modifier) {
    val lines = buildList {
        if (asked.allSites) add(stringResource(R.string.perm_all_sites))
        if (asked.sites.isNotEmpty()) {
            val sites = asked.sites.map { if (it.subdomains) stringResource(R.string.perm_site_and_subdomains, it.host) else it.host }
            add(stringResource(R.string.perm_sites, andList(sites)))
        }
        asked.permissions.mapNotNull(PERMISSION_TEXT::get).distinct().forEach { add(stringResource(it)) }
    }
    val sends = asked.dataCollection.map { name -> COLLECTION_TEXT[name]?.let { stringResource(it) } ?: name }
    Column(modifier.testTag("extension-permissions")) {
        if (lines.isEmpty()) Text(stringResource(R.string.extension_asks_nothing), style = MaterialTheme.typography.bodyMedium)
        lines.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 2.dp)) }
        if (sends.isNotEmpty()) {
            Text(stringResource(R.string.extension_sends, andList(sends)), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

/**
 * The optional permissions and sites [extension] declared, each with a switch that gives it or
 * takes it back. A permission Okapi has no words for, as none of the engine's warnings name it, isn't listed.
 */
@Composable
private fun OptionalPermissions(extension: WebExtension) {
    val meta = extension.metaData
    val permissions = meta.optionalPermissions.filter { it in PERMISSION_TEXT }.distinct()
    val origins = meta.optionalOrigins.filter { pattern ->
        ExtensionPermissions.of(emptyArray(), arrayOf(pattern), emptyArray()).let { it.allSites || it.sites.isNotEmpty() }
    }.distinct()
    if (permissions.isEmpty() && origins.isEmpty()) return
    Section(R.string.extension_optional_permissions)
    // Allowing cookies ends a limit to some Profiles: the row says so before.
    val endsLimit = Extensions.limits.isLimited(extension.id)
    permissions.forEach { permission ->
        val note = if (endsLimit && !ExtensionLimits.canLimit(listOf(permission))) stringResource(R.string.extension_allow_ends_limit) else null
        OptionalRow(stringResource(PERMISSION_TEXT.getValue(permission)), note, permission in meta.grantedOptionalPermissions, "extension-optional-$permission") {
            Extensions.setOptional(extension, permission, null, it)
        }
    }
    origins.forEach { origin ->
        val asked = ExtensionPermissions.of(emptyArray(), arrayOf(origin), emptyArray())
        val text = asked.sites.firstOrNull()?.let { site ->
            stringResource(R.string.perm_sites, if (site.subdomains) stringResource(R.string.perm_site_and_subdomains, site.host) else site.host)
        } ?: stringResource(R.string.perm_all_sites)
        OptionalRow(text, null, origin in meta.grantedOptionalOrigins, "extension-optional-$origin") {
            Extensions.setOptional(extension, null, origin, it)
        }
    }
}

/** One optional permission or site, [granted] or not. The whole row is the switch. */
@Composable
private fun OptionalRow(text: String, note: String?, granted: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(12.dp))
            .leftOutOfAutofill().toggleable(value = granted, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = PANEL_TEXT_INSET, vertical = 8.dp)
            .testTag(tag),
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(text, style = MaterialTheme.typography.bodyLarge)
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(checked = granted, onCheckedChange = null)
    }
}

/** An extension's own icon, or a puzzle piece until it has loaded or when it has none. */
@Composable
fun ExtensionIcon(extension: WebExtension, size: Dp) {
    val px = with(LocalDensity.current) { size.roundToPx() }
    val icon by produceState<ImageBitmap?>(null, extension.id, extension.metaData.version, px) {
        value = extension.metaData.icon?.let { image ->
            suspendCancellableCoroutine { done -> image.getBitmap(px).accept({ done.resume(it?.asImageBitmap()) }, { done.resume(null) }) }
        }
    }
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        val loaded = icon
        if (loaded != null) Image(loaded, contentDescription = null, modifier = Modifier.size(size)) else Icon(JrnyIcons.Extension, contentDescription = null)
    }
}

/**
 * Where [extension] works (SPEC, "Extensions"): every Profile, the ones chosen for it, by name in
 * the switcher's order, or none when they were all deleted.
 */
@Composable
fun worksIn(extension: WebExtension, profiles: List<Profile>): String {
    val chosen = Extensions.limits.chosen[extension.id] ?: return stringResource(R.string.extension_page_note)
    val names = profiles.filter { it.id in chosen }.map { it.name }
    return if (names.isEmpty()) stringResource(R.string.extension_works_in_none) else stringResource(R.string.extension_works_in_profiles, andList(names))
}

/**
 * The Profiles [extension] works in, a box each: all ticked means every Profile, new ones too.
 * The last ticked one stays, as an extension in no Profile is one that is off. One with the
 * cookies permission can't be limited, and says why (ADR 0009).
 */
@Composable
private fun WorksIn(extension: WebExtension, profiles: List<Profile>, onChange: (Set<ProfileId>?) -> Unit) {
    Section(R.string.extension_works_in)
    if (!Extensions.canLimit(extension)) {
        Text(
            stringResource(R.string.extension_cannot_limit),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = PANEL_TEXT_INSET, vertical = 8.dp).testTag("extension-cannot-limit"),
        )
        OneStoreNote()
        return
    }
    val chosen = Extensions.limits.chosen[extension.id]
    val ticked = chosen ?: profiles.map { it.id }.toSet()
    profiles.forEach { profile ->
        val on = profile.id in ticked
        val last = on && ticked.count { id -> profiles.any { it.id == id } } == 1
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clip(RoundedCornerShape(12.dp))
                .leftOutOfAutofill().toggleable(value = on, enabled = !last, role = Role.Checkbox) { tick -> onChange(if (tick) ticked + profile.id else ticked - profile.id) }
                .padding(horizontal = PANEL_TEXT_INSET)
                .testTag("extension-profile-${profile.id.value}"),
        ) {
            ProfileAvatar(profile)
            Text(profile.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(horizontal = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Checkbox(checked = on, onCheckedChange = null, enabled = !last)
        }
    }
    val explanation = when {
        chosen == null -> R.string.extension_works_in_every_explanation
        profiles.none { it.id in chosen } -> R.string.extension_works_in_none_explanation
        else -> R.string.extension_works_in_limited_explanation
    }
    Text(
        stringResource(explanation),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = PANEL_TEXT_INSET, vertical = 8.dp).testTag("extension-works-in-note"),
    )
    OneStoreNote()
}

/** GeckoView 162 keeps one storage per extension, whichever Profiles it works in (SPEC, "Works in"). */
@Composable
private fun OneStoreNote() {
    Text(
        stringResource(R.string.extension_one_store),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = PANEL_TEXT_INSET).padding(bottom = 8.dp).testTag("extension-one-store"),
    )
}

/** The name an extension gives itself, else its id. */
fun nameOf(extension: WebExtension): String = extension.metaData.name?.takeIf { it.isNotBlank() } ?: extension.id

/**
 * Permissions Firefox warns about, in the person's words: every one in the engine's own list
 * (PERMISSIONS_WITH_MESSAGE in ExtensionPermissionMessages.sys.mjs), which ExtensionPermissionTextTest
 * reads from the engine to check, and `cookies`. The others aren't listed, as in Firefox:
 * `declarativeNetRequestWithHostAccess` blocks only on the sites listed above it.
 */
internal val PERMISSION_TEXT = mapOf(
    "tabs" to R.string.perm_tabs,
    // The engine's cookie queries without an address read every Profile's jar, but its changes
    // reach only the jar that belongs to no Profile (SPEC, "Extensions").
    "cookies" to R.string.perm_cookies,
    "history" to R.string.perm_history,
    "topSites" to R.string.perm_history,
    // It reports which requests its rules matched: the pages the person visits.
    "declarativeNetRequestFeedback" to R.string.perm_history,
    "bookmarks" to R.string.perm_bookmarks,
    "browserSettings" to R.string.perm_browser_settings,
    "downloads" to R.string.perm_downloads,
    "downloads.open" to R.string.perm_downloads_open,
    "clipboardRead" to R.string.perm_clipboard_read,
    "clipboardWrite" to R.string.perm_clipboard_write,
    "devtools" to R.string.perm_devtools,
    "geolocation" to R.string.perm_geolocation,
    "notifications" to R.string.perm_notifications,
    "nativeMessaging" to R.string.perm_native_messaging,
    "pkcs11" to R.string.perm_pkcs11,
    "privacy" to R.string.perm_privacy,
    "proxy" to R.string.perm_proxy,
    "browsingData" to R.string.perm_browsing_data,
    "management" to R.string.perm_management,
    "sessions" to R.string.perm_sessions,
    "webNavigation" to R.string.perm_web_navigation,
    "declarativeNetRequest" to R.string.perm_declarative_net_request,
    "find" to R.string.perm_find,
    "tabHide" to R.string.perm_tab_hide,
    "trialML" to R.string.perm_trial_ml,
    "userScripts" to R.string.perm_user_scripts,
)

/** What an extension may say it sends its developer, by Firefox's names. */
private val COLLECTION_TEXT = mapOf(
    "authenticationInfo" to R.string.collects_authentication,
    "bookmarksInfo" to R.string.collects_bookmarks,
    "browsingActivity" to R.string.collects_browsing_activity,
    "financialAndPaymentInfo" to R.string.collects_financial,
    "healthInfo" to R.string.collects_health,
    "locationInfo" to R.string.collects_location,
    "personalCommunications" to R.string.collects_communications,
    "personallyIdentifyingInfo" to R.string.collects_personal,
    "searchTerms" to R.string.collects_search_terms,
    "websiteActivity" to R.string.collects_website_activity,
    "websiteContent" to R.string.collects_website_content,
    "technicalAndInteraction" to R.string.collects_technical,
)

/** How much of the window the popup's page takes. */
private const val POPUP_HEIGHT = 0.7f
