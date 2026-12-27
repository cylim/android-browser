package app.jrny.browser.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import android.print.PrintAttributes
import android.print.PrintManager
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import app.jrny.browser.R
import app.jrny.browser.address.TrackingParameters
import app.jrny.browser.download.FetchedImage
import app.jrny.browser.handoff.shareSheet
import org.mozilla.geckoview.GeckoViewPrintDocumentAdapter
import java.io.File
import java.io.InputStream

/**
 * Share, Copy and Print for a page, a link or an image (SPEC, "Share, Copy link and Print" and
 * "Link and image menu"). Only what is named goes along: an address with its title, or an image.
 */
object Sharing {

    /**
     * Hands [address], without its tracking parameters ([TrackingParameters]), and the page's
     * [title] when it has one, to Android's share sheet.
     */
    fun shareAddress(context: Context, address: String, title: String?) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, TrackingParameters.strip(address))
            .apply { if (!title.isNullOrBlank()) putExtra(Intent.EXTRA_TITLE, title) }
        start(context, shareSheet(context, send))
    }

    /**
     * Puts [address] on the clipboard, without its tracking parameters ([TrackingParameters]).
     * From a Private Tab ([private]) it is marked sensitive, so Android doesn't show it in its
     * clipboard preview.
     */
    fun copyAddress(context: Context, label: String, address: String, private: Boolean) =
        copyText(context, label, TrackingParameters.strip(address), private)

    /** Puts [text] on the clipboard as it is, marked sensitive from a Private Tab ([private]). */
    fun copyText(context: Context, label: String, text: String, private: Boolean) {
        val clip = ClipData.newPlainText(label, text)
        if (private) clip.markSensitive()
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    }

    /** Hands [image] to Android's share sheet. */
    fun shareImage(context: Context, image: FetchedImage) {
        val file = imageFile(context, image) ?: return
        val send = Intent(Intent.ACTION_SEND)
            .setType(image.mimeType)
            .putExtra(Intent.EXTRA_STREAM, file)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // The sheet draws a preview of the image only from the intent's ClipData.
        send.clipData = ClipData.newRawUri(null, file)
        start(context, shareSheet(context, send))
    }

    /** Puts [image] on the clipboard. */
    fun copyImage(context: Context, image: FetchedImage, private: Boolean) {
        val file = imageFile(context, image) ?: return
        val clip = ClipData.newUri(context.contentResolver, "Image", file)
        if (private) clip.markSensitive()
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    }

    /**
     * Opens Android's print dialog for [tab]'s page, which can also save it as a PDF. The engine
     * lays the page out as a PDF first, and the dialog prints that.
     */
    fun print(context: Context, tab: app.jrny.browser.tab.Tab) {
        tab.print { pdf ->
            if (pdf == null) Toast.makeText(context, R.string.print_failed, Toast.LENGTH_LONG).show() else printPdf(context, printName(context, tab), pdf)
        }
    }

    /**
     * The name Android's print service shows in its notification and job list, and gives a saved
     * PDF: the page's title, or for a Private Tab only "Okapi page" (SPEC, "Private Tabs").
     */
    fun printName(context: Context, tab: app.jrny.browser.tab.Tab): String =
        if (tab.profile.isPrivate) context.getString(R.string.print_private_name) else tab.pageTitle ?: tab.displayHost

    /** Opens Android's print dialog for [pdf], a page named [title]. [onEnd] runs once the dialog has closed. */
    fun printPdf(context: Context, title: String, pdf: InputStream, onEnd: () -> Unit = {}) {
        val adapter = object : GeckoViewPrintDocumentAdapter(pdf, context) {
            override fun onFinish() {
                super.onFinish()
                onEnd()
            }
        }
        context.getSystemService(PrintManager::class.java).print(title.ifBlank { "Page" }, adapter, PrintAttributes.Builder().build())
    }

    /**
     * Writes [image] to the app's cache, where other apps can read it only through the address
     * they are handed. These files go the next time the app starts ([clearPageFiles]).
     */
    private fun imageFile(context: Context, image: FetchedImage) = try {
        val folder = File(context.cacheDir, SHARED_FOLDER).apply { mkdirs() }
        val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(image.mimeType) ?: "img"
        val file = File(folder, "image-${System.currentTimeMillis()}.$extension").apply { writeBytes(image.bytes) }
        FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    } catch (_: Exception) {
        null
    }

    private fun ClipData.markSensitive() {
        description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    }

    private fun start(context: Context, intent: Intent) {
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
        }
    }

    const val SHARED_FOLDER = "shared"
}
