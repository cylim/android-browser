package app.jrny.browser.tab

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import app.jrny.browser.profile.ProfileId

/**
 * What each Tab's page last looked like, for the Tab Overview's grid (SPEC, "Tab Overview"). Kept
 * in memory only, never on disk, and at most [maxBytes] of them: past that the least recently
 * kept go first, and their cards show the site's mark instead.
 *
 * A preview belongs to the address it was taken of. Once its Tab shows another address, it is no
 * longer shown, so a card never shows one page's picture under another page's name.
 */
class TabPreviews<T : Any>(private val maxBytes: Long, private val sizeOf: (T) -> Long) {
    private class Preview<T>(val profile: ProfileId, val url: String, val image: T)

    // In access order: the first entry is the least recently kept or shown.
    private val kept = LinkedHashMap<TabId, Preview<T>>(16, 0.75f, true)
    private var bytes = 0L

    /** Changes with every preview kept or dropped, so the grid draws again. */
    var version by mutableIntStateOf(0)
        private set

    /** [tab]'s preview, while the Tab still shows the address it was taken of. */
    fun of(tab: SavedTab): T? {
        version
        val preview = synchronized(this) { kept[tab.id] } ?: return null
        return preview.image.takeIf { tab.url != null && preview.url == tab.url }
    }

    /** Keeps [image] as [tab]'s preview of [url], in place of the one before. */
    fun keep(tab: TabId, profile: ProfileId, url: String, image: T) {
        val size = sizeOf(image)
        if (size > maxBytes) return
        synchronized(this) {
            kept.remove(tab)?.let(::drop)
            kept[tab] = Preview(profile, url, image)
            bytes += size
            trimTo(maxBytes)
        }
        version++
    }

    /** Drops [tab]'s preview: it closed. */
    fun remove(tab: TabId) = removeIf { id, _ -> id == tab }

    /** Drops every preview of [profile]: it was deleted, or its lock was turned on. */
    fun removeProfile(profile: ProfileId) = removeIf { _, owner -> owner == profile }

    /** Drops every Private Tab's preview. */
    fun removePrivate() = removeIf { id, _ -> id.value < 0 }

    /** Drops the Private Tabs' previews of [profiles], whose Private Tabs closed with their window. */
    fun removePrivate(profiles: Set<ProfileId>) = removeIf { id, owner -> id.value < 0 && owner in profiles }

    /** Keeps at most [fraction] of the room previews may take: Android warned that memory runs short. */
    fun trim(fraction: Double) {
        synchronized(this) { trimTo((maxBytes * fraction).toLong()) }
        version++
    }

    /** How many previews are kept. */
    val size: Int get() = synchronized(this) { kept.size }

    private fun removeIf(matches: (TabId, ProfileId) -> Boolean) {
        val removed = synchronized(this) {
            val gone = kept.entries.filter { (id, preview) -> matches(id, preview.profile) }
            gone.forEach { (id, preview) ->
                kept.remove(id)
                drop(preview)
            }
            gone.isNotEmpty()
        }
        if (removed) version++
    }

    private fun trimTo(limit: Long) {
        while (bytes > limit) {
            val oldest = kept.entries.firstOrNull() ?: break
            kept.remove(oldest.key)
            drop(oldest.value)
        }
    }

    // Not recycled: a card may still be drawing it. The collector frees it.
    private fun drop(preview: Preview<T>) {
        bytes -= sizeOf(preview.image)
    }
}
