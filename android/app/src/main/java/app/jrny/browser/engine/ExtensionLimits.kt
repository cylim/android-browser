package app.jrny.browser.engine

import app.jrny.browser.data.ExtensionLimitDao
import app.jrny.browser.profile.ProfileId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * The Profiles each extension works in (SPEC, "Extensions", ADR 0009). An extension without an
 * entry works in every Profile, as every extension does until the person chooses. One limited to
 * Profiles that were all deleted works in none.
 */
data class ExtensionLimits(val chosen: Map<String, Set<ProfileId>> = emptyMap()) {
    fun allows(extension: String, profile: ProfileId): Boolean = chosen[extension]?.contains(profile) ?: true

    fun isLimited(extension: String): Boolean = extension in chosen

    companion object {
        val NONE = ExtensionLimits()

        /**
         * Whether an extension with [permissions] can be limited to some Profiles. One with the
         * cookies permission can't: GeckoView hands it every Profile's cookies when it asks for all
         * of them, whichever Profile is shown (ADR 0009).
         */
        fun canLimit(permissions: Collection<String>): Boolean = COOKIES !in permissions

        const val COOKIES = "cookies"
    }
}

/** An installed extension as the gate sees it: whether Okapi lets it run now ([appOn]). */
data class GatedExtension(val id: String, val appOn: Boolean)

/**
 * What the gate does for the Profile [profile] (SPEC, "Extensions"). GeckoView runs one set of
 * extensions for every Profile, so the only way to keep a limited one out of a Profile is to turn
 * it off while that Profile is shown, and to unload the other Profiles' pages while it is on.
 */
object GatePlan {
    /** Turned off before any page of [profile] loads: the ones that don't work there. */
    fun toTurnOff(extensions: List<GatedExtension>, limits: ExtensionLimits, profile: ProfileId): List<String> =
        extensions.filter { it.appOn && !limits.allows(it.id, profile) }.map { it.id }

    /** Turned on once [profile] is shown and nothing of the Profiles they don't work in is open. */
    fun toTurnOn(extensions: List<GatedExtension>, limits: ExtensionLimits, profile: ProfileId): List<String> =
        extensions.filter { !it.appOn && limits.allows(it.id, profile) }.map { it.id }

    /**
     * Whether [other]'s pages and files must be closed while [profile] is shown: a limited
     * extension that works in [profile] doesn't work in [other]. Off or on, so the person's own
     * switch never turns one on beside another Profile's pages.
     */
    fun keepsOut(extensions: List<GatedExtension>, limits: ExtensionLimits, profile: ProfileId, other: ProfileId): Boolean =
        other != profile && extensions.any { limits.isLimited(it.id) && limits.allows(it.id, profile) && !limits.allows(it.id, other) }
}

/** Where the person's choice of Profiles for each extension is kept. */
class ExtensionLimitRepository(private val dao: ExtensionLimitDao) {
    val limits: Flow<ExtensionLimits> = dao.observe().map { rows ->
        ExtensionLimits(
            rows.groupBy { it.extensionId }.mapValues { (_, of) -> of.mapNotNull { it.profileId?.let { id -> ProfileId(id.toString()) } }.toSet() },
        )
    }

    /** [extension] works in [profiles] only, or in every Profile when null. */
    suspend fun set(extension: String, profiles: Set<ProfileId>?) = dao.set(extension, profiles?.map { it.value.toLong() }?.toSet())

    /** A removed extension's choice goes with it. */
    suspend fun forget(extension: String) = dao.forget(extension)
}
