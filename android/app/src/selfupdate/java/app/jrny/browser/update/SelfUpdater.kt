package app.jrny.browser.update

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.edit
import app.jrny.browser.BuildConfig
import app.jrny.browser.JrnyApplication
import app.jrny.browser.engine.Engine
import app.jrny.browser.engine.ReleaseAsset
import app.jrny.browser.engine.await
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.WebRequest
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant

/** The GitHub build's installer of Okapi's own new versions (ADR 0020). */
fun appUpdater(context: Context, scope: CoroutineScope, server: String): AppUpdater? = SelfUpdater(context.applicationContext, scope, server)

/**
 * Downloads a newer Okapi from its GitHub release, checks it, and hands it to Android's
 * PackageInstaller, which asks the person (ADR 0020).
 *
 * The file waits in Okapi's own storage, which no other app can write, and is checked there:
 * its digest from the release list, then, as Android's parser reads it, the same application ID,
 * the signer of this copy, a higher version code, the version its release names, a minimum Android this device meets, and no
 * debuggable build ([UpdateVerdict]). Just before it installs, Okapi writes the file into the
 * installer's session and checks that what sits there, the bytes Android installs, has the SHA-256
 * the file had when it was checked. Nothing of a version is kept once it is installed or refused.
 *
 * [server] replaces GitHub only in tests and in a debug build made with -PupdateServer.
 */
class SelfUpdater(
    private val context: Context,
    private val scope: CoroutineScope,
    private val server: String = "",
    private val fetch: suspend (String) -> Fetched = { engineFetch(context, it) },
    private val now: () -> Instant = Instant::now,
    /** Whether Android lets Okapi install apps; Android ends the process when the person changes it. */
    private val mayInstall: () -> Boolean = { context.packageManager.canRequestPackageInstalls() },
) : AppUpdater {
    private val dir = File(context.noBackupFilesDir, "update")
    // Android's parser reads a file by its name too, so both end in .apk.
    private val part = File(dir, "download.apk")
    private val ready = File(dir, "ready.apk")
    private val prefs = context.getSharedPreferences("update", Context.MODE_PRIVATE)
    private val installer get() = context.packageManager.packageInstaller

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    override val state: StateFlow<UpdateState> = _state.asStateFlow()

    private var job: Job? = null

    /** Android's own screen that asks whether to install, while it waits for the person. */
    private var confirm: Intent? = null

    override val managedBy: String? by lazy { managerOf(context) }

    init {
        tidy()
    }

    /**
     * At the first use in a process: what a process that Android ended left behind goes. A
     * download cut short is deleted; a session not yet handed to Android is abandoned (from Android
     * 12, one Android is asking about stays, since the person may still answer); a version that is
     * ready stays ready unless this copy is that version or newer, after an update.
     */
    private fun tidy() {
        part.delete()
        val sessions = runCatching { installer.mySessions }.getOrDefault(emptyList())
        for (session in sessions) {
            val asking = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && session.isCommitted
            if (!asking) runCatching { installer.abandonSession(session.sessionId) }
        }
        val version = prefs.getString(READY_VERSION, null)
        val code = prefs.getLong(READY_CODE, 0)
        if (version != null && ready.exists() && code > ownVersionCode()) {
            _state.value = UpdateState.Ready(version)
        } else {
            // A version this copy handed to Android, and now is: Android installed it and ended the
            // process, so the installer's answer never came. It is said once (SPEC, "About").
            val installed = prefs.getString(SESSION_VERSION, null)?.takeIf { code in 1..ownVersionCode() }
            if (installed != null) {
                forgetSession()
                _state.value = UpdateState.Installed(installed)
            }
            forgetReady()
        }
    }

    /** The room Android can give Okapi's storage, counting caches it would clear for it. */
    private fun room(): Long = runCatching {
        val storage = context.getSystemService(android.os.storage.StorageManager::class.java)
        storage.getAllocatableBytes(storage.getUuidForPath(dir))
    }.getOrElse { dir.usableSpace }

    private fun ownVersionCode(): Long = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode

    override fun mayInstallApps(): Boolean = mayInstall()

    override fun download(version: String, asset: ReleaseAsset, byTap: Boolean) {
        if (managedBy != null || job?.isActive == true) return
        when (val shown = _state.value) {
            is UpdateState.Downloading, is UpdateState.Confirming -> return
            is UpdateState.Ready -> if (shown.version == version) return
            else -> Unit
        }
        // A version that waits after a full disk needs no second download.
        if (prefs.getString(READY_VERSION, null) == version && ready.exists()) {
            _state.value = UpdateState.Ready(version)
            return
        }
        if (!byTap) {
            if (version in skipped()) return
            if (now().toEpochMilli() < prefs.getLong(NEXT_AUTO, 0)) return
        }
        job = scope.launch {
            dir.mkdirs()
            val needed = asset.size * 2 + ROOM_TO_SPARE
            if (room() < needed) return@launch failed(version, UpdateFailure.NoRoom, byTap, needed)
            forgetReady()
            _state.value = UpdateState.Downloading(version, 0, asset.size)
            var shownPercent = -1L
            val result = withContext(Dispatchers.IO) {
                UpdateDownload(hosts(), fetch).into(addressOf(version), asset, part) { done, total ->
                    val percent = done * 100 / total
                    if (percent != shownPercent) {
                        shownPercent = percent
                        _state.value = UpdateState.Downloading(version, done, total)
                    }
                }
            }
            when (result) {
                is Downloaded.Done -> {
                    val refusal = withContext(Dispatchers.IO) { check(part, version) }
                    if (refusal != null) {
                        part.delete()
                        return@launch failed(version, UpdateFailure.NotInstallable, byTap)
                    }
                    if (!part.renameTo(ready)) return@launch failed(version, UpdateFailure.NoRoom, byTap, needed)
                    prefs.edit {
                        putString(READY_VERSION, version)
                        putLong(READY_CODE, versionCodeOf(ready))
                        putString(READY_SHA256, result.sha256)
                    }
                    _state.value = UpdateState.Ready(version)
                }
                is Downloaded.Failed -> {
                    part.delete()
                    val why = when (result.why) {
                        DownloadFailure.Network, DownloadFailure.Truncated, DownloadFailure.TooManyRedirects -> UpdateFailure.Network
                        DownloadFailure.NoRoom -> UpdateFailure.NoRoom
                        DownloadFailure.WrongHost, DownloadFailure.TooLarge, DownloadFailure.WrongDigest -> UpdateFailure.NotInstallable
                    }
                    failed(version, why, byTap, needed)
                }
            }
        }
    }

    /**
     * Ends [version] with [why]. Nothing of it is kept but, after a full disk, a file that is
     * ready. A refused file isn't downloaded again by itself, and by itself Okapi tries again a day
     * after any failure, so failures never loop.
     */
    private fun failed(version: String, why: UpdateFailure, byTap: Boolean, needed: Long = 0) {
        part.delete()
        if (why != UpdateFailure.NoRoom) forgetReady()
        prefs.edit {
            if (why == UpdateFailure.NotInstallable || why == UpdateFailure.Declined || why == UpdateFailure.Android) putStringSet(SKIP_AUTO, skipped() + version)
            if (!byTap) putLong(NEXT_AUTO, (now() + RETRY_AFTER).toEpochMilli())
        }
        _state.value = UpdateState.Failed(version, why, needed.takeIf { why == UpdateFailure.NoRoom } ?: 0)
    }

    override fun cancel() {
        val version = (_state.value as? UpdateState.Downloading)?.version ?: return
        val running = job
        _state.value = UpdateState.Idle
        // Stopped by the person, it doesn't start again by itself for this version.
        prefs.edit { putStringSet(SKIP_AUTO, skipped() + version) }
        scope.launch {
            running?.cancelAndJoin()
            part.delete()
        }
    }

    override fun acknowledge() {
        if (_state.value is UpdateState.Installed) _state.value = UpdateState.Idle
    }

    override fun install() {
        when (val shown = _state.value) {
            is UpdateState.Confirming -> confirm?.let(::ask)
            is UpdateState.Ready -> {
                // At once, so a second tap before the session is made opens no second session.
                _state.value = UpdateState.Confirming(shown.version)
                scope.launch { commit(shown.version) }
            }
            else -> Unit
        }
    }

    private suspend fun commit(version: String) {
        val outcome = withContext(Dispatchers.IO) {
            when (val staged = stage()) {
                is Staged.Refused -> staged.why
                is Staged.Session -> try {
                    installer.openSession(staged.id).use { session ->
                        // The file stays until Android installs it, so a person who first had to allow
                        // Okapi to install apps doesn't download it again (ADR 0020).
                        prefs.edit {
                            putInt(SESSION, staged.id)
                            putString(SESSION_VERSION, version)
                            putBoolean(SESSION_NEEDED_GRANT, !mayInstallApps())
                        }
                        session.commit(resultFor(staged.id).intentSender)
                    }
                    null
                } catch (e: Exception) {
                    runCatching { installer.abandonSession(staged.id) }
                    forgetSession()
                    UpdateFailure.Android
                }
            }
        }
        if (outcome != null) failed(version, outcome, byTap = true, needed = ready.length() + ROOM_TO_SPARE)
    }

    /** A session that holds the checked file, or why there is none. */
    sealed interface Staged {
        data class Session(val id: Int) : Staged
        data class Refused(val why: UpdateFailure) : Staged
    }

    /**
     * Writes the file that is ready into a new installer session and compares the SHA-256 of what
     * sits there, which is what Android installs, with the one the file had when it was checked
     * after the download. A file that changed while it waited goes no further. The session isn't
     * committed yet.
     */
    fun stage(): Staged {
        val sha256 = prefs.getString(READY_SHA256, null)
        if (sha256 == null || !ready.exists()) return Staged.Refused(UpdateFailure.NotInstallable)
        var id = -1
        return try {
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                setSize(ready.length())
                setInstallReason(PackageManager.INSTALL_REASON_USER)
                // Android always asks the person, even though Okapi installed the copy it updates.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
            }
            id = installer.createSession(params)
            installer.openSession(id).use { session ->
                session.openWrite(APK_NAME, 0, ready.length()).use { output ->
                    ready.inputStream().use { it.copyTo(output, 64 * 1024) }
                    session.fsync(output)
                }
                // What Android installs is what sits in the session now: those bytes are checked.
                if (session.openRead(APK_NAME).use(::sha256Of) != sha256) {
                    session.abandon()
                    return Staged.Refused(UpdateFailure.NotInstallable)
                }
            }
            Staged.Session(id)
        } catch (e: IOException) {
            if (id >= 0) runCatching { installer.abandonSession(id) }
            Staged.Refused(if (UpdateDownload.noRoom(e)) UpdateFailure.NoRoom else UpdateFailure.Android)
        } catch (e: SecurityException) {
            if (id >= 0) runCatching { installer.abandonSession(id) }
            Staged.Refused(UpdateFailure.Android)
        }
    }

    /**
     * What Android's installer says of the session, through [InstallResultReceiver]. Only the
     * session this copy committed counts.
     */
    fun result(intent: Intent) {
        val id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        if (id < 0 || id != prefs.getInt(SESSION, -1)) return
        val version = prefs.getString(SESSION_VERSION, null) ?: return
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val asking = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                } ?: return
                confirm = asking
                _state.value = UpdateState.Confirming(version)
                ask(asking)
            }
            PackageInstaller.STATUS_SUCCESS -> {
                forgetSession()
                forgetReady()
                _state.value = UpdateState.Installed(version)
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                // Android ends the session, and the process, once the person allows Okapi to install
                // apps. The file that waits is installed on the next tap; only a "no" deletes it.
                val granted = prefs.getBoolean(SESSION_NEEDED_GRANT, false) && mayInstallApps()
                forgetSession()
                if (granted && ready.exists()) _state.value = UpdateState.Ready(version) else failed(version, UpdateFailure.Declined, byTap = true)
            }
            PackageInstaller.STATUS_FAILURE_STORAGE -> {
                forgetSession()
                failed(version, UpdateFailure.NoRoom, byTap = true)
            }
            else -> {
                forgetSession()
                failed(version, UpdateFailure.Android, byTap = true)
            }
        }
    }

    /** Opens Android's screen that asks the person, from the window they just tapped in. */
    private fun ask(intent: Intent) {
        runCatching { context.startActivity(Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /**
     * The versions Okapi doesn't download again by itself: refused by the person or by a check,
     * or cancelled. The newest few are kept, so a release list that names one bad version after
     * another still never makes Okapi loop.
     */
    private fun skipped(): Set<String> = prefs.getStringSet(SKIP_AUTO, null).orEmpty().mapNotNull { v -> app.jrny.browser.engine.AppVersion.parse(v) }
        .sortedDescending().take(MAX_SKIPPED - 1).map { it.toString() }.toSet()

    private fun forgetSession() {
        confirm = null
        prefs.edit {
            remove(SESSION)
            remove(SESSION_VERSION)
            remove(SESSION_NEEDED_GRANT)
        }
    }

    private fun forgetReady() {
        ready.delete()
        prefs.edit {
            remove(READY_VERSION)
            remove(READY_CODE)
            remove(READY_SHA256)
        }
    }

    /**
     * The result goes to [InstallResultReceiver] by its class, in this app only. The installer
     * writes the status into it, so from Android 12 it has to be mutable; a mutable PendingIntent
     * with an explicit component is the narrowest the API allows, and no other app can send to
     * the receiver, which isn't exported.
     */
    @SuppressLint("UnspecifiedImmutableFlag")
    private fun resultFor(id: Int): PendingIntent {
        val intent = Intent(context, InstallResultReceiver::class.java).setPackage(context.packageName).setAction(RESULT_ACTION)
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutable)
    }

    /** Why [file], downloaded as [version], can't update this copy, or null when it can. */
    fun check(file: File, version: String): Refusal? {
        val packages = context.packageManager
        val apk = factsOf(packages, file)
        val own = factsOf(packages.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)) ?: return Refusal.NotAnApp
        return UpdateVerdict.refusal(apk, own, Build.VERSION.SDK_INT, version)
    }

    private fun versionCodeOf(file: File): Long = context.packageManager.getPackageArchiveInfo(file.path, 0)?.longVersionCode ?: 0

    private fun hosts(): Set<String> = if (server.isEmpty()) UpdateDownload.GITHUB_HOSTS else setOfNotNull(runCatching { URI(server).host }.getOrNull())

    /** The fixed address of [version]'s file for this build. Nothing in the release list can change it. */
    private fun addressOf(version: String): String = "${server.ifEmpty { REPOSITORY }}/releases/download/v$version/${BuildConfig.UPDATE_ASSET}"

    companion object {
        const val REPOSITORY = "https://github.com/cylim/android-browser"
        const val RESULT_ACTION = "app.jrny.browser.update.RESULT"
        private const val APK_NAME = "base.apk"

        /** Room for the file and Android's copy of it, and some more. */
        private const val ROOM_TO_SPARE = 50L * 1024 * 1024

        /** By itself, Okapi tries again this long after a failed download. */
        val RETRY_AFTER: Duration = Duration.ofDays(1)

        private const val READY_VERSION = "ready_version"
        private const val READY_CODE = "ready_code"
        private const val READY_SHA256 = "ready_sha256"
        private const val SESSION = "session"
        private const val SESSION_VERSION = "session_version"
        private const val SESSION_NEEDED_GRANT = "session_needed_grant"
        private const val SKIP_AUTO = "skip_auto"
        private const val NEXT_AUTO = "next_auto"
        private const val MAX_SKIPPED = 32

        /**
         * Stores and apps that keep other apps up to date, by the names they show. A copy one of
         * them installed or owns updates through it, not through Okapi (ADR 0020).
         */
        val STORES = mapOf(
            "com.android.vending" to "Google Play",
            "org.fdroid.fdroid" to "F-Droid",
            "org.fdroid.basic" to "F-Droid",
            "com.looker.droidify" to "Droid-ify",
            "com.machiav3lli.fdroid" to "Neo Store",
            "dev.imranr.obtainium" to "Obtainium",
            "dev.imranr.obtainium.fdroid" to "Obtainium",
            "com.aurora.store" to "Aurora Store",
            "app.accrescent.client" to "Accrescent",
            "com.sec.android.app.samsungapps" to "Galaxy Store",
            "com.huawei.appmarket" to "AppGallery",
            "com.amazon.venezia" to "Amazon Appstore",
        )

        /** The store that installed this copy or owns its updates (Android 14), by its name, or null. */
        fun managerOf(context: Context): String? = runCatching {
            val packages = context.packageManager
            val own = context.packageName
            val (installer, owner) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val source = packages.getInstallSourceInfo(own)
                source.installingPackageName to (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) source.updateOwnerPackageName else null)
            } else {
                @Suppress("DEPRECATION") packages.getInstallerPackageName(own) to null
            }
            owner?.takeIf { it != own }?.let { return@runCatching STORES[it] ?: it }
            installer?.let(STORES::get)
        }.getOrNull()

        /**
         * What Android's parser reads from [file], or null when it can't read it as a signed app.
         * Some builds of Android 10 check a file's signature only when asked for it the older way,
         * and give no signer for [PackageManager.GET_SIGNING_CERTIFICATES] alone, so every update
         * was refused there. Asked both ways, they give the signers the newer way.
         */
        @Suppress("DEPRECATION")
        @SuppressLint("PackageManagerGetSignatures") // The older answer itself is never read.
        fun factsOf(packages: PackageManager, file: File): ApkFacts? {
            val older = if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) PackageManager.GET_SIGNATURES else 0
            return factsOf(packages.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES or older))
        }

        /** What Android's parser read of [info], or null when it read nothing or no signer. */
        fun factsOf(info: PackageInfo?): ApkFacts? {
            val signing = info?.signingInfo ?: return null
            val application = info.applicationInfo ?: return null
            val current = signing.apkContentsSigners.orEmpty().map { sha256Of(it.toByteArray()) }.toSet()
            val history = if (signing.hasMultipleSigners()) emptyList() else signing.signingCertificateHistory.orEmpty().map { sha256Of(it.toByteArray()) }
            return ApkFacts(
                packageName = info.packageName,
                versionCode = info.longVersionCode,
                versionName = info.versionName,
                minSdk = application.minSdkVersion,
                debuggable = application.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0,
                signers = Signers(current, history),
            )
        }

        fun sha256Of(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        fun sha256Of(input: InputStream): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        /**
         * Asks [address] through the engine's own network stack, as the release check does:
         * Mozilla's certificate list checks the connection and Secure DNS looks the host up. No
         * cookies, no cache, no redirect followed by the engine, the user agent `Okapi` and the
         * language `en`: the request tells GitHub only which file is downloaded, from which IP address.
         */
        suspend fun engineFetch(context: Context, address: String): Fetched {
            val request = WebRequest.Builder(address)
                .header("User-Agent", "Okapi")
                .header("Accept", "application/octet-stream")
                .header("Accept-Language", "en")
                .cacheMode(WebRequest.CACHE_MODE_NO_STORE)
                .build()
            // The flags are bits to combine, as GeckoView's documentation says, though its IntDef doesn't mark them so.
            @SuppressLint("WrongConstant")
            val flags = GeckoWebExecutor.FETCH_FLAGS_ANONYMOUS or GeckoWebExecutor.FETCH_FLAGS_PRIVATE or GeckoWebExecutor.FETCH_FLAGS_NO_REDIRECTS
            val response = try {
                withTimeoutOrNull(ANSWER_TIMEOUT_MS) { withContext(Dispatchers.Main) { GeckoWebExecutor(Engine.runtime(context)).fetch(request, flags).await() } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw IOException(e)
            } ?: throw IOException("No answer from $address")
            response.setReadTimeoutMillis(READ_TIMEOUT_MS)
            return Fetched(response.statusCode, response.headers, response.body)
        }

        private const val ANSWER_TIMEOUT_MS = 30_000L
        private const val READ_TIMEOUT_MS = 60_000L
    }
}

/** Android's installer's word on a session, which it sends to this app only (ADR 0020). */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != SelfUpdater.RESULT_ACTION) return
        ((context.applicationContext as JrnyApplication).services.updater as? SelfUpdater)?.result(intent)
    }
}
