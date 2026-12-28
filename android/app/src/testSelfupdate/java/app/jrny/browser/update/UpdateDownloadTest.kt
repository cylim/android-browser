package app.jrny.browser.update

import app.jrny.browser.engine.ReleaseAsset
import app.jrny.browser.engine.ReleaseList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/** How a release's file is downloaded (ADR 0020), against answers made up here. */
class UpdateDownloadTest {

    private val file = File.createTempFile("update", ".apk")

    @After
    fun delete() {
        file.delete()
    }

    private val bytes = ByteArray(300_000) { (it % 251).toByte() }
    private val sha256 = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private val start = "https://github.com/cylim/android-browser/releases/download/v0.2.0/okapi-arm64-v8a.apk"
    private val asset = "https://release-assets.githubusercontent.com/github-production-release-asset/1/okapi?sig=x"

    private val asked = mutableListOf<String>()

    private fun download(asset: ReleaseAsset = ReleaseAsset(bytes.size.toLong(), sha256), answers: (String) -> Fetched): Downloaded = runBlocking {
        UpdateDownload(UpdateDownload.GITHUB_HOSTS) { url -> asked += url; answers(url) }.into(start, asset, file) { _, _ -> }
    }

    private fun redirect(to: String) = Fetched(302, mapOf("Location" to to), null)

    private fun ok(body: ByteArray = bytes, length: Long? = body.size.toLong()) =
        Fetched(200, length?.let { mapOf("Content-Length" to "$it") }.orEmpty(), ByteArrayInputStream(body))

    @Test
    fun theFileComesThroughGitHubsRedirectWithItsDigest() {
        val result = download { url -> if (url == start) redirect(asset) else ok() }
        assertEquals(Downloaded.Done(bytes.size.toLong(), sha256), result)
        assertEquals(listOf(start, asset), asked)
        assertTrue(file.readBytes().contentEquals(bytes))
    }

    @Test
    fun aRedirectToAnotherHostOrToHttpIsNotFollowed() {
        for (elsewhere in listOf("https://example.com/okapi.apk", "http://release-assets.githubusercontent.com/okapi.apk", "https://github.com.example.com/okapi.apk", "https://user@github.com/okapi.apk")) {
            asked.clear()
            assertEquals(elsewhere, Downloaded.Failed(DownloadFailure.WrongHost), download { url -> if (url == start) redirect(elsewhere) else ok() })
            assertEquals(elsewhere, listOf(start), asked)
        }
    }

    /** Addresses an attacker who controlled one answer might send, each of which a URL parser could read as GitHub's. */
    @Test
    fun aRedirectThatOnlyLooksLikeGitHubsIsNotFollowed() {
        for (elsewhere in listOf(
            "//example.com/okapi.apk",
            "https://github.com:443@example.com/okapi.apk",
            "https://github.com\\@example.com/okapi.apk",
            "https://example.com#@github.com/okapi.apk",
            "https://example.com?@github.com/okapi.apk",
            "https://%67ithub.com/okapi.apk",
            "https://github.com./okapi.apk",
            "http://127.0.0.1/okapi.apk",
            "http://localhost/okapi.apk",
            "file:///data/data/app.jrny.browser/files/okapi.apk",
            "content://downloads/okapi.apk",
            "javascript:alert(1)",
            "data:application/vnd.android.package-archive;base64,UEsD",
        )) {
            asked.clear()
            assertEquals(elsewhere, Downloaded.Failed(DownloadFailure.WrongHost), download { url -> if (url == start) redirect(elsewhere) else ok() })
            assertEquals(elsewhere, listOf(start), asked)
        }
        // A redirect with no address goes nowhere either.
        asked.clear()
        assertEquals(Downloaded.Failed(DownloadFailure.Network), download { Fetched(302, emptyMap(), null) })
        assertEquals(listOf(start), asked)
    }

    @Test
    fun redirectsEndAfterAFew() {
        var hop = 0
        assertEquals(Downloaded.Failed(DownloadFailure.TooManyRedirects), download { redirect("https://github.com/hop/${hop++}") })
        // The address itself and GitHub's few redirects, no more.
        assertEquals(4, asked.size)
    }

    @Test(timeout = 10_000)
    fun noMoreBytesThanTheListSaysAreReadWithOrWithoutAContentLength() {
        val more = bytes + ByteArray(10)
        var read = 0L
        fun counting() = object : InputStream() {
            private val inner = ByteArrayInputStream(more + ByteArray(5_000_000))
            override fun read(): Int = inner.read().also { if (it >= 0) read++ }
            override fun read(b: ByteArray, off: Int, len: Int): Int = inner.read(b, off, len).also { if (it > 0) read += it }
        }
        // Said at once by a Content-Length: not a byte is read.
        assertEquals(Downloaded.Failed(DownloadFailure.TooLarge), download { Fetched(200, mapOf("Content-Length" to "${more.size}"), counting()) })
        assertEquals(0L, read)
        // Without one, the reading stops one byte past the size.
        assertEquals(Downloaded.Failed(DownloadFailure.TooLarge), download { Fetched(200, emptyMap(), counting()) })
        assertEquals(bytes.size + 1L, read)
        // Nor more than any release has, whatever the list says.
        val huge = ReleaseAsset(ReleaseList.MAX_ASSET_BYTES * 4)
        assertEquals(Downloaded.Failed(DownloadFailure.TooLarge), download(huge) { ok(ByteArray(1), length = ReleaseList.MAX_ASSET_BYTES + 1) })
    }

    @Test
    fun aCutFileOrAnotherFileIsTold() {
        assertEquals(Downloaded.Failed(DownloadFailure.Truncated), download { ok(bytes.copyOf(bytes.size - 1), length = null) })
        val other = bytes.copyOf().also { it[10] = 99 }
        assertEquals(Downloaded.Failed(DownloadFailure.WrongDigest), download { ok(other) })
        // Without a digest in the list, the signature checks that come after are what holds.
        assertTrue(download(ReleaseAsset(bytes.size.toLong())) { ok(other) } is Downloaded.Done)
    }

    @Test
    fun aDroppedConnectionAndAFullDiskAreToldApart() {
        val dropping = object : InputStream() {
            private var left = 1000
            override fun read(): Int = if (left-- > 0) 1 else throw IOException("Connection reset")
        }
        assertEquals(Downloaded.Failed(DownloadFailure.Network), download { Fetched(200, emptyMap(), dropping) })
        assertEquals(Downloaded.Failed(DownloadFailure.Network), download { throw IOException("No route to host") })
        assertEquals(Downloaded.Failed(DownloadFailure.Network), download { Fetched(404, emptyMap(), null) })
        assertTrue(UpdateDownload.noRoom(IOException("write failed: ENOSPC (No space left on device)")))
        assertFalse(UpdateDownload.noRoom(IOException("Connection reset")))
    }
}
