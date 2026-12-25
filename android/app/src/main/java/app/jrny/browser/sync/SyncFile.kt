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
)

/**
 * A device's sync file is a backup ([Backup], ADR 0007) with a [BackupSync] block (ADR 0014):
 * Import backup opens it too. This turns what a sync keeps into that backup, and back.
 */
object SyncFile {
    /** The name of the file [device] writes in the sync folder. */
    fun nameOf(device: String): String = "$PREFIX$device$SUFFIX"

    /** Whether [name] is a device's file: what a carrier app names a conflicting copy is one too. */
    fun isSyncFile(name: String): Boolean = name.startsWith(PREFIX) && name.endsWith(SUFFIX)

    private const val PREFIX = "okapi-sync-"
    private const val SUFFIX = ".json"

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
            ),
        )
    }

    /** What [backup] holds to merge, or null when it isn't a device's sync file. */
    fun read(backup: Backup): OtherDevice? {
        val sync = backup.sync ?: return null
        if (sync.device.isBlank()) return null
        val profiles = backup.profiles.filter { !it.id.isNullOrBlank() }.distinctBy { it.id }
        val items = profiles.flatMap { profile ->
            SyncItems.of(profile, history = true).map { (key, value) -> key to (value to sane(sync.stamps[key.toString()], sync.device)) }
        }.toMap()
        val deleted = sync.deleted.mapNotNull { (text, stamp) -> SyncKey.parse(text)?.let { it to sane(stamp, sync.device) } }.toMap()
        val state = RemoteState(sync.device, items, deleted, profiles.associate { checkNotNull(it.id) to it.name })
        val tabs = profiles.associate { profile -> checkNotNull(profile.id) to profile.tabs.mapNotNull { tab -> tab.url?.let { OtherTab(it, tab.title) } } }
        val sent = sync.sent.filter { it.id.isNotBlank() && it.to.isNotBlank() && app.jrny.browser.address.WebAddress.isWebAddress(it.url) }
        return OtherDevice(state, sync.name, backup.createdAt, tabs, sent, sync.opened.toSet())
    }

    /** A stamp the file gives, or the oldest one for a thing it gives none: anything else wins over it. */
    private fun sane(stamp: Stamp?, device: String): Stamp =
        stamp?.let { Stamp(it.time.coerceIn(0, LATEST), it.device) } ?: Stamp(0, device)
}
