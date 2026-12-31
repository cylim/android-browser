package app.jrny.browser.sync

import kotlinx.serialization.Serializable

/**
 * When a thing last changed, and on which device (ADR 0014). The later [time] wins, and the
 * [device] id breaks a tie, so every device orders two stamps the same way.
 */
@Serializable
data class Stamp(val time: Long, val device: String) : Comparable<Stamp> {
    override fun compareTo(other: Stamp): Int = compareValuesBy(this, other, { it.time }, { it.device })
}

/**
 * One thing that sync keeps the same on every device: [thing] in the Profile whose stable id is
 * [profile]. [thing] is [LOOK] for the Profile's name and look, or a kind's letter and a hash
 * (see [SyncItems]), so a deleted page's address isn't kept.
 */
data class SyncKey(val profile: String, val thing: String) {
    val kind: Char get() = thing[0]

    override fun toString(): String = "$profile/$thing"

    /** The same thing, in the Profile [ids] maps this one's to, if it maps it. */
    fun mapped(ids: Map<String, String>): SyncKey = ids[profile]?.let { copy(profile = it) } ?: this

    companion object {
        const val LOOK = "p"

        fun parse(text: String): SyncKey? {
            val slash = text.indexOf('/')
            if (slash <= 0 || slash == text.length - 1) return null
            return SyncKey(text.substring(0, slash), text.substring(slash + 1))
        }
    }
}

/** What a device last knew of a thing: the hash of its value, or null for a deleted one, and its [stamp]. */
@Serializable
data class Seen(val hash: String?, val stamp: Stamp)

/**
 * A device's own record of its last sync, kept on the device (ADR 0014). [seen] holds no value,
 * only hashes. [aliases] map a Profile id of another device to the one this device keeps for that
 * Profile, after two Profiles of the same name met. [left] are the Profiles deleted on this device,
 * which it no longer syncs. [clock] is the newest stamp's time it has made or read. [forgotten] is
 * the newest stamp's time of the tombstones it no longer keeps: a thing it hasn't seen that is no
 * newer than that was deleted, so an old file can't bring it back. [kinds] are the kinds the last
 * sync included, or null for a ledger from before they were kept.
 */
data class Ledger(
    val seen: Map<SyncKey, Seen> = emptyMap(),
    val aliases: Map<String, String> = emptyMap(),
    val left: Set<String> = emptySet(),
    val clock: Long = 0,
    val forgotten: Long = 0,
    val kinds: Set<Char>? = null,
)

/**
 * What this device has now. [items] are the things of its Profiles that sync, by key, with their
 * values; [names] are those Profiles' names by id. [held] are its Profiles that take no part, each
 * with its name: those with a lock. Nothing of theirs is written, and nothing from another device
 * changes them.
 */
data class LocalState(
    val items: Map<SyncKey, String>,
    val names: Map<String, String>,
    val held: Map<String, String> = emptyMap(),
    /**
     * The held Profiles that "Clear when Okapi closes": their visits go each time Okapi closes,
     * which is no delete, so at their return the other devices' visits come back and none goes.
     */
    val clearing: Set<String> = emptySet(),
    /** The [clearing] Profiles' visits still on this device: not cleared yet, so not gone. */
    val kept: Set<SyncKey> = emptySet(),
)

/** What another device's file holds: its things with their stamps, its tombstones, and its Profiles' names. */
data class RemoteState(
    val device: String,
    val items: Map<SyncKey, Pair<String, Stamp>>,
    val deleted: Map<SyncKey, Stamp>,
    val names: Map<String, String>,
)

/**
 * What a sync does. [changes] are what this device must make so: a new value for a thing, or null
 * to delete it. [renames] give this device's Profiles that take another id, a Profile of the same
 * name on a device it met for the first time. [items] and [deleted] are what its own file holds.
 */
data class SyncOutcome(
    val ledger: Ledger,
    val changes: Map<SyncKey, String?>,
    val renames: Map<String, String>,
    val items: Map<SyncKey, Pair<String, Stamp>>,
    val deleted: Map<SyncKey, Stamp>,
)

/**
 * The merge, as a pure function of what this device has, what it last synced and the other
 * devices' files (ADR 0014). For each thing, the change with the newer [Stamp] wins, a delete
 * included. A file that is missing or skipped deletes nothing: only a tombstone does. Any order of
 * the same files gives the same result.
 */
object SyncMerge {
    /** How long a tombstone is kept, in milliseconds. */
    const val TOMBSTONE_MS = 90L * 24 * 60 * 60 * 1000

    /** A visit's kind: only synced when the person includes history. */
    const val VISIT = 'v'

    fun merge(
        local: LocalState,
        ledger: Ledger,
        remotes: List<RemoteState>,
        device: String,
        now: Long,
        history: Boolean,
        sites: Boolean = false,
        rules: Boolean = false,
        /** The newest stamp's time of what was read but held back for the person ([SyncOffers]). */
        heldBack: Long = 0,
    ): SyncOutcome {
        // A kind the person left out, or one of a later version, is neither written nor taken.
        fun included(kind: Char) =
            kind in SyncItems.KINDS && (history || kind != VISIT) && (sites || kind != SyncItems.SITE) && (rules || kind != SyncItems.RULE)
        val others = remotes.filter { it.device != device }
        val (aliases, renames, postponed) = join(local, ledger, others)

        val items = local.items.mapKeys { it.key.mapped(renames) }
        val names = local.names.mapKeys { renames[it.key] ?: it.key }
        val before = ledger.seen.mapKeys { it.key.mapped(renames) }
        val left = (ledger.left + before.keys.map { it.profile } - local.held.keys) - names.keys
        fun syncs(key: SyncKey) =
            key.profile !in local.held && key.profile !in left && key.profile !in postponed && included(key.kind)
        // A Profile that isn't synced now keeps what was seen of it, for when it is again; a deleted one keeps nothing.
        val seen = before.filterKeys { it.profile !in left && included(it.kind) }.toMutableMap()
        // What this device saw of a clearing Profile's visits, once cleared, counts as older than
        // every device's copy, so its own clear is no change, and the copies come back once it
        // syncs again. A visit not cleared yet keeps what was seen, so another device's delete wins.
        val kept = local.kept.mapTo(HashSet()) { it.mapped(renames) }
        seen.replaceAll { key, was -> if (key.profile in local.clearing && key.kind == VISIT && was.hash != null && key !in kept) Seen(null, Stamp(0, device)) else was }

        val read = others.map { remote ->
            RemoteState(
                remote.device,
                remote.items.mapKeys { it.key.mapped(aliases) },
                remote.deleted.mapKeys { it.key.mapped(aliases) },
                remote.names.mapKeys { aliases[it.key] ?: it.key },
            )
        }
        val newest = maxOf(ledger.clock, heldBack, read.maxOfOrNull { remote -> (remote.items.values.map { it.second.time } + remote.deleted.values.map { it.time }).maxOrNull() ?: 0 } ?: 0)
        // Later than every stamp read: a change made after reading another wins over it, whatever the clocks say.
        val stamp = Stamp(maxOf(now, newest + 1), device)
        // At a device's first sync, what it had before that another device's file also has counts
        // as older than that file's, so joining a folder adds what is missing and changes nothing elsewhere.
        // So does a kind the person includes now that the last sync left out: its things were
        // neither written nor followed meanwhile, and the other devices' values for them stand.
        val kinds = SyncItems.KINDS.filterTo(HashSet(), ::included)
        val newKinds = if (ledger.clock == 0L) kinds else kinds - (ledger.kinds ?: kinds)
        val elsewhere = read.flatMapTo(mutableSetOf()) { remote -> (remote.items.keys + remote.deleted.keys).filter { it.kind in newKinds } }

        // This device's own changes since its last sync.
        for (key in items.keys + seen.keys) {
            if (!syncs(key)) continue
            val hash = items[key]?.let(SyncItems::hash)
            val was = seen[key]
            if (was == null && hash == null) continue
            if (was?.hash != hash) seen[key] = Seen(hash, if (was == null && key in elsewhere) Stamp(0, device) else stamp)
        }

        // The other devices' changes, where newer.
        val won = mutableMapOf<SyncKey, String?>()
        fun take(key: SyncKey, value: String?, at: Stamp) {
            if (!syncs(key)) return
            val was = seen[key]
            if (was != null && at <= was.stamp) return
            // A thing whose tombstone was forgotten, from a file older than the delete.
            if (was == null && ledger.forgotten > 0 && at.time <= ledger.forgotten) return
            seen[key] = Seen(value?.let(SyncItems::hash), at)
            won[key] = value
        }
        // Looks first: a thing joins only a Profile that is here or comes now. No Profile is deleted by another device.
        read.forEach { remote -> remote.items.forEach { (key, value) -> if (key.thing == SyncKey.LOOK) take(key, value.first, value.second) } }
        val profiles = names.keys + won.filterValues { it != null }.keys.map { it.profile }
        read.forEach { remote ->
            remote.items.forEach { (key, value) -> if (key.thing != SyncKey.LOOK && key.profile in profiles) take(key, value.first, value.second) }
            remote.deleted.forEach { (key, at) -> if (key.thing != SyncKey.LOOK && key.profile in profiles) take(key, null, at) }
        }
        val changes = won.filter { (key, value) -> items[key] != value }

        // A tombstone goes after 90 days, unless a file still holds the thing from before the
        // delete: that device was away, and hears of the delete when it is back.
        var forgotten = ledger.forgotten
        seen.entries.removeAll { (key, it) ->
            // A held Profile's are kept: it hears of no delete while held, and acts on none.
            val old = it.hash == null && key.profile !in local.held && it.stamp.time < now - TOMBSTONE_MS && read.none { remote -> remote.items[key]?.second?.let { held -> held < it.stamp } == true }
            if (old) forgotten = maxOf(forgotten, it.stamp.time)
            old
        }

        val after = (items + changes).filter { (key, value) -> value != null && syncs(key) }
        return SyncOutcome(
            ledger = Ledger(seen, aliases, left, clock = maxOf(newest, stamp.time), forgotten = forgotten, kinds = kinds),
            changes = changes,
            renames = renames,
            items = after.mapValues { (key, value) -> checkNotNull(value) to (seen[key]?.stamp ?: stamp) },
            deleted = seen.filter { (key, it) -> it.hash == null && syncs(key) }.mapValues { it.value.stamp },
        )
    }

    internal data class Joined(val aliases: Map<String, String>, val renames: Map<String, String>, val postponed: Set<String>)

    /**
     * Profiles of the same name, ignoring case, on devices that never met become one: each new id
     * joins a Profile of its name that is here, or that another file brings now, and the group
     * keeps its smallest id, so every device makes the same choice without asking another. Two
     * Profiles of one device never join. [Joined.aliases] map an id to the one kept,
     * [Joined.renames] this device's own Profiles that take another id. An id named like a Profile
     * here that has a lock waits, [Joined.postponed], so its unlock doesn't find two of that name.
     */
    internal fun join(local: LocalState, ledger: Ledger, others: List<RemoteState>): Joined {
        val aliases = ledger.aliases.toMutableMap()
        val renames = mutableMapOf<String, String>()
        val postponed = mutableSetOf<String>()
        val known = ledger.seen.keys.mapTo(mutableSetOf()) { it.profile } + ledger.left + local.names.keys + local.held.keys
        // The Profiles a new id may join, by the id they keep now.
        val candidates = local.names.toMutableMap()
        for (remote in others) {
            val joined = mutableSetOf<String>()
            for ((id, name) in remote.names) {
                if (id in aliases || id in known || id in candidates) continue
                if (local.held.values.any { it.equals(name, ignoreCase = true) }) {
                    postponed += id
                    continue
                }
                val match = candidates.entries.firstOrNull { (kept, hers) ->
                    kept !in remote.names && kept !in joined && hers.equals(name, ignoreCase = true)
                }?.key
                if (match == null) {
                    candidates[id] = name
                    continue
                }
                if (match < id) {
                    aliases[id] = match
                    joined += match
                } else {
                    aliases.replaceAll { _, to -> if (to == match) id else to }
                    aliases[match] = id
                    local.names.keys.firstOrNull { (renames[it] ?: it) == match }?.let { renames[it] = id }
                    candidates.remove(match)
                    candidates[id] = name
                    joined += id
                }
            }
        }
        return Joined(aliases, renames, postponed)
    }
}
