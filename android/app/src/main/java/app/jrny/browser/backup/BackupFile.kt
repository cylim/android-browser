package app.jrny.browser.backup

import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Why a backup file couldn't be read. */
enum class BackupProblem {
    /** Not an Okapi backup, or a damaged one. */
    NotABackup,

    /** Made by a later version of Okapi, which this one can't read. */
    TooNew,

    /** The password doesn't open it, or the file was changed after it was made. */
    WrongPassword,

    /** Larger than any backup Okapi makes, or holding more than [BackupLimits] allow. */
    TooLarge,
}

class BackupException(val problem: BackupProblem) : Exception(problem.name)

/** A backup file, read: a plain one, or one that needs its password. */
sealed interface OpenedBackup {
    data class Plain(val backup: Backup) : OpenedBackup

    class Locked internal constructor(internal val sealed: SealedBackup) : OpenedBackup
}

/**
 * Writes and reads backup files (SPEC, "Backup"). Both kinds are JSON. A plain one is the
 * [Backup] itself. An encrypted one holds the [Backup]'s JSON encrypted with AES-256-GCM, under a
 * key derived from the person's password with PBKDF2-HMAC-SHA256, and the salt, nonce and
 * iteration count it needs. Those are bound to the ciphertext as associated data, so a changed
 * header fails like a wrong password.
 *
 * Plain Kotlin and the JDK's own crypto, so it is unit-tested on the JVM.
 */
object BackupFile {
    /**
     * No backup Okapi makes comes near this: 5,000 visits per Profile is about 1 MB. Reading one
     * takes a few times its size in memory, so the limit stays well below what the app may use.
     */
    const val MAX_BYTES = 16 * 1024 * 1024

    /** PBKDF2's work factor: OWASP's 2023 figure for HMAC-SHA256. */
    const val ITERATIONS = 600_000

    /**
     * A file that asks for more than this is refused, so a crafted file can't keep the phone busy
     * for minutes after the password is typed: a little over three times [ITERATIONS].
     */
    private const val MAX_ITERATIONS = 2_000_000

    const val MIN_PASSWORD_LENGTH = 8

    private const val SEALED_FORMAT = "okapi-backup-encrypted"
    private const val SEALED_VERSION = 1
    private const val KDF = "PBKDF2WithHmacSHA256"
    private const val CIPHER = "AES/GCM/NoPadding"
    private const val KEY_BITS = 256
    private const val TAG_BITS = 128
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private val random = SecureRandom()

    /**
     * The file for [backup]: encrypted with [password], or plain JSON when [password] is null.
     * [iterations] is for tests, which can't wait for the real work factor. Throws
     * [BackupException] with [BackupProblem.TooLarge] for a file [read] would refuse.
     */
    fun write(backup: Backup, password: CharArray?, iterations: Int = ITERATIONS): ByteArray {
        if (!backup.withinLimits) throw BackupException(BackupProblem.TooLarge)
        val plain = json.encodeToString(Backup.serializer(), backup.versioned()).toByteArray(Charsets.UTF_8)
        if (password == null) return plain.also(::fitsTheLimit)
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val header = SealedBackup(SEALED_FORMAT, SEALED_VERSION, KDF, iterations, encode(salt), encode(nonce), data = "")
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, key(password, salt, iterations), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(header.associatedData())
        val sealed = header.copy(data = encode(cipher.doFinal(plain)))
        plain.fill(0)
        return json.encodeToString(SealedBackup.serializer(), sealed).toByteArray(Charsets.UTF_8).also(::fitsTheLimit)
    }

    /**
     * Whether [write] takes [backup] with a password and [iterations], told without the work of
     * a key: the encrypted file is the header and the Base64 of the JSON and its tag.
     */
    fun fitsEncrypted(backup: Backup, iterations: Int = ITERATIONS): Boolean {
        if (!backup.withinLimits) return false
        val plain = json.encodeToString(Backup.serializer(), backup.versioned()).toByteArray(Charsets.UTF_8).size.toLong()
        val header = SealedBackup(SEALED_FORMAT, SEALED_VERSION, KDF, iterations, encode(ByteArray(SALT_BYTES)), encode(ByteArray(NONCE_BYTES)), data = "")
        val data = 4 * ((plain + TAG_BITS / 8 + 2) / 3)
        return json.encodeToString(SealedBackup.serializer(), header).toByteArray(Charsets.UTF_8).size + data <= MAX_BYTES
    }

    /** Whether [write] takes [backup], encrypted or not, told without the work of a key. */
    fun fits(backup: Backup, encrypted: Boolean, iterations: Int = ITERATIONS): Boolean =
        if (encrypted) {
            fitsEncrypted(backup, iterations)
        } else {
            backup.withinLimits && json.encodeToString(Backup.serializer(), backup.versioned()).toByteArray(Charsets.UTF_8).size <= MAX_BYTES
        }

    /**
     * [backup] as [write] takes it (SPEC, "Backup"): whole when it fits, or else with the newest
     * visits that fit across all Profiles, as a sync file keeps them, and how many older visits
     * stay out. Null when it doesn't fit even without any visit.
     */
    fun newestVisitsThatFit(backup: Backup, encrypted: Boolean, iterations: Int = ITERATIONS): Pair<Backup, Int>? {
        if (fits(backup, encrypted, iterations)) return backup to 0
        val newest = backup.profiles.flatMap { it.history }.map { it.visitedAt }.sortedDescending()
        // The visits at least as new as the [count]th newest, at most [count] of them.
        fun first(count: Int): Backup {
            if (count == 0) return backup.copy(profiles = backup.profiles.map { it.copy(history = emptyList()) })
            val since = newest[count - 1]
            var atSince = count - newest.indexOfFirst { it == since }
            return backup.copy(
                profiles = backup.profiles.map { profile ->
                    profile.copy(history = profile.history.filter { visit -> visit.visitedAt > since || visit.visitedAt == since && atSince-- > 0 })
                },
            )
        }
        if (!fits(first(0), encrypted, iterations)) return null
        // The largest count that fits, found to within a percent: each look writes the JSON once.
        var fitting = 0
        var tooMany = newest.size
        val close = maxOf(1, newest.size / 100)
        while (tooMany - fitting > close) {
            val middle = (fitting + tooMany) / 2
            if (fits(first(middle), encrypted, iterations)) fitting = middle else tooMany = middle
        }
        return first(fitting) to newest.size - fitting
    }

    /** No file is written that [read] would refuse: Base64 makes an encrypted one about a third larger. */
    private fun fitsTheLimit(file: ByteArray) {
        if (file.size > MAX_BYTES) throw BackupException(BackupProblem.TooLarge)
    }

    /**
     * Reads [bytes] as a backup file. Throws [BackupException] when it isn't one this version can
     * read, or an encrypted one that asks for more than [maxIterations].
     */
    fun read(bytes: ByteArray, maxIterations: Int = MAX_ITERATIONS): OpenedBackup {
        if (bytes.size > MAX_BYTES) throw BackupException(BackupProblem.TooLarge)
        val text = bytes.toString(Charsets.UTF_8)
        // Only the header, read as it streams past: a tree of the whole file could fill the memory.
        val (format, version) = decoding { json.decodeFromString(Header.serializer(), text) }
        if (version == null) throw BackupException(BackupProblem.NotABackup)
        return when (format) {
            Backup.FORMAT -> {
                checkVersion(version, Backup.VERSION)
                OpenedBackup.Plain(decodeBackup(text))
            }
            SEALED_FORMAT -> {
                checkVersion(version, SEALED_VERSION)
                val sealed = decoding { json.decodeFromString(SealedBackup.serializer(), text) }
                if (sealed.kdf != KDF || sealed.iterations !in 1..minOf(maxIterations, MAX_ITERATIONS)) throw BackupException(BackupProblem.NotABackup)
                OpenedBackup.Locked(sealed)
            }
            else -> throw BackupException(BackupProblem.NotABackup)
        }
    }

    /**
     * Opens [locked] with [password]. Throws [BackupException] with [BackupProblem.WrongPassword]
     * when it doesn't. A device's sync file may hold no Profile, when each of that device's has a
     * lock (ADR 0014); only [sync] reads one.
     */
    fun unlock(locked: OpenedBackup.Locked, password: CharArray, sync: Boolean = false): Backup {
        val sealed = locked.sealed
        val plain = try {
            val salt = decode(sealed.salt)
            val nonce = decode(sealed.iv)
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.DECRYPT_MODE, key(password, salt, sealed.iterations), GCMParameterSpec(TAG_BITS, nonce))
            cipher.updateAAD(sealed.copy(data = "").associatedData())
            cipher.doFinal(decode(sealed.data))
        } catch (_: AEADBadTagException) {
            throw BackupException(BackupProblem.WrongPassword)
        } catch (_: GeneralSecurityException) {
            throw BackupException(BackupProblem.NotABackup)
        } catch (_: IllegalArgumentException) {
            // Not Base64.
            throw BackupException(BackupProblem.NotABackup)
        }
        try {
            val text = plain.toString(Charsets.UTF_8)
            val inner = OpenedBackup.Plain(decodeBackup(text, empty = sync))
            // What was inside must itself be a backup this version reads.
            if (inner.backup.format != Backup.FORMAT) throw BackupException(BackupProblem.NotABackup)
            checkVersion(inner.backup.version, Backup.VERSION)
            return inner.backup
        } finally {
            plain.fill(0)
        }
    }

    /** Versions start at 1: a later one than [known] is too new, and none below 1 exists. */
    private fun checkVersion(version: Int, known: Int) {
        if (version > known) throw BackupException(BackupProblem.TooNew)
        if (version < 1) throw BackupException(BackupProblem.NotABackup)
    }

    private fun decodeBackup(text: String, empty: Boolean = false): Backup {
        val backup = decoding { json.decodeFromString(Backup.serializer(), text) }
        if (backup.profiles.isEmpty() && !(empty && backup.sync != null)) throw BackupException(BackupProblem.NotABackup)
        if (!backup.withinLimits) throw BackupException(BackupProblem.TooLarge)
        return backup
    }

    /** Runs [block], which reads JSON; what isn't the JSON it expects is no backup. */
    private inline fun <T> decoding(block: () -> T): T = try {
        block()
    } catch (_: SerializationException) {
        throw BackupException(BackupProblem.NotABackup)
    } catch (_: IllegalArgumentException) {
        // kotlinx-serialization's own errors are IllegalArgumentExceptions too.
        throw BackupException(BackupProblem.NotABackup)
    }

    private fun key(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, KEY_BITS)
        try {
            val derived = SecretKeyFactory.getInstance(KDF).generateSecret(spec).encoded
            return SecretKeySpec(derived, "AES").also { derived.fill(0) }
        } finally {
            spec.clearPassword()
        }
    }

    /** The header, as the bytes the ciphertext is bound to. */
    private fun SealedBackup.associatedData(): ByteArray = "$format|$version|$kdf|$iterations|$salt|$iv".toByteArray(Charsets.UTF_8)

    private fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    private fun decode(text: String): ByteArray = Base64.getDecoder().decode(text)
}

/** What every backup file starts with, plain or encrypted: which kind it is, and its version. */
@Serializable
private data class Header(val format: String? = null, val version: Int? = null)

/** An encrypted backup file. [data] is the ciphertext with GCM's tag at its end, in Base64. */
@Serializable
internal data class SealedBackup(
    val format: String,
    val version: Int,
    val kdf: String,
    val iterations: Int,
    val salt: String,
    val iv: String,
    val data: String,
)
