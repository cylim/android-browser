package app.jrny.browser.tab

import android.net.Uri
import android.system.Os
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * What a page's file field may get from the picker (SPEC, "File upload"): a file on disk only from
 * the camera's folder, so an app answering the picker can't hand the page Okapi's own data.
 */
@RunWith(AndroidJUnit4::class)
class UploadFilesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val captures = File(context.cacheDir, UploadFiles.CAPTURE_FOLDER).apply { mkdirs() }
    private val secret = File(context.filesDir, "upload-test-secret.txt").apply { writeText("cookies") }

    @After
    fun cleanUp() {
        captures.listFiles()?.filter { it.name.startsWith("upload-test") }?.forEach { it.delete() }
        secret.delete()
    }

    @Test
    fun aCameraPhotoGoesAsItIs() {
        val photo = File(captures, "upload-test-photo.jpg").apply { writeText("jpeg") }
        assertEquals(Uri.fromFile(photo), UploadFiles.readable(context, Uri.fromFile(photo)))
    }

    @Test
    fun anOtherFileOfOkapisIsRefused() {
        assertNull(UploadFiles.readable(context, Uri.fromFile(secret)))
        val database = context.getDatabasePath("jrny.db")
        assertNull(UploadFiles.readable(context, Uri.fromFile(database)))
    }

    @Test
    fun aPathThatClimbsOutOfTheCamerasFolderIsRefused() {
        val climbing = Uri.parse("file://${captures.path}/../../files/${secret.name}")
        assertNull(UploadFiles.readable(context, climbing))
    }

    @Test
    fun aLinkInTheCamerasFolderToAnotherFileIsRefused() {
        val link = File(captures, "upload-test-link.jpg")
        Os.symlink(secret.path, link.path)
        assertNull(UploadFiles.readable(context, Uri.fromFile(link)))
    }

    @Test
    fun aFolderInTheCamerasFolderIsRefused() {
        val folder = File(captures, "upload-test-folder").apply { mkdirs() }
        try {
            assertNull(UploadFiles.readable(context, Uri.fromFile(folder)))
        } finally {
            folder.delete()
        }
    }
}
