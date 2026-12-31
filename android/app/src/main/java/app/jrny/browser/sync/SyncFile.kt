package app.jrny.browser.sync

import app.jrny.browser.backup.Backup
import app.jrny.browser.backup.BackupSync
import app.jrny.browser.backup.BackupTab

/** An open Tab on another device, as its file names it (SPEC, "Sync"). */
data class OtherTab(val url: String, val title: String)

/** Another device's file, read: what it holds to merge, and its open Tabs by Profile id. */
data class OtherDevice(
    val state: RemoteState,
    val name: String,
    val writtenAt: Long,
    val tabs: Map<String, List<OtherTab>>,
    /** The Tabs it sent to other devices, and the ids of those sent to it that it opened. */
    val sent: List<SentTab> = emptyList(),
    val opened: Set<String> = emptySet(),
    /** The mark of the phone the file was written on ([SyncFile.machineOf]), or "" from a version without one. */
    val machine: String = "",
)

/**
 * A device's sync file is a backup ([Backup], ADR 0007) with a [BackupSync] block (ADR 0014):
 * Import backup opens it too. This turns what a sync keeps into that backup, and back.
 */
object SyncFile {
    /** The name of the file [device] writes in the sync folder. */
    fun nameOf(device: String): String = "$PREFIX$device$SUFFIX"

    /**
     * The device id in [name]: of a device's file, exactly [nameOf] an id, or of a carrier app's
     * copy of one, which adds to the name after the id, as Syncthing's
     * `.sync-conflict-20261226-101010-ABCDEFG` or a cloud drive's ` (1)`. Null for any other name.
     */
    fun deviceOf(name: String): String? {
        if (!name.startsWith(PREFIX) || !name.endsWith(SUFFIX) || name.length < PREFIX.length + ID_LENGTH + SUFFIX.length) return null
        return name.substring(PREFIX.length, PREFIX.length + ID_LENGTH).takeIf(ID::matches)
    }

    /** Whether [name] is a device's file or a carrier app's copy of one: what [SyncFolder] lists. */
    fun isSyncFile(name: String): Boolean = deviceOf(name) != null

    /**
     * The mark a device's file carries of the phone it was written on: a hash of the id Android
     * gives Okapi on it ([android.provider.Settings.Secure.ANDROID_ID]), which stays when Okapi's
     * data is cleared or it is installed again. So Okapi knows its own old file by it, after it
     * starts with a new device id. The file is encrypted, so only the person's devices read it. "" when Android gives none.
     */
    fun machineOf(androidId: String?, app: String): String {
        if (androidId.isNullOrBlank()) return ""
        // With the app's package, so a second build of Okapi on the phone, such as a debug one, is another machine.
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest("okapi-sync-machine:$app:$androidId".toByteArray())
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    private const val PREFIX = "okapi-sync-"
    private const val SUFFIX = ".json"

    /** A device id is a random UUID, as [SyncStore.deviceId] makes it. */
    private const val ID_LENGTH = 36
    private val ID = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

    /** Stamps from another device are kept far from the end of a Long, so a stamp one later always exists. */
    private const val LATEST = Long.MAX_VALUE / 4

    /** The backup that holds [items] and [deleted], with each Profile's open [tabs] and the Tabs sent and opened ([sends]). */
    fun write(
        device: String,
        name: String,
        items: Map<SyncKey, Pair<String, Stamp>>,
        deleted: Map<SyncKey, Stamp>,
        tabs: Map<String, List<BackupTab>>,
        now: Long,
        sends: SyncSends = SyncSends(),
        machine: String = "",
    ): Backup {
        val profiles = items.entries.groupBy { it.key.profile }.mapNotNull { (id, things) ->
            SyncItems.profile(id, things.map { it.key.kind to it.value.first })?.copy(tabs = tabs[id].orEmpty())
        }
        return Backup(
            createdAt = now,
            profiles = profiles,
            sync = BackupSync(
                device = device,
                name = name,
                stamps = items.entries.associate { it.key.toString() to it.value.second },
                deleted = deleted.entries.associate { it.key.toString() to it.value },
                sent = sends.pending,
                opened = sends.opened.keys.toList(),
                machine = machine,
            ),
        )
    }

    /** What [backup] holds to merge, or null when it isn't a device's sync file. */
    fun read(backup: Backup): OtherDevice? {
        val sync = backup.sync ?: return null
        if (sync.device.isBlank()) return null
        val profiles = backup.profiles.filter { !it.id.isNullOrBlank() }.distinctBy { it.id }
        val items = profiles.flatMap { profile ->
            SyncItems.of(profile, history = true, sites = true, rules = true).map { (key, value) -> key to (value to sane(sync.stamps[key.toString()], sync.device)) }
        }.toMap()
        val deleted = sync.deleted.mapNotNull { (text, stamp) -> SyncKey.parse(text)?.let { it to sane(stamp, sync.device) } }.toMap()
        val state = RemoteState(sync.device, items, deleted, profiles.associate { checkNotNull(it.id) to it.name })
        val tabs = profiles.associate { profile -> checkNotNull(profile.id) to profile.tabs.mapNotNull { tab -> tab.url?.let { OtherTab(it, tab.title) } } }
        val sent = sync.sent.filter { it.id.isNotBlank() && it.to.isNotBlank() && app.jrny.browser.address.WebAddress.isWebAddress(it.url) }
        return OtherDevice(state, sync.name, backup.createdAt, tabs, sent, sync.opened.toSet(), sync.machine)
    }

    /** A stamp the file gives, or the oldest one for a thing it gives none: anything else wins over it. */
    private fun sane(stamp: Stamp?, device: String): Stamp =
        stamp?.let { Stamp(it.time.coerceIn(0, LATEST), it.device) } ?: Stamp(0, device)
}
