package app.jrny.browser.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.tab.Zoom
import app.jrny.browser.site.Autoplay
import app.jrny.browser.site.SiteOrigin
import app.jrny.browser.site.SiteSetting
import app.jrny.browser.site.SiteSettingsEntry

/** The Active Profile's Site settings and how to change them. */
class SiteSettingsUi(
    /** Its sites with a setting, in alphabetical order. */
    val sites: List<SiteSettingsEntry> = emptyList(),
    val set: (SiteOrigin, SiteSetting, Boolean) -> Unit = { _, _, _ -> },
    val reset: (SiteOrigin, SiteSetting) -> Unit = { _, _ -> },
    val resetAll: () -> Unit = {},
    /** Forgets a site's zoom (SPEC, "Zoom"). */
    val resetZoom: (SiteOrigin) -> Unit = {},
    /** Keeps the person's answer to a site's ask in the Profile of the Tab it came from. */
    val rememberPermission: (SiteOrigin, Set<SiteSetting>, Boolean) -> Unit = { _, _, _ -> },
    /** Settings → Autoplay, which a site without its own Autoplay choice follows. */
    val autoplay: Autoplay = Autoplay.BlockAudible,
    /** Settings → "Hide cookie notices", which a site without its own choice follows. */
    val hideCookieNotices: Boolean = true,
    /** Settings → "Darken pages without a dark theme", which a site without its own choice follows. */
    val darkenPages: Boolean = false,
    /** Asks the engine for the sites that keep cookies or site data in the Profile; null when it can't say. */
    val sitesWithData: ((List<String>?) -> Unit) -> Unit = { it(null) },
    /** Clears one of them in the Profile only; the answer says whether the engine did. */
    val clearSiteData: (String, (Boolean) -> Unit) -> Unit = { _, then -> then(false) },
)

/**
 * The Active Profile's Site settings, in the page's place (SPEC, "Site permissions and Site
 * settings"): each site under its name, with each permission it was given or refused and its
 * Desktop site choice. Tapping one offers to allow it, block it, or reset it so the site asks
 * again. "Reset all" resets every site of the Profile, after a confirmation. Below them, the
 * sites that keep cookies or site data in the Profile, each of which Clear empties after a
 * confirmation, without opening it.
 */
@Composable
fun SiteSettingsPanel(
    ui: SiteSettingsUi,
    profileName: String,
    onBack: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    /** The site to show first, with every setting, as when it is opened from the page's connection sheet. */
    at: SiteOrigin? = null,
) {
    var confirmReset by remember { mutableStateOf(false) }
    // Read again after each clear.
    var withData by remember { mutableStateOf<List<String>>(emptyList()) }
    var reads by remember { mutableIntStateOf(0) }
    LaunchedEffect(reads) { ui.sitesWithData { withData = it.orEmpty() } }
    var clearing by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    PanelFrame(
        tag = "panel-SiteSettings",
        title = stringResource(R.string.site_settings),
        subtitle = profileName,
        onClose = onClose,
        onBack = onBack,
        modifier = modifier,
        action = {
            if (ui.sites.isNotEmpty()) {
                TextButton(onClick = { confirmReset = true }, modifier = Modifier.testTag("reset-all-sites")) { Text(stringResource(R.string.reset_all)) }
            }
        },
    ) {
        LazyColumn(contentPadding = contentPadding) {
            if (ui.sites.isEmpty() && at == null) {
                item(key = "empty") {
                    Text(
                        stringResource(R.string.site_settings_empty, profileName),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = PANEL_TEXT_INSET, vertical = 12.dp).testTag("site-settings-empty"),
                    )
                }
            }
            // The site the person came from, first and with every setting, set or not, so a
            // site with none yet can get one (SPEC, "Connection security").
            if (at != null) {
                item(key = "at:${at.text}") {
                    SiteHeading(at)
                    SiteSettingsForSite(at, ui)
                }
            }
            items(ui.sites.filter { it.origin != at }, key = { it.origin.text }) { site ->
                SiteHeading(site.origin)
                SiteSetting.entries.forEach { setting ->
                    site.settings[setting]?.let { enabled ->
                        SettingRow(
                            site.origin,
                            setting,
                            enabled,
                            onSet = { ui.set(site.origin, setting, it) },
                            onReset = { ui.reset(site.origin, setting) },
                        )
                    }
                }
                site.zoom?.let { ZoomRow(site.origin, it) { ui.resetZoom(site.origin) } }
            }
            siteDataItems(withData) { clearing = it }
        }
    }
    clearing?.let { site ->
        ClearSiteDataDialog(
            site,
            onConfirm = {
                clearing = null
                ui.clearSiteData(site) { cleared ->
                    if (cleared) android.widget.Toast.makeText(context, R.string.site_data_cleared, android.widget.Toast.LENGTH_SHORT).show()
                    reads++
                }
            },
            onDismiss = { clearing = null },
        )
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            modifier = Modifier.testTag("reset-all-sites-dialog"),
            title = { Text(stringResource(R.string.reset_all_sites_title, profileName)) },
            text = { Text(stringResource(R.string.reset_all_sites_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        ui.resetAll()
                        confirmReset = false
                    },
                    modifier = Modifier.testTag("confirm-reset-all-sites"),
                ) { Text(stringResource(R.string.reset_all)) }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/**
 * Every setting [origin] can have in the Active Profile, set or not, for a sheet about the shown
 * site: a permission it has no answer for says "Ask", sound autoplay follows Settings → Autoplay,
 * pop-ups are blocked, JavaScript allowed and Desktop site off until set. Each row changes or resets it as in [SiteSettingsPanel].
 */
@Composable
fun SiteSettingsForSite(origin: SiteOrigin, ui: SiteSettingsUi) {
    val settings = ui.sites.firstOrNull { it.origin == origin }?.settings.orEmpty()
    Column(Modifier.testTag("site-settings-${origin.host}")) {
        SiteSetting.entries.forEach { setting ->
            SettingRow(origin, setting, settings[setting], onSet = { ui.set(origin, setting, it) }, onReset = { ui.reset(origin, setting) }, autoplay = ui.autoplay, hideCookieNotices = ui.hideCookieNotices, darkenPages = ui.darkenPages)
        }
        ZoomRow(origin, ui.sites.firstOrNull { it.origin == origin }?.zoom ?: Zoom.DEFAULT) { ui.resetZoom(origin) }
    }
}

/** The Active Profile's Site settings, for the connection sheet of the shown site. Null where there are none, as in a Custom Tab. */
val LocalSiteSettings = androidx.compose.runtime.compositionLocalOf<SiteSettingsUi?> { null }

/**
 * The permissions [origin] was given or refused in the Active Profile, under a heading, each a
 * row that changes or resets it as in [SiteSettingsPanel], for the connection sheet (SPEC,
 * "Connection security"). Nothing for a site without one.
 */
@Composable
fun SitePermissionsOf(origin: SiteOrigin, ui: SiteSettingsUi) {
    val settings = ui.sites.firstOrNull { it.origin == origin }?.settings.orEmpty()
    val answered = SiteSetting.entries.filter { it.isPermission && settings[it] != null }
    if (answered.isEmpty()) return
    Text(
        stringResource(R.string.site_security_permissions),
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 16.dp).semantics { heading() },
    )
    // The rows reach the sheet's edges, so their text lines up with the text above.
    Column(
        Modifier
            .padding(top = 8.dp)
            .layout { measurable, constraints ->
                val inset = PANEL_TEXT_INSET.roundToPx()
                val wide = constraints.copy(minWidth = constraints.minWidth + 2 * inset, maxWidth = constraints.maxWidth + 2 * inset)
                val placeable = measurable.measure(wide)
                layout(constraints.maxWidth, placeable.height) { placeable.place(-inset, 0) }
            }
            .testTag("site-security-permissions"),
    ) {
        answered.forEach { setting ->
            SettingRow(origin, setting, settings[setting], onSet = { ui.set(origin, setting, it) }, onReset = { ui.reset(origin, setting) })
        }
    }
}

/** A site's name over its settings. */
@Composable
private fun SiteHeading(origin: SiteOrigin) {
    Text(
        siteLabel(origin),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .padding(start = PANEL_TEXT_INSET, end = PANEL_TEXT_INSET, top = 24.dp, bottom = 8.dp)
            .semantics { heading() },
    )
}

/** The site's host, with its scheme only when it isn't the usual https, so an http site stands out. */
private fun siteLabel(origin: SiteOrigin): String =
    if (origin.text.startsWith("https://")) origin.text.removePrefix("https://") else origin.text

/**
 * One setting of one site: what it is, and at the row's end what it is set to, or for an unset
 * one ([enabled] null) what the site gets. A tap opens the choices: allow or block (on or off for
 * Desktop site), and reset.
 */
@Composable
private fun SettingRow(
    origin: SiteOrigin,
    setting: SiteSetting,
    enabled: Boolean?,
    onSet: (Boolean) -> Unit,
    onReset: () -> Unit,
    autoplay: Autoplay = Autoplay.BlockAudible,
    hideCookieNotices: Boolean = true,
    darkenPages: Boolean = false,
) {
    var open by remember { mutableStateOf(false) }
    val name = stringResource(settingName(setting))
    val onOff = setting == SiteSetting.DesktopSite || setting == SiteSetting.Translate || setting == SiteSetting.CookieNotices || setting == SiteSetting.DarkPages
    val shown = when (enabled) {
        true -> if (onOff) R.string.site_setting_on else R.string.site_setting_allowed
        false -> if (onOff) R.string.site_setting_off else R.string.site_setting_blocked
        null -> when {
            setting.isPermission -> R.string.site_setting_ask
            setting == SiteSetting.Translate -> R.string.site_setting_on
            // A site without its own choice follows Settings → "Hide cookie notices".
            setting == SiteSetting.CookieNotices -> if (hideCookieNotices) R.string.site_setting_on else R.string.site_setting_off
            setting == SiteSetting.DarkPages -> if (darkenPages) R.string.site_setting_on else R.string.site_setting_off
            onOff -> R.string.site_setting_off
            setting.allowedUntilSet -> R.string.site_setting_allowed
            // A site without its own choice plays sound as Settings → Autoplay says.
            setting == SiteSetting.Autoplay && autoplay == Autoplay.AllowAll -> R.string.site_setting_allowed
            setting == SiteSetting.Autoplay && autoplay == Autoplay.BlockOnCellular -> R.string.site_setting_blocked_on_cellular
            else -> R.string.site_setting_blocked
        }
    }
    val change = stringResource(R.string.change_site_setting, name, origin.host)
    Box {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClickLabel = change, role = Role.DropdownList) { open = true }
                .padding(horizontal = PANEL_TEXT_INSET)
                .testTag("site-setting-${origin.host}-${setting.key}"),
        ) {
            Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(stringResource(shown), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(if (onOff) R.string.site_setting_on else R.string.allow)) },
                onClick = {
                    open = false
                    onSet(true)
                },
                modifier = Modifier.testTag("site-setting-allow"),
            )
            DropdownMenuItem(
                text = { Text(stringResource(if (onOff) R.string.site_setting_off else R.string.block)) },
                onClick = {
                    open = false
                    onSet(false)
                },
                modifier = Modifier.testTag("site-setting-block"),
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.reset)) },
                onClick = {
                    open = false
                    onReset()
                },
                modifier = Modifier.testTag("site-setting-reset"),
            )
        }
    }
}

/**
 * A site's zoom, as its percentage (SPEC, "Zoom"). The page menu changes it; a tap here offers
 * only to reset it to 100%.
 */
@Composable
private fun ZoomRow(origin: SiteOrigin, percent: Int, onReset: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val name = stringResource(R.string.site_setting_zoom)
    Box {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable(enabled = percent != Zoom.DEFAULT, onClickLabel = stringResource(R.string.change_site_setting, name, origin.host), role = Role.DropdownList) { open = true }
                .padding(horizontal = PANEL_TEXT_INSET)
                .testTag("site-setting-${origin.host}-zoom"),
        ) {
            Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(stringResource(R.string.zoom_percent, percent), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.reset)) },
                onClick = {
                    open = false
                    onReset()
                },
                modifier = Modifier.testTag("site-setting-reset"),
            )
        }
    }
}

internal fun settingName(setting: SiteSetting): Int = when (setting) {
    SiteSetting.Camera -> R.string.site_setting_camera
    SiteSetting.Microphone -> R.string.site_setting_microphone
    SiteSetting.Location -> R.string.site_setting_location
    SiteSetting.Notifications -> R.string.site_setting_notifications
    SiteSetting.ProtectedContent -> R.string.site_setting_protected_content
    SiteSetting.PersistentStorage -> R.string.site_setting_persistent_storage
    SiteSetting.DesktopSite -> R.string.site_setting_desktop
    SiteSetting.Autoplay -> R.string.site_setting_autoplay
    SiteSetting.Popups -> R.string.site_setting_popups
    SiteSetting.JavaScript -> R.string.site_setting_javascript
    SiteSetting.Translate -> R.string.site_setting_translate
    SiteSetting.CookieNotices -> R.string.hide_cookie_notices
    SiteSetting.DarkPages -> R.string.darken_pages
}
