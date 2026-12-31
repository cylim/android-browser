package app.jrny.browser.ui

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.jrny.browser.R
import app.jrny.browser.backup.AddedSiteRule
import app.jrny.browser.backup.BackupFailure
import app.jrny.browser.backup.BackupFile
import app.jrny.browser.backup.PasswordStrength
import app.jrny.browser.backup.BackupStep
import app.jrny.browser.backup.BackupSummary
import app.jrny.browser.backup.BookmarkSummary
import app.jrny.browser.backup.ImportMode
import app.jrny.browser.backup.WeakeningChanges
import app.jrny.browser.settings.DnsProvider
import app.jrny.browser.settings.Settings
import app.jrny.browser.settings.ThemeChoice

/** Backups of the app's data, and how far one has got (SPEC, "Backup"). */
class BackupUi(
    val step: BackupStep? = null,
    /**
     * Writes a backup to the chosen file, encrypted with the password, or plain without one, and
     * with history or without it.
     */
    val export: (Uri, CharArray?, Boolean) -> Unit = { _, _, _ -> },
    /** Reads the chosen backup file. */
    val open: (Uri) -> Unit = {},
    val unlock: (CharArray) -> Unit = {},
    /** Imports the opened backup as the mode says, with the sites it allows permissions when true. */
    val import: (ImportMode, Boolean) -> Unit = { _, _ -> },
    val dismiss: () -> Unit = {},
    /** The app settings here, which the import dialog compares with the backup's. */
    val here: Settings = Settings(),
    /** Writes the Active Profile's bookmarks to the chosen file, as other browsers import them (SPEC, "Bookmark files"). */
    val exportBookmarks: (Uri) -> Unit = {},
    /** Reads the chosen bookmark file, to import it into the Active Profile. */
    val openBookmarks: (Uri) -> Unit = {},
    /** Imports the bookmark file the person said yes to, in a new Folder when true. */
    val importBookmarks: (Boolean) -> Unit = {},
    /** Takes out what the last bookmark import added. */
    val undoBookmarks: () -> Unit = {},
)

/**
 * Asks how to protect a backup before the person chooses where it goes: with a password, typed
 * twice, which is on at first, or as plain JSON, which says who can read it then. "Include
 * history", on at first, leaves history out of a backup that would be too large with it.
 */
@Composable
fun ExportBackupDialog(onExport: (password: CharArray?, history: Boolean) -> Unit, onDismiss: () -> Unit) {
    var encrypt by remember { mutableStateOf(true) }
    var history by remember { mutableStateOf(true) }
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    val tooShort = password.length < BackupFile.MIN_PASSWORD_LENGTH
    val differ = again != password
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("export-backup-dialog"),
        title = { Text(stringResource(R.string.export_backup)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.export_backup_body), modifier = Modifier.padding(bottom = 8.dp))
                SwitchRow(R.string.backup_include_history, history, "backup-history") { history = it }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .leftOutOfAutofill().toggleable(value = encrypt, role = Role.Switch) { encrypt = it }
                        .testTag("backup-encrypt"),
                ) {
                    Text(stringResource(R.string.backup_encrypt), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Switch(checked = encrypt, onCheckedChange = null)
                }
                if (encrypt) {
                    PasswordField(password, { password = it }, R.string.password, "backup-password", ImeAction.Next, Modifier.padding(top = 8.dp), warnIfEasy = true)
                    PasswordField(
                        again,
                        { again = it },
                        R.string.backup_password_again,
                        "backup-password-again",
                        ImeAction.Done,
                        Modifier.padding(top = 8.dp),
                        error = when {
                            password.isNotEmpty() && tooShort -> pluralStringResource(R.plurals.backup_password_too_short, BackupFile.MIN_PASSWORD_LENGTH, BackupFile.MIN_PASSWORD_LENGTH)
                            again.isNotEmpty() && differ -> stringResource(R.string.backup_passwords_differ)
                            else -> null
                        },
                    )
                    Text(
                        stringResource(R.string.backup_encrypt_explanation),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                } else {
                    Text(
                        stringResource(R.string.backup_plain_warning),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 8.dp).testTag("backup-plain-warning"),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onExport(if (encrypt) password.toCharArray() else null, history) },
                enabled = !encrypt || (!tooShort && !differ),
                modifier = Modifier.testTag("confirm-export-backup"),
            ) { Text(stringResource(R.string.backup_choose_place)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
internal fun SwitchRow(label: Int, checked: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .leftOutOfAutofill().toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .testTag(tag),
    ) {
        Text(stringResource(label), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
internal fun PasswordField(
    value: String,
    onChange: (String) -> Unit,
    label: Int,
    tag: String,
    ime: ImeAction,
    modifier: Modifier = Modifier,
    error: String? = null,
    errorTag: String = "$tag-error",
    autofill: ContentType = ContentType.NewPassword,
    /** Says so under the field when the password is long enough but easy to guess ([PasswordStrength]). */
    warnIfEasy: Boolean = false,
) {
    val easy = warnIfEasy && value.length >= BackupFile.MIN_PASSWORD_LENGTH && PasswordStrength.isEasy(value)
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(label)) },
        singleLine = true,
        isError = error != null,
        supportingText = when {
            error != null -> { { Text(error, modifier = Modifier.testTag(errorTag)) } }
            easy -> { { Text(stringResource(R.string.password_easy), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("$tag-easy")) } }
            else -> null
        },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ime, autoCorrectEnabled = false),
        modifier = modifier.fillMaxWidth().semantics { contentType = autofill }.testTag(tag),
    )
}

/** What the window shows of a backup under way: one dialog for each [BackupStep]. */
@Composable
fun BackupStepDialog(ui: BackupUi) {
    when (val step = ui.step ?: return) {
        BackupStep.Exporting -> Working(R.string.backup_exporting)
        BackupStep.Reading -> Working(R.string.backup_reading)
        BackupStep.Importing -> Working(R.string.backup_importing)
        is BackupStep.Exported -> Done(
            R.string.backup_exported,
            listOfNotNull(
                stringResource(R.string.backup_exported_body),
                step.visitsLeftOut.takeIf { it > 0 }?.let { stringResource(R.string.backup_visits_left_out, it) },
            ).joinToString("\n\n"),
            ui.dismiss,
        )
        is BackupStep.Imported -> Done(
            R.string.backup_imported,
            stringResource(if (step.mode == ImportMode.Replace) R.string.backup_replaced_body else R.string.backup_merged_body),
            ui.dismiss,
        )
        is BackupStep.Failed -> Done(step.failure.title, stringResource(step.failure.message), ui.dismiss, tag = "backup-failed")
        is BackupStep.NeedsPassword -> UnlockDialog(step.wrong, ui)
        is BackupStep.Ready -> ImportDialog(step.summary, ui)
        BackupStep.ExportingBookmarks -> Working(R.string.bookmarks_exporting)
        BackupStep.ReadingBookmarks -> Working(R.string.bookmarks_reading)
        BackupStep.ImportingBookmarks -> Working(R.string.bookmarks_importing)
        BackupStep.BookmarksExported -> Done(R.string.bookmarks_exported, stringResource(R.string.bookmarks_exported_body), ui.dismiss)
        is BackupStep.BookmarksReady -> ImportBookmarksDialog(step.summary, ui)
        is BackupStep.BookmarksImported -> Done(
            R.string.bookmarks_imported,
            if (step.folder != null) stringResource(R.string.bookmarks_imported_into_body, step.profile, step.folder) else stringResource(R.string.bookmarks_imported_body, step.profile),
            ui.dismiss,
            undo = ui.undoBookmarks,
        )
        BackupStep.BookmarksUndone -> Done(R.string.import_bookmarks, stringResource(R.string.bookmarks_import_undone), ui.dismiss)
    }
}

private val BackupFailure.message: Int
    get() = when (this) {
        BackupFailure.CantWrite -> R.string.backup_cant_write
        BackupFailure.CantRead -> R.string.backup_cant_read
        BackupFailure.CantImport -> R.string.backup_cant_import
        BackupFailure.NotABackup -> R.string.backup_not_a_backup
        BackupFailure.TooNew -> R.string.backup_too_new
        BackupFailure.TooLarge -> R.string.backup_too_large
        BackupFailure.TooLargeToSave -> R.string.backup_too_large_to_save
        BackupFailure.CantWriteBookmarks -> R.string.bookmarks_cant_write
        BackupFailure.NoBookmarks -> R.string.bookmarks_none
        BackupFailure.BookmarksTooLarge -> R.string.bookmarks_too_large
        BackupFailure.CantImportBookmarks -> R.string.bookmarks_cant_import
    }

/** A bookmark file's failure is titled by what the person was doing; a backup's by the backup. */
private val BackupFailure.title: Int
    get() = when (this) {
        BackupFailure.CantWriteBookmarks -> R.string.export_bookmarks
        BackupFailure.NoBookmarks, BackupFailure.BookmarksTooLarge, BackupFailure.CantImportBookmarks -> R.string.import_bookmarks
        else -> R.string.backup_failed
    }

/** Work that takes a moment: deriving the key takes about a second. It can't be dismissed. */
@Composable
private fun Working(text: Int) {
    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        modifier = Modifier.testTag("backup-working"),
        text = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                Text(stringResource(text), style = MaterialTheme.typography.bodyLarge)
            }
        },
        confirmButton = {},
    )
}

@Composable
private fun Done(title: Int, body: String, onDismiss: () -> Unit, tag: String = "backup-done", undo: (() -> Unit)? = null) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(tag),
        title = { Text(stringResource(title)) },
        text = { Text(body) },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("backup-ok")) { Text(stringResource(R.string.ok)) } },
        dismissButton = undo?.let { { TextButton(onClick = it, modifier = Modifier.testTag("backup-undo")) { Text(stringResource(R.string.undo)) } } },
    )
}

/**
 * Says what a bookmark file adds to which Profile, and what it leaves out, before anything
 * changes (SPEC, "Bookmark files"). "Import" is there only when something would come in.
 */
@Composable
private fun ImportBookmarksDialog(summary: BookmarkSummary, ui: BackupUi) {
    var inFolder by rememberSaveable(summary) { mutableStateOf(summary.inFolder && summary.newFolder != null) }
    AlertDialog(
        onDismissRequest = ui.dismiss,
        modifier = Modifier.testTag("import-bookmarks-dialog"),
        title = { Text(stringResource(R.string.import_bookmarks)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    pluralStringResource(R.plurals.bookmarks_import_new, summary.bookmarks, summary.bookmarks, summary.profile),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.testTag("bookmarks-summary"),
                )
                val folders = if (inFolder) summary.foldersInIt else summary.folders
                if (folders > 0) Text(stringResource(R.string.bookmarks_import_folders, folders))
                if (summary.already > 0) Text(stringResource(R.string.bookmarks_import_already, summary.profile, summary.already))
                if (summary.notWeb > 0) Text(stringResource(R.string.bookmarks_import_not_web, summary.notWeb), modifier = Modifier.testTag("bookmarks-not-web"))
                if (summary.overLimit > 0) Text(stringResource(R.string.bookmarks_import_over_limit, summary.overLimit))
                // Where new bookmarks go matters only when some come.
                if (summary.bookmarks > 0) Text(stringResource(R.string.bookmarks_import_how), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                // A large file would push the Tabs far down the Tab list, so it goes in a closed Folder at first.
                if (summary.bookmarks > 0 && summary.newFolder != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .leftOutOfAutofill().toggleable(value = inFolder, role = Role.Switch) { inFolder = it }
                            .testTag("bookmarks-in-folder"),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.bookmarks_import_in_folder), style = MaterialTheme.typography.bodyLarge)
                            Text(summary.newFolder, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = inFolder, onCheckedChange = null)
                    }
                }
            }
        },
        confirmButton = {
            if (summary.bookmarks > 0) {
                TextButton(onClick = { ui.importBookmarks(inFolder) }, modifier = Modifier.testTag("confirm-import-bookmarks")) { Text(stringResource(R.string.backup_import)) }
            } else {
                // Nothing to import: the one answer is that the person has read it.
                TextButton(onClick = ui.dismiss, modifier = Modifier.testTag("import-bookmarks-ok")) { Text(stringResource(R.string.ok)) }
            }
        },
        dismissButton = if (summary.bookmarks > 0) ({ TextButton(onClick = ui.dismiss) { Text(stringResource(R.string.cancel)) } }) else null,
    )
}

@Composable
private fun UnlockDialog(wrong: Boolean, ui: BackupUi) {
    var password by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = ui.dismiss,
        modifier = Modifier.testTag("backup-password-dialog"),
        title = { Text(stringResource(R.string.backup_needs_password)) },
        text = {
            PasswordField(
                password,
                { password = it },
                R.string.password,
                "backup-unlock-password",
                ImeAction.Done,
                error = if (wrong) stringResource(R.string.backup_wrong_password) else null,
                errorTag = "backup-wrong-password",
                autofill = ContentType.Password,
            )
        },
        confirmButton = {
            TextButton(onClick = { ui.unlock(password.toCharArray()) }, enabled = password.isNotEmpty(), modifier = Modifier.testTag("confirm-unlock-backup")) {
                Text(stringResource(R.string.backup_open))
            }
        },
        dismissButton = { TextButton(onClick = ui.dismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * Says what the backup holds and asks how to import it: merging, chosen at first, or replacing,
 * which says what it deletes and which settings it changes. The sites the backup allows a
 * permission are named, and come in only when the person ticks them (SPEC, "Backup").
 */
@Composable
private fun ImportDialog(summary: BackupSummary, ui: BackupUi) {
    var mode by remember { mutableStateOf(ImportMode.Merge) }
    var allows by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = ui.dismiss,
        modifier = Modifier.testTag("import-backup-dialog"),
        title = { Text(stringResource(R.string.import_backup)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    pluralStringResource(R.plurals.backup_profiles, summary.profiles.size, summary.profiles.size, andList(summary.profiles)),
                    modifier = Modifier.testTag("backup-summary"),
                )
                Text(
                    andList(
                        listOf(
                            pluralStringResource(R.plurals.backup_bookmarks, summary.bookmarks, summary.bookmarks),
                            pluralStringResource(R.plurals.backup_visits, summary.visits, summary.visits),
                            pluralStringResource(R.plurals.backup_tabs, summary.tabs, summary.tabs),
                        ),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                if (summary.allowedSites.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.Top,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .leftOutOfAutofill().toggleable(value = allows, role = Role.Checkbox) { allows = it }
                            .padding(vertical = 8.dp)
                            .testTag("backup-allows"),
                    ) {
                        Checkbox(checked = allows, onCheckedChange = null)
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(stringResource(R.string.backup_allows), style = MaterialTheme.typography.bodyLarge)
                            Text(
                                pluralStringResource(R.plurals.backup_allows_sites, summary.allowedSites.size, summary.allowedSites.size, andList(summary.allowedSites)),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Column(Modifier.selectableGroup()) {
                    ImportMode.entries.forEach { option ->
                        Row(
                            verticalAlignment = Alignment.Top,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .selectable(selected = mode == option, role = Role.RadioButton) { mode = option }
                                .padding(vertical = 8.dp)
                                .testTag("import-${option.name}"),
                        ) {
                            RadioButton(selected = mode == option, onClick = null)
                            Column(Modifier.padding(start = 12.dp)) {
                                Text(
                                    stringResource(if (option == ImportMode.Merge) R.string.backup_merge else R.string.backup_replace),
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                                Text(
                                    stringResource(if (option == ImportMode.Merge) R.string.backup_merge_explanation else R.string.backup_replace_explanation),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                // What sends links somewhere else from now on, which a shared file could set up.
                val rules = if (mode == ImportMode.Merge) summary.siteRules.filter { it.onMerge } else summary.siteRules
                val wrappers = if (mode == ImportMode.Merge) summary.mergeLinkWrappers else emptyList()
                if (rules.isNotEmpty() || wrappers.isNotEmpty() || summary.popupsOrSound.isNotEmpty()) {
                    ImportAddsLines(rules, wrappers, summary.popupsOrSound, merge = mode == ImportMode.Merge)
                }
                if (mode == ImportMode.Replace) {
                    // Right under the choice, and scrolled to, so even at a large text size the
                    // person sees which protections weaken before the longer warning.
                    val changes = changedSettings(ui.here, summary.settings) + otherChanges(summary)
                    val replacing = remember { BringIntoViewRequester() }
                    LaunchedEffect(Unit) { replacing.bringIntoView() }
                    if (changes.isNotEmpty()) {
                        Column(Modifier.padding(top = 8.dp).bringIntoViewRequester(replacing).testTag("backup-replace-settings")) {
                            Text(stringResource(R.string.backup_replace_settings_title), style = MaterialTheme.typography.bodyMedium)
                            // A line is red when it weakens a protection here (SPEC, "Backup").
                            changes.forEach { change ->
                                Text(
                                    change.text,
                                    color = if (change.weakens) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.testTag(if (change.weakens) "backup-replace-weakens" else "backup-replace-change"),
                                )
                            }
                        }
                    }
                    Text(
                        stringResource(R.string.backup_replace_warning),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .padding(top = 8.dp)
                            .then(if (changes.isEmpty()) Modifier.bringIntoViewRequester(replacing) else Modifier)
                            .testTag("backup-replace-warning"),
                    )
                }
            }
        },
        confirmButton = {
            // Red as the other choices that can't be taken back, when it replaces.
            TextButton(
                onClick = { ui.import(mode, allows) },
                colors = if (mode == ImportMode.Replace) ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error) else ButtonDefaults.textButtonColors(),
                modifier = Modifier.testTag("confirm-import-backup"),
            ) {
                Text(stringResource(if (mode == ImportMode.Replace) R.string.backup_replace else R.string.backup_import))
            }
        },
        dismissButton = { TextButton(onClick = ui.dismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * What else a Replace changes: the Profiles each limited extension works in then, "uBlock Origin:
 * Works in Work", and the Link Wrappers it brings.
 */
@Composable
private fun otherChanges(summary: BackupSummary): List<Change> = buildList {
    summary.extensions.forEach { extension ->
        val works = if (extension.profiles.isEmpty()) stringResource(R.string.extension_works_in_none) else stringResource(R.string.extension_works_in_profiles, andList(extension.profiles))
        // uBlock Origin limited lets ads and trackers through in the Profiles it leaves.
        add(Change(stringResource(R.string.setting_change, extension.name, works), weakens = extension.contentBlocker))
    }
    summary.defaultLinkWrappers?.let { default ->
        add(Change(stringResource(R.string.setting_change, stringResource(R.string.link_wrappers), stringResource(if (default) R.string.link_wrappers_default else R.string.link_wrappers_own))))
    }
}

/**
 * The Site Rules and Link Wrappers an import adds, each rule with the Profile it opens links in:
 * red, and said, when a [merge] adds that Profile, and the sites it lets open pop-ups or play
 * sound by themselves (SPEC, "Backup"). Up to [MAX_ADDS_SHOWN] of each, then how many there are in all.
 */
@Composable
private fun ImportAddsLines(rules: List<AddedSiteRule>, wrappers: List<String>, popupsOrSound: List<String>, merge: Boolean) {
    Column(Modifier.padding(top = 8.dp).testTag("backup-adds")) {
        Text(stringResource(R.string.backup_adds_title), style = MaterialTheme.typography.bodyMedium)
        rules.take(MAX_ADDS_SHOWN).forEach { rule ->
            val added = merge && rule.newProfile
            Text(
                stringResource(if (added) R.string.backup_adds_rule_new_profile else R.string.backup_adds_rule, rule.pattern, rule.profile),
                color = if (added) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag(if (added) "backup-adds-rule-new-profile" else "backup-adds-rule"),
            )
        }
        if (rules.size > MAX_ADDS_SHOWN) Text(stringResource(R.string.backup_adds_rules_in_all, rules.size), style = MaterialTheme.typography.bodyMedium)
        if (wrappers.isNotEmpty()) {
            Text(
                stringResource(R.string.backup_adds_link_wrappers, andList(wrappers.take(MAX_ADDS_SHOWN))),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("backup-adds-link-wrappers"),
            )
        }
        if (wrappers.size > MAX_ADDS_SHOWN) Text(stringResource(R.string.backup_adds_link_wrappers_in_all, wrappers.size), style = MaterialTheme.typography.bodyMedium)
        if (popupsOrSound.isNotEmpty()) {
            Text(
                stringResource(R.string.backup_adds_popups_or_sound, andList(popupsOrSound.take(MAX_ADDS_SHOWN)), popupsOrSound.size),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("backup-adds-popups-or-sound"),
            )
        }
    }
}

private const val MAX_ADDS_SHOWN = 50

/** One line of what a Replace changes, and whether it [weakens] a protection here. */
private class Change(val text: String, val weakens: Boolean = false)

/**
 * Each app setting that [incoming] sets otherwise than [here], with the value it gets: "Safe
 * Browsing: Off". [WeakeningChanges] says which of them weaken a protection.
 */
@Composable
private fun changedSettings(here: Settings, incoming: Settings): List<Change> {
    val on = stringResource(R.string.setting_on)
    val off = stringResource(R.string.setting_off)
    fun Boolean.word() = if (this) on else off
    val weakening = WeakeningChanges.of(here, incoming)
    val lines = mutableListOf<Pair<String, String>>()
    // Each line is kept with the property of the setting it names, so the weakening ones can be told apart.
    fun add(setting: String, line: String) = lines.add(setting to line)
    run {
        if (incoming.safeBrowsing != here.safeBrowsing) add("safeBrowsing", stringResource(R.string.setting_change, stringResource(R.string.safe_browsing), incoming.safeBrowsing.word()))
        if (incoming.httpsOnly != here.httpsOnly) add("httpsOnly", stringResource(R.string.setting_change, stringResource(R.string.https_only), incoming.httpsOnly.word()))
        if (incoming.secureDns != here.secureDns) {
            val label = secureDnsLabel(incoming.secureDns)
            val value = if (incoming.secureDns.strict && incoming.secureDns.provider != DnsProvider.Off) stringResource(R.string.with_note, label, stringResource(R.string.secure_dns_strict)) else label
            add("secureDns", stringResource(R.string.setting_change, stringResource(R.string.secure_dns), value))
        }
        if (incoming.trustDeviceCertificates != here.trustDeviceCertificates) add("trustDeviceCertificates", stringResource(R.string.setting_change, stringResource(R.string.trust_device_certificates), incoming.trustDeviceCertificates.word()))
        if (incoming.globalPrivacyControl != here.globalPrivacyControl) add("globalPrivacyControl", stringResource(R.string.setting_change, stringResource(R.string.global_privacy_control), incoming.globalPrivacyControl.word()))
        if (incoming.hideCookieNotices != here.hideCookieNotices) add("hideCookieNotices", stringResource(R.string.setting_change, stringResource(R.string.hide_cookie_notices), incoming.hideCookieNotices.word()))
        if (incoming.privatePasswordFill != here.privatePasswordFill) add("privatePasswordFill", stringResource(R.string.setting_change, stringResource(R.string.private_password_fill), incoming.privatePasswordFill.word()))
        if (incoming.searchEngine != here.searchEngine) add("searchEngine", stringResource(R.string.setting_change, stringResource(R.string.search_engine), incoming.searchEngine.label))
        // An engine of the person's own may be asked for suggestions as they type.
        if (incoming.customSearches != here.customSearches) {
            add("customSearches", stringResource(R.string.setting_change, stringResource(R.string.custom_search_title), incoming.customSearches.joinToString { it.label }.ifEmpty { off }))
        }
        if (incoming.checkForUpdates != here.checkForUpdates) add("checkForUpdates", stringResource(R.string.setting_change, stringResource(R.string.check_for_new_versions), incoming.checkForUpdates.word()))
        if (incoming.installUpdates != here.installUpdates) add("installUpdates", stringResource(R.string.setting_change, stringResource(R.string.install_updates), incoming.installUpdates.word()))
        if (incoming.suggestions != here.suggestions) add("suggestions", stringResource(R.string.setting_change, stringResource(R.string.search_suggestions), incoming.suggestions.word()))
        if (incoming.theme != here.theme) {
            val theme = when (incoming.theme) {
                ThemeChoice.System -> R.string.theme_system
                ThemeChoice.Light -> R.string.theme_light
                ThemeChoice.Dark -> R.string.theme_dark
            }
            add("theme", stringResource(R.string.setting_change, stringResource(R.string.theme), stringResource(theme)))
        }
        if (incoming.textFollowsDevice != here.textFollowsDevice) add("textFollowsDevice", stringResource(R.string.setting_change, stringResource(R.string.text_follows_device), incoming.textFollowsDevice.word()))
        if (incoming.textZoom != here.textZoom) add("textZoom", stringResource(R.string.setting_change, stringResource(R.string.text_size), stringResource(R.string.percent, incoming.textZoom)))
        if (incoming.darkenPages != here.darkenPages) add("darkenPages", stringResource(R.string.setting_change, stringResource(R.string.darken_pages), incoming.darkenPages.word()))
        if (incoming.pullToRefresh != here.pullToRefresh) add("pullToRefresh", stringResource(R.string.setting_change, stringResource(R.string.pull_to_refresh), incoming.pullToRefresh.word()))
        if (incoming.desktopEverywhere != here.desktopEverywhere) add("desktopEverywhere", stringResource(R.string.setting_change, stringResource(R.string.desktop_everywhere), incoming.desktopEverywhere.word()))
        if (incoming.autoplay != here.autoplay) add("autoplay", stringResource(R.string.setting_change, stringResource(R.string.autoplay), autoplayLabel(incoming.autoplay)))
        if (incoming.blockedPermissions != here.blockedPermissions) {
            add("blockedPermissions", stringResource(R.string.setting_change, stringResource(R.string.site_permissions), sitePermissionsSummary(incoming.blockedPermissions)))
        }
        if (incoming.compactTabs != here.compactTabs) add("compactTabs", stringResource(R.string.setting_change, stringResource(R.string.compact_tabs), incoming.compactTabs.word()))
        // Each language always translated downloads its models when its first page loads.
        if (incoming.alwaysTranslate != here.alwaysTranslate) {
            add("alwaysTranslate", stringResource(R.string.setting_change, stringResource(R.string.translations_always), incoming.alwaysTranslate.map(::languageName).sorted().joinToString().ifEmpty { off }))
        }
        if (incoming.websiteLanguages != here.websiteLanguages) {
            add("websiteLanguages", stringResource(R.string.setting_change, stringResource(R.string.website_languages), websiteLanguagesLabel(incoming.websiteLanguages)))
        }
        if (incoming.reader != here.reader) {
            val reader = incoming.reader
            val font = stringResource(if (reader.font == app.jrny.browser.settings.ReaderFont.Sans) R.string.reader_font_sans else R.string.reader_font_serif)
            val background = stringResource(
                when (reader.background) {
                    app.jrny.browser.settings.ReaderBackground.App -> R.string.reader_background_app
                    app.jrny.browser.settings.ReaderBackground.Light -> R.string.theme_light
                    app.jrny.browser.settings.ReaderBackground.Sepia -> R.string.reader_background_sepia
                    app.jrny.browser.settings.ReaderBackground.Dark -> R.string.theme_dark
                },
            )
            add("reader", stringResource(R.string.setting_change, stringResource(R.string.reader_options), listOf(font, stringResource(R.string.percent, reader.size), background).joinToString()))
        }
        if (incoming.addressBarTop != here.addressBarTop) add("addressBarTop", stringResource(R.string.setting_change, stringResource(R.string.address_bar_top), incoming.addressBarTop.word()))
        if (incoming.homepage != here.homepage) add("homepage", stringResource(R.string.setting_change, stringResource(R.string.homepage), incoming.homepage ?: off))
        if (incoming.tabGrid != here.tabGrid) add("tabGrid", stringResource(R.string.setting_change, stringResource(R.string.tab_grid), incoming.tabGrid.word()))
    }
    return lines.map { (setting, line) -> Change(line, weakens = setting in weakening) }
}
