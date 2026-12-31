package app.jrny.browser.update

import app.jrny.browser.engine.ReleaseAsset
import kotlinx.coroutines.flow.StateFlow

/**
 * Where Okapi's own new versions come from and go (ADR 0020). The GitHub build has one
 * ([appUpdater] in src/selfupdate); the Google Play build has none, so Play updates it.
 */
interface AppUpdater {
    /** What the installer is doing now. */
    val state: StateFlow<UpdateState>

    /**
     * The app that installed this copy and brings its new versions, such as F-Droid or Obtainium,
     * by its name, or null when Okapi may install them itself.
     */
    val managedBy: String?

    /**
     * Downloads [version], whose file for this build is [asset], and checks it. [byTap] when the
     * person asked for it: then it goes on any network, and again after a failure. By itself it
     * waits a day after a failure, and never takes a version the person or a check refused.
     */
    fun download(version: String, asset: ReleaseAsset, byTap: Boolean)

    /** Stops a download and deletes what came of it. */
    fun cancel()

    /** Whether Android lets Okapi ask to install apps now, so its own screen for that is skipped. */
    fun mayInstallApps(): Boolean

    /** Hands the version that is ready to Android's installer, which asks the person. */
    fun install()

    /** The person has read that a version was installed ([UpdateState.Installed]): it isn't said again. */
    fun acknowledge() {}
}

/** What the installer is doing (ADR 0020). */
sealed interface UpdateState {
    /** Nothing: no download, nothing ready. */
    data object Idle : UpdateState

    /** [done] of [total] bytes of [version] have come. */
    data class Downloading(val version: String, val done: Long, val total: Long) : UpdateState

    /** [version] was downloaded and checked, and waits in Okapi's own storage for the person. */
    data class Ready(val version: String) : UpdateState

    /** Android's installer has [version] and asks the person whether to install it. */
    data class Confirming(val version: String) : UpdateState

    /** Android installed [version], which this copy now is. Said once, until [AppUpdater.acknowledge]. */
    data class Installed(val version: String) : UpdateState

    /** [version] wasn't installed, for [why]. Nothing of it is kept. */
    data class Failed(val version: String, val why: UpdateFailure, val needed: Long = 0) : UpdateState
}

/** Why a version wasn't installed. */
enum class UpdateFailure {
    /** The connection dropped, or GitHub didn't give the file. */
    Network,

    /** The device has too little room; [UpdateState.Failed.needed] says how much is needed. */
    NoRoom,

    /** The file isn't a newer Okapi signed as this one is, or was changed: Okapi deleted it. */
    NotInstallable,

    /** The person said no in Android's dialog. */
    Declined,

    /** Android's installer refused it. */
    Android,
}
