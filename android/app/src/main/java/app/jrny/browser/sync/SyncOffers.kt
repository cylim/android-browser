package app.jrny.browser.sync

/**
 * What a sync holds back from the merge for the person (SPEC, "Sync"). [remotes] are the other
 * devices' files without it, [offers] what the person is asked to add, and [newest] the time of
 * the newest stamp held back, which the merge counts as read, so a later change here is stamped
 * after it.
 */
data class Held(val remotes: List<RemoteState>, val offers: List<SyncOffer>, val newest: Long)

object SyncOffers {

    /**
     * [remotes] without what waits for the person, and what waits ([SyncOffer]): a Site Rule that
     * is new here or sends links elsewhere, and a site allowed more, newer than what this device
     * last saw of it, unless the person declined it before ([declined]). A delete that would take
     * a site's block away is left out too, so the block stays here, and so is the delete of this
     * device's rule for a pattern whose rule elsewhere waits: the rule stays until the person adds
     * that one. Nothing comes for a Profile that takes no part, as the merge takes nothing for it.
     * A rule for a pattern a Profile that takes no part holds here ([stuck]) waits unoffered: one
     * pattern has one rule, and adding it would change nothing.
     */
    fun hold(
        remotes: List<RemoteState>,
        local: LocalState,
        ledger: Ledger,
        device: String,
        sites: Boolean,
        rules: Boolean,
        declined: Set<String>,
        stuck: Set<String>,
    ): Held {
        val offered = mutableMapOf<SyncKey, Triple<String, Stamp, String>>()
        var newest = 0L
        fun included(kind: Char) = (sites && kind == SyncItems.SITE) || (rules && kind == SyncItems.RULE)
        // Each thing by the id its Profile has once the merge has joined Profiles of one name.
        val joined = SyncMerge.join(local, ledger, remotes.filter { it.device != device })
        val items = local.items.mapKeys { it.key.mapped(joined.renames) }
        val seen = ledger.seen.mapKeys { it.key.mapped(joined.renames) }
        val names = local.names.mapKeys { joined.renames[it.key] ?: it.key }
        val held = local.held.keys.mapTo(HashSet()) { joined.renames[it] ?: it }
        fun waits(key: SyncKey, value: Pair<String, Stamp>): Boolean {
            val here = key.mapped(joined.aliases)
            return included(key.kind) && here.profile !in held && SyncItems.loosens(key, value.first, items[here]) &&
                seen[here]?.let { value.second > it.stamp } != false
        }
        // The patterns whose rule from elsewhere waits: this device's rule for each stays meanwhile.
        val waitingPatterns = remotes.flatMapTo(HashSet()) { remote ->
            remote.items.filter { (key, value) -> key.kind == SyncItems.RULE && waits(key, value) }.mapNotNull { SyncItems.siteRule(it.value.first)?.pattern }
        }
        val kept = remotes.map { remote ->
            remote.copy(
                items = remote.items.filter { (key, value) ->
                    val here = key.mapped(joined.aliases)
                    val waits = waits(key, value)
                    if (waits) newest = maxOf(newest, value.second.time)
                    val offer = waits && (key.kind != SyncItems.RULE || SyncItems.siteRule(value.first)?.pattern !in stuck)
                    if (offer && offered[here]?.second?.let { it >= value.second } != true) {
                        offered[here] = Triple(value.first, value.second, names[here.profile] ?: remote.names[key.profile].orEmpty())
                    }
                    !waits
                },
                deleted = remote.deleted.filter { (key, at) ->
                    val here = items[key.mapped(joined.aliases)]
                    val waits = SyncItems.unblocks(key, here) ||
                        (key.kind == SyncItems.RULE && here?.let(SyncItems::siteRule)?.pattern?.let { it in waitingPatterns } == true)
                    if (waits) newest = maxOf(newest, at.time)
                    !waits
                },
            )
        }
        val offers = offered.map { (key, it) -> SyncOffer(key, it.first, it.third) }.filter { it.id !in declined }
        return Held(kept, offers.sortedWith(compareBy({ it.profile }, { it.key.kind }, { it.pattern ?: it.setting?.origin })), newest)
    }
}
