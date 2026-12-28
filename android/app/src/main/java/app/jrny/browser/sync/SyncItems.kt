package app.jrny.browser.sync

import app.jrny.browser.backup.BackupBookmark
import app.jrny.browser.backup.BackupFolder
import app.jrny.browser.backup.BackupProfile
import app.jrny.browser.backup.BackupReading
import app.jrny.browser.backup.BackupVisit
import app.jrny.browser.profile.ProfileColor
import app.jrny.browser.data.SyncChange
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.util.Base64

/**
 * A backup's Profile as the things sync merges one by one, and back (ADR 0014). Each thing's key is
 * its kind's letter and a hash of what names it: a Folder's name ignoring case, a bookmark's or a
 * reading list page's address, a visit's address and time. Its value is its fields as JSON, the
 * same for the same fields on every device.
 */
object SyncItems {
    const val FOLDER = 'f'
    const val BOOKMARK = 'b'
    const val READING = 'r'

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    /** The Profile's name and look. */
    @Serializable
    data class Look(val name: String, val color: String, val icon: String, val emoji: String? = null, val tint: String = "Medium")

    /**
     * A Folder, with the name of its color, or null for none; a bookmark names its Folder by its
     * name in lower case. Whether it is collapsed stays on each device.
     */
    @Serializable
    private data class FolderValue(val name: String, val position: Long = 0, val color: String? = null)

    @Serializable
    private data class BookmarkValue(val url: String, val title: String = "", val createdAt: Long = 0, val folder: String? = null, val position: Long = 0)

    /** A short hash of [text]: 16 bytes of its SHA-256, in URL-safe Base64. */
    fun hash(text: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).copyOf(16))

    private fun key(profile: String, kind: Char, name: String) = SyncKey(profile, kind + hash(name))

    /** The things of [profile], which must have its id; with its visits only when [history]. */
    fun of(profile: BackupProfile, history: Boolean): Map<SyncKey, String> {
        val id = checkNotNull(profile.id) { "A synced Profile has an id" }
        val items = mutableMapOf<SyncKey, String>()
        items[SyncKey(id, SyncKey.LOOK)] = json.encodeToString(Look.serializer(), Look(profile.name, profile.color, profile.icon, profile.emoji, profile.tint))
        profile.folders.forEach { folder ->
            items[key(id, FOLDER, folder.name.lowercase())] = json.encodeToString(FolderValue.serializer(), FolderValue(folder.name, folder.position, folder.color))
        }
        profile.bookmarks.forEach { bookmark ->
            val folder = bookmark.folder?.let(profile.folders::getOrNull)?.name?.lowercase()
            items[key(id, BOOKMARK, bookmark.url)] =
                json.encodeToString(BookmarkValue.serializer(), BookmarkValue(bookmark.url, bookmark.title, bookmark.createdAt, folder, bookmark.position))
        }
        profile.readingList.forEach { items[key(id, READING, it.url)] = json.encodeToString(BackupReading.serializer(), it) }
        if (history) profile.history.forEach { items[key(id, SyncMerge.VISIT, "${it.url}\n${it.visitedAt}")] = json.encodeToString(BackupVisit.serializer(), it) }
        return items
    }

    /** The name in a Profile's look, or null for a value that isn't one. */
    fun nameOf(look: String): String? = decode(Look.serializer(), look)?.name

    /**
     * The Profile [id] made of [values], its things' values; null without its look. A value that
     * isn't what its kind holds is left out. Tabs, Site Rules and Site settings stay empty.
     */
    fun profile(id: String, values: Collection<Pair<Char, String>>): BackupProfile? {
        val look = values.firstOrNull { it.first == SyncKey.LOOK[0] }?.let { decode(Look.serializer(), it.second) } ?: return null
        val folders = values.filter { it.first == FOLDER }.mapNotNull { decode(FolderValue.serializer(), it.second) }
            .distinctBy { it.name.lowercase() }.sortedBy { it.position }
        val folderIndex = folders.mapIndexed { index, folder -> folder.name.lowercase() to index }.toMap()
        return BackupProfile(
            id = id,
            name = look.name,
            color = look.color,
            icon = look.icon,
            emoji = look.emoji,
            tint = look.tint,
            folders = folders.map { BackupFolder(it.name, it.position, color = it.color) },
            bookmarks = values.filter { it.first == BOOKMARK }.mapNotNull { decode(BookmarkValue.serializer(), it.second) }.sortedBy { it.position }
                .map { BackupBookmark(it.url, it.title, it.createdAt, it.folder?.let(folderIndex::get), it.position) },
            history = values.filter { it.first == SyncMerge.VISIT }.mapNotNull { decode(BackupVisit.serializer(), it.second) }.sortedBy { it.visitedAt },
            readingList = values.filter { it.first == READING }.mapNotNull { decode(BackupReading.serializer(), it.second) }.sortedBy { it.addedAt },
        )
    }

    /**
     * The change that makes [key] hold [value], or deletes it when [value] is null: [old] is what
     * it holds here, which names what to delete. Null for a value that isn't what its kind holds.
     */
    fun change(key: SyncKey, value: String?, old: String?): SyncChange? {
        val profile = key.profile
        val text = value ?: old ?: return null
        return when (key.kind) {
            SyncKey.LOOK[0] -> if (value == null) {
                null
            } else {
                decode(Look.serializer(), value)?.let {
                    SyncChange.Look(profile, it.name, it.color, it.emoji?.let { emoji -> app.jrny.browser.profile.ProfileRepository.EMOJI + emoji } ?: it.icon, it.tint)
                }
            }
            FOLDER -> decode(FolderValue.serializer(), text)?.let {
                if (value == null) SyncChange.FolderGone(profile, it.name) else SyncChange.Folder(profile, it.name, it.position, ProfileColor.named(it.color)?.name)
            }
            BOOKMARK -> decode(BookmarkValue.serializer(), text)?.let {
                if (value == null) SyncChange.BookmarkGone(profile, it.url) else SyncChange.Bookmark(profile, it.url, it.title, it.createdAt, it.folder, it.position)
            }
            READING -> decode(BackupReading.serializer(), text)?.let {
                if (value == null) SyncChange.ReadingGone(profile, it.url) else SyncChange.Reading(profile, it.url, it.title, it.addedAt, it.readAt)
            }
            SyncMerge.VISIT -> decode(BackupVisit.serializer(), text)?.let {
                if (value == null) SyncChange.VisitGone(profile, it.url, it.visitedAt) else SyncChange.Visit(profile, it.url, it.title, it.visitedAt)
            }
            else -> null
        }
    }

    /** When the visit [value] holds was made, or null for a value that isn't a visit. */
    fun visitedAt(value: String): Long? = decode(BackupVisit.serializer(), value)?.visitedAt

    private fun <T> decode(serializer: kotlinx.serialization.KSerializer<T>, text: String): T? =
        try {
            json.decodeFromString(serializer, text)
        } catch (_: IllegalArgumentException) {
            // kotlinx-serialization's errors, SerializationException among them, are IllegalArgumentExceptions.
            null
        }
}
