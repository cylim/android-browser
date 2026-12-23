package app.jrny.browser.engine

import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * How old the engine in this version of Okapi is, from the build ID GeckoView carries. Okapi
 * doesn't update itself, so once its engine is old it says that newer versions with security fixes
 * may be out (SPEC, "About"). It asks no server: the date is in the app.
 */
object EngineAge {
    /** Mozilla has shipped a GeckoView build at most 19 days after the one before; 28 leaves a margin. */
    private val OLD_AFTER: Duration = Duration.ofDays(28)

    /** While the engine is old, the bar at start shows at most this often. */
    private val NOTICE_EVERY: Duration = Duration.ofDays(7)

    /** Where the newest version of Okapi is. */
    const val LATEST_RELEASE = "https://github.com/cylim/android-browser/releases/latest"

    private val BUILD_ID = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")

    /** When the engine in this app was built. */
    val builtAt: Instant? = builtAt(org.mozilla.geckoview.BuildConfig.MOZ_APP_BUILDID)

    /** The time a GeckoView build ID, such as `20261218144139`, names in UTC, or null when it names none. */
    fun builtAt(buildId: String): Instant? = runCatching { LocalDateTime.parse(buildId, BUILD_ID).toInstant(ZoneOffset.UTC) }.getOrNull()

    /** True when an engine built at [builtAt] is old at [now]. An unknown build date never is. */
    fun isOld(builtAt: Instant?, now: Instant): Boolean = builtAt != null && Duration.between(builtAt, now) > OLD_AFTER

    /** True when the bar at start should show: the engine is old, and the bar wasn't dismissed in the last week. */
    fun noticeDue(builtAt: Instant?, now: Instant, dismissedAt: Instant?): Boolean =
        isOld(builtAt, now) && (dismissedAt == null || Duration.between(dismissedAt, now) >= NOTICE_EVERY)
}
