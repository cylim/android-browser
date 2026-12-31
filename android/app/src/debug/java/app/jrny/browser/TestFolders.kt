package app.jrny.browser

import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import java.io.File
import java.io.FileNotFoundException

/**
 * Debug builds only: the folders under the app's cache folder [FOLDER], as a documents provider,
 * so a test hands a page a folder as Android's folder picker would, by a tree address. A
 * document's id is its path under [FOLDER].
 */
class TestFolders : DocumentsProvider() {
    private val base: File get() = File(context!!.cacheDir, FOLDER).canonicalFile

    override fun onCreate(): Boolean = true

    override fun queryRoots(projection: Array<out String>?): Cursor =
        MatrixCursor(projection ?: arrayOf(Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE, Root.COLUMN_FLAGS)).apply {
            newRow().add(Root.COLUMN_ROOT_ID, "root").add(Root.COLUMN_DOCUMENT_ID, "").add(Root.COLUMN_TITLE, "Test folders").add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_IS_CHILD)
        }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor =
        MatrixCursor(projection ?: COLUMNS).apply { add(this, documentId) }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor =
        MatrixCursor(projection ?: COLUMNS).apply {
            fileOf(parentDocumentId).listFiles().orEmpty().sortedBy { it.name }.forEach { add(this, idOf(it)) }
        }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor =
        ParcelFileDescriptor.open(fileOf(documentId), ParcelFileDescriptor.MODE_READ_ONLY)

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean =
        fileOf(documentId).canonicalPath.startsWith(fileOf(parentDocumentId).canonicalPath)

    private fun add(cursor: MatrixCursor, id: String) {
        val file = fileOf(id)
        cursor.newRow()
            .add(Document.COLUMN_DOCUMENT_ID, id)
            .add(Document.COLUMN_DISPLAY_NAME, file.name)
            .add(Document.COLUMN_MIME_TYPE, if (file.isDirectory) Document.MIME_TYPE_DIR else "text/plain")
            .add(Document.COLUMN_SIZE, file.length())
            .add(Document.COLUMN_LAST_MODIFIED, file.lastModified())
            .add(Document.COLUMN_FLAGS, 0)
    }

    private fun idOf(file: File): String = file.canonicalPath.removePrefix(base.path).removePrefix("/")

    private fun fileOf(id: String): File {
        val file = File(base, id).canonicalFile
        if (file != base && !file.path.startsWith(base.path + "/")) throw FileNotFoundException(id)
        return file
    }

    companion object {
        const val FOLDER = "test-folders"
        private val COLUMNS = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS,
        )
    }
}
