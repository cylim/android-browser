package app.jrny.browser

import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * Reads up to [limit] bytes, fewer when the stream ends first. `InputStream.readNBytes` does the
 * same from Android 13 on; Okapi runs on Android 10 too (SPEC, "Platform").
 */
fun InputStream.readAtMost(limit: Int): ByteArray {
    val out = ByteArrayOutputStream(minOf(limit, 8192))
    val buffer = ByteArray(8192)
    while (out.size() < limit) {
        val read = read(buffer, 0, minOf(buffer.size, limit - out.size()))
        if (read < 0) break
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}
