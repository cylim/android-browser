package app.jrny.browser.sync

import kotlinx.serialization.Serializable

/**
 * A Tab sent to another device (SPEC, "Sync"): [to] is that device's id, [profile] the Profile's
 * sync id. It stays in the sender's file until [to]'s file says it opened it, or for [SyncSends.KEEP_MS].
 */
@Serializable
data class SentTab(val id: String, val to: String, val profile: String, val url: String, val title: String = "", val sentAt: Long = 0)

/** Another device that syncs through the folder, as its file names it, and when it last wrote its file. */
data class SyncDevice(val id: String, val name: String, val lastSynced: Long = 0)

/**
 * What this device keeps of sent Tabs: those it sent that the other device hasn't opened yet, and
 * the ids of those it opened itself, by when, so each opens once and its sender can let it go.
 */
@Serializable
data class SyncSends(val pending: List<SentTab> = emptyList(), val opened: Map<String, Long> = emptyMap()) {

    /**
     * What is left after a sync read [others]: a sent Tab goes once its device says it opened it,
     * or after [KEEP_MS]; an id this device opened is remembered for as long as a sender keeps it.
     */
    fun after(others: List<OtherDevice>, now: Long): SyncSends {
        val openedThere = others.associate { it.state.device to it.opened }
        return SyncSends(
            pending = pending.filter { it.id !in openedThere[it.to].orEmpty() && now - it.sentAt < KEEP_MS },
            opened = opened.filterValues { now - it < 2 * KEEP_MS },
        )
    }

    companion object {
        /** How long a sent Tab waits for its device: 14 days. */
        const val KEEP_MS = 14L * 24 * 60 * 60 * 1000
    }
}
