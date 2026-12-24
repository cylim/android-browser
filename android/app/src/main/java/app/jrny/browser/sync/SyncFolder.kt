package app.jrny.browser.sync

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import app.jrny.browser.backup.BackupFile
import app.jrny.browser.readAtMost
import java.io.IOException

/** The folder can't be reached: removed, or Okapi no longer has the person's leave to use it. */
class SyncFolderGone(cause: Throwable? = null) : IOException("The sync folder can't be reached", cause)

/**
 * A file in the sync folder: its name, a [version] that changes whenever the file does, and as
 * the folder says, when it last changed, in milliseconds since the epoch, and its size in bytes.
 */
data class SyncEntry(val name: String, val version: String, internal val address: String, val modified: Long = 0, val size: Long = 0)

/**
 * The folder the devices' files are in (ADR 0014). Only the devices' sync files are listed; Okapi
 * reads and writes nothing else there. Each call throws [SyncFolderGone] when the folder can't be
 * reached.
 */
interface SyncFolder {
    fun files(): List<SyncEntry>

    /** The file's bytes, or null for one larger than any backup, which isn't read. */
    fun read(entry: SyncEntry): ByteArray?

    /** Writes this device's file whole, in place of what it held. */
    fun write(name: String, bytes: ByteArray)

    fun delete(name: String)
}

/** A folder the person picked with Android's folder picker: a document tree that another app may provide. */
class DocumentFolder(private val resolver: ContentResolver, private val tree: Uri) : SyncFolder {

    private val parent: Uri get() = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    override fun files(): List<SyncEntry> = reaching {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        val cursor = resolver.query(children, columns, null, null, null) ?: throw SyncFolderGone()
        cursor.use { rows ->
            buildList {
                while (rows.moveToNext()) {
                    val name = rows.getString(1) ?: continue
                    if (!SyncFile.isSyncFile(name)) continue
                    val address = DocumentsContract.buildDocumentUriUsingTree(tree, rows.getString(0)).toString()
                    add(SyncEntry(name, "${rows.getLong(2)}:${rows.getLong(3)}", address, modified = rows.getLong(2), size = rows.getLong(3)))
                }
            }
        }
    }

    override fun read(entry: SyncEntry): ByteArray? = reaching {
        val stream = resolver.openInputStream(Uri.parse(entry.address)) ?: throw SyncFolderGone()
        stream.use { readAtMost(it) }
    }

    override fun write(name: String, bytes: ByteArray) = reaching {
        val target = files().firstOrNull { it.name == name }?.let { Uri.parse(it.address) }
            ?: DocumentsContract.createDocument(resolver, parent, "application/json", name)
            ?: throw SyncFolderGone()
        val stream = resolver.openOutputStream(target, "wt") ?: throw SyncFolderGone()
        stream.use { it.write(bytes) }
    }

    override fun delete(name: String) = reaching {
        files().filter { it.name == name }.forEach { DocumentsContract.deleteDocument(resolver, Uri.parse(it.address)) }
    }

    /** A lost permission, a removed folder or a provider that went away all mean the same here. */
    private inline fun <T> reaching(block: () -> T): T = try {
        block()
    } catch (e: SyncFolderGone) {
        throw e
    } catch (e: IOException) {
        throw SyncFolderGone(e)
    } catch (e: SecurityException) {
        throw SyncFolderGone(e)
    } catch (e: IllegalArgumentException) {
        throw SyncFolderGone(e)
    } catch (e: IllegalStateException) {
        throw SyncFolderGone(e)
    }
}

/** The stream's bytes, or null once it passes the most a backup holds. */
internal fun readAtMost(stream: java.io.InputStream): ByteArray? {
    val bytes = stream.readAtMost(BackupFile.MAX_BYTES + 1)
    return bytes.takeIf { it.size <= BackupFile.MAX_BYTES }
}
