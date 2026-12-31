package app.jrny.browser.notify

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import app.jrny.browser.engine.Engine
import app.jrny.browser.engine.await
import app.jrny.browser.readAtMost
import app.jrny.browser.site.SiteOrigin
import app.jrny.browser.tab.LocalNetwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.WebRequest

/**
 * The icon a site gives its notification (SPEC, "Web notifications"), as a bitmap for Android's
 * notification. The engine fetches it in its private store, without cookies, without keeping it
 * and without following a redirect, from the site itself or over https from a host on the web,
 * and only while it is small: at most [MAX_BYTES], within [TIMEOUT_MS]. Anything else shows none.
 * GeckoView's fetch can't name a Profile's store, so the private one, kept apart from every
 * Profile's, stands for it. No notification comes from a Private Tab (SiteNotifications).
 */
object SiteNotificationIcon {
    private const val MAX_BYTES = 512 * 1024
    private const val TIMEOUT_MS = 5_000L
    private const val SIZE_PX = 256

    suspend fun load(context: Context, url: String?, site: SiteOrigin): Bitmap? {
        if (url.isNullOrBlank()) return null
        val bytes = withTimeoutOrNull(TIMEOUT_MS) { if (url.startsWith("data:image/")) data(url) else fetch(context, url, site) } ?: return null
        return withContext(Dispatchers.Default) { runCatching { decode(bytes) }.getOrNull() }
    }

    private fun data(url: String): ByteArray? {
        val (head, body) = url.split(',', limit = 2).takeIf { it.size == 2 } ?: return null
        if (!head.endsWith(";base64") || body.length > MAX_BYTES * 4 / 3) return null
        return runCatching { Base64.decode(body, Base64.DEFAULT) }.getOrNull()
    }

    /**
     * Whether the icon at [url] may be fetched for [site]: from the site itself, or over https from
     * a host that isn't on the person's own network, which a page may not reach either.
     */
    internal fun fetchable(url: String, site: SiteOrigin): Boolean {
        val origin = SiteOrigin.of(url) ?: return false
        return origin == site || (url.startsWith("https://") && !LocalNetwork.isLocal(origin.host))
    }

    private suspend fun fetch(context: Context, url: String, site: SiteOrigin): ByteArray? {
        if (!fetchable(url, site)) return null
        // The flags are bits to combine, as GeckoView's documentation says, though its IntDef doesn't mark them so.
        @SuppressLint("WrongConstant")
        val flags = GeckoWebExecutor.FETCH_FLAGS_ANONYMOUS or GeckoWebExecutor.FETCH_FLAGS_PRIVATE or GeckoWebExecutor.FETCH_FLAGS_NO_REDIRECTS
        // A connection of its own, closed after the icon: the engine's anonymous fetches share one
        // pool, so a connection it kept open would tie the icons of two Profiles' notifications.
        val request = WebRequest.Builder(url).cacheMode(WebRequest.CACHE_MODE_NO_STORE).header("Connection", "close").build()
        val response = runCatching {
            GeckoWebExecutor(Engine.runtime(context)).fetch(request, flags).await()
        }.getOrNull() ?: return null
        if (response.statusCode != 200) return null
        return withContext(Dispatchers.IO) {
            response.body?.use { body ->
                val read = body.readAtMost(MAX_BYTES + 1)
                read.takeIf { it.size <= MAX_BYTES }
            }
        }
    }

    /** Decodes [bytes] at no more than [SIZE_PX] a side, so a huge image can't fill the memory. */
    private fun decode(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= SIZE_PX) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}
