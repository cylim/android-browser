package app.jrny.browser.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The page's address as a QR code reads back as the same address (SPEC, "Share, Copy link and Print"). */
class QrEncoderTest {
    /** The code as a camera frame's brightness plane, [scale] pixels a module. */
    private fun frame(text: String, scale: Int = 4): Triple<ByteArray, Int, Int> {
        val code = QrEncoder.encode(text)!!
        val side = code.width * scale
        val pixels = ByteArray(side * side) { i -> if (code[(i % side) / scale, (i / side) / scale]) 0 else -1 }
        return Triple(pixels, side, side)
    }

    @Test
    fun anAddressReadsBackWhole() {
        for (address in listOf("https://example.com/", "https://例え.jp/パス?q=オカピ#top", "https://example.com/" + "a".repeat(1500))) {
            val (pixels, width, height) = frame(address)
            assertEquals(address, QrDecoder.decode(pixels, width, height))
        }
    }

    @Test
    fun anAddressTooLongForACodeHasNone() {
        assertNull(QrEncoder.encode("https://example.com/" + "a".repeat(5000)))
    }
}
