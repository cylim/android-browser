package app.jrny.browser.ui

import app.jrny.browser.tab.UploadFiles
import java.io.File

/**
 * Removes the files made for pages and other apps before [startedAt], this start: photos and
 * videos the camera app took for file fields, copies of files handed to file fields, images
 * handed to other apps by Copy image and Share image, and pages' files a save or a print left
 * behind. It runs off the main thread while the window opens, so a file made since [startedAt]
 * stays.
 */
fun clearPageFiles(cacheDir: File, startedAt: Long) {
    fun older(file: File) = file.lastModified() < startedAt
    listOf(UploadFiles.CAPTURE_FOLDER, UploadFiles.COPY_FOLDER, Sharing.SHARED_FOLDER).forEach { name ->
        File(cacheDir, name).walkBottomUp().filter { it.isFile && older(it) }.forEach { it.delete() }
    }
    // Left by a process that ended mid-way: a page's file being saved, and a page being printed.
    cacheDir.listFiles { file -> older(file) && (file.name.startsWith("page-file") || (file.name.startsWith("temp") && file.name.endsWith(".pdf"))) }
        ?.forEach { it.delete() }
}
