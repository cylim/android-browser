package app.jrny.browser.sync

import java.io.File

/** A folder on this device's own storage, for the device tests: a stand-in for one the person picks. */
class LocalFolder(private val folder: File) : SyncFolder {
    override fun files(): List<SyncEntry> {
        val list = folder.listFiles() ?: throw SyncFolderGone()
        return list.filter { it.isFile && SyncFile.isSyncFile(it.name) }.map { SyncEntry(it.name, "${it.lastModified()}:${it.length()}", it.path, it.lastModified(), it.length()) }
    }

    override fun read(entry: SyncEntry): ByteArray? = File(entry.address).inputStream().use(::readAtMost)

    override fun write(name: String, bytes: ByteArray) {
        if (!folder.isDirectory) throw SyncFolderGone()
        File(folder, name).writeBytes(bytes)
    }

    override fun delete(name: String) {
        File(folder, name).delete()
    }
}

