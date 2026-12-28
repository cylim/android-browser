package app.jrny.browser.update

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.BuildConfig
import app.jrny.browser.engine.Engine
import app.jrny.browser.engine.ReleaseAsset
import app.jrny.browser.engine.await
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.WebRequest
import java.io.File

/**
 * Okapi's installer of its own new versions (ADR 0020), against a server on the device that
 * stands in for GitHub, with small APKs the build makes and signs for this test
 * (`makeUpdateTestApks`): with this app's debug key, a key it rotated to, and a stranger's key.
 * No test commits a session, so nothing is installed.
 */
@RunWith(AndroidJUnit4::class)
class SelfUpdateTest {

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val packages = context.packageManager
    private val dir = File(context.noBackupFilesDir, "update")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Before
    @After
    fun forget() {
        dir.deleteRecursively()
        context.getSharedPreferences("update", Context.MODE_PRIVATE).edit().clear().commit()
        packages.packageInstaller.mySessions.forEach { runCatching { packages.packageInstaller.abandonSession(it.sessionId) } }
    }

    @After
    fun stop() = scope.cancel()

    private fun apk(name: String): ByteArray = InstrumentationRegistry.getInstrumentation().context.assets.open("update-test/$name.apk").use { it.readBytes() }

    private fun fileOf(bytes: ByteArray) = File(context.cacheDir, "update-test.apk").apply { writeBytes(bytes) }

    private fun factsOf(bytes: ByteArray): ApkFacts? = SelfUpdater.factsOf(packages.getPackageArchiveInfo(fileOf(bytes).path, PackageManager.GET_SIGNING_CERTIFICATES))

    private val own: ApkFacts = SelfUpdater.factsOf(packages.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES))!!

    private fun updater(server: FileServer) = runBlocking(Dispatchers.Main) { SelfUpdater(context, scope, server.url("")) }

    private fun address(version: String) = "/releases/download/v$version/${BuildConfig.UPDATE_ASSET}"

    private fun asset(bytes: ByteArray, digest: Boolean = true) = ReleaseAsset(bytes.size.toLong(), if (digest) SelfUpdater.sha256Of(bytes) else null)

    private fun SelfUpdater.ends(): UpdateState {
        val until = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < until) {
            val now = state.value
            if (now !is UpdateState.Downloading && now != UpdateState.Idle) return now
            Thread.sleep(50)
        }
        error("Still ${state.value}")
    }

    private fun SelfUpdater.download(version: String, asset: ReleaseAsset, byTap: Boolean = true) = runBlocking(Dispatchers.Main) { download(version, asset, byTap) }

    private companion object {
        /** The version the build gives each test APK newer than this copy. */
        const val NEWER = "9.0.0"
    }

    @Test
    fun eachFileIsCheckedAsAndroidsParserReadsIt() {
        // This debug build is debuggable, as each debug build is; a release build is not.
        assertTrue(own.debuggable)
        val release = own.copy(debuggable = false)
        val sdk = Build.VERSION.SDK_INT
        fun refusal(name: String, of: ApkFacts = own) = UpdateVerdict.refusal(factsOf(apk(name)), of, sdk, NEWER)

        assertNull(refusal("newer"))
        assertNull(refusal("newer", of = release))
        // The debug key rotated to a throwaway key, which Android allows from Android 9.
        assertNull(refusal("rotated", of = release))
        assertEquals(Refusal.NotNewer, refusal("same"))
        assertEquals(Refusal.OtherApp, refusal("other-app"))
        assertEquals(Refusal.OtherSigner, refusal("stranger"))
        assertEquals(Refusal.Debuggable, refusal("debuggable", of = release))
        assertNull(refusal("debuggable"))
        // Android's parser refuses an APK for a newer Android than it knows before Okapi's own check sees it.
        assertTrue(refusal("future") in setOf(Refusal.NotAnApp, Refusal.NeedsNewerAndroid))
        // A file cut short, or no APK at all.
        val newer = apk("newer")
        assertEquals(Refusal.NotAnApp, refusal(newer.copyOf(newer.size / 2)))
        assertEquals(Refusal.NotAnApp, UpdateVerdict.refusal(factsOf("not an app".toByteArray()), own, sdk, NEWER))
    }

    private fun refusal(bytes: ByteArray) = UpdateVerdict.refusal(factsOf(bytes), own, Build.VERSION.SDK_INT, NEWER)

    @Test
    fun aNewerVersionDownloadsIsCheckedAndGoesIntoASessionUnchanged() {
        val newer = apk("newer")
        FileServer(mapOf("/set" to FileServer.Answer.SetCookie, address("9.0.0") to FileServer.Answer.Redirect("/files/okapi"), "/files/okapi" to FileServer.Answer.Bytes(newer, length = false))).use { github ->
            // The engine's own store has a cookie for this server now, which a plain request sends back.
            runBlocking { withContext(Dispatchers.Main) { GeckoWebExecutor(Engine.runtime(context)).fetch(WebRequest(github.url("/set"))).await() } }
            val updater = updater(github)
            updater.download("9.0.0", asset(newer))
            assertEquals(UpdateState.Ready("9.0.0"), updater.ends())
            assertEquals(listOf("/set", address("9.0.0"), "/files/okapi"), github.requests.map { it.first })
            // The download tells the server nothing but which file: no cookie, the user agent "Okapi".
            for ((_, sent) in github.requests.drop(1)) {
                assertTrue(sent.toString(), sent.none { it.startsWith("Cookie:", ignoreCase = true) || it.startsWith("Referer:", ignoreCase = true) })
                assertEquals(sent.toString(), listOf("User-Agent: Okapi"), sent.filter { it.startsWith("User-Agent:", ignoreCase = true) })
            }

            // What waits is only in Okapi's own storage, and is what goes into the session.
            assertEquals(listOf("ready.apk"), dir.list()!!.toList())
            val staged = runBlocking(Dispatchers.IO) { updater.stage() } as SelfUpdater.Staged.Session
            val session = packages.packageInstaller.openSession(staged.id)
            assertEquals(SelfUpdater.sha256Of(newer), session.openRead("base.apk").use(SelfUpdater::sha256Of))
            session.abandon()

            // A ready file that changed while it waited goes no further, even one that would pass the checks.
            File(dir, "ready.apk").writeBytes(apk("rotated"))
            assertEquals(SelfUpdater.Staged.Refused(UpdateFailure.NotInstallable), runBlocking(Dispatchers.IO) { updater.stage() })
        }
    }

    @Test
    fun aWrongFileOrADroppedDownloadEndsClearlyAndKeepsNothing() {
        val newer = apk("newer")
        FileServer(
            mapOf(
                address("9.0.1") to FileServer.Answer.Bytes(apk("stranger")),
                address("9.0.2") to FileServer.Answer.Bytes(apk("same")),
                address("9.0.3") to FileServer.Answer.Bytes(newer, cutAt = newer.size / 2),
                address("9.0.5") to FileServer.Answer.Bytes(newer),
                address("9.0.6") to FileServer.Answer.Bytes(newer),
            ),
        ).use { github ->
            val updater = updater(github)
            // Signed by someone else, or not newer: refused and deleted.
            updater.download("9.0.1", asset(apk("stranger")))
            assertEquals(UpdateState.Failed("9.0.1", UpdateFailure.NotInstallable), updater.ends())
            updater.download("9.0.2", asset(apk("same")))
            assertEquals(UpdateState.Failed("9.0.2", UpdateFailure.NotInstallable), updater.ends())
            // Cut short: the connection, which the person may try again.
            updater.download("9.0.3", asset(newer, digest = false))
            assertEquals(UpdateState.Failed("9.0.3", UpdateFailure.Network), updater.ends())
            // Another file than the release list's digest names.
            updater.download("9.0.5", ReleaseAsset(newer.size.toLong(), "00".repeat(32)))
            assertEquals(UpdateState.Failed("9.0.5", UpdateFailure.NotInstallable), updater.ends())
            // A newer Okapi signed as this one, but of another version than the release it came as.
            updater.download("9.0.6", asset(newer))
            assertEquals(UpdateState.Failed("9.0.6", UpdateFailure.NotInstallable), updater.ends())
            assertTrue(dir.list().orEmpty().isEmpty())

            // No refused version is downloaded again by itself, whichever the list names next: no loop of failing downloads.
            val asked = github.requests.size
            updater.download("9.0.1", asset(apk("stranger")), byTap = false)
            updater.download("9.0.2", asset(apk("same")), byTap = false)
            updater.download("9.0.5", ReleaseAsset(newer.size.toLong(), "00".repeat(32)), byTap = false)
            Thread.sleep(500)
            assertEquals(asked, github.requests.size)
        }
        // A redirect to another host isn't followed.
        FileServer(mapOf()).use { other ->
            FileServer(mapOf(address("9.0.4") to FileServer.Answer.Redirect(other.otherHost("/okapi.apk")))).use { github ->
                val updater = updater(github)
                updater.download("9.0.4", asset(newer))
                assertEquals(UpdateState.Failed("9.0.4", UpdateFailure.NotInstallable), updater.ends())
                assertEquals(emptyList<String>(), other.requests.map { it.first })
            }
        }
    }

    @Test
    fun whatAnEndedProcessLeftIsTidiedAtTheNextStart() {
        dir.mkdirs()
        File(dir, "download.apk").writeBytes(ByteArray(1000))
        File(dir, "ready.apk").writeBytes(apk("same"))
        context.getSharedPreferences("update", Context.MODE_PRIVATE).edit()
            .putString("ready_version", "0.1.0").putLong("ready_code", own.versionCode).commit()
        val params = android.content.pm.PackageInstaller.SessionParams(android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val left = packages.packageInstaller.createSession(params)

        FileServer(mapOf()).use { github ->
            val updater = updater(github)
            assertEquals(UpdateState.Idle, updater.state.value)
            // Android drops an abandoned session from its list a moment later, on its own thread.
            val gone = (1..50).any { packages.packageInstaller.mySessions.none { it.sessionId == left } || run { Thread.sleep(100); false } }
            assertTrue(gone)
            // A ready version this copy already is, as after an update, goes too.
            assertTrue(dir.list().orEmpty().isEmpty())
        }
    }

    /**
     * Android installs the version Okapi handed it and ends the process before its answer comes:
     * the next start says once which version was installed, and nothing of the file is left.
     */
    @Test
    fun theStartAfterAnUpdateSaysOnceThatItWasInstalled() {
        dir.mkdirs()
        File(dir, "ready.apk").writeBytes(apk("same"))
        context.getSharedPreferences("update", Context.MODE_PRIVATE).edit()
            .putString("ready_version", "0.1.0").putLong("ready_code", own.versionCode)
            .putInt("session", 4242).putString("session_version", "0.1.0").commit()
        FileServer(mapOf()).use { github ->
            val updater = updater(github)
            assertEquals(UpdateState.Installed("0.1.0"), updater.state.value)
            assertTrue(dir.list().orEmpty().isEmpty())
            runBlocking(Dispatchers.Main) { updater.acknowledge() }
            assertEquals(UpdateState.Idle, updater.state.value)
            // Said once: the next start says nothing.
            assertEquals(UpdateState.Idle, updater(github).state.value)
        }
    }

    /** Android's answer that it installed the version, if it comes before the process ends, says so too. */
    @Test
    fun androidsAnswerThatItInstalledSaysSo() {
        FileServer(mapOf()).use { github ->
            val updater = updater(github)
            updater.answered(android.content.pm.PackageInstaller.STATUS_SUCCESS, needed = false)
            assertEquals(UpdateState.Installed(NEWER), updater.state.value)
        }
    }

    /** Android's word on the session Okapi committed, as [InstallResultReceiver] passes it on. */
    private fun SelfUpdater.answered(status: Int, needed: Boolean) {
        context.getSharedPreferences("update", Context.MODE_PRIVATE).edit()
            .putInt("session", 4242).putString("session_version", NEWER).putBoolean("session_needed_grant", needed).commit()
        val intent = android.content.Intent(SelfUpdater.RESULT_ACTION)
            .putExtra(android.content.pm.PackageInstaller.EXTRA_SESSION_ID, 4242)
            .putExtra(android.content.pm.PackageInstaller.EXTRA_STATUS, status)
        runBlocking(Dispatchers.Main) { result(intent) }
    }

    @Test
    fun allowingInstallsFirstKeepsTheFileAndANoDeletesIt() {
        val newer = apk("newer")
        FileServer(mapOf(address(NEWER) to FileServer.Answer.Bytes(newer))).use { github ->
            // Android ends the process when the person allows it, so a new one reads it allowed.
            val updater = runBlocking(Dispatchers.Main) { SelfUpdater(context, scope, github.url(""), mayInstall = { true }) }
            updater.download(NEWER, asset(newer))
            assertEquals(UpdateState.Ready(NEWER), updater.ends())
            // What a new process finds: the file still waits, ready.
            assertEquals(UpdateState.Ready(NEWER), runBlocking(Dispatchers.Main) { SelfUpdater(context, scope, github.url("")) }.state.value)
            // The person allowed Okapi to install apps in Android's settings and came back, which ends the session.
            updater.answered(android.content.pm.PackageInstaller.STATUS_FAILURE_ABORTED, needed = true)
            assertEquals(UpdateState.Ready(NEWER), updater.state.value)
            assertEquals(listOf("ready.apk"), dir.list()!!.toList())
            assertEquals(1, github.requests.size)
            // A "no" in Android's own question deletes it.
            updater.answered(android.content.pm.PackageInstaller.STATUS_FAILURE_ABORTED, needed = false)
            assertEquals(UpdateState.Failed(NEWER, UpdateFailure.Declined), updater.state.value)
            assertTrue(dir.list().orEmpty().isEmpty())
        }
    }

    @Test
    fun aGrantRefusedDeletesTheFile() {
        val newer = apk("newer")
        FileServer(mapOf(address(NEWER) to FileServer.Answer.Bytes(newer))).use { github ->
            val updater = runBlocking(Dispatchers.Main) { SelfUpdater(context, scope, github.url(""), mayInstall = { false }) }
            updater.download(NEWER, asset(newer))
            assertEquals(UpdateState.Ready(NEWER), updater.ends())
            // Back from Android's settings without allowing it.
            updater.answered(android.content.pm.PackageInstaller.STATUS_FAILURE_ABORTED, needed = true)
            assertEquals(UpdateState.Failed(NEWER, UpdateFailure.Declined), updater.state.value)
            assertTrue(dir.list().orEmpty().isEmpty())
        }
    }

    @Test
    fun noOtherAppCanReachTheInstaller() {
        val receiver = packages.getReceiverInfo(ComponentName(context, InstallResultReceiver::class.java), 0)
        assertFalse(receiver.exported)
        val info: PackageInfo = packages.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        assertTrue(info.requestedPermissions.orEmpty().contains(android.Manifest.permission.REQUEST_INSTALL_PACKAGES))
        // A copy that a store installed is left to that store; this one came from adb.
        assertNull(SelfUpdater.managerOf(context))
        assertNotNull(SelfUpdater.STORES["org.fdroid.fdroid"])
    }
}
