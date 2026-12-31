package app.jrny.browser.update

/**
 * Who signed an app: the certificates of its current signers ([current], as SHA-256 hex), and,
 * for an app with one signer, the certificates it rotated from, oldest first, ending with the
 * current one ([history]). Android allows key rotation only for an app with one signer.
 */
data class Signers(val current: Set<String>, val history: List<String>)

/** What Android's parser read from an APK, or from the installed Okapi. */
data class ApkFacts(
    val packageName: String,
    val versionCode: Long,
    /** The version it says it is, such as `0.2.0`, or null when it names none. */
    val versionName: String?,
    val minSdk: Int,
    val debuggable: Boolean,
    val signers: Signers,
)

/** Why Okapi refuses to install a downloaded file (ADR 0020). */
enum class Refusal {
    /** Android can't read it as an app: cut short, or not an APK, or for a newer Android than it knows. */
    NotAnApp,

    /** Another app's. */
    OtherApp,

    /** Signed by someone else, or by a key this copy rotated away from. */
    OtherSigner,

    /** The same version as this one, or an older one. */
    NotNewer,

    /** Another version than the release it was downloaded for. */
    OtherVersion,

    /** It needs a newer Android than this device has. */
    NeedsNewerAndroid,

    /** A debuggable build, which another app could attach to, for a copy that isn't one. */
    Debuggable,
}

/**
 * Okapi's own check of the file it would install, before Android's (ADR 0020). Android checks
 * the package name and the signature again when it installs, and refuses a lower version; this
 * check comes first so that a wrong file is never offered to the person, and it adds what Android
 * would allow: the same version again, a version other than its release names, a debuggable build, and a rollback to a key this copy
 * rotated away from.
 */
object UpdateVerdict {
    /**
     * Why [apk], downloaded as the release [version], can't update [own] on a device with
     * Android's API level [sdk], or null when it can.
     */
    fun refusal(apk: ApkFacts?, own: ApkFacts, sdk: Int, version: String): Refusal? = when {
        apk == null -> Refusal.NotAnApp
        apk.packageName != own.packageName -> Refusal.OtherApp
        !signedAsOwn(apk.signers, own.signers) -> Refusal.OtherSigner
        apk.versionCode <= own.versionCode -> Refusal.NotNewer
        // A release names its own version, so an older Okapi uploaded under a newer tag is never offered as that tag.
        apk.versionName?.let(app.jrny.browser.engine.AppVersion::parse).let { it == null || it != app.jrny.browser.engine.AppVersion.parse(version) } -> Refusal.OtherVersion
        apk.minSdk > sdk -> Refusal.NeedsNewerAndroid
        apk.debuggable && !own.debuggable -> Refusal.Debuggable
        else -> null
    }

    /**
     * True when [apk] is signed as [own]: by the same signers, or, for one signer, by a key that
     * [own]'s current key rotated to, so its history holds [own]'s current key. An app with
     * several signers can't rotate, so it needs the very same set.
     */
    fun signedAsOwn(apk: Signers, own: Signers): Boolean {
        if (apk.current.isEmpty() || own.current.isEmpty()) return false
        if (apk.current == own.current) return true
        if (apk.current.size != 1 || own.current.size != 1) return false
        // The history ends with the APK's current key, which isn't this copy's, so this copy's key
        // in it is one the APK's key rotated from. A key this copy rotated away from is never there.
        return apk.history.lastOrNull() == apk.current.single() && own.current.single() in apk.history
    }
}
