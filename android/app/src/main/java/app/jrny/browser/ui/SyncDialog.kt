package app.jrny.browser.ui

import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.backup.BackupFile
import app.jrny.browser.sync.SyncConfig
import app.jrny.browser.sync.SyncProblem
import app.jrny.browser.sync.SyncStart
import app.jrny.browser.sync.SyncStatus

/** Sync as Settings shows it (SPEC, "Sync"), and how to change it. */
class SyncUi(
    val status: SyncStatus = SyncStatus(),
    val config: SyncConfig? = null,
    /** Turns sync on with the folder picked; says what it found there. */
    val start: (folder: Uri, passphrase: CharArray, name: String, history: Boolean, done: (SyncStart) -> Unit) -> Unit = { _, _, _, _, _ -> },
    val syncNow: () -> Unit = {},
    val setHistory: (Boolean) -> Unit = {},
    val setPassphrase: (CharArray) -> Unit = {},
    /** Uses another folder, after the last one couldn't be reached. */
    val setFolder: (Uri) -> Unit = {},
    val stop: () -> Unit = {},
    /** The other devices whose files the last sync read, newest first. */
    val devices: List<app.jrny.browser.sync.SyncDevice> = emptyList(),
    /** Removes a device's file from the folder, for one that no longer syncs. */
    val remove: (app.jrny.browser.sync.SyncDevice) -> Unit = {},
    val setSites: (Boolean) -> Unit = {},
    val setRules: (Boolean) -> Unit = {},
    /** The other devices' Site Rules and allowed Site settings that wait for the person. */
    val offers: List<app.jrny.browser.sync.SyncOffer> = emptyList(),
    val addOffers: () -> Unit = {},
    val declineOffers: () -> Unit = {},
)

/** What the Settings row says: Off, or when sync last finished, or what went wrong. */
@Composable
internal fun syncLabel(sync: SyncUi): String {
    val status = sync.status
    return when {
        sync.config == null -> stringResource(R.string.sync_off)
        status.problem != null || sync.offers.isNotEmpty() -> stringResource(R.string.sync_needs_you)
        status.running -> stringResource(R.string.sync_running)
        status.lastSynced != null -> syncedAgo(status.lastSynced)
        else -> stringResource(R.string.sync_on)
    }
}

/**
 * Turns sync on with a passphrase, typed twice, and a folder the person picks, or shows how it
 * stands and offers "Sync now" and "Turn off" (SPEC, "Sync").
 */
@Composable
internal fun SyncDialog(sync: SyncUi, onDismiss: () -> Unit) {
    val config = sync.config
    var found by remember { mutableStateOf<SyncStart?>(null) }
    var passphrase by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf(android.os.Build.MODEL.orEmpty()) }
    var history by rememberSaveable { mutableStateOf(false) }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder ->
        if (folder == null) return@rememberLauncherForActivityResult
        if (config != null) {
            sync.setFolder(folder)
        } else {
            found = null
            sync.start(folder, passphrase.toCharArray(), name.trim(), history) { found = it }
        }
    }
    val tooShort = passphrase.length < BackupFile.MIN_PASSWORD_LENGTH
    val differ = again != passphrase
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("sync-dialog"),
        title = { Text(stringResource(R.string.sync)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.sync_body), style = MaterialTheme.typography.bodyMedium)
                if (config == null) {
                    Text(stringResource(R.string.sync_carrier), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp).testTag("sync-carrier"))
                    Text(stringResource(R.string.sync_what), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(MAX_NAME) },
                        label = { Text(stringResource(R.string.sync_device_name)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).leftOutOfAutofill().testTag("sync-name"),
                    )
                    PasswordField(passphrase, { passphrase = it }, R.string.sync_passphrase, "sync-passphrase", ImeAction.Next, Modifier.padding(top = 8.dp), warnIfEasy = true)
                    PasswordField(
                        again,
                        { again = it },
                        R.string.sync_passphrase_again,
                        "sync-passphrase-again",
                        ImeAction.Done,
                        Modifier.padding(top = 8.dp),
                        error = when {
                            passphrase.isNotEmpty() && tooShort -> pluralStringResource(R.plurals.backup_password_too_short, BackupFile.MIN_PASSWORD_LENGTH, BackupFile.MIN_PASSWORD_LENGTH)
                            again.isNotEmpty() && differ -> stringResource(R.string.sync_passphrases_differ)
                            else -> null
                        },
                    )
                    Text(stringResource(R.string.sync_passphrase_explanation), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
                    SwitchRow(R.string.backup_include_history, history, "sync-history") { history = it }
                    when (found) {
                        SyncStart.WrongPassphrase -> Problem(R.string.sync_wrong_passphrase)
                        SyncStart.FolderCrowded -> Problem(R.string.sync_folder_crowded)
                        SyncStart.FolderGone -> Problem(R.string.sync_folder_gone)
                        else -> Unit
                    }
                } else {
                    val status = sync.status
                    Text(
                        when {
                            status.running -> stringResource(R.string.sync_running)
                            status.lastSynced != null -> syncedAgo(status.lastSynced)
                            else -> stringResource(R.string.sync_on)
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(top = 8.dp).testTag("sync-status"),
                    )
                    // Which device this is to the others, and where its files go.
                    Labeled(R.string.sync_device_name, config.name, "sync-shown-name")
                    Labeled(R.string.sync_folder_shown, folderName(config.folder), "sync-shown-folder")
                    when (status.problem) {
                        SyncProblem.FolderGone -> Problem(R.string.sync_folder_gone)
                        SyncProblem.TooLarge -> Problem(R.string.sync_too_large)
                        SyncProblem.Failed -> Problem(R.string.sync_failed)
                        SyncProblem.NoPassphrase -> {
                            Problem(R.string.sync_passphrase_lost)
                            PasswordField(passphrase, { passphrase = it }, R.string.sync_passphrase, "sync-passphrase", ImeAction.Done, Modifier.padding(top = 8.dp), autofill = androidx.compose.ui.autofill.ContentType.Password)
                            TextButton(onClick = { sync.setPassphrase(passphrase.toCharArray()) }, enabled = !tooShort, modifier = Modifier.testTag("sync-save-passphrase")) {
                                Text(stringResource(R.string.save))
                            }
                        }
                        null -> Unit
                    }
                    if (status.visitsLeftOut > 0 && status.problem == null) {
                        Text(
                            pluralStringResource(R.plurals.sync_visits_left_out, status.visitsLeftOut, status.visitsLeftOut),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 8.dp).testTag("sync-visits-left-out"),
                        )
                    }
                    if (status.unreadable > 0) {
                        Text(
                            pluralStringResource(R.plurals.sync_unreadable, status.unreadable, status.unreadable),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 8.dp).testTag("sync-unreadable"),
                        )
                    }
                    Offers(sync)
                    OtherDevices(sync.devices, sync.remove)
                    SwitchRow(R.string.backup_include_history, config.history, "sync-history") { sync.setHistory(it) }
                    SwitchRow(R.string.sync_include_site_settings, config.sites, "sync-sites") { sync.setSites(it) }
                    SwitchRow(R.string.sync_include_site_rules, config.rules, "sync-rules") { sync.setRules(it) }
                    TextButton(onClick = sync.stop, modifier = Modifier.testTag("sync-stop")) { Text(stringResource(R.string.sync_turn_off)) }
                }
            }
        },
        confirmButton = {
            when {
                config == null -> TextButton(
                    onClick = { pickFolder.launch(null) },
                    enabled = !tooShort && !differ,
                    modifier = Modifier.testTag("sync-choose-folder"),
                ) { Text(stringResource(R.string.sync_choose_folder)) }
                sync.status.problem == SyncProblem.FolderGone -> TextButton(onClick = { pickFolder.launch(null) }, modifier = Modifier.testTag("sync-choose-folder")) {
                    Text(stringResource(R.string.sync_choose_folder))
                }
                else -> TextButton(onClick = sync.syncNow, enabled = !sync.status.running, modifier = Modifier.testTag("sync-now")) { Text(stringResource(R.string.sync_now)) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(if (config == null) R.string.cancel else R.string.close)) } },
    )
}

/**
 * What the other devices bring that lets a site do more, or sends links to a Profile, as an import
 * names it: nothing of it comes in until the person adds it (SPEC, "Sync").
 */
@Composable
private fun Offers(sync: SyncUi) {
    if (sync.offers.isEmpty()) return
    Text(
        stringResource(R.string.sync_offers_title),
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 16.dp).semantics { heading() },
    )
    Text(stringResource(R.string.sync_offers_explanation), style = MaterialTheme.typography.bodyMedium)
    Column(Modifier.testTag("sync-offers")) {
        sync.offers.take(MAX_OFFERS_SHOWN).forEach { offer ->
            val setting = offer.setting
            val text = offer.pattern?.let { stringResource(R.string.backup_adds_rule, it, offer.profile) }
                ?: setting?.let { row ->
                    val what = app.jrny.browser.site.SiteSetting.fromKey(row.setting)?.let { stringResource(settingName(it)) } ?: row.setting
                    stringResource(R.string.sync_offer_setting, app.jrny.browser.site.SiteOrigin.of(row.origin)?.host ?: row.origin, what, offer.profile)
                }
                ?: return@forEach
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
        }
        if (sync.offers.size > MAX_OFFERS_SHOWN) {
            Text(stringResource(R.string.sync_offers_in_all, sync.offers.size), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = sync.declineOffers, modifier = Modifier.heightIn(min = 48.dp).testTag("sync-offers-decline")) { Text(stringResource(R.string.sync_offers_decline)) }
        TextButton(onClick = sync.addOffers, modifier = Modifier.heightIn(min = 48.dp).testTag("sync-offers-add")) { Text(stringResource(R.string.sync_offers_add)) }
    }
}

/**
 * Where the other devices' files stand: which came in last, and when, or that none has yet, so a
 * carrier app that carries nothing shows. Then each device, with when it last synced and a way to
 * remove one that no longer does.
 */
@Composable
private fun OtherDevices(devices: List<app.jrny.browser.sync.SyncDevice>, remove: (app.jrny.browser.sync.SyncDevice) -> Unit) {
    val newest = devices.maxByOrNull { it.lastSynced }
    Text(
        if (newest == null) stringResource(R.string.sync_no_other_file) else stringResource(R.string.sync_newest_file, newest.name.ifBlank { stringResource(R.string.sync_another_device) }, ago(newest.lastSynced)),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(top = 8.dp).testTag("sync-newest"),
    )
    if (devices.isEmpty()) return
    Text(
        stringResource(R.string.sync_other_devices),
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 16.dp).semantics { heading() },
    )
    devices.forEach { device ->
        val name = device.name.ifBlank { stringResource(R.string.sync_another_device) }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("sync-device-${device.id}")) {
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                Text(name, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                Text(syncedAgo(device.lastSynced), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { remove(device) }, modifier = Modifier.testTag("sync-remove-${device.id}")) {
                Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.sync_remove_device, name))
            }
        }
    }
    Text(stringResource(R.string.sync_remove_explanation), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Labeled(label: Int, value: String, tag: String) {
    // Read out as one: the label, then what it names.
    Column(Modifier.padding(top = 8.dp).semantics(mergeDescendants = true) {}.testTag(tag)) {
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

/** The name the folder's app gives the folder [tree], or the address's last part when it gives none. */
@Composable
private fun folderName(tree: String): String {
    val context = androidx.compose.ui.platform.LocalContext.current
    return remember(tree) {
        runCatching {
            val uri = Uri.parse(tree)
            val document = android.provider.DocumentsContract.buildDocumentUriUsingTree(uri, android.provider.DocumentsContract.getTreeDocumentId(uri))
            context.contentResolver.query(document, arrayOf(android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull() ?: Uri.parse(tree).lastPathSegment.orEmpty().substringAfterLast(':').substringAfterLast('/')
    }
}

@Composable
private fun Problem(text: Int) {
    Text(
        stringResource(text),
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(top = 8.dp).testTag("sync-problem"),
    )
}

/** When a sync finished: "Last synced just now" within a minute, else "Last synced 5 minutes ago" and the like. */
@Composable
internal fun syncedAgo(time: Long): String =
    if (System.currentTimeMillis() - time < DateUtils.MINUTE_IN_MILLIS) stringResource(R.string.sync_last_just_now) else stringResource(R.string.sync_last, DateUtils.getRelativeTimeSpanString(time).toString())

/** "5 minutes ago" and the like, in the device's language. */
internal fun ago(time: Long): String = DateUtils.getRelativeTimeSpanString(time).toString()

/** The offers named one by one; the rest are counted. */
private const val MAX_OFFERS_SHOWN = 50

/** Longer than any device's name. */
private const val MAX_NAME = 60
