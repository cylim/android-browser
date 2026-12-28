package app.jrny.browser.site

import app.jrny.browser.data.SiteSettingDao
import app.jrny.browser.data.SiteSettingEntity
import app.jrny.browser.profile.ProfileId
import kotlinx.coroutines.flow.Flow
import app.jrny.browser.tab.Zoom
import kotlinx.coroutines.flow.map

/**
 * What a Profile can remember about a site (GLOSSARY, "Site settings"). [key] is what the
 * database stores, so it never changes.
 */
enum class SiteSetting(val key: String) {
    Camera("camera"),
    Microphone("microphone"),
    Location("location"),

    /** The site may show notifications while one of its pages is open (SPEC, "Web notifications"). */
    Notifications("notifications"),

    /**
     * The site may play protected content: video locked with DRM, as on streaming sites, through
     * the device's Widevine module (SPEC, "Site permissions and Site settings"). Asked, as Firefox does.
     */
    ProtectedContent("drm"),

    /**
     * The engine keeps the site's stored data when space runs low (`navigator.storage.persist()`),
     * until the person clears it (SPEC, "Site permissions and Site settings"). Asked, as Firefox does.
     */
    PersistentStorage("persistent-storage"),

    /** The site gets its desktop version (SPEC, "Desktop site"). */
    DesktopSite("desktop"),

    /** The site's video and sound play by themselves; blocked until set (SPEC, "Site permissions and Site settings"). */
    Autoplay("autoplay"),

    /** The site opens pop-ups without a tap; blocked until set (SPEC, "New windows"). */
    Popups("popups"),

    /** The site's pages run their scripts; allowed until set (SPEC, "JavaScript"). */
    JavaScript("javascript"),

    /** The engine offers to translate the site's pages; on until "Never translate" (SPEC, "Translate pages"). */
    Translate("translate"),

    /**
     * Okapi hides the site's cookie notice; until set, as Settings → "Hide cookie notices" says
     * (SPEC, "Cookie notices"). Off for a site whose page needs its notice answered.
     */
    CookieNotices("cookie-notices"),

    /**
     * Okapi darkens the site's pages that have no dark theme of their own, while the app's theme
     * is dark; until set, as Settings → "Darken pages without a dark theme" says (SPEC, "Dark pages").
     */
    DarkPages("dark-pages");

    /** True for what a site asks the person for: the camera, the microphone, location, notifications, protected content and persistent storage. */
    val isPermission: Boolean get() = this == Camera || this == Microphone || this == Location || this == Notifications || this == ProtectedContent || this == PersistentStorage

    /** True for what a site gets until the Profile blocks it, false for what it lacks until allowed. */
    val allowedUntilSet: Boolean get() = this == JavaScript || this == Translate

    companion object {
        fun fromKey(key: String): SiteSetting? = entries.firstOrNull { it.key == key }

        val permissions: List<SiteSetting> = entries.filter { it.isPermission }
    }
}

/**
 * One site of a Profile's Site settings, with each setting it has: on (allowed) or off (blocked),
 * and its [zoom] in percent, or null for none (SPEC, "Zoom").
 */
data class SiteSettingsEntry(val origin: SiteOrigin, val settings: Map<SiteSetting, Boolean>, val zoom: Int? = null)

/**
 * Each Profile's Site settings. A setting a site doesn't have is unset: a permission is asked for,
 * and the site gets its mobile version.
 */
class SiteSettingsRepository(private val dao: SiteSettingDao) {

    /** [profile]'s sites with at least one setting, in alphabetical order of their origin. */
    fun sites(profile: ProfileId): Flow<List<SiteSettingsEntry>> = dao.observe(profile.rowId).map { rows ->
        rows.groupBy { it.origin }.mapNotNull { (origin, settings) ->
            val site = SiteOrigin.of(origin) ?: return@mapNotNull null
            SiteSettingsEntry(
                site,
                settings.mapNotNull { row -> SiteSetting.fromKey(row.setting)?.let { it to row.enabled } }.toMap(),
                zoom = settings.firstOrNull { it.setting == ZOOM }?.level?.takeIf(Zoom::isLevel),
            )
        }
    }

    /** For every Profile, the zoom of each site it zoomed, in percent (SPEC, "Zoom"). */
    fun zooms(): Flow<Map<ProfileId, Map<SiteOrigin, Int>>> = dao.observeAll(ZOOM).map { rows ->
        rows.groupBy { ProfileId(it.profileId.toString()) }.mapValues { (_, sites) ->
            sites.mapNotNull { row -> SiteOrigin.of(row.origin)?.let { site -> row.level?.takeIf(Zoom::isLevel)?.let { site to it } } }.toMap()
        }
    }

    /** Keeps [percent] as [origin]'s zoom, or forgets its zoom at 100%. Nothing is kept for a deleted Profile. */
    suspend fun setZoom(profile: ProfileId, origin: SiteOrigin, percent: Int) {
        if (percent == Zoom.DEFAULT || !Zoom.isLevel(percent)) return dao.delete(profile.rowId, origin.text, ZOOM)
        dao.set(SiteSettingEntity(profile.rowId, origin.text, ZOOM, enabled = true, level = percent))
    }

    /** For every Profile, its sites that have [setting] on, such as those that get their desktop version. */
    fun sitesOn(setting: SiteSetting): Flow<Map<ProfileId, Set<SiteOrigin>>> = dao.observeOn(setting.key).map { rows ->
        rows.groupBy { ProfileId(it.profileId.toString()) }.mapValues { (_, sites) -> sites.mapNotNull { SiteOrigin.of(it.origin) }.toSet() }
    }

    /** For every Profile, what each site it set [setting] for has: on or off. */
    fun choices(setting: SiteSetting): Flow<Map<ProfileId, Map<SiteOrigin, Boolean>>> = dao.observeAll(setting.key).map { rows ->
        rows.groupBy { ProfileId(it.profileId.toString()) }
            .mapValues { (_, sites) -> sites.mapNotNull { row -> SiteOrigin.of(row.origin)?.let { it to row.enabled } }.toMap() }
    }

    /** For every Profile, its sites that have [setting] off, such as those whose scripts don't run. */
    fun sitesOff(setting: SiteSetting): Flow<Map<ProfileId, Set<SiteOrigin>>> = dao.observeAll(setting.key).map { rows ->
        rows.filter { !it.enabled }.groupBy { ProfileId(it.profileId.toString()) }
            .mapValues { (_, sites) -> sites.mapNotNull { SiteOrigin.of(it.origin) }.toSet() }
    }

    /** What [profile] keeps for [setting] on [origin]: true (allowed), false (blocked), or null (unset). */
    suspend fun get(profile: ProfileId, origin: SiteOrigin, setting: SiteSetting): Boolean? =
        dao.get(profile.rowId, origin.text, setting.key)

    /** Keeps [enabled] for [setting] on [origin]. Nothing is kept for a deleted Profile. */
    suspend fun set(profile: ProfileId, origin: SiteOrigin, setting: SiteSetting, enabled: Boolean) {
        dao.set(SiteSettingEntity(profile.rowId, origin.text, setting.key, enabled))
    }

    /** Unsets [setting] on [origin]: a permission is asked for again. */
    suspend fun reset(profile: ProfileId, origin: SiteOrigin, setting: SiteSetting) =
        dao.delete(profile.rowId, origin.text, setting.key)

    /** Unsets every setting of every site of [profile]. */
    suspend fun resetAll(profile: ProfileId) = dao.deleteAll(profile.rowId)

    private val ProfileId.rowId: Long get() = value.toLong()

    companion object {
        /** The key of a site's zoom, which keeps its percentage beside it. */
        const val ZOOM = "zoom"
    }
}
