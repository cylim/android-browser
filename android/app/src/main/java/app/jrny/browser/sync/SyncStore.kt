package app.jrny.browser.sync

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * How this device syncs (SPEC, "Sync"): the folder the person picked, as a document tree's
 * address, this device's id and the name it gives itself, and whether history, Site settings and
 * Site Rules come along. It stays on the device: a backup never carries it.
 */
data class SyncConfig(
    val folder: String,
    val device: String,
    val name: String,
    val history: Boolean,
    val sites: Boolean = false,
    val rules: Boolean = false,
)

/**
 * Keeps [SyncConfig], the passphrase and the [Ledger] on this device (ADR 0014). The passphrase is
 * kept encrypted with an AES key in Android's keystore, which never leaves it. The ledger is a file
 * in the app's private storage, written whole to a new file and then renamed over the old one, so
 * an app that ends halfway leaves the old ledger.
 */
class SyncStore(private val prefs: SharedPreferences, private val folder: File, private val keyAlias: String = KEY_ALIAS) {

    private val json = Json { ignoreUnknownKeys = true }

    val config: SyncConfig?
        get() {
            val tree = prefs.getString(FOLDER, null) ?: return null
            val device = prefs.getString(DEVICE, null) ?: return null
            return SyncConfig(tree, device, prefs.getString(NAME, null).orEmpty(), prefs.getBoolean(HISTORY, false), prefs.getBoolean(SITES, false), prefs.getBoolean(RULES, false))
        }

    /** This device's id: kept from one time sync is on to the next, so its file keeps its name. */
    fun deviceId(): String = prefs.getString(DEVICE, null) ?: java.util.UUID.randomUUID().toString().also { prefs.edit().putString(DEVICE, it).apply() }

    /** Turns sync on with [config] and [passphrase], or changes them. */
    fun save(config: SyncConfig, passphrase: CharArray?) {
        val sealed = passphrase?.let(::seal)
        prefs.edit().apply {
            putString(FOLDER, config.folder)
            putString(DEVICE, config.device)
            putString(NAME, config.name)
            putBoolean(HISTORY, config.history)
            putBoolean(SITES, config.sites)
            putBoolean(RULES, config.rules)
            if (sealed != null) putString(PASSPHRASE, sealed)
        }.commit()
    }

    /** Turns sync off: the folder, the passphrase and the ledger go; the device keeps its id. */
    fun clear() {
        prefs.edit().remove(FOLDER).remove(NAME).remove(HISTORY).remove(SITES).remove(RULES).remove(DECLINED).remove(PASSPHRASE).commit()
        File(folder, LEDGER).delete()
        File(folder, SENDS).delete()
        try {
            KeyStore.getInstance(KEYSTORE).apply { load(null) }.deleteEntry(keyAlias)
        } catch (_: GeneralSecurityException) {
            // Nothing to delete.
        } catch (_: java.io.IOException) {
            // Nothing to delete.
        }
    }

    /** The passphrase, or null when none is kept or the keystore lost its key. */
    fun passphrase(): CharArray? {
        val sealed = prefs.getString(PASSPHRASE, null) ?: return null
        return try {
            val bytes = Base64.getDecoder().decode(sealed)
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.DECRYPT_MODE, key() ?: return null, GCMParameterSpec(TAG_BITS, bytes, 0, NONCE_BYTES))
            val plain = cipher.doFinal(bytes, NONCE_BYTES, bytes.size - NONCE_BYTES)
            String(plain, Charsets.UTF_8).toCharArray().also { plain.fill(0) }
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun seal(passphrase: CharArray): String {
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, key() ?: newKey())
        val plain = String(passphrase).toByteArray(Charsets.UTF_8)
        val sealed = cipher.iv + cipher.doFinal(plain)
        plain.fill(0)
        return Base64.getEncoder().encodeToString(sealed)
    }

    private fun key(): SecretKey? = KeyStore.getInstance(KEYSTORE).apply { load(null) }.getKey(keyAlias, null) as? SecretKey

    private fun newKey(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
        init(
            KeyGenParameterSpec.Builder(keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
    }.generateKey()

    /** What this device last synced, or an empty ledger. */
    fun ledger(): Ledger = try {
        File(folder, LEDGER).takeIf { it.exists() }?.readText()?.let { json.decodeFromString(StoredLedger.serializer(), it).toLedger() } ?: Ledger()
    } catch (_: IllegalArgumentException) {
        // A damaged ledger: the next sync starts again, which deletes nothing (ADR 0014).
        Ledger()
    }

    fun save(ledger: Ledger) {
        folder.mkdirs()
        val next = File(folder, "$LEDGER.new")
        next.writeText(json.encodeToString(StoredLedger.serializer(), StoredLedger.of(ledger)))
        check(next.renameTo(File(folder, LEDGER))) { "The ledger wasn't saved" }
    }

    /**
     * The other devices' Site Rules and Site settings the person chose not to add ([SyncOffer]),
     * each its key and the hash of its value, so the same one isn't offered again.
     */
    fun declined(): Set<String> = prefs.getStringSet(DECLINED, null).orEmpty()

    fun decline(offers: Collection<String>) {
        // The newest are kept, at most MAX_DECLINED.
        prefs.edit().putStringSet(DECLINED, (declined() + offers).toList().takeLast(MAX_DECLINED).toSet()).commit()
    }

    /** The Tabs sent and opened, or none. */
    fun sends(): SyncSends = try {
        File(folder, SENDS).takeIf { it.exists() }?.readText()?.let { json.decodeFromString(SyncSends.serializer(), it) } ?: SyncSends()
    } catch (_: IllegalArgumentException) {
        SyncSends()
    }

    fun save(sends: SyncSends) {
        folder.mkdirs()
        val next = File(folder, "$SENDS.new")
        next.writeText(json.encodeToString(SyncSends.serializer(), sends))
        check(next.renameTo(File(folder, SENDS))) { "The sent Tabs weren't saved" }
    }

    @Serializable
    private data class StoredLedger(
        val seen: Map<String, Seen> = emptyMap(),
        val aliases: Map<String, String> = emptyMap(),
        val left: Set<String> = emptySet(),
        val clock: Long = 0,
        val forgotten: Long = 0,
        /** The kinds the last sync included, each by its letter. */
        val kinds: String? = null,
    ) {
        fun toLedger() = Ledger(seen.mapNotNull { (key, it) -> SyncKey.parse(key)?.let { parsed -> parsed to it } }.toMap(), aliases, left, clock, forgotten, kinds?.toSet())

        companion object {
            fun of(ledger: Ledger) = StoredLedger(ledger.seen.mapKeys { it.key.toString() }, ledger.aliases, ledger.left, ledger.clock, ledger.forgotten, ledger.kinds?.sorted()?.joinToString(""))
        }
    }

    private companion object {
        const val FOLDER = "folder"
        const val DEVICE = "device"
        const val NAME = "name"
        const val HISTORY = "history"
        const val SITES = "sites"
        const val RULES = "rules"
        const val DECLINED = "declined"
        const val MAX_DECLINED = 2_000
        const val PASSPHRASE = "passphrase"
        const val LEDGER = "ledger.json"
        const val SENDS = "sends.json"
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "okapi-sync-passphrase"
        const val CIPHER = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
        const val NONCE_BYTES = 12
    }
}
