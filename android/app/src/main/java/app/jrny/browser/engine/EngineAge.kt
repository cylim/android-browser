package app.jrny.browser.engine

import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * How old the engine in this version of Okapi is, from the build ID GeckoView carries. Okapi
 * doesn't update itself, so once its engine is old it says that newer versions with security fixes
 * may be out (SPEC, "About"). It asks no server: the date is in the app. The person's own check
 * for new versions ([ReleaseCheck]) can say more, and [UpdateNotice] chooses between the two.
 */
object EngineAge {
    /**
     * When the engine counts as old. Mozilla's Maven list of GeckoView release builds, read on
     * 2026-12-25, has 239 builds from 2022 on. The longest gap between two of them is 21.01 days:
     * 133.0.20241209150345 to 134.0.20241230151726. So 22 days after its build, a newer engine has
     * always been built: 22 > 21.01. Before 2022 the gaps ran to 28 days and more, under an older
     * schedule.
     *
     * Mozilla publishes a build some days after its build ID (162.0.20261204170453 came out 4 days
     * later), and over the new year longer: 134.0 above came out on 2025-01-07, 29.06 days after
     * 133.0 was built. So the notice says
     * newer versions "may" be out. With "Check for new versions" on, the list says so within a day
     * (ADR 0016).
     */
    private val OLD_AFTER: Duration = Duration.ofDays(22)

    /** While the engine is old, the bar at start shows at most this often. */
    val NOTICE_EVERY: Duration = Duration.ofDays(7)

    /** Where the newest version of Okapi is. */
    const val LATEST_RELEASE = "https://github.com/cylim/android-browser/releases/latest"

    private val BUILD_ID = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")

    /** When the engine in this app was built. */
    val builtAt: Instant? = builtAt(org.mozilla.geckoview.BuildConfig.MOZ_APP_BUILDID)

    /** The time a GeckoView build ID, such as `20261218144139`, names in UTC, or null when it names none. */
    fun builtAt(buildId: String): Instant? = runCatching { LocalDateTime.parse(buildId, BUILD_ID).toInstant(ZoneOffset.UTC) }.getOrNull()

    /** True when an engine built at [builtAt] is old at [now]. An unknown build date never is. */
    fun isOld(builtAt: Instant?, now: Instant): Boolean = builtAt != null && Duration.between(builtAt, now) > OLD_AFTER
}

/** What Settings → About and the bar at start say of a newer version (SPEC, "About"). */
sealed interface UpdateNotice {
    /** Nothing to say. */
    data object None : UpdateNotice

    /** The engine is old, and the release list names no newer version. */
    data object EngineOld : UpdateNotice

    /** The release list named [version], newer than this app, with a [newerEngine] or not. */
    data class Newer(val version: String, val newerEngine: Boolean) : UpdateNotice

    /** Okapi downloaded and checked [version], which waits for the person to install it (ADR 0020). */
    data class Ready(val version: String) : UpdateNotice

    /** Android installed [version], which Okapi downloaded: said once at the next start (ADR 0020). */
    data class Installed(val version: String) : UpdateNotice

    companion object {
        /**
         * What About says at [now], for an app of version [own] whose engine was built at
         * [builtAt], while the person's check is on ([checking]) with the last answer [known].
         * A version Okapi has just [installed] comes first, then one it has [ready] to install.
         */
        fun of(checking: Boolean, known: KnownRelease?, own: AppVersion?, builtAt: Instant?, now: Instant, ready: String? = null, installed: String? = null): UpdateNotice {
            if (installed != null) return Installed(installed)
            if (ready != null) return Ready(ready)
            if (checking && known != null) {
                val named = known.version?.let(AppVersion::parse)
                if (named != null && own != null && named > own) return Newer(named.toString(), known.newerEngine)
            }
            // An answer of no newer version never hides an old engine: it is unpatched all the same.
            return if (EngineAge.isOld(builtAt, now)) EngineOld else None
        }

        /**
         * What the bar at start says: [notice], unless the person dismissed the bar for that
         * version ([dismissedVersion]), or, for an old engine, in the last week ([dismissedAt]).
         */
        fun bar(notice: UpdateNotice, dismissedVersion: String?, dismissedAt: Instant?, now: Instant): UpdateNotice = when (notice) {
            is Newer -> if (notice.version == dismissedVersion) None else notice
            // Dismissed as out, a version still says once that it is ready.
            is Ready -> if (readyKey(notice.version) == dismissedVersion) None else notice
            // Dismissed, it is gone from the installer itself.
            is Installed -> notice
            EngineOld -> if (dismissedAt == null || Duration.between(dismissedAt, now) >= EngineAge.NOTICE_EVERY) EngineOld else None
            None -> None
        }

        /** What [bar]'s dismissal of a [Ready] version is kept as, apart from that version's [Newer]. */
        fun readyKey(version: String) = "ready:$version"
    }
}
