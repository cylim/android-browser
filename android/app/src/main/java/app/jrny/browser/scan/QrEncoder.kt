package app.jrny.browser.scan

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.WriterException
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** Makes a QR code of a page's address, with the open-source ZXing encoder, on the device (SPEC, "Share, Copy link and Print"). */
object QrEncoder {
    private val HINTS = mapOf(
        EncodeHintType.CHARACTER_SET to "UTF-8",
        // A camera reads a lower level fastest from a screen; M still reads past a smudge.
        EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
        // The white border a reader needs around the code, in modules.
        EncodeHintType.MARGIN to 2,
    )

    /** The code of [text], one bit a module with its border, or null when [text] is too long for a QR code. */
    fun encode(text: String): BitMatrix? = try {
        QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, HINTS)
    } catch (_: WriterException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}
