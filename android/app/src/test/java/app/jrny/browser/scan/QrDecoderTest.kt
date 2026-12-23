package app.jrny.browser.scan

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Test

class QrDecoderTest {

    /** A frame of [width] by [height] with a QR code for [text], rows [rowStride] bytes apart, as a camera gives them. */
    private fun frame(text: String, width: Int, height: Int, rowStride: Int): ByteArray {
        val code = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 300, 300)
        val frame = ByteArray(rowStride * height) { 0xC0.toByte() }
        val left = (width - code.width) / 2
        val top = (height - code.height) / 2
        for (y in 0 until code.height) for (x in 0 until code.width) {
            if (code[x, y]) frame[(top + y) * rowStride + left + x] = 0x20
        }
        return frame
    }

    @Test
    fun aCodeInAFrameIsRead() {
        assertEquals("https://example.com/menu", QrDecoder.decode(frame("https://example.com/menu", 640, 480, 640), 640, 480))
        // Rows padded, as many cameras pad them.
        assertEquals("okapi", QrDecoder.decode(frame("okapi", 640, 480, 704), 640, 480, rowStride = 704))
    }

    @Test
    fun aFrameWithoutACodeGivesNothing() {
        assertEquals(null, QrDecoder.decode(ByteArray(640 * 480) { 0x80.toByte() }, 640, 480))
    }
}
