package app.jrny.browser.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Okapi's own check of a downloaded file before Android's installer sees it (ADR 0020). */
class UpdateVerdictTest {

    private val key = "aa".repeat(32)
    private val rotatedTo = "bb".repeat(32)
    private val stranger = "cc".repeat(32)

    private val own = ApkFacts("app.jrny.browser", versionCode = 5, versionName = "0.5.0", minSdk = 29, debuggable = false, signers = Signers(setOf(key), listOf(key)))
    private val newer = own.copy(versionCode = 6, versionName = "0.6.0")

    private fun refusal(apk: ApkFacts?, of: ApkFacts = own, sdk: Int = 34, version: String = "0.6.0") = UpdateVerdict.refusal(apk, of, sdk, version)

    @Test
    fun aFileOfAnotherVersionThanItsReleaseIsRefused() {
        // An older Okapi, still newer than this copy, uploaded under a later release's tag.
        assertEquals(Refusal.OtherVersion, refusal(newer, version = "0.9.0"))
        assertEquals(Refusal.OtherVersion, refusal(newer.copy(versionName = null)))
        assertEquals(Refusal.OtherVersion, refusal(newer.copy(versionName = "0.6.0-beta")))
        // The tag may carry a v.
        assertNull(refusal(newer, version = "v0.6.0"))
    }

    @Test
    fun aNewerOkapiSignedAsThisOneIsInstalled() {
        assertNull(refusal(newer))
        assertNull(refusal(newer.copy(versionCode = 6_000_000)))
    }

    @Test
    fun aFileAndroidCantReadIsNoApp() {
        assertEquals(Refusal.NotAnApp, refusal(null))
    }

    @Test
    fun anotherAppIsRefused() {
        assertEquals(Refusal.OtherApp, refusal(newer.copy(packageName = "app.jrny.browser.other")))
        assertEquals(Refusal.OtherApp, refusal(newer.copy(packageName = "app.jrny")))
    }

    @Test
    fun anotherSignerIsRefused() {
        assertEquals(Refusal.OtherSigner, refusal(newer.copy(signers = Signers(setOf(stranger), listOf(stranger)))))
        // A signer list Android couldn't read.
        assertEquals(Refusal.OtherSigner, refusal(newer.copy(signers = Signers(emptySet(), emptyList()))))
        // A second signer beside this one's key is another set of signers.
        assertEquals(Refusal.OtherSigner, refusal(newer.copy(signers = Signers(setOf(key, stranger), emptyList()))))
    }

    @Test
    fun aKeyThisOneRotatedToIsTakenButNoRollback() {
        // This copy's key rotated to a new one: the new APK's history holds this copy's key first.
        assertNull(refusal(newer.copy(signers = Signers(setOf(rotatedTo), listOf(key, rotatedTo)))))
        // A copy that rotated already doesn't go back to the key it left.
        val rotatedOwn = own.copy(signers = Signers(setOf(rotatedTo), listOf(key, rotatedTo)))
        assertEquals(Refusal.OtherSigner, refusal(newer.copy(signers = Signers(setOf(key), listOf(key))), of = rotatedOwn))
        // A history that names this copy's key but doesn't end with the APK's own key proves nothing.
        assertEquals(Refusal.OtherSigner, refusal(newer.copy(signers = Signers(setOf(stranger), listOf(key, rotatedTo)))))
        // The history is the lineage Android's parser verified, each key signing the next, so its order counts.
        assertTrue(UpdateVerdict.signedAsOwn(Signers(setOf(rotatedTo), listOf(key, rotatedTo)), own.signers))
        assertFalse(UpdateVerdict.signedAsOwn(Signers(setOf(rotatedTo), listOf(rotatedTo, key)), own.signers))
    }

    @Test
    fun theSameOrAnOlderVersionIsRefused() {
        assertEquals(Refusal.NotNewer, refusal(newer.copy(versionCode = 5)))
        assertEquals(Refusal.NotNewer, refusal(newer.copy(versionCode = 1)))
    }

    @Test
    fun aVersionForANewerAndroidIsRefused() {
        assertEquals(Refusal.NeedsNewerAndroid, refusal(newer.copy(minSdk = 35), sdk = 34))
        assertNull(refusal(newer.copy(minSdk = 34), sdk = 34))
    }

    @Test
    fun aDebuggableBuildUpdatesOnlyADebuggableCopy() {
        assertEquals(Refusal.Debuggable, refusal(newer.copy(debuggable = true)))
        // A debug build, as a developer runs, takes the next debug build.
        assertNull(refusal(newer.copy(debuggable = true), of = own.copy(debuggable = true)))
    }
}
