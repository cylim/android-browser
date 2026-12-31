package app.jrny.browser.profile

import android.content.Context
import app.jrny.browser.engine.Engine

/**
 * The web data store of one Profile: a GeckoView session context holding its cookies, site
 * storage, cache and service workers (ADR 0004, ADR 0006). Nothing in one store is visible from
 * another. A private store keeps its data in memory ([isPrivate]), apart from site databases
 * (SPEC, "Private Tabs").
 */
class WebProfile private constructor(
    /** The session context's id. */
    val name: String,
    val isPrivate: Boolean,
) {
    /**
     * Deletes everything the store keeps. GeckoView can do this while the app runs. [done] runs
     * once the wipe has finished, with true, or, before the built-in extension runs, once the
     * engine has it in hand, with false ([Engine.clearContext]).
     */
    fun clear(context: Context, done: (finished: Boolean) -> Unit = {}) = Engine.clearContext(context, name, done)

    /** Ends every site's exception from the engine's fingerprinter and cryptominer lists here. */
    fun clearTrackingExceptions(context: Context) = Engine.clearTrackingExceptions(context, name)

    override fun equals(other: Any?): Boolean = other is WebProfile && other.name == name && other.isPrivate == isPrivate

    override fun hashCode(): Int = name.hashCode()

    override fun toString(): String = name

    companion object {
        /**
         * The store for the Profile [id], named `jrny-profile-<id>` (ADR 0004). No Profile uses
         * GeckoView's default context, so a page loaded outside any Profile can't see a
         * Profile's data.
         */
        fun of(id: ProfileId): WebProfile = WebProfile("jrny-profile-${id.value}", isPrivate = false)

        /**
         * The temporary store for one private session of the Profile [id] (SPEC, "Private Tabs").
         * Each session has a store of its own, so a new session never meets what an earlier one
         * left behind. It keeps its data in memory, apart from site databases, which are encrypted
         * on disk until no private store is left.
         */
        fun privateOf(id: ProfileId, session: Int): WebProfile = WebProfile("jrny-private-${id.value}-$session", isPrivate = true)

        /**
         * The temporary store of one ephemeral Custom Tab of the Profile [id] (SPEC, "Custom
         * Tabs"), kept as a private session's is, apart from every Private Tab's. [window] counts
         * those windows since the app started, so each gets a store of its own.
         */
        fun ephemeralOf(id: ProfileId, window: Int): WebProfile = WebProfile("jrny-ephemeral-${id.value}-$window", isPrivate = true)

        /** The Profile whose own store [store] is, or null for a private store or any other. */
        fun idOf(store: WebProfile): ProfileId? =
            store.name.takeIf { !store.isPrivate && it.startsWith(PREFIX) }?.removePrefix(PREFIX)?.let(::ProfileId)

        /** The Profile [store] belongs to: its own store, or one of its private or ephemeral stores. */
        fun ownerOf(store: WebProfile): ProfileId? = idOf(store)
            ?: OWNED.matchEntire(store.name)?.groupValues?.get(1)?.let(::ProfileId)

        private const val PREFIX = "jrny-profile-"
        private val OWNED = Regex("jrny-(?:private|ephemeral)-(.+)-[0-9]+")
    }
}
