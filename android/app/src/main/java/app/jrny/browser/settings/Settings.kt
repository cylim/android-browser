package app.jrny.browser.settings

import android.content.SharedPreferences
import androidx.core.content.edit
import app.jrny.browser.address.WebAddress
import app.jrny.browser.site.Autoplay
import app.jrny.browser.site.SiteSetting
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.URLEncoder

/**
 * What the address field searches with (SPEC, "Browsing features"): a built-in [SearchEngine],
 * or one of the person's own [CustomSearch]es. In [searchTemplate] `%s` is the encoded query.
 * [suggestTemplate] answers in the OpenSearch suggestions format, or is null where nothing is
 * asked for suggestions. Typed first, with a space after it, [keyword] searches this engine once.
 */
sealed interface SearchChoice {
    val label: String
    val searchTemplate: String
    val suggestTemplate: String?
    val keyword: String

    /** How settings and backups store it: a built-in engine's name, or a custom search's address. */
    val key: String

    /** The address that searches this engine for [query]. */
    fun searchFor(query: String): String = searchTemplate.replace("%s", URLEncoder.encode(query, "UTF-8"))

    companion object {
        /**
         * The choice stored as [key] among the built-in engines and [own], or null for one this
         * version doesn't know or wouldn't take. An address that isn't among [own], as versions
         * with one engine of the person's own stored it, is that engine.
         */
        fun fromKey(key: String?, own: List<CustomSearch> = emptyList()): SearchChoice? =
            SearchEngine.entries.firstOrNull { it.name == key } ?: own.firstOrNull { it.key == key } ?: key?.let(CustomSearch::parse)
    }
}

/** A built-in search engine. None needs a key or an account. Their keywords start with `@`, as in Firefox. */
enum class SearchEngine(
    override val label: String,
    override val searchTemplate: String,
    override val suggestTemplate: String,
    override val keyword: String,
) : SearchChoice {
    Google(
        "Google",
        "https://www.google.com/search?q=%s",
        "https://suggestqueries.google.com/complete/search?client=firefox&q=%s",
        "@google",
    ),
    Bing("Bing", "https://www.bing.com/search?q=%s", "https://api.bing.com/osjson.aspx?query=%s", "@bing"),
    DuckDuckGo("DuckDuckGo", "https://duckduckgo.com/?q=%s", "https://duckduckgo.com/ac/?q=%s&type=list", "@ddg"),
    Brave("Brave Search", "https://search.brave.com/search?q=%s", "https://search.brave.com/api/suggest?q=%s", "@brave"),
    Startpage("Startpage", "https://www.startpage.com/sp/search?query=%s", "https://www.startpage.com/osuggestions?q=%s", "@startpage"),
    Ecosia("Ecosia", "https://www.ecosia.org/search?q=%s", "https://ac.ecosia.org/autocomplete?q=%s&type=list", "@ecosia"),
    Qwant("Qwant", "https://www.qwant.com/?q=%s", "https://api.qwant.com/api/suggest/?q=%s&client=opensearch", "@qwant"),
    ;

    override val key: String get() = name
}

/**
 * A search engine the person gave by its search address, such as Kagi's or a SearXNG server's:
 * `https`, with `%s` once, after the site, where the query goes. Its [keyword] is the person's,
 * and it is asked for suggestions only when the person gave a [suggestTemplate], on the same
 * site as the search address (ADR 0015).
 */
data class CustomSearch private constructor(
    override val searchTemplate: String,
    override val keyword: String,
    override val suggestTemplate: String?,
) : SearchChoice {
    /** Its site, which is all a list of engines has room for. */
    override val label: String get() = WebAddress.hostOf(searchTemplate).removePrefix("www.")
    override val key: String get() = searchTemplate

    companion object {
        /**
         * The engine searching at [search], under [keyword], suggesting from [suggest] when that
         * isn't blank. Null when [search] or [suggest] isn't an `https` address with `%s` once in
         * its path or query, [suggest] is on another site, or [keyword] can't be one.
         */
        fun of(search: String, keyword: String, suggest: String = ""): CustomSearch? {
            val template = template(search) ?: return null
            val word = keyword.trim().takeIf(::isKeyword) ?: return null
            val suggestions = suggest.trim().takeIf { it.isNotEmpty() }?.let { text ->
                template(text)?.takeIf { site(it) == site(template) } ?: return null
            }
            return CustomSearch(template, word, suggestions)
        }

        /** [text] as an engine of its own with no suggestions, its keyword the name of its site: `kagi` for kagi.com. */
        fun parse(text: String): CustomSearch? = template(text)?.let { CustomSearch(it, keywordFor(it), null) }

        /** A keyword: one word of at most [MAX_KEYWORD] characters, not starting with `@`, which the built-in engines have. */
        fun isKeyword(word: String): Boolean =
            word.length in 1..MAX_KEYWORD && word.none(Char::isWhitespace) && !word.startsWith("@")

        /** The name of the site's registrable domain: `wikipedia` for `en.wikipedia.org`. */
        private fun keywordFor(template: String): String =
            site(template).substringBefore('.').take(MAX_KEYWORD).ifEmpty { "search" }

        private fun site(template: String): String = WebAddress.splitAtRegistrableDomain(WebAddress.hostOf(template.replace(QUERY, ""))).second.lowercase()

        /** [text] as a search address, or null when it isn't an `https` address with `%s` once in its path or query. */
        private fun template(text: String): String? {
            val template = text.trim()
            if (template.length > MAX_LENGTH || template.any(Char::isWhitespace)) return null
            if (!template.startsWith(HTTPS, ignoreCase = true) || template.split(QUERY).size != 2) return null
            val authority = template.substring(HTTPS.length).substringBefore('/').substringBefore('?').substringBefore('#')
            val host = WebAddress.hostOf(template.replace(QUERY, ""))
            if (host.isEmpty() || QUERY in authority || WebAddress.hasCredentials(authority)) return null
            return template
        }

        const val MAX_KEYWORD = 20
        private const val HTTPS = "https://"
        private const val QUERY = "%s"
        private const val MAX_LENGTH = 2_000
    }
}

/** How settings and backups keep one of the person's own search engines. */
@Serializable
data class StoredSearch(val search: String, val keyword: String, val suggest: String? = null) {
    fun toSearch(): CustomSearch? = CustomSearch.of(search, keyword, suggest.orEmpty())

    companion object {
        fun of(search: CustomSearch) = StoredSearch(search.searchTemplate, search.keyword, search.suggestTemplate)

        /**
         * [stored] as engines, dropping any this version wouldn't take and any whose keyword or
         * address an earlier one has, plus [chosen] when it is one of the person's own that the list
         * lacks, as when one engine of their own was all a version kept.
         */
        fun searches(stored: List<StoredSearch>, chosen: SearchChoice?): List<CustomSearch> {
            val all = stored.mapNotNull { it.toSearch() } + listOfNotNull(chosen as? CustomSearch)
            return all.distinctBy { it.key }.fold(emptyList()) { kept, search ->
                if (kept.any { it.keyword.equals(search.keyword, ignoreCase = true) }) kept else kept + search
            }
        }

        /**
         * [here] with the engine stored as [key] chosen among the built-in ones and [stored], which
         * become the person's own. An engine this version doesn't know leaves Google chosen.
         */
        fun applyTo(here: Settings, key: String?, stored: List<StoredSearch>): Settings {
            val chosen = SearchChoice.fromKey(key, stored.mapNotNull { it.toSearch() }) ?: SearchEngine.Google
            val own = searches(stored, chosen)
            return here.copy(
                searchEngine = own.firstOrNull { it.key == chosen.key } ?: chosen.takeIf { it is SearchEngine } ?: SearchEngine.Google,
                customSearches = own,
            )
        }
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

/** Reader view's font: with serifs, as books are set, or without. */
enum class ReaderFont { Serif, Sans }

/** Reader view's background: the app's own, or one of its own three. */
enum class ReaderBackground { App, Light, Sepia, Dark }

/** How Reader view shows an article (SPEC, "Reader view"): its [font], its text's [size] in percent, and its [background]. */
data class ReaderStyle(
    val font: ReaderFont = ReaderFont.Serif,
    val size: Int = 100,
    val background: ReaderBackground = ReaderBackground.App,
) {
    companion object {
        const val MIN_SIZE = 70
        const val MAX_SIZE = 200
        const val SIZE_STEP = 10
    }
}

/** Light, dark, or whatever the device uses. */
enum class ThemeChoice { System, Light, Dark }

/** The app's settings. They are shared by all Profiles (SPEC, "Profiles"). */
data class Settings(
    val searchEngine: SearchChoice = SearchEngine.Google,
    /** The person's own search engines, which [searchEngine] may be one of (ADR 0015). */
    val customSearches: List<CustomSearch> = emptyList(),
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
    /** Whether every site is asked for its desktop version, but those the Profile set otherwise (SPEC, "Desktop site"). */
    val desktopEverywhere: Boolean = false,
    /** What plays by itself on a site that has no Autoplay choice of its own (SPEC, "Site permissions and Site settings"). */
    val autoplay: Autoplay = Autoplay.BlockAudible,
    /**
     * The permissions a site without its own answer is refused without being asked, in every
     * Profile; it is asked for the others (SPEC, "Site permissions and Site settings").
     */
    val blockedPermissions: Set<SiteSetting> = emptySet(),
    /** Whether Private Tabs need the person's fingerprint, face or screen lock after they leave the app (SPEC, "Locks"). */
    val lockPrivateTabs: Boolean = false,
    /** Whether Tabs not shown for 14 days gather under "Inactive" in the Tab list (SPEC, "Inactive Tabs"). */
    val inactiveTabs: Boolean = true,
    /** Whether Tabs not shown for 30 days close by themselves (SPEC, "Inactive Tabs"). */
    val closeOldTabs: Boolean = false,
    /** Whether the Tab Overview shows its Tabs as a grid of page previews, as last picked there (SPEC, "Tab Overview"). */
    val tabGrid: Boolean = false,
    /** Whether a narrow window's address bar sits at the top rather than the bottom (SPEC, "Bottom Bar"). */
    val addressBarTop: Boolean = false,
    /** Whether the Sidebar was last collapsed to the Rail. A backup doesn't carry it: it is this device's layout. */
    val sidebarCollapsed: Boolean = false,
    /** Whether a page that has no secure connection doesn't open over http (SPEC, "Secure connections"). */
    val httpsOnly: Boolean = false,
    /** Whether pages are told not to sell or share the person's data (SPEC, "Global Privacy Control"). */
    val globalPrivacyControl: Boolean = true,
    /**
     * Whether Okapi hides the notices of the common cookie consent tools, answering nothing for
     * the person (SPEC, "Cookie notices"). On for a new install; an install from before it is asked.
     */
    val hideCookieNotices: Boolean = true,
    /**
     * Whether the password manager may fill a Private Tab's sign-ins. Off by default: it learns
     * the site and its fields, though never what is typed there (SPEC, "Private Tabs").
     */
    val privatePasswordFill: Boolean = false,
    /**
     * Whether certificate authorities installed in Android's settings vouch for sites as the public
     * ones do. Off by default, as in Firefox (SPEC, "Connection security").
     */
    val trustDeviceCertificates: Boolean = false,
    /** Secure DNS, off by default (SPEC, "Secure DNS"). */
    val secureDns: SecureDns = SecureDns(),
    /**
     * The UnifiedPush distributor app that brings sites' pushes, by package name, or null while
     * push is off, as it is by default (SPEC, "Push"). An app on this device: no backup carries it.
     */
    val pushDistributor: String? = null,
    /**
     * The languages whose pages the engine translates as they load, in every Profile, as BCP 47
     * tags such as `es` (SPEC, "Translate pages"). It downloads their models when it first needs them.
     */
    val alwaysTranslate: Set<String> = emptySet(),
    /**
     * The languages sites are asked for, first one first, as BCP 47 tags (SPEC, "Languages for
     * websites"). Empty, as it is by default, for the device's own languages, which the engine
     * sends by itself.
     */
    val websiteLanguages: List<String> = emptyList(),
    /** How Reader view shows articles. */
    val reader: ReaderStyle = ReaderStyle(),
    /** Whether Okapi asks GitHub once a day for its latest release, off until the person turns it on (SPEC, "About"; ADR 0016). */
    val checkForUpdates: Boolean = false,
    /**
     * Whether Okapi downloads its newer versions from GitHub and hands them to Android's installer,
     * which asks the person, off until they turn it on. Only the GitHub build offers it, and it
     * needs [checkForUpdates] (SPEC, "About"; ADR 0020).
     */
    val installUpdates: Boolean = false,
    /** How fast Listen reads, in percent of the voice's usual speed, one of [LISTEN_RATES] (SPEC, "Listen"). */
    val listenRate: Int = 100,
    /**
     * The address that Home in the page menu opens in the shown Tab, or null while there is none,
     * as there is at first (SPEC, "Home page"). New Tabs open the Start Page either way.
     */
    val homepage: String? = null,
) {
    companion object {
        /**
         * What the person typed for [homepage] as the web address it opens, or null when it is no
         * web address: a search, another scheme, an address with a name or password before its
         * host, or one longer than [MAX_HOMEPAGE].
         */
        fun homepage(input: String): String? =
            // A name the address field would search for, such as "wiki.acme", is meant as an address here.
            (app.jrny.browser.address.AddressInput.searchedSite(input) ?: app.jrny.browser.address.AddressInput.toAddress(input, "search:%s"))?.takeIf { address ->
                address.length <= MAX_HOMEPAGE && WebAddress.isWebAddress(address) &&
                    '@' !in address.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
            }

        /** The longest [homepage] kept, in characters. */
        const val MAX_HOMEPAGE = 2048

        /** A language tag for [alwaysTranslate]: letters and digits in parts, as `zh-Hant`. */
        fun isLanguage(tag: String): Boolean = tag.length <= 35 && LANGUAGE.matches(tag)

        /** At most this many languages are always translated. */
        const val MAX_ALWAYS_TRANSLATE = 64

        /** At most this many languages are asked for. */
        const val MAX_WEBSITE_LANGUAGES = 16

        /** [tags] as [websiteLanguages] keeps them: languages only, each once, in their order. */
        fun websiteLanguages(tags: List<String>): List<String> = tags.filter(::isLanguage).distinctBy { it.lowercase() }.take(MAX_WEBSITE_LANGUAGES)

        private val LANGUAGE = Regex("[A-Za-z]{2,8}(-[A-Za-z0-9]{1,8})*")

        /** Listen's speeds, in percent, in the order a tap goes through them. */
        val LISTEN_RATES = listOf(75, 100, 125, 150, 175, 200)

        const val MIN_TEXT_ZOOM = 50
        const val MAX_TEXT_ZOOM = 200
        const val TEXT_ZOOM_STEP = 10
    }
}

/**
 * Keeps the [Settings] in the app's own preferences file, which never leaves the device (backups
 * are off). A stored value this version doesn't know falls back to the default.
 */
class SettingsRepository(
    private val preferences: SharedPreferences,
    /** True when Okapi was installed before this start's version: settings it lacks then are asked, not changed. */
    existingInstall: Boolean = false,
) {
    init {
        // Decided once: a new install hides cookie notices and has nothing to ask. An install that
        // had Okapi before keeps showing them until the person answers (SPEC, "Cookie notices").
        if (!preferences.contains(HIDE_COOKIE_NOTICES)) {
            // Anything kept already means Okapi ran here before.
            val before = existingInstall || preferences.all.isNotEmpty()
            preferences.edit {
                putBoolean(HIDE_COOKIE_NOTICES, !before)
                if (!before) putBoolean(COOKIE_OFFER_ANSWERED, true)
            }
        }
    }

    private val state = MutableStateFlow(read())

    val settings: StateFlow<Settings> = state.asStateFlow()

    fun update(change: (Settings) -> Settings) {
        val before = state.value
        // The chosen engine, when it is one of the person's own, is always among them.
        val changed = change(state.value).let { asked ->
            val own = StoredSearch.searches(asked.customSearches.map(StoredSearch::of), asked.searchEngine)
            asked.copy(customSearches = own, searchEngine = own.firstOrNull { it.key == asked.searchEngine.key } ?: asked.searchEngine)
        }
        state.value = changed
        preferences.edit {
            putString(SEARCH_ENGINE, changed.searchEngine.key)
            putString(CUSTOM_SEARCHES, Json.encodeToString(ListSerializer(StoredSearch.serializer()), changed.customSearches.map(StoredSearch::of)))
            putBoolean(SUGGESTIONS, changed.suggestions)
            putBoolean(SAFE_BROWSING, changed.safeBrowsing)
            putString(THEME, changed.theme.name)
            putBoolean(COMPACT_TABS, changed.compactTabs)
            putBoolean(TEXT_FOLLOWS_DEVICE, changed.textFollowsDevice)
            putInt(TEXT_ZOOM, changed.textZoom)
            putBoolean(DARKEN_PAGES, changed.darkenPages)
            putBoolean(PULL_TO_REFRESH, changed.pullToRefresh)
            putBoolean(DESKTOP_EVERYWHERE, changed.desktopEverywhere)
            putString(AUTOPLAY, changed.autoplay.name)
            putStringSet(BLOCKED_PERMISSIONS, changed.blockedPermissions.map { it.key }.toSet())
            putBoolean(LOCK_PRIVATE_TABS, changed.lockPrivateTabs)
            putBoolean(INACTIVE_TABS, changed.inactiveTabs)
            putBoolean(CLOSE_OLD_TABS, changed.closeOldTabs)
            putBoolean(TAB_GRID, changed.tabGrid)
            putBoolean(ADDRESS_BAR_TOP, changed.addressBarTop)
            putBoolean(SIDEBAR_COLLAPSED, changed.sidebarCollapsed)
            putBoolean(HTTPS_ONLY, changed.httpsOnly)
            putBoolean(GLOBAL_PRIVACY_CONTROL, changed.globalPrivacyControl)
            putBoolean(HIDE_COOKIE_NOTICES, changed.hideCookieNotices)
            putBoolean(PRIVATE_PASSWORD_FILL, changed.privatePasswordFill)
            // Once the person sets it, the offer to turn it on has nothing left to ask.
            if (changed.hideCookieNotices != before.hideCookieNotices) putBoolean(COOKIE_OFFER_ANSWERED, true)
            putBoolean(TRUST_DEVICE_CERTIFICATES, changed.trustDeviceCertificates)
            putString(DNS_PROVIDER, changed.secureDns.provider.name)
            putString(DNS_CUSTOM_ADDRESS, changed.secureDns.customAddress)
            putBoolean(DNS_STRICT, changed.secureDns.strict)
            putString(PUSH_DISTRIBUTOR, changed.pushDistributor)
            putStringSet(ALWAYS_TRANSLATE, changed.alwaysTranslate)
            putString(WEBSITE_LANGUAGES, changed.websiteLanguages.joinToString(","))
            putString(READER_FONT, changed.reader.font.name)
            putInt(READER_SIZE, changed.reader.size)
            putString(READER_BACKGROUND, changed.reader.background.name)
            putBoolean(CHECK_FOR_UPDATES, changed.checkForUpdates)
            putBoolean(INSTALL_UPDATES, changed.installUpdates)
            putInt(LISTEN_RATE, changed.listenRate)
            putString(HOMEPAGE, changed.homepage)
        }
    }

    /**
     * When the person last dismissed the bar that says the engine is old (SPEC, "About"), or null.
     * Not a setting, so no backup carries it.
     */
    var engineNoticeDismissedAt: java.time.Instant?
        get() = preferences.getLong(ENGINE_NOTICE_DISMISSED, 0).takeIf { it > 0 }?.let(java.time.Instant::ofEpochMilli)
        set(value) = preferences.edit { putLong(ENGINE_NOTICE_DISMISSED, value?.toEpochMilli() ?: 0) }

    /** What the release list last answered (ADR 0016), or null. Not a setting, so no backup carries it. */
    var knownRelease: app.jrny.browser.engine.KnownRelease?
        get() = preferences.getString(KNOWN_RELEASE, null)?.let { runCatching { Json.decodeFromString(app.jrny.browser.engine.KnownRelease.serializer(), it) }.getOrNull() }
        set(value) = preferences.edit { putString(KNOWN_RELEASE, value?.let { Json.encodeToString(app.jrny.browser.engine.KnownRelease.serializer(), it) }) }

    /** The release list is asked no sooner than this, or at once when null. Not a setting. */
    var nextReleaseAsk: java.time.Instant?
        get() = preferences.getLong(NEXT_RELEASE_ASK, 0).takeIf { it > 0 }?.let(java.time.Instant::ofEpochMilli)
        set(value) = preferences.edit { putLong(NEXT_RELEASE_ASK, value?.toEpochMilli() ?: 0) }

    /** The newer version whose bar at start the person dismissed, or null. Not a setting. */
    var releaseBarDismissed: String?
        get() = preferences.getString(RELEASE_BAR_DISMISSED, null)
        set(value) = preferences.edit { putString(RELEASE_BAR_DISMISSED, value) }

    /**
     * Whether the offer to hide cookie notices has nothing left to ask: the person answered it,
     * either way, set "Hide cookie notices" themselves, or the install is new and hides them
     * already (SPEC, "Cookie notices"). Not a setting, so no backup carries it.
     */
    var cookieOfferAnswered: Boolean
        get() = preferences.getBoolean(COOKIE_OFFER_ANSWERED, false)
        set(value) = preferences.edit { putBoolean(COOKIE_OFFER_ANSWERED, value) }

    /** Whether the bar said that nothing saves sign-ins, as Android had no password manager (SPEC, "Browsing features"). It names no site. Not a setting. */
    var signInNoticeShown: Boolean
        get() = preferences.getBoolean(SIGN_IN_NOTICE_SHOWN, false)
        set(value) = preferences.edit { putBoolean(SIGN_IN_NOTICE_SHOWN, value) }

    /** Whether the person answered the offer to turn on "Check for new versions", either way (SPEC, "About"). Not a setting, so no backup carries it. */
    var updateOfferAnswered: Boolean
        get() = preferences.getBoolean(UPDATE_OFFER_ANSWERED, false)
        set(value) = preferences.edit { putBoolean(UPDATE_OFFER_ANSWERED, value) }

    /**
     * Whether a camera or microphone ask asked Android for notifications already, for the
     * recording notification (SPEC, "Camera and microphone"), so it asks once. Not a setting, so
     * no backup carries it.
     */
    var recordingNoticeAsked: Boolean
        get() = preferences.getBoolean(RECORDING_NOTICE_ASKED, false)
        set(value) = preferences.edit { putBoolean(RECORDING_NOTICE_ASKED, value) }

    private fun read(): Settings {
        val defaults = Settings()
        val textZoom = preferences.getInt(TEXT_ZOOM, defaults.textZoom).coerceIn(Settings.MIN_TEXT_ZOOM, Settings.MAX_TEXT_ZOOM)
        val stored = runCatching {
            Json.decodeFromString(ListSerializer(StoredSearch.serializer()), preferences.getString(CUSTOM_SEARCHES, null) ?: "[]")
        }.getOrDefault(emptyList())
        return StoredSearch.applyTo(defaults, preferences.getString(SEARCH_ENGINE, null), stored).copy(
            suggestions = preferences.getBoolean(SUGGESTIONS, defaults.suggestions),
            safeBrowsing = preferences.getBoolean(SAFE_BROWSING, defaults.safeBrowsing),
            theme = ThemeChoice.entries.firstOrNull { it.name == preferences.getString(THEME, null) } ?: defaults.theme,
            compactTabs = preferences.getBoolean(COMPACT_TABS, defaults.compactTabs),
            textZoom = textZoom,
            // Before this setting, a text size other than 100% was the person's own choice: it stays.
            textFollowsDevice = preferences.getBoolean(TEXT_FOLLOWS_DEVICE, textZoom == defaults.textZoom),
            darkenPages = preferences.getBoolean(DARKEN_PAGES, defaults.darkenPages),
            pullToRefresh = preferences.getBoolean(PULL_TO_REFRESH, defaults.pullToRefresh),
            desktopEverywhere = preferences.getBoolean(DESKTOP_EVERYWHERE, defaults.desktopEverywhere),
            autoplay = Autoplay.entries.firstOrNull { it.name == preferences.getString(AUTOPLAY, null) } ?: defaults.autoplay,
            blockedPermissions = permissionsOf(preferences.getStringSet(BLOCKED_PERMISSIONS, null).orEmpty()),
            lockPrivateTabs = preferences.getBoolean(LOCK_PRIVATE_TABS, defaults.lockPrivateTabs),
            inactiveTabs = preferences.getBoolean(INACTIVE_TABS, defaults.inactiveTabs),
            closeOldTabs = preferences.getBoolean(CLOSE_OLD_TABS, defaults.closeOldTabs),
            tabGrid = preferences.getBoolean(TAB_GRID, defaults.tabGrid),
            addressBarTop = preferences.getBoolean(ADDRESS_BAR_TOP, defaults.addressBarTop),
            sidebarCollapsed = preferences.getBoolean(SIDEBAR_COLLAPSED, defaults.sidebarCollapsed),
            httpsOnly = preferences.getBoolean(HTTPS_ONLY, defaults.httpsOnly),
            globalPrivacyControl = preferences.getBoolean(GLOBAL_PRIVACY_CONTROL, defaults.globalPrivacyControl),
            hideCookieNotices = preferences.getBoolean(HIDE_COOKIE_NOTICES, defaults.hideCookieNotices),
            privatePasswordFill = preferences.getBoolean(PRIVATE_PASSWORD_FILL, defaults.privatePasswordFill),
            trustDeviceCertificates = preferences.getBoolean(TRUST_DEVICE_CERTIFICATES, defaults.trustDeviceCertificates),
            secureDns = SecureDns(
                provider = DnsProvider.entries.firstOrNull { it.name == preferences.getString(DNS_PROVIDER, null) } ?: defaults.secureDns.provider,
                customAddress = preferences.getString(DNS_CUSTOM_ADDRESS, null) ?: defaults.secureDns.customAddress,
                strict = preferences.getBoolean(DNS_STRICT, defaults.secureDns.strict),
            ),
            pushDistributor = preferences.getString(PUSH_DISTRIBUTOR, null),
            alwaysTranslate = preferences.getStringSet(ALWAYS_TRANSLATE, null).orEmpty().filter(Settings::isLanguage).toSet(),
            websiteLanguages = Settings.websiteLanguages(preferences.getString(WEBSITE_LANGUAGES, null).orEmpty().split(',')),
            reader = ReaderStyle(
                font = ReaderFont.entries.firstOrNull { it.name == preferences.getString(READER_FONT, null) } ?: defaults.reader.font,
                size = preferences.getInt(READER_SIZE, defaults.reader.size).coerceIn(ReaderStyle.MIN_SIZE, ReaderStyle.MAX_SIZE),
                background = ReaderBackground.entries.firstOrNull { it.name == preferences.getString(READER_BACKGROUND, null) } ?: defaults.reader.background,
            ),
            checkForUpdates = preferences.getBoolean(CHECK_FOR_UPDATES, defaults.checkForUpdates),
            installUpdates = preferences.getBoolean(INSTALL_UPDATES, defaults.installUpdates),
            listenRate = preferences.getInt(LISTEN_RATE, defaults.listenRate).takeIf { it in Settings.LISTEN_RATES } ?: defaults.listenRate,
            homepage = preferences.getString(HOMEPAGE, null)?.let(Settings::homepage),
        )
    }

    private companion object {
        const val SEARCH_ENGINE = "search_engine"
        const val CUSTOM_SEARCHES = "custom_searches"
        const val SUGGESTIONS = "suggestions"
        const val SAFE_BROWSING = "safe_browsing"
        const val THEME = "theme"
        const val COMPACT_TABS = "compact_tabs"
        const val TEXT_ZOOM = "text_zoom"
        const val TEXT_FOLLOWS_DEVICE = "text_follows_device"
        const val DARKEN_PAGES = "darken_pages"
        const val PULL_TO_REFRESH = "pull_to_refresh"
        const val DESKTOP_EVERYWHERE = "desktop_everywhere"
        const val AUTOPLAY = "autoplay"
        const val BLOCKED_PERMISSIONS = "blocked_permissions"
        const val LOCK_PRIVATE_TABS = "lock_private_tabs"
        const val INACTIVE_TABS = "inactive_tabs"
        const val CLOSE_OLD_TABS = "close_old_tabs"
        const val TAB_GRID = "tab_grid"
        const val ADDRESS_BAR_TOP = "address_bar_top"
        const val HOMEPAGE = "homepage"
        const val SIDEBAR_COLLAPSED = "sidebar_collapsed"
        const val ENGINE_NOTICE_DISMISSED = "engine_notice_dismissed"
        // A new key: the offer before this one opened uBlock Origin's list, and an install that
        // answered it hasn't been asked about Okapi's own hiding.
        const val COOKIE_OFFER_ANSWERED = "cookie_notices_offer_answered"
        const val HIDE_COOKIE_NOTICES = "hide_cookie_notices"
        const val PRIVATE_PASSWORD_FILL = "private_password_fill"
        const val UPDATE_OFFER_ANSWERED = "update_offer_answered"
        const val SIGN_IN_NOTICE_SHOWN = "sign_in_notice_shown"
        const val RECORDING_NOTICE_ASKED = "recording_notice_asked"
        const val HTTPS_ONLY = "https_only"
        const val GLOBAL_PRIVACY_CONTROL = "global_privacy_control"
        const val TRUST_DEVICE_CERTIFICATES = "trust_device_certificates"
        const val DNS_PROVIDER = "dns_provider"
        const val DNS_CUSTOM_ADDRESS = "dns_custom_address"
        const val DNS_STRICT = "dns_strict"
        const val PUSH_DISTRIBUTOR = "push_distributor"
        const val ALWAYS_TRANSLATE = "always_translate"
        const val WEBSITE_LANGUAGES = "website_languages"
        const val READER_FONT = "reader_font"
        const val READER_SIZE = "reader_size"
        const val READER_BACKGROUND = "reader_background"
        const val CHECK_FOR_UPDATES = "check_for_updates"
        const val INSTALL_UPDATES = "install_updates"
        const val LISTEN_RATE = "listen_rate"
        const val KNOWN_RELEASE = "known_release"
        const val NEXT_RELEASE_ASK = "next_release_ask"
        const val RELEASE_BAR_DISMISSED = "release_bar_dismissed"
    }
}

/** The permissions among [keys], as kept or carried by their keys; anything else is left out. */
fun permissionsOf(keys: Collection<String>): Set<SiteSetting> =
    keys.mapNotNull(SiteSetting::fromKey).filter { it.isPermission }.toSet()
