package app.jrny.browser.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.jrny.browser.R
import app.jrny.browser.profile.Profile
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.rules.LinkWrapper
import app.jrny.browser.rules.LinkWrapperList
import app.jrny.browser.rules.LinkWrappers
import app.jrny.browser.rules.SitePattern
import app.jrny.browser.rules.SiteRule
import app.jrny.browser.rules.ruleFor

/** The Site Rules and how to change them, with the Link Wrappers they see through. */
class SiteRulesUi(
    /** Every rule, oldest first. */
    val rules: List<SiteRule> = emptyList(),
    /** Adds a rule, or changes [existing]: links the pattern covers open in that Profile. */
    val save: (existing: SiteRule?, pattern: SitePattern, profile: Profile) -> Unit = { _, _, _ -> },
    val delete: (SiteRule) -> Unit = {},
    /** The Link Wrappers in use: the default list, or the person's own. */
    val wrappers: LinkWrapperList = LinkWrapperList.DEFAULT,
    /** Adds a Link Wrapper, or puts it in [existing]'s place. */
    val saveWrapper: (existing: LinkWrapper?, wrapper: LinkWrapper) -> Unit = { _, _ -> },
    val deleteWrapper: (LinkWrapper) -> Unit = {},
    /** Takes the default list back, in place of the person's own. */
    val useDefaultWrappers: () -> Unit = {},
    /** The Profiles whose lock is closed: their rules stay out of sight until the unlock (SPEC, "Locks"). */
    val locked: Set<ProfileId> = emptySet(),
    /** Asks the person to unlock those Profiles, then runs the action. */
    val unlock: (then: () -> Unit) -> Unit = { it() },
    /** Undo for [delete]: puts the rule back. */
    val restore: (SiteRule) -> Unit = {},
)

/**
 * The Site Rules, in the page's place: which Profile takes the links from other apps for which
 * site. A tap on a rule changes it. "Check a link" answers where a given link would open, with
 * the rules as they stand. Below the rules, the Link Wrappers they see through, which can be
 * changed too, and the default list taken back.
 *
 * Each rule shows the avatar of the Profile it opens in: the avatar's circle starts on the
 * panel's text line, and the pattern follows 8dp after its 48dp slot. [pageUrl] is the address of
 * the page in the shown Tab, whose site a new rule can take over with one tap.
 */
@Composable
fun SiteRulesPanel(
    ui: SiteRulesUi,
    profiles: ProfilesUi,
    pageUrl: String?,
    onBack: () -> Unit,
    /** Opens the Link Wrappers, which the rules see through. */
    onLinkWrappers: () -> Unit = {},
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    // Some(null) adds a rule, Some(rule) changes one.
    var editing by remember { mutableStateOf<RuleEdit?>(null) }
    var checked by rememberSaveable { mutableStateOf("") }
    // The rule just deleted, while its "Undo" shows. A rebuilt window offers it again.
    var deleted by rememberSaveable(stateSaver = DeletedRuleSaver) { mutableStateOf<SiteRule?>(null) }
    // When its "Undo" ends, on Android's clock since boot, so a rebuilt window shows it only for the time left.
    var deletedUntil by rememberSaveable { androidx.compose.runtime.mutableLongStateOf(0L) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val byId = profiles.all.associateBy { it.id }
    // A rule whose Profile was just deleted goes with it; until the list catches up, it isn't shown.
    val all = ui.rules.filter { it.profileId in byId }
    // Nothing of a locked Profile shows, its sites included, until the unlock.
    val rules = all.filter { it.profileId !in ui.locked }
    val hidden = all.size - rules.size

    PanelFrame(
        tag = "panel-SiteRules",
        title = stringResource(R.string.site_rules),
        subtitle = stringResource(R.string.site_rules_subtitle),
        onClose = onClose,
        onBack = onBack,
        modifier = modifier,
        action = {
            if (all.isNotEmpty()) {
                TextButton(onClick = { editing = RuleEdit(null) }, modifier = Modifier.testTag("add-site-rule")) {
                    Text(stringResource(R.string.add_rule))
                }
            }
        },
    ) {
        LazyColumn(contentPadding = contentPadding, modifier = Modifier.testTag("site-rules-list")) {
            if (profiles.all.size < 2) {
                item("one-profile") {
                    Text(
                        stringResource(R.string.site_rules_one_profile),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = PANEL_TEXT_INSET, vertical = 8.dp).testTag("site-rules-one-profile"),
                    )
                }
            }
            if (all.isEmpty()) {
                item("empty") { NoRules(onAdd = { editing = RuleEdit(null) }) }
            } else {
                item("check") { CheckLink(checked, { checked = it }, all, ui.locked, ui.wrappers.wrappers, byId, profiles.active) }
                items(rules, key = { it.id }) { rule ->
                    RuleRow(
                        rule, byId.getValue(rule.profileId), onEdit = { editing = RuleEdit(rule) },
                        onDelete = {
                            ui.delete(rule)
                            deleted = rule
                            deletedUntil = android.os.SystemClock.elapsedRealtime() + undoTime(context)
                        },
                    )
                }
                if (hidden > 0) item("locked-rules") { LockedRules(hidden, onUnlock = { ui.unlock {} }) }
                // Only with a rule: without one, Link Wrappers change nothing.
                item("link-wrappers") { LinkWrappersRow(ui.wrappers.isDefault, onLinkWrappers) }
            }
        }
    }

    deleted?.takeIf { it.profileId in byId && it.profileId !in ui.locked }?.let { rule ->
        DeletedRuleUndo(rule, deletedUntil, onUndo = {
            ui.restore(rule)
            deleted = null
        }, onEnd = { deleted = null })
    }

    editing?.let { edit ->
        SiteRuleEditorDialog(
            rule = edit.rule,
            rules = all,
            profiles = profiles.all,
            preselected = profiles.active,
            // On a Link Wrapper's page, the site of the address it carries, as a Move offers.
            pageSite = SitePattern.forSiteOf(pageUrl?.let { ui.wrappers.wrappers.unwrap(it) ?: it }),
            locked = ui.locked,
            onSave = { pattern, profile ->
                // Replacing a locked Profile's rule would send its site elsewhere: the unlock comes first.
                val replaces = all.any { it.pattern == pattern && it.id != edit.rule?.id && it.profileId in ui.locked }
                val save = {
                    ui.save(edit.rule, pattern, profile)
                    editing = null
                }
                if (replaces) ui.unlock(save) else save()
            },
            onDismiss = { editing = null },
        )
    }
}

private class RuleEdit(val rule: SiteRule?)

/** A deleted rule kept across a rebuilt window by its id, pattern and Profile. */
private val DeletedRuleSaver = androidx.compose.runtime.saveable.Saver<SiteRule?, List<String>>(
    save = { rule -> rule?.let { listOf(it.id.toString(), it.pattern.text, it.profileId.value) } ?: emptyList() },
    restore = { saved -> saved.takeIf { it.size == 3 }?.let { (id, pattern, profile) -> SitePattern.parse(pattern)?.let { SiteRule(id.toLong(), it, ProfileId(profile)) } } },
)

/** As long as a closed Tab's "Undo" lasts, longer when the person asked Android for more time to act. */
private fun undoTime(context: android.content.Context): Long =
    context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
        .getRecommendedTimeoutMillis(app.jrny.browser.BrowserState.UNDO_MS, android.view.accessibility.AccessibilityManager.FLAG_CONTENT_TEXT or android.view.accessibility.AccessibilityManager.FLAG_CONTENT_CONTROLS)
        .toLong()

/** "Deleted the rule for <site>" with "Undo", over the foot of the list, until [until] on Android's clock since boot. */
@Composable
private fun DeletedRuleUndo(rule: SiteRule, until: Long, onUndo: () -> Unit, onEnd: () -> Unit) {
    LaunchedEffect(rule, until) {
        kotlinx.coroutines.delay((until - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0))
        onEnd()
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        PagePrompt(
            text = stringResource(R.string.rule_deleted, rule.pattern.text),
            action = stringResource(R.string.undo),
            onAction = onUndo,
            onDismiss = onEnd,
            tag = "rule-deleted",
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = floatingBottomSpace(16.dp)),
        )
    }
}

/** The way to the Link Wrappers: what they do, and whether the list is the default one. */
@Composable
private fun LinkWrappersRow(isDefault: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 16.dp)
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = PANEL_TEXT_INSET, vertical = 8.dp)
            .testTag("site-rules-link-wrappers"),
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(stringResource(R.string.link_wrappers), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(R.string.link_wrappers_row_explanation),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            stringResource(if (isDefault) R.string.link_wrappers_default else R.string.link_wrappers_own),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp),
        )
    }
}

/** In place of the rules of locked Profiles: how many there are, and Unlock. */
@Composable
private fun LockedRules(count: Int, onUnlock: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .padding(start = PANEL_TEXT_INSET, end = PANEL_ICON_INSET)
            .testTag("site-rules-locked"),
    ) {
        Text(
            pluralStringResource(R.plurals.site_rules_locked, count, count),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).padding(vertical = 8.dp).padding(end = 8.dp),
        )
        TextButton(onClick = onUnlock, modifier = Modifier.heightIn(min = 48.dp).testTag("site-rules-unlock")) {
            Text(stringResource(R.string.unlock))
        }
    }
}

/** What the panel says before there is a rule: what one does, and the way to the first. */
@Composable
private fun NoRules(onAdd: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = PANEL_TEXT_INSET, vertical = 48.dp),
    ) {
        Text(stringResource(R.string.site_rules_empty_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        Text(
            stringResource(R.string.site_rules_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 420.dp),
        )
        FilledTonalButton(onClick = onAdd, modifier = Modifier.padding(top = 8.dp).testTag("add-first-site-rule")) {
            Text(stringResource(R.string.add_rule))
        }
    }
}

/**
 * Answers where a link would open: the Profile of the rule that covers it, or the Active Profile.
 * What is typed without `https://` in front is read as if it had it. For a wrapped link, the answer
 * first names the address it passes on to.
 */
@Composable
private fun CheckLink(
    text: String,
    onChange: (String) -> Unit,
    rules: List<SiteRule>,
    locked: Set<ProfileId>,
    wrappers: LinkWrappers,
    profiles: Map<ProfileId, Profile>,
    active: Profile,
) {
    val url = SitePattern.linkFrom(text)
    val rule = url?.let { rules.ruleFor(it, wrappers) }
    val carried = url?.let(wrappers::unwrap)
    val where = when {
        text.isBlank() -> null
        url == null -> stringResource(R.string.check_link_not_web)
        // The link would wait behind that Profile's lock, which names it, but its rule stays hidden.
        rule != null && rule.profileId in locked -> stringResource(R.string.check_link_rule_locked, profiles.getValue(rule.profileId).name)
        rule != null -> stringResource(R.string.check_link_rule, profiles.getValue(rule.profileId).name, rule.pattern.text)
        else -> stringResource(R.string.check_link_no_rule, active.name)
    }
    val answer = if (where != null && carried != null) stringResource(R.string.check_link_unwrapped, carried, where) else where
    OutlinedTextField(
        value = text,
        onValueChange = onChange,
        label = { Text(stringResource(R.string.check_link)) },
        placeholder = { Text(stringResource(R.string.check_link_placeholder), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingText = answer?.let { { Text(it, modifier = Modifier.testTag("check-link-answer")) } },
        trailingIcon = if (text.isEmpty()) {
            null
        } else {
            { IconButton(onClick = { onChange("") }) { Icon(Icons.Filled.Close, stringResource(R.string.clear)) } }
        },
        singleLine = true,
        keyboardOptions = WEB_ADDRESS_KEYBOARD,
        modifier = Modifier.fillMaxWidth().padding(horizontal = PANEL_TEXT_INSET).padding(top = 8.dp, bottom = 8.dp).leftOutOfAutofill().testTag("check-link"),
    )
}

/** A rule: the Profile it opens in, its pattern, and the button that deletes it. A tap changes it. */
@Composable
private fun RuleRow(rule: SiteRule, profile: Profile, onEdit: () -> Unit, onDelete: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onEdit)
            .padding(start = RULE_AVATAR_INSET)
            .testTag("site-rule"),
    ) {
        ProfileAvatar(profile)
        Column(Modifier.weight(1f).padding(start = 8.dp, top = 8.dp, bottom = 8.dp)) {
            Text(rule.pattern.text, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Text(
                stringResource(R.string.rule_opens_in, profile.name),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onDelete, modifier = Modifier.padding(end = PANEL_ICON_INSET)) {
            Icon(Icons.Filled.Delete, stringResource(R.string.delete_rule_for, rule.pattern.text))
        }
    }
}

/**
 * Adds a Site Rule ([rule] null) or changes one: the site, and the Profile its links open in.
 * Under the field, the dialog says in words what the pattern typed so far covers, or that it
 * replaces another rule. [pageSite], the site of the page in the shown Tab, fills the field with
 * one tap.
 */
@Composable
fun SiteRuleEditorDialog(
    rule: SiteRule?,
    rules: List<SiteRule>,
    profiles: List<Profile>,
    preselected: Profile,
    pageSite: SitePattern?,
    onSave: (SitePattern, Profile) -> Unit,
    onDismiss: () -> Unit,
    /** The Profiles whose lock is closed: their rules' sites aren't named here. */
    locked: Set<ProfileId> = emptySet(),
) {
    var text by remember { mutableStateOf(rule?.pattern?.text.orEmpty()) }
    var target by remember { mutableStateOf(profiles.firstOrNull { it.id == rule?.profileId } ?: preselected) }
    val pattern = SitePattern.parse(text)
    val replaced = rules.firstOrNull { it.pattern == pattern && it.id != rule?.id }
    val replacedProfile = profiles.firstOrNull { it.id == replaced?.profileId }
    // A new rule starts with its site: the field has the focus, and the keyboard is up.
    val siteField = remember { FocusRequester() }
    if (rule == null) LaunchedEffect(Unit) { siteField.requestFocus() }

    AlertDialog(
        onDismissRequest = onDismiss,
        // As the Profile editor: laid out in the whole window, clear of the system bars and the
        // keyboard, with the choices scrolling in what is left.
        properties = DialogProperties(decorFitsSystemWindows = false),
        modifier = Modifier.safeDrawingPadding().padding(vertical = 8.dp).testTag("site-rule-editor"),
        title = {
            DialogHidesStatusBar()
            Text(stringResource(if (rule == null) R.string.new_site_rule else R.string.edit_site_rule))
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = text,
                    // Kept whole, however long: cut short, a pasted address would make a rule for
                    // more than it names. What is too long is refused below.
                    onValueChange = { text = it },
                    label = { Text(stringResource(R.string.rule_site)) },
                    placeholder = { Text(stringResource(R.string.rule_site_placeholder)) },
                    isError = text.isNotBlank() && pattern == null,
                    supportingText = {
                        Text(
                            when {
                                text.isBlank() -> stringResource(R.string.rule_site_help)
                                pattern == null && text.trim().length > SitePattern.MAX_LENGTH ->
                                    pluralStringResource(R.plurals.rule_too_long, SitePattern.MAX_LENGTH, SitePattern.MAX_LENGTH)
                                pattern == null -> stringResource(R.string.rule_not_a_site)
                                replaced != null && replacedProfile != null && replacedProfile.id in locked ->
                                    stringResource(R.string.rule_replaces_locked, replacedProfile.name)
                                replaced != null && replacedProfile != null ->
                                    stringResource(R.string.rule_replaces, pattern.text, replacedProfile.name)
                                '*' in pattern.text -> stringResource(R.string.rule_covers_star, pattern.text)
                                pattern.path.isNotEmpty() -> stringResource(R.string.rule_covers_path, pattern.text)
                                else -> stringResource(R.string.rule_covers_site, pattern.text)
                            },
                            modifier = Modifier.testTag("rule-site-explanation"),
                        )
                    },
                    singleLine = true,
                    keyboardOptions = WEB_ADDRESS_KEYBOARD,
                    modifier = Modifier.fillMaxWidth().focusRequester(siteField).leftOutOfAutofill().testTag("rule-site-field"),
                )
                // Not for a site that has its rule already: that rule is in the list, to be changed there.
                if (pageSite != null && pageSite != pattern && rules.none { it.pattern == pageSite && it.profileId !in locked }) {
                    AssistChip(
                        onClick = { text = pageSite.text },
                        label = { Text(stringResource(R.string.rule_use_page_site, pageSite.text), maxLines = 1, overflow = TextOverflow.MiddleEllipsis) },
                        modifier = Modifier.testTag("rule-use-page-site"),
                    )
                }
                Text(
                    stringResource(R.string.rule_open_in),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
                )
                // Rows reach 8dp past the field on both sides, so each avatar's 32dp circle starts
                // on the field's edge and each radio button ends on it, as in the Profile picker.
                Column(Modifier.bleed(AVATAR_INSET).selectableGroup()) {
                    profiles.forEach { profile ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .selectable(selected = profile.id == target.id, role = Role.RadioButton) { target = profile }
                                .testTag("rule-profile-${profile.id.value}"),
                        ) {
                            ProfileAvatar(profile)
                            Text(
                                profile.name,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(start = 4.dp, end = 8.dp),
                            )
                            RadioButton(selected = profile.id == target.id, onClick = null, modifier = Modifier.padding(end = AVATAR_INSET))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(pattern!!, target) }, enabled = pattern != null, modifier = Modifier.testTag("save-site-rule")) {
                Text(stringResource(if (rule == null) R.string.add_rule else R.string.save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** A keyboard for typing an address: no capitals, no corrections. */
internal val WEB_ADDRESS_KEYBOARD = KeyboardOptions(
    capitalization = KeyboardCapitalization.None,
    autoCorrectEnabled = false,
    keyboardType = KeyboardType.Uri,
    imeAction = ImeAction.Done,
)

/** A rule's avatar slot starts here, so its 32dp circle starts on the panel's text line. */
private val RULE_AVATAR_INSET = PANEL_TEXT_INSET - 8.dp
