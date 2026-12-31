package app.jrny.browser.icons

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import app.jrny.browser.address.WebAddress
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.tab.displayHost
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * The icons of the sites a Profile has shown, for its Tab list (SPEC, "Site icons"). One small
 * picture per site, in a folder of its own for each Profile under [root], which is the app's
 * private storage: never backed up, and never visible from another Profile.
 *
 * A file is named by a digest of the site's name, so the folder doesn't read as a list of sites.
 */
class SiteIconStore(private val root: File, private val io: CoroutineDispatcher = Dispatchers.IO) {

    private val memory = LruCache<String, Bitmap>(MEMORY_ENTRIES)
    private val changes = MutableStateFlow(0)

    /** Held while a file is written or a folder deleted, so a save can't bring back a folder [clear] just removed. */
    private val lock = Any()

    /** The Profiles deleted in this run: a page still on screen may report an icon after its Profile is gone. */
    private val gone = mutableSetOf<ProfileId>()

    /** Grows whenever an icon is saved or removed, so a list showing icons looks again. */
    val version: StateFlow<Int> = changes.asStateFlow()

    /** The icon kept in memory for the site of [url] in [profile], without touching the disk. */
    fun cached(profile: ProfileId, url: String?): Bitmap? = key(profile, url)?.let(memory::get)

    /**
     * The icon of the site of [url] in [profile], or null when it has none yet. A host without
     * an icon of its own, such as `m.example.com`, takes that of its registrable domain,
     * `example.com` or `www.example.com`, once [profile] has one: the same site, never a sibling
     * such as `blog.example.com`, and never another registrable domain's, such as another
     * `github.io` site's.
     */
    suspend fun load(profile: ProfileId, url: String?): Bitmap? {
        val key = key(profile, url) ?: return null
        memory.get(key)?.let { return it }
        return withContext(io) {
            val host = displayHost(url).lowercase()
            sameSite(host).firstNotNullOfOrNull { name ->
                file(profile, name).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
            }?.also { memory.put(key, it) }
        }
    }

    /**
     * Keeps [icon] as the icon of the site of [url] in [profile], scaled down to [MAX_SIZE]. An
     * address that isn't a web page's has no site, and nothing is kept. Returns whether it was
     * kept: an icon is a nicety, so a full disk only leaves the letter in its place.
     *
     * Every page load of a site reports its icon again. The same picture is not written again and
     * doesn't grow [version], so the Tab list doesn't redraw its marks on each load.
     */
    suspend fun save(profile: ProfileId, url: String, icon: Bitmap): Boolean {
        val key = key(profile, url) ?: return false
        val small = if (icon.width <= MAX_SIZE && icon.height <= MAX_SIZE) {
            icon
        } else {
            val scale = MAX_SIZE.toFloat() / maxOf(icon.width, icon.height)
            Bitmap.createScaledBitmap(icon, (icon.width * scale).toInt().coerceAtLeast(1), (icon.height * scale).toInt().coerceAtLeast(1), true)
        }
        val written = withContext(io) {
            val file = file(profile, displayHost(url))
            val png = ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            synchronized(lock) {
                if (profile in gone) return@withContext false
                if (runCatching { file.readBytes() }.getOrNull()?.contentEquals(png) == true) return@withContext null
                // Written beside the file and moved over it, so a reader never sees half a picture.
                // Each save has a draft of its own: two Tabs can report the same site's icon at once.
                var draft: File? = null
                try {
                    file.parentFile?.mkdirs()
                    draft = File.createTempFile("icon", ".tmp", file.parentFile)
                    draft.writeBytes(png)
                    draft.renameTo(file)
                } catch (_: IOException) {
                    false
                } finally {
                    draft?.delete()
                }
            }
        }
        if (written == null) {
            memory.put(key, small)
            return true
        }
        if (!written) return false
        // Hosts of this site that showed its old icon in place of their own show the new one.
        val host = displayHost(url).lowercase()
        memory.snapshot().keys.filter { it.startsWith(profile.value + "/") && it.endsWith(".$host") }.forEach(memory::remove)
        memory.put(key, small)
        changes.update { it + 1 }
        return true
    }

    /**
     * Removes [profile]'s icons except those of the sites of [keep]: the pages it still has on
     * record. Called when its history is cleared, so no visited site stays behind as a picture.
     */
    suspend fun keepOnly(profile: ProfileId, keep: Collection<String>) {
        val names = keep.map { displayHost(it) }.filter { it.isNotEmpty() }.map(::fileName).toSet()
        withContext(io) { folder(profile).listFiles()?.filter { it.name !in names }?.forEach(File::delete) }
        forget(profile)
    }

    /** Removes every icon of [profile], when the Profile is deleted, and keeps none it reports later. */
    suspend fun clear(profile: ProfileId) {
        withContext(io) {
            synchronized(lock) {
                gone += profile
                folder(profile).deleteRecursively()
            }
        }
        forget(profile)
    }

    /**
     * Removes the icons of every Profile but [live], at each start: those of a Profile deleted
     * while the app was ended before [clear] ran, as Android can end it at any moment.
     */
    suspend fun keepProfiles(live: Set<ProfileId>) {
        val names = live.map { it.value }.toSet()
        withContext(io) {
            synchronized(lock) { root.listFiles()?.filter { it.isDirectory && it.name !in names }?.forEach { it.deleteRecursively() } }
        }
    }

    private fun forget(profile: ProfileId) {
        memory.snapshot().keys.filter { it.startsWith(profile.value + "/") }.forEach(memory::remove)
        changes.update { it + 1 }
    }

    private fun key(profile: ProfileId, url: String?): String? =
        displayHost(url).takeIf { it.isNotEmpty() }?.let { profile.value + "/" + it.lowercase() }

    private fun folder(profile: ProfileId) = File(root, profile.value)

    /** The hosts whose icon [host] shows, in order: its own, then its registrable domain's, which `www.` shares. */
    private fun sameSite(host: String): List<String> = listOf(host, WebAddress.splitAtRegistrableDomain(host).second).distinct()

    private fun file(profile: ProfileId, host: String) = File(folder(profile), fileName(host))

    private fun fileName(host: String): String =
        MessageDigest.getInstance("SHA-256").digest(host.lowercase().toByteArray()).take(16).joinToString("") { "%02x".format(it) } + ".png"

    companion object {
        /** An icon's longer side, in pixels: enough for a 20dp mark on any screen. */
        const val MAX_SIZE = 96

        private const val MEMORY_ENTRIES = 256
    }
}
