package app.jrny.browser.engine

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import app.jrny.browser.readAtMost
import app.jrny.browser.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.WebRequest
import java.time.Duration
import java.time.Instant

/** A version of Okapi as a release names it, such as `v0.2.0`: three numbers. */
data class AppVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<AppVersion> {
    override fun compareTo(other: AppVersion): Int = compareValuesBy(this, other, AppVersion::major, AppVersion::minor, AppVersion::patch)

    override fun toString() = "$major.$minor.$patch"

    companion object {
        private val PATTERN = Regex("v?(\\d{1,6})\\.(\\d{1,6})\\.(\\d{1,6})")

        /** The version [text] names, or null when it isn't three numbers. */
        fun parse(text: String): AppVersion? = PATTERN.matchEntire(text)?.groupValues?.let { AppVersion(it[1].toInt(), it[2].toInt(), it[3].toInt()) }
    }
}

/**
 * The file of a release that fits this build, as the release list describes it (ADR 0020): its
 * [size] in bytes, and its SHA-256 [sha256] in lowercase hex where GitHub gives one. Okapi
 * downloads it only from the fixed address of its release, never from an address in the answer.
 */
@Serializable
data class ReleaseAsset(val size: Long, val sha256: String? = null)

/** What Okapi's release list answered (ADR 0016). */
sealed interface ReleaseAnswer {
    /**
     * The latest release is [version]; [newerEngine] when its notes name a GeckoView built after
     * this app's; [asset] is its file for this build, when it has one.
     */
    data class Latest(val version: AppVersion, val newerEngine: Boolean, val asset: ReleaseAsset? = null) : ReleaseAnswer

    /** No release is published yet. */
    data object NoRelease : ReleaseAnswer

    /** GitHub limits how often it answers: ask again no sooner than [retryAfter]. */
    data class Limited(val retryAfter: Duration) : ReleaseAnswer

    /** Anything else: an error, no answer, or one that isn't a release this version can read. */
    data object Unreadable : ReleaseAnswer
}

/** Reads GitHub's answer for Okapi's latest release. Nothing of it is shown but the version's three numbers. */
object ReleaseList {
    const val ADDRESS = "https://api.github.com/repos/cylim/android-browser/releases/latest"

    /** A release with its notes and assets is a few kilobytes. A longer answer is cut, and then unreadable. */
    const val MAX_BYTES = 256 * 1024

    /** No release file of Okapi's is larger: the arm64 APK is about 105 MB, with GeckoView. */
    const val MAX_ASSET_BYTES = 300L * 1024 * 1024

    private val SHA256 = Regex("sha256:([0-9a-f]{64})")

    /** The engine as the release notes name it, with its Maven version: `GeckoView 162.0.20261218144139` (docs/engine-releases.md). */
    private val ENGINE = Regex("GeckoView \\d{2,4}\\.\\d{1,4}\\.(\\d{14})\\b")

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * The answer with HTTP [status], its `Retry-After` header [retryAfter] in seconds, and [body],
     * for an app whose engine has the build ID [ownBuild] and whose file in a release is named
     * [assetName]. A build ID is a time, `yyyyMMddHHmmss`, so a later one compares greater as text.
     */
    fun read(status: Int, retryAfter: String?, body: String, ownBuild: String, assetName: String = ""): ReleaseAnswer = when (status) {
        200 -> release(body, ownBuild, assetName)
        404 -> ReleaseAnswer.NoRelease
        // GitHub answers 403 or 429 to a client over its limit of 60 an hour.
        403, 429 -> ReleaseAnswer.Limited(Duration.ofSeconds(retryAfter?.trim()?.toLongOrNull()?.coerceIn(0, MAX_WAIT.seconds) ?: 0))
        else -> ReleaseAnswer.Unreadable
    }

    private fun release(body: String, ownBuild: String, assetName: String): ReleaseAnswer {
        val release = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return ReleaseAnswer.Unreadable
        fun text(name: String) = (release[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
        fun flag(name: String) = (release[name] as? JsonPrimitive)?.booleanOrNull ?: false
        if (flag("draft") || flag("prerelease")) return ReleaseAnswer.Unreadable
        val version = text("tag_name")?.let(AppVersion::parse) ?: return ReleaseAnswer.Unreadable
        val engine = ENGINE.findAll(text("body").orEmpty().take(MAX_BYTES)).maxOfOrNull { it.groupValues[1] }
        return ReleaseAnswer.Latest(version, newerEngine = engine != null && engine > ownBuild, asset = asset(release, assetName))
    }

    /**
     * The release's file named [name], with its size and, where GitHub gives one, its digest. A
     * size of none or of more than [MAX_ASSET_BYTES] is no file to download.
     */
    private fun asset(release: JsonObject, name: String): ReleaseAsset? {
        if (name.isEmpty()) return null
        val assets = release["assets"] as? kotlinx.serialization.json.JsonArray ?: return null
        val asset = assets.filterIsInstance<JsonObject>().singleOrNull { (it["name"] as? JsonPrimitive)?.takeIf { p -> p.isString }?.content == name } ?: return null
        val size = (asset["size"] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toLongOrNull()?.takeIf { it in 1..MAX_ASSET_BYTES } ?: return null
        val digest = (asset["digest"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { SHA256.matchEntire(it)?.groupValues?.get(1) }
        return ReleaseAsset(size, digest)
    }

    /** However long GitHub asks Okapi to wait, it asks again within a week. */
    val MAX_WAIT: Duration = Duration.ofDays(7)
}

/**
 * What the last answer from the release list said, kept between starts: when it came
 * ([answeredAt], in milliseconds), and the [version] newer than this app's that it named, with
 * whether that one has a [newerEngine], and its file for this build ([asset]). No [version] means
 * there was none: this one is the latest, or there is no release yet.
 */
@Serializable
data class KnownRelease(val answeredAt: Long, val version: String? = null, val newerEngine: Boolean = false, val asset: ReleaseAsset? = null)

/**
 * The person's own check for new versions (SPEC, "About"; ADR 0016). While "Check for new versions"
 * is on, and only while the app is in use, it asks the release list at most once a day, and never
 * while the device has no network. It downloads nothing. [ask] asks the list; [online] says
 * whether Android has a network.
 */
class ReleaseCheck(
    private val store: SettingsRepository,
    private val ask: suspend () -> ReleaseAnswer,
    private val online: () -> Boolean,
    private val own: AppVersion?,
) {
    // A version this copy already is, as right after an update, is no newer one: About, the bar
    // and the installer all read this one value.
    private val _known = MutableStateFlow(store.knownRelease?.let(::newerOnly))

    /** The last answer, or null before the first. */
    val known: StateFlow<KnownRelease?> = _known.asStateFlow()

    /**
     * Asks the release list, if the check is on, a day has passed since it last asked, and the
     * device is online. Called on the main thread: the next time to ask is set before the request
     * goes, so a second call meanwhile returns at once, and a process that dies mid-request
     * waits its day too.
     */
    suspend fun askIfDue(now: Instant = Instant.now()) {
        if (!store.settings.value.checkForUpdates) return
        val next = store.nextReleaseAsk
        if (next != null && now < next) return
        if (!online()) return
        store.nextReleaseAsk = now + EVERY
        when (val answer = ask()) {
            is ReleaseAnswer.Latest -> {
                val newer = own != null && answer.version > own
                remember(KnownRelease(now.toEpochMilli(), answer.version.takeIf { newer }?.toString(), answer.newerEngine, answer.asset.takeIf { newer }))
            }
            ReleaseAnswer.NoRelease -> remember(KnownRelease(now.toEpochMilli()))
            is ReleaseAnswer.Limited -> store.nextReleaseAsk = now + maxOf(EVERY, answer.retryAfter)
            ReleaseAnswer.Unreadable -> Unit
        }
    }

    private fun newerOnly(known: KnownRelease): KnownRelease {
        val named = known.version?.let(AppVersion::parse)
        return if (known.version == null || (own != null && named != null && named > own)) known else known.copy(version = null, asset = null)
    }

    private fun remember(known: KnownRelease) {
        store.knownRelease = known
        _known.value = known
    }

    companion object {
        /** At most once a day. */
        val EVERY: Duration = Duration.ofDays(1)
    }
}

/**
 * Asks GitHub for Okapi's latest release through the engine's own network stack, as search
 * suggestions do: certificates are checked against Mozilla's list and Secure DNS looks the host
 * up. The request carries no cookies and no identifier: its user agent is only "Okapi", it names
 * no language, nothing of it is cached, and it follows no redirect.
 */
class HttpReleaseList(private val context: Context, private val address: String = ReleaseList.ADDRESS, private val assetName: String = "") {

    suspend fun ask(): ReleaseAnswer {
        if (!allowed(address)) return ReleaseAnswer.Unreadable
        return runCatching {
            withTimeoutOrNull(TIMEOUT_MS) {
                val request = WebRequest.Builder(address)
                    .header("User-Agent", "Okapi")
                    .header("Accept", "application/vnd.github+json")
                    .header("Accept-Language", "en")
                    .cacheMode(WebRequest.CACHE_MODE_NO_STORE)
                    .build()
                // The flags are bits to combine, as GeckoView's documentation says, though its IntDef doesn't mark them so.
                @SuppressLint("WrongConstant")
                val flags = GeckoWebExecutor.FETCH_FLAGS_ANONYMOUS or GeckoWebExecutor.FETCH_FLAGS_PRIVATE or GeckoWebExecutor.FETCH_FLAGS_NO_REDIRECTS
                val response = withContext(Dispatchers.Main) { GeckoWebExecutor(Engine.runtime(context)).fetch(request, flags).await() }
                    ?: return@withTimeoutOrNull ReleaseAnswer.Unreadable
                val body = withContext(Dispatchers.IO) { response.body?.use { it.readAtMost(ReleaseList.MAX_BYTES + 1) } ?: ByteArray(0) }
                if (body.size > ReleaseList.MAX_BYTES) return@withTimeoutOrNull ReleaseAnswer.Unreadable
                ReleaseList.read(response.statusCode, response.headers.entries.firstOrNull { it.key.equals("Retry-After", ignoreCase = true) }?.value, body.toString(Charsets.UTF_8), org.mozilla.geckoview.BuildConfig.MOZ_APP_BUILDID, assetName)
            } ?: ReleaseAnswer.Unreadable
        }.getOrDefault(ReleaseAnswer.Unreadable)
    }

    companion object {
        private const val TIMEOUT_MS = 20_000L

        /** Only `https`, and `http` to this device itself, as tests use. */
        fun allowed(address: String): Boolean {
            val uri = runCatching { java.net.URI(address) }.getOrNull() ?: return false
            return uri.scheme == "https" || (uri.scheme == "http" && uri.host in setOf("127.0.0.1", "localhost", "[::1]"))
        }

        /** Whether Android has a network for the app now. */
        fun online(context: Context): Boolean = runCatching { context.applicationContext.getSystemService(ConnectivityManager::class.java).activeNetwork != null }.getOrDefault(true)
    }
}
