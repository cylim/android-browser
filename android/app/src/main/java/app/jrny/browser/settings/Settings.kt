package app.jrny.browser.settings

import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A search engine the person can choose (SPEC, "Browsing features"). In both templates `%s` is
 * the encoded query. [suggestTemplate] answers in the OpenSearch suggestions format.
 */
enum class SearchEngine(val label: String, val searchTemplate: String, val suggestTemplate: String) {
    Google(
        "Google",
        "https://www.google.com/search?q=%s",
        "https://suggestqueries.google.com/complete/search?client=firefox&q=%s",
    ),
    Bing("Bing", "https://www.bing.com/search?q=%s", "https://api.bing.com/osjson.aspx?query=%s"),
    DuckDuckGo("DuckDuckGo", "https://duckduckgo.com/?q=%s", "https://duckduckgo.com/ac/?q=%s&type=list"),
    Brave("Brave Search", "https://search.brave.com/search?q=%s", "https://search.brave.com/api/suggest?q=%s"),
}

/**
 * Who answers the engine's DNS questions over https (SPEC, "Secure DNS"). [Off] leaves them to
 * the network's own resolver; [Custom] uses the address the person typed.
 */
enum class DnsProvider(val label: String, val address: String) {
    Off("", ""),
    Cloudflare("Cloudflare", "https://mozilla.cloudflare-dns.com/dns-query"),
    Quad9("Quad9", "https://dns.quad9.net/dns-query"),
    NextDns("NextDNS", "https://firefox.dns.nextdns.io/"),
    Custom("", ""),
}

/**
 * Secure DNS: the [provider], the [customAddress] typed for [DnsProvider.Custom], and whether
 * pages load only through it ([strict]), or fall back to the network's resolver when it fails.
 */
data class SecureDns(val provider: DnsProvider = DnsProvider.Off, val customAddress: String = "", val strict: Boolean = false) {
    /** The resolver's address, or null while Secure DNS is off or the custom address isn't usable. */
    val address: String?
        get() = when (provider) {
            DnsProvider.Off -> null
            DnsProvider.Custom -> customAddress.trim().takeIf(::isResolverAddress)
            else -> provider.address
        }

    companion object {
        /** A resolver must be an `https` address with a host. */
        fun isResolverAddress(text: String): Boolean {
            val uri = runCatching { java.net.URI(text) }.getOrNull() ?: return false
            return uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrEmpty()
        }
    }
}

/** Light, dark, or whatever the device uses. */
enum class ThemeChoice { System, Light, Dark }

/** The app's settings. They are shared by all Profiles (SPEC, "Profiles"). */
data class Settings(
    val searchEngine: SearchEngine = SearchEngine.Google,
    /** Whether what is typed in the address field goes to the search engine for suggestions. */
    val suggestions: Boolean = true,
    val safeBrowsing: Boolean = true,
    val theme: ThemeChoice = ThemeChoice.System,
    /** Whether a row of the Tab list takes one line, so that more Tabs fit. */
    val compactTabs: Boolean = false,
    /** Whether pages' text follows Android's font size, rather than [textZoom] (SPEC, "Text size"). */
    val textFollowsDevice: Boolean = true,
    /** How large the text of every page is, in percent, while it doesn't follow Android's font size. */
    val textZoom: Int = 100,
    /** Whether Okapi darkens pages that have no dark theme, while the app's theme is dark (SPEC, "Dark pages"). */
    val darkenPages: Boolean = false,
    /** Whether pulling down on a page scrolled to its top reloads it (SPEC, "Pull to refresh"). */
    val pullToRefresh: Boolean = true,
    /** Whether a page that has no secure connection doesn't open over http (SPEC, "Secure connections"). */
    val httpsOnly: Boolean = false,
    /** Whether pages are told not to sell or share the person's data (SPEC, "Global Privacy Control"). */
    val globalPrivacyControl: Boolean = true,
    /** Secure DNS, off by default (SPEC, "Secure DNS"). */
    val secureDns: SecureDns = SecureDns(),
) {
    companion object {
        const val MIN_TEXT_ZOOM = 50
        const val MAX_TEXT_ZOOM = 200
        const val TEXT_ZOOM_STEP = 10
    }
}

/**
 * Keeps the [Settings] in the app's own preferences file, which never leaves the device (backups
 * are off). A stored value this version doesn't know falls back to the default.
 */
class SettingsRepository(private val preferences: SharedPreferences) {
    private val state = MutableStateFlow(read())

    val settings: StateFlow<Settings> = state.asStateFlow()

    fun update(change: (Settings) -> Settings) {
        val changed = change(state.value)
        state.value = changed
        preferences.edit {
            putString(SEARCH_ENGINE, changed.searchEngine.name)
            putBoolean(SUGGESTIONS, changed.suggestions)
            putBoolean(SAFE_BROWSING, changed.safeBrowsing)
            putString(THEME, changed.theme.name)
            putBoolean(COMPACT_TABS, changed.compactTabs)
            putBoolean(TEXT_FOLLOWS_DEVICE, changed.textFollowsDevice)
            putInt(TEXT_ZOOM, changed.textZoom)
            putBoolean(DARKEN_PAGES, changed.darkenPages)
            putBoolean(PULL_TO_REFRESH, changed.pullToRefresh)
            putBoolean(HTTPS_ONLY, changed.httpsOnly)
            putBoolean(GLOBAL_PRIVACY_CONTROL, changed.globalPrivacyControl)
            putString(DNS_PROVIDER, changed.secureDns.provider.name)
            putString(DNS_CUSTOM_ADDRESS, changed.secureDns.customAddress)
            putBoolean(DNS_STRICT, changed.secureDns.strict)
        }
    }

    private fun read(): Settings {
        val defaults = Settings()
        val textZoom = preferences.getInt(TEXT_ZOOM, defaults.textZoom).coerceIn(Settings.MIN_TEXT_ZOOM, Settings.MAX_TEXT_ZOOM)
        return Settings(
            searchEngine = SearchEngine.entries.firstOrNull { it.name == preferences.getString(SEARCH_ENGINE, null) } ?: defaults.searchEngine,
            suggestions = preferences.getBoolean(SUGGESTIONS, defaults.suggestions),
            safeBrowsing = preferences.getBoolean(SAFE_BROWSING, defaults.safeBrowsing),
            theme = ThemeChoice.entries.firstOrNull { it.name == preferences.getString(THEME, null) } ?: defaults.theme,
            compactTabs = preferences.getBoolean(COMPACT_TABS, defaults.compactTabs),
            textZoom = textZoom,
            // Before this setting, a text size other than 100% was the person's own choice: it stays.
            textFollowsDevice = preferences.getBoolean(TEXT_FOLLOWS_DEVICE, textZoom == defaults.textZoom),
            darkenPages = preferences.getBoolean(DARKEN_PAGES, defaults.darkenPages),
            pullToRefresh = preferences.getBoolean(PULL_TO_REFRESH, defaults.pullToRefresh),
            httpsOnly = preferences.getBoolean(HTTPS_ONLY, defaults.httpsOnly),
            globalPrivacyControl = preferences.getBoolean(GLOBAL_PRIVACY_CONTROL, defaults.globalPrivacyControl),
            secureDns = SecureDns(
                provider = DnsProvider.entries.firstOrNull { it.name == preferences.getString(DNS_PROVIDER, null) } ?: defaults.secureDns.provider,
                customAddress = preferences.getString(DNS_CUSTOM_ADDRESS, null) ?: defaults.secureDns.customAddress,
                strict = preferences.getBoolean(DNS_STRICT, defaults.secureDns.strict),
            ),
        )
    }

    private companion object {
        const val SEARCH_ENGINE = "search_engine"
        const val SUGGESTIONS = "suggestions"
        const val SAFE_BROWSING = "safe_browsing"
        const val THEME = "theme"
        const val COMPACT_TABS = "compact_tabs"
        const val TEXT_ZOOM = "text_zoom"
        const val TEXT_FOLLOWS_DEVICE = "text_follows_device"
        const val DARKEN_PAGES = "darken_pages"
        const val PULL_TO_REFRESH = "pull_to_refresh"
        const val HTTPS_ONLY = "https_only"
        const val GLOBAL_PRIVACY_CONTROL = "global_privacy_control"
        const val DNS_PROVIDER = "dns_provider"
        const val DNS_CUSTOM_ADDRESS = "dns_custom_address"
        const val DNS_STRICT = "dns_strict"
    }
}
