package app.jrny.browser.sync

import app.jrny.browser.backup.BackupException
import app.jrny.browser.backup.BackupFile
import app.jrny.browser.backup.BackupProblem
import app.jrny.browser.backup.Backups
import app.jrny.browser.backup.OpenedBackup
import app.jrny.browser.data.SyncDao
import app.jrny.browser.library.HistoryRepository
import app.jrny.browser.profile.ProfileId
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Why the last sync didn't finish (SPEC, "Sync"). */
enum class SyncProblem {
    /** The folder was removed, or Okapi lost the leave to use it: the person picks it again. */
    FolderGone,

    /** The keystore lost the key the passphrase was kept under, as a new screen lock can make it: the person types it again. */
    NoPassphrase,

    /** This device's file would be larger than any backup. */
    TooLarge,

    /** Something else went wrong, such as a full disk: the next sync tries again. */
    Failed,
}

/** Where sync stands: [lastSynced] is when it last finished, [unreadable] how many devices' files didn't open. */
data class SyncStatus(
    val on: Boolean = false,
    val running: Boolean = false,
    val lastSynced: Long? = null,
    val problem: SyncProblem? = null,
    val unreadable: Int = 0,
    val devices: Int = 0,
    /** How many of this device's oldest visits its last file left out, as they didn't fit; they stay here. */
    val visitsLeftOut: Int = 0,
)

/**
 * Another device's Site Rule or Site setting that lets a site do more here, which waits for the
 * person to add it (SPEC, "Sync"): [value] for [key], in the Profile named [profile].
 */
data class SyncOffer(val key: SyncKey, val value: String, val profile: String) {
    /** The Site Rule's pattern, or null for a Site setting. */
    val pattern: String? get() = if (key.kind == SyncItems.RULE) SyncItems.siteRule(value)?.pattern else null

    /** The Site setting, or null for a Site Rule. */
    val setting: app.jrny.browser.backup.BackupSiteSetting? get() = if (key.kind == SyncItems.SITE) SyncItems.siteSetting(value) else null

    /** What names it among those declined: the key and the hash of the value. */
    val id: String get() = "$key=${SyncItems.hash(value)}"
}

/** The Tabs open on another device in one Profile, as its file last said, written at [writtenAt]. */
data class DeviceTabs(val device: String, val writtenAt: Long, val tabs: List<OtherTab>)

/** What turning sync on found in the folder. */
/**
 * How turning sync on went. [FolderCrowded]: the folder holds more files than one sync opens and
 * none of those it opened is a device's, so whether the passphrase is wrong can't be told.
 */
enum class SyncStart { Started, WrongPassphrase, FolderCrowded, FolderGone }

/**
 * Sync through the folder the person picked (SPEC, "Sync"; ADR 0014). Each sync reads the other
 * devices' files, merges them with what is here in [SyncMerge], writes the result to the database
 * and then this device's own file. One runs at a time. A file that is missing, damaged, half
 * written or under another passphrase is skipped and deletes nothing.
 */
class Sync(
    private val store: SyncStore,
    private val dao: SyncDao,
    private val backups: Backups,
    private val folderOf: (String) -> SyncFolder,
    private val scope: CoroutineScope,
    /** Opens a Tab another device sent, at the end of the Profile's list, with its address and title. False when the Profile is gone. */
    private val openTab: suspend (ProfileId, String, String) -> Boolean,
    private val now: () -> Long = System::currentTimeMillis,
    /** PBKDF2's work factor for this device's file; tests use less. */
    private val iterations: Int = BackupFile.ITERATIONS,
    /** This phone's mark ([SyncFile.machineOf]): a file with it and another device id is this phone's own, from before its data was cleared. */
    private val machine: String = "",
) {
    private val mutex = Mutex()

    private val _status = MutableStateFlow(SyncStatus(on = store.config != null))
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    private val _otherTabs = MutableStateFlow<Map<ProfileId, List<DeviceTabs>>>(emptyMap())

    /** The Tabs open on the other devices, by the Profile here they belong to. A Profile with a lock has none. */
    val otherTabs: StateFlow<Map<ProfileId, List<DeviceTabs>>> = _otherTabs.asStateFlow()

    val config: SyncConfig? get() = store.config

    private val _devices = MutableStateFlow<List<SyncDevice>>(emptyList())

    /** The other devices whose files the last sync read, newest first, which "Send to device" and the dialog list. */
    val devices: StateFlow<List<SyncDevice>> = _devices.asStateFlow()

    private val _offers = MutableStateFlow<List<SyncOffer>>(emptyList())

    /** The other devices' Site Rules and allowed Site settings that wait for the person, as the last sync found them. */
    val offers: StateFlow<List<SyncOffer>> = _offers.asStateFlow()

    /** Adds the [offers] the last sync found, then syncs, so the other devices see them kept. */
    suspend fun addOffers() = mutex.withLock {
        val adding = _offers.value
        withContext(Dispatchers.IO) {
            dao.apply(emptyMap(), adding.mapNotNull { SyncItems.change(it.key, it.value, null) }, now(), HistoryRepository.bound(now()))
        }
        run()
    }

    /** Leaves the [offers] out: they stay on the devices that have them, and aren't offered again. */
    suspend fun declineOffers() = mutex.withLock {
        val declined = _offers.value.map { it.id }
        withContext(Dispatchers.IO) { store.decline(declined) }
        _offers.value = emptyList()
    }

    /**
     * Sends [url], open in [profile], to [device]: it opens there as a Tab of the same Profile at
     * that device's next sync. Nothing is sent from a Profile with a lock, which takes no part.
     */
    suspend fun send(profile: ProfileId, url: String, title: String, device: String): Boolean {
        val config = store.config ?: return false
        if (!app.jrny.browser.address.WebAddress.isWebAddress(url) || device == config.device) return false
        val sent = mutex.withLock {
            withContext(Dispatchers.IO) {
                val synced = dao.profiles().firstOrNull { it.id.toString() == profile.value && !it.heldFromSync } ?: return@withContext false
                val sends = store.sends()
                val tab = SentTab(java.util.UUID.randomUUID().toString(), device, synced.syncId, url, title.take(MAX_TITLE), now())
                store.save(sends.copy(pending = sends.pending + tab))
                true
            }
        }
        if (sent) syncSoon()
        return sent
    }

    /** The other devices' files as last read, by name, so a file that hasn't changed isn't decrypted again. */
    private var read = mapOf<String, Pair<String, OtherDevice?>>()

    private var waiting = false

    /** Syncs soon, off the main thread: once, however often it is asked while one runs. */
    fun syncSoon() {
        if (store.config == null || waiting) return
        waiting = true
        scope.launch {
            mutex.withLock {
                waiting = false
                run()
            }
        }
    }

    suspend fun syncNow() = mutex.withLock { run() }

    /**
     * Turns sync on with [folder] and [passphrase], then syncs. Refused when the folder holds other
     * devices' files and the passphrase opens none of them, so a mistyped passphrase isn't kept.
     */
    suspend fun start(folder: String, passphrase: CharArray, name: String, history: Boolean, sites: Boolean = false, rules: Boolean = false): SyncStart = mutex.withLock {
        val outcome = withContext(Dispatchers.IO) {
            val device = store.deviceId()
            val (opened, unread) = try {
                val place = folderOf(folder)
                val others = place.files().filter { SyncFile.deviceOf(it.name) != device }
                val chosen = within(others, known = emptySet())
                chosen.map { open(place, it, passphrase) } to (others.size > chosen.size)
            } catch (_: SyncFolderGone) {
                return@withContext SyncStart.FolderGone
            }
            // Files someone else put there may hide the devices' files: then the passphrase may be right.
            if (opened.isNotEmpty() && opened.none { it is Opened.Device } && opened.any { it is Opened.WrongPassphrase }) {
                return@withContext if (unread) SyncStart.FolderCrowded else SyncStart.WrongPassphrase
            }
            store.save(SyncConfig(folder, device, name, history, sites, rules), passphrase)
            read = emptyMap()
            SyncStart.Started
        }
        passphrase.fill('\u0000')
        if (outcome == SyncStart.Started) run()
        outcome
    }

    /** Types the passphrase again after the keystore lost its key. */
    suspend fun setPassphrase(passphrase: CharArray) = mutex.withLock {
        withContext(Dispatchers.IO) { store.config?.let { store.save(it, passphrase) } }
        passphrase.fill('\u0000')
        read = emptyMap()
        run()
    }

    /** Uses [folder] in place of the one that couldn't be reached. */
    suspend fun setFolder(folder: String) = mutex.withLock {
        withContext(Dispatchers.IO) { store.config?.let { store.save(it.copy(folder = folder), null) } }
        read = emptyMap()
        run()
    }

    /** Brings history along, or stops. */
    suspend fun setHistory(history: Boolean) = mutex.withLock {
        withContext(Dispatchers.IO) { store.config?.let { store.save(it.copy(history = history), null) } }
        run()
    }

    /** Brings Site settings along, or stops. */
    suspend fun setSites(sites: Boolean) = mutex.withLock {
        withContext(Dispatchers.IO) { store.config?.let { store.save(it.copy(sites = sites), null) } }
        if (!sites) _offers.update { list -> list.filter { it.key.kind != SyncItems.SITE } }
        run()
    }

    /** Brings Site Rules along, or stops. */
    suspend fun setRules(rules: Boolean) = mutex.withLock {
        withContext(Dispatchers.IO) { store.config?.let { store.save(it.copy(rules = rules), null) } }
        if (!rules) _offers.update { list -> list.filter { it.key.kind != SyncItems.RULE } }
        run()
    }

    /**
     * Removes [device]'s file, and the copies a carrier app made of it, from the folder: for a
     * device that no longer syncs, such as one whose Okapi was removed. What it brought stays. A
     * device that still syncs writes its file again at its next sync.
     */
    suspend fun remove(device: String) = mutex.withLock {
        val config = store.config ?: return@withLock
        if (device == config.device) return@withLock
        withContext(Dispatchers.IO) {
            try {
                val folder = folderOf(config.folder)
                folder.files().filter { SyncFile.deviceOf(it.name) == device }.forEach { folder.delete(it.name) }
            } catch (_: SyncFolderGone) {
                // The next sync says so.
            }
        }
        run()
    }

    /** Turns sync off. This device's file leaves the folder, so the others stop showing its Tabs; nothing here changes. */
    suspend fun stop() = mutex.withLock {
        withContext(Dispatchers.IO) {
            store.config?.let { config ->
                try {
                    val folder = folderOf(config.folder)
                    folder.files().filter { SyncFile.deviceOf(it.name) == config.device }.forEach { folder.delete(it.name) }
                } catch (_: SyncFolderGone) {
                    // Nothing left to remove.
                }
            }
            store.clear()
        }
        read = emptyMap()
        _otherTabs.value = emptyMap()
        _devices.value = emptyList()
        _offers.value = emptyList()
        _status.value = SyncStatus()
    }

    private sealed interface Opened {
        class Device(val device: OtherDevice) : Opened

        data object WrongPassphrase : Opened

        data object Unreadable : Opened
    }

    /**
     * The files one sync may open, so a folder that another account can write to can't keep the
     * phone busy: one file of each [known] device first, its own name or else its newest copy,
     * then the newest of the rest, at most [MAX_FILES] and [MAX_READ_BYTES]. Copies under a known
     * id rank with the strangers, so anyone can write them, but they can't push a device out.
     */
    private fun within(entries: List<SyncEntry>, known: Set<String>): List<SyncEntry> {
        var bytes = 0L
        val first = entries.filter { SyncFile.deviceOf(it.name) in known }.groupBy { SyncFile.deviceOf(it.name)!! }
            .map { (device, files) -> files.firstOrNull { it.name == SyncFile.nameOf(device) } ?: files.maxBy { it.modified } }
        val rest = entries.filter { it !in first }.sortedByDescending { it.modified }
        return (first.sortedByDescending { it.modified } + rest)
            .take(MAX_FILES)
            .filter { entry -> (bytes + entry.size.coerceAtLeast(0) <= MAX_READ_BYTES).also { if (it) bytes += entry.size.coerceAtLeast(0) } }
    }

    /**
     * Opens another device's file: only an encrypted one that is a sync file is read, and only
     * with the work factor every device writes, so each costs one key at most.
     */
    private fun open(folder: SyncFolder, entry: SyncEntry, passphrase: CharArray): Opened {
        val bytes = folder.read(entry) ?: return Opened.Unreadable
        return try {
            val locked = BackupFile.read(bytes, maxIterations = BackupFile.ITERATIONS) as? OpenedBackup.Locked ?: return Opened.Unreadable
            val backup = BackupFile.unlock(locked, passphrase, sync = true)
            // A file under another device's name, as one renamed by hand, isn't that device's.
            SyncFile.read(backup.copy(profiles = backup.profiles.mapNotNull(backups::clean)))
                ?.takeIf { it.state.device == SyncFile.deviceOf(entry.name) }?.let(Opened::Device) ?: Opened.Unreadable
        } catch (e: BackupException) {
            if (e.problem == BackupProblem.WrongPassword) Opened.WrongPassphrase else Opened.Unreadable
        }
    }

    private suspend fun run() {
        val config = store.config ?: return
        _status.update { it.copy(on = true, running = true) }
        val outcome = withContext(Dispatchers.IO) {
            val passphrase = store.passphrase() ?: return@withContext SyncProblem.NoPassphrase
            try {
                once(config, passphrase)
            } catch (_: SyncFolderGone) {
                SyncProblem.FolderGone
            } catch (e: BackupException) {
                if (e.problem == BackupProblem.TooLarge) SyncProblem.TooLarge else SyncProblem.Failed
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // A database or storage error: the browser goes on, and the next sync tries again.
                SyncProblem.Failed
            } finally {
                passphrase.fill('\u0000')
            }
        }
        _status.update { it.copy(running = false, problem = outcome, lastSynced = if (outcome == null) now() else it.lastSynced) }
    }

    /** One sync. Returns null once it has finished. */
    private suspend fun once(config: SyncConfig, passphrase: CharArray): SyncProblem? {
        val folder = folderOf(config.folder)
        val own = SyncFile.nameOf(config.device)
        val (ownFiles, entries) = folder.files().partition { SyncFile.deviceOf(it.name) == config.device }
        // The devices this one has merged, and those it read since it started, come before the newest strangers.
        val known = store.ledger().seen.values.mapTo(HashSet()) { it.stamp.device } + read.values.mapNotNull { it.second?.state?.device }
        read = within(entries, known).associate { entry ->
            val cached = read[entry.name]?.takeIf { it.first == entry.version }
            entry.name to (cached ?: (entry.version to (open(folder, entry, passphrase) as? Opened.Device)?.device))
        }
        val files = read.values.mapNotNull { it.second }
        // This phone's own file from before its data was cleared: merged once, as another device's, then removed.
        val former = files.filter { machine.isNotEmpty() && it.machine == machine }.mapTo(HashSet()) { it.state.device }
        // A carrier app's copies of a device's file are that device too: all are merged, so nothing in one is lost.
        val devices = files.groupBy { it.state.device }.map { (_, copies) ->
            val newest = copies.maxBy { it.writtenAt }
            newest.copy(sent = copies.flatMap { it.sent }.distinctBy { it.id }, opened = copies.flatMapTo(HashSet()) { it.opened })
        }
        val ledger = store.ledger()

        val profiles = backups.snapshot(history = config.history).profiles.filter { it.id != null }
        val locked = dao.profiles().filter { it.heldFromSync }.map { it.syncId }.toSet()
        val mine = profiles.filter { it.id !in locked }
        val clearing = dao.profiles().filter { it.clearOnClose }.map { it.syncId }.toSet()
        val local = LocalState(
            items = mine.flatMap { SyncItems.of(it, config.history, config.sites, config.rules).entries }.associate { it.key to it.value },
            names = mine.associate { checkNotNull(it.id) to it.name },
            held = profiles.filter { it.id in locked }.associate { checkNotNull(it.id) to it.name },
            clearing = clearing,
            kept = profiles.filter { it.id in clearing }.flatMap { SyncItems.of(it, config.history).keys }.filterTo(HashSet()) { it.kind == SyncMerge.VISIT },
        )
        val (states, offers) = held(files.map { it.state }, local, ledger, config, config.device)
        val merged = SyncMerge.merge(local, ledger, states, config.device, now(), config.history, config.sites, config.rules)
        val before = local.items.mapKeys { it.key.mapped(merged.renames) }
        val changes = merged.changes.mapNotNull { (key, value) -> SyncItems.change(key, value, before[key]) }
        dao.apply(merged.renames, changes, now(), HistoryRepository.bound(now()))
        store.save(merged.ledger)
        _offers.value = offers

        val here = dao.profiles().filter { !it.heldFromSync }.associate { it.syncId to ProfileId(it.id.toString()) }
        val sends = receive(store.sends(), devices, setOf(config.device) + former, here, merged.ledger.aliases).after(devices, now())
        store.save(sends)

        val tabs = mine.associate { (merged.renames[it.id] ?: checkNotNull(it.id)) to it.tabs.filter { tab -> tab.url != null } }
        val time = now()
        fun fileOf(items: Map<SyncKey, Pair<String, Stamp>>) = SyncFile.write(config.device, config.name, items, merged.deleted, tabs, time, sends, machine)
        // Past the size of a file, the newest visits go and the rest stays here.
        val (written, visitsLeftOut) = SyncFit.newestVisits(merged.items) { BackupFile.fitsEncrypted(fileOf(it), iterations) }
            ?: throw BackupException(BackupProblem.TooLarge)
        folder.write(own, BackupFile.write(fileOf(written), passphrase, iterations))
        // Only this device writes its id, and its database holds all a copy of its file held.
        ownFiles.filter { it.name != own }.forEach { folder.delete(it.name) }
        entries.filter { SyncFile.deviceOf(it.name) in former }.forEach { folder.delete(it.name) }

        val others = devices.filter { it.state.device !in former }
        _devices.value = others.sortedByDescending { it.writtenAt }.map { SyncDevice(it.state.device, it.name, it.writtenAt) }
        _otherTabs.value = others.flatMap { device ->
            device.tabs.mapNotNull { (id, tabs) ->
                val profile = here[merged.ledger.aliases[id] ?: id] ?: return@mapNotNull null
                profile to DeviceTabs(device.name, device.writtenAt, tabs)
            }
        }.filter { it.second.tabs.isNotEmpty() }.groupBy({ it.first }, { it.second }).mapValues { (_, list) -> list.sortedByDescending { it.writtenAt } }
        _status.update { it.copy(unreadable = read.values.count { it.second == null }, devices = others.size, visitsLeftOut = visitsLeftOut) }
        return null
    }

    /**
     * [remotes] without what waits for the person, and what waits ([SyncOffer]): a Site Rule that
     * is new here or sends links elsewhere, and a site allowed more, newer than what this device
     * last saw of it, unless the person declined it before. A delete that would take a site's
     * block away is left out too, so the block stays here. Nothing comes for a Profile that takes
     * no part, as the merge takes nothing for it.
     */
    private fun held(remotes: List<RemoteState>, local: LocalState, ledger: Ledger, config: SyncConfig, device: String): Pair<List<RemoteState>, List<SyncOffer>> {
        val declined = store.declined()
        val offered = mutableMapOf<SyncKey, Triple<String, Stamp, String>>()
        fun included(kind: Char) = (config.sites && kind == SyncItems.SITE) || (config.rules && kind == SyncItems.RULE)
        // Each thing by the id its Profile has once the merge has joined Profiles of one name.
        val joined = SyncMerge.join(local, ledger, remotes.filter { it.device != device })
        val items = local.items.mapKeys { it.key.mapped(joined.renames) }
        val seen = ledger.seen.mapKeys { it.key.mapped(joined.renames) }
        val names = local.names.mapKeys { joined.renames[it.key] ?: it.key }
        val held = local.held.keys.mapTo(HashSet()) { joined.renames[it] ?: it }
        val kept = remotes.map { remote ->
            remote.copy(
                items = remote.items.filter { (key, value) ->
                    val here = key.mapped(joined.aliases)
                    val waits = included(key.kind) && here.profile !in held && SyncItems.loosens(key, value.first, items[here]) &&
                        seen[here]?.let { value.second > it.stamp } != false
                    if (waits && offered[here]?.second?.let { it >= value.second } != true) {
                        offered[here] = Triple(value.first, value.second, names[here.profile] ?: remote.names[key.profile].orEmpty())
                    }
                    !waits
                },
                deleted = remote.deleted.filterNot { (key, _) -> SyncItems.unblocks(key, items[key.mapped(joined.aliases)]) },
            )
        }
        val offers = offered.map { (key, it) -> SyncOffer(key, it.first, it.third) }.filter { it.id !in declined }
        return kept to offers.sortedWith(compareBy({ it.profile }, { it.key.kind }, { it.pattern ?: it.setting?.origin }))
    }

    /**
     * Opens each Tab [devices] sent to this one that it hasn't opened yet, in the Profile it came
     * from. One for a Profile with a lock here, or none here, waits for a later sync. One sent
     * [SyncSends.KEEP_MS] ago or more, which its sender has let go of, never opens: this device
     * forgets what it opened after twice that, while a sender's file not written since, or an
     * old copy of it, may still list it. So does one sent as far ahead by the sender's clock.
     * [me] holds this device's id and those this phone had before its data was cleared, so a Tab
     * sent to the old one opens here too.
     */
    private suspend fun receive(sends: SyncSends, devices: List<OtherDevice>, me: Set<String>, here: Map<String, ProfileId>, aliases: Map<String, String>): SyncSends {
        val opened = sends.opened.toMutableMap()
        val time = now()
        devices.flatMap { it.sent }.filter { it.to in me && it.id !in opened && abs(time - it.sentAt) < SyncSends.KEEP_MS }.distinctBy { it.id }.sortedBy { it.sentAt }.forEach { tab ->
            val profile = here[aliases[tab.profile] ?: tab.profile] ?: return@forEach
            // The sending device may be older, and send them (SPEC, "Tracking parameters").
            if (openTab(profile, app.jrny.browser.address.TrackingParameters.strip(tab.url), tab.title)) opened[tab.id] = now()
        }
        return sends.copy(opened = opened)
    }

    companion object {
        /** The longest title a sent Tab carries. */
        private const val MAX_TITLE = 300

        /** The most other devices' files one sync opens. Each costs a key from the passphrase: PBKDF2 with [BackupFile.ITERATIONS] rounds. */
        const val MAX_FILES = 16

        /** The most one sync reads of them, as the folder gives their sizes. A device's file is about 1 MB. */
        const val MAX_READ_BYTES = 4L * BackupFile.MAX_BYTES
    }
}

/**
 * A Profile that takes no part in sync: one with a lock, and one cleared each time Okapi closes,
 * whose clear would otherwise reach the other devices as deletes (SPEC, "Sync").
 */
private val app.jrny.browser.data.SyncedProfile.heldFromSync: Boolean get() = locked || clearOnClose
