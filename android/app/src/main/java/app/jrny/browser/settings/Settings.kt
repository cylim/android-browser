package app.jrny.browser.settings

import android.content.SharedPreferences
import androidx.core.content.edit
import app.jrny.browser.address.WebAddress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What the address field searches with (SPEC, "Browsing features"): a built-in [SearchEngine],
 * or the person's own [CustomSearch]. In [searchTemplate] `%s` is the encoded query.
 * [suggestTemplate] answers in the OpenSearch suggestions format, or is null where nothing is
 * asked for suggestions.
 */
sealed interface SearchChoice {
    val label: String
    val searchTemplate: String
    val suggestTemplate: String?

    /** How settings and backups store it: a built-in engine's name, or a custom search's address. */
    val key: String

    companion object {
        /** The choice stored as [key], or null for one this version doesn't know or wouldn't take. */
        fun fromKey(key: String?): SearchChoice? =
            SearchEngine.entries.firstOrNull { it.name == key } ?: key?.let(CustomSearch::parse)
    }
}

/** A built-in search engine. None needs a key or an account. */
enum class SearchEngine(override val label: String, override val searchTemplate: String, override val suggestTemplate: String) : SearchChoice {
    Google(
        "Google",
        "https://www.google.com/search?q=%s",
        "https://suggestqueries.google.com/complete/search?client=firefox&q=%s",
    ),
    Bing("Bing", "https://www.bing.com/search?q=%s", "https://api.bing.com/osjson.aspx?query=%s"),
    DuckDuckGo("DuckDuckGo", "https://duckduckgo.com/?q=%s", "https://duckduckgo.com/ac/?q=%s&type=list"),
    Brave("Brave Search", "https://search.brave.com/search?q=%s", "https://search.brave.com/api/suggest?q=%s"),
    Startpage("Startpage", "https://www.startpage.com/sp/search?query=%s", "https://www.startpage.com/osuggestions?q=%s"),
    Ecosia("Ecosia", "https://www.ecosia.org/search?q=%s", "https://ac.ecosia.org/autocomplete?q=%s&type=list"),
    Qwant("Qwant", "https://www.qwant.com/?q=%s", "https://api.qwant.com/api/suggest/?q=%s&client=opensearch"),
    ;

    override val key: String get() = name
}

/**
 * A search engine the person gave by its search address, such as Kagi's or a SearXNG server's:
 * `https`, with `%s` once, after the site, where the query goes. It is asked for no suggestions,
 * so what is typed reaches it only on Go.
 */
@JvmInline
value class CustomSearch private constructor(override val searchTemplate: String) : SearchChoice {
    /** Its site, which is all a list of engines has room for. */
    override val label: String get() = WebAddress.hostOf(searchTemplate).removePrefix("www.")
    override val suggestTemplate: String? get() = null
    override val key: String get() = searchTemplate

    companion object {
        /** [text] as a custom search, or null when it isn't an `https` address with `%s` once in its path or query. */
        fun parse(text: String): CustomSearch? {
            val template = text.trim()
            if (template.length > MAX_LENGTH || template.any(Char::isWhitespace)) return null
            if (!template.startsWith(HTTPS, ignoreCase = true) || template.split(QUERY).size != 2) return null
            val authority = template.substring(HTTPS.length).substringBefore('/').substringBefore('?').substringBefore('#')
            val host = WebAddress.hostOf(template.replace(QUERY, ""))
            if (host.isEmpty() || QUERY in authority || WebAddress.hasCredentials(authority)) return null
            return CustomSearch(template)
        }

        private const val HTTPS = "https://"
        private const val QUERY = "%s"
        private const val MAX_LENGTH = 2_000
    }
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
    val searchEngine: SearchChoice = SearchEngine.Google,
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
    /** Whether Private Tabs need the person's fingerprint, face or screen lock after they leave the app (SPEC, "Locks"). */
    val lockPrivateTabs: Boolean = false,
    /** Whether Tabs not shown for 14 days gather under "Inactive" in the Tab list (SPEC, "Inactive Tabs"). */
    val inactiveTabs: Boolean = true,
    /** Whether the Tab Overview shows its Tabs as a grid of page previews, as last picked there (SPEC, "Tab Overview"). */
    val tabGrid: Boolean = false,
    /** Whether a narrow window's address bar sits at the top rather than the bottom (SPEC, "Bottom Bar"). */
    val addressBarTop: Boolean = false,
    /** Whether a page that has no secure connection doesn't open over http (SPEC, "Secure connections"). */
    val httpsOnly: Boolean = false,
    /** Whether pages are told not to sell or share the person's data (SPEC, "Global Privacy Control"). */
    val globalPrivacyControl: Boolean = true,
    /** Secure DNS, off by default (SPEC, "Secure DNS"). */
    val secureDns: SecureDns = SecureDns(),
    /**
     * The UnifiedPush distributor app that brings sites' pushes, by package name, or null while
     * push is off, as it is by default (SPEC, "Push"). An app on this device: no backup carries it.
     */
    val pushDistributor: String? = null,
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
            putString(SEARCH_ENGINE, changed.searchEngine.key)
            putBoolean(SUGGESTIONS, changed.suggestions)
            putBoolean(SAFE_BROWSING, changed.safeBrowsing)
            putString(THEME, changed.theme.name)
            putBoolean(COMPACT_TABS, changed.compactTabs)
            putBoolean(TEXT_FOLLOWS_DEVICE, changed.textFollowsDevice)
            putInt(TEXT_ZOOM, changed.textZoom)
            putBoolean(DARKEN_PAGES, changed.darkenPages)
            putBoolean(PULL_TO_REFRESH, changed.pullToRefresh)
            putBoolean(LOCK_PRIVATE_TABS, changed.lockPrivateTabs)
            putBoolean(INACTIVE_TABS, changed.inactiveTabs)
            putBoolean(TAB_GRID, changed.tabGrid)
            putBoolean(ADDRESS_BAR_TOP, changed.addressBarTop)
            putBoolean(HTTPS_ONLY, changed.httpsOnly)
            putBoolean(GLOBAL_PRIVACY_CONTROL, changed.globalPrivacyControl)
            putString(DNS_PROVIDER, changed.secureDns.provider.name)
            putString(DNS_CUSTOM_ADDRESS, changed.secureDns.customAddress)
            putBoolean(DNS_STRICT, changed.secureDns.strict)
            putString(PUSH_DISTRIBUTOR, changed.pushDistributor)
        }
    }

    /**
     * When the person last dismissed the bar that says the engine is old (SPEC, "About"), or null.
     * Not a setting, so no backup carries it.
     */
    var engineNoticeDismissedAt: java.time.Instant?
        get() = preferences.getLong(ENGINE_NOTICE_DISMISSED, 0).takeIf { it > 0 }?.let(java.time.Instant::ofEpochMilli)
        set(value) = preferences.edit { putLong(ENGINE_NOTICE_DISMISSED, value?.toEpochMilli() ?: 0) }

    private fun read(): Settings {
        val defaults = Settings()
        val textZoom = preferences.getInt(TEXT_ZOOM, defaults.textZoom).coerceIn(Settings.MIN_TEXT_ZOOM, Settings.MAX_TEXT_ZOOM)
        return Settings(
            searchEngine = SearchChoice.fromKey(preferences.getString(SEARCH_ENGINE, null)) ?: defaults.searchEngine,
            suggestions = preferences.getBoolean(SUGGESTIONS, defaults.suggestions),
            safeBrowsing = preferences.getBoolean(SAFE_BROWSING, defaults.safeBrowsing),
            theme = ThemeChoice.entries.firstOrNull { it.name == preferences.getString(THEME, null) } ?: defaults.theme,
            compactTabs = preferences.getBoolean(COMPACT_TABS, defaults.compactTabs),
            textZoom = textZoom,
            // Before this setting, a text size other than 100% was the person's own choice: it stays.
            textFollowsDevice = preferences.getBoolean(TEXT_FOLLOWS_DEVICE, textZoom == defaults.textZoom),
            darkenPages = preferences.getBoolean(DARKEN_PAGES, defaults.darkenPages),
            pullToRefresh = preferences.getBoolean(PULL_TO_REFRESH, defaults.pullToRefresh),
            lockPrivateTabs = preferences.getBoolean(LOCK_PRIVATE_TABS, defaults.lockPrivateTabs),
            inactiveTabs = preferences.getBoolean(INACTIVE_TABS, defaults.inactiveTabs),
            tabGrid = preferences.getBoolean(TAB_GRID, defaults.tabGrid),
            addressBarTop = preferences.getBoolean(ADDRESS_BAR_TOP, defaults.addressBarTop),
            httpsOnly = preferences.getBoolean(HTTPS_ONLY, defaults.httpsOnly),
            globalPrivacyControl = preferences.getBoolean(GLOBAL_PRIVACY_CONTROL, defaults.globalPrivacyControl),
            secureDns = SecureDns(
                provider = DnsProvider.entries.firstOrNull { it.name == preferences.getString(DNS_PROVIDER, null) } ?: defaults.secureDns.provider,
                customAddress = preferences.getString(DNS_CUSTOM_ADDRESS, null) ?: defaults.secureDns.customAddress,
                strict = preferences.getBoolean(DNS_STRICT, defaults.secureDns.strict),
            ),
            pushDistributor = preferences.getString(PUSH_DISTRIBUTOR, null),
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
        const val LOCK_PRIVATE_TABS = "lock_private_tabs"
        const val INACTIVE_TABS = "inactive_tabs"
        const val TAB_GRID = "tab_grid"
        const val ADDRESS_BAR_TOP = "address_bar_top"
        const val ENGINE_NOTICE_DISMISSED = "engine_notice_dismissed"
        const val HTTPS_ONLY = "https_only"
        const val GLOBAL_PRIVACY_CONTROL = "global_privacy_control"
        const val DNS_PROVIDER = "dns_provider"
        const val DNS_CUSTOM_ADDRESS = "dns_custom_address"
        const val DNS_STRICT = "dns_strict"
        const val PUSH_DISTRIBUTOR = "push_distributor"
    }
}
