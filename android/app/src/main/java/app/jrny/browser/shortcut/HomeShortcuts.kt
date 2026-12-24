package app.jrny.browser.shortcut

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.IconCompat
import app.jrny.browser.MainActivity
import app.jrny.browser.window.WebApp
import app.jrny.browser.window.WebAppActivity
import app.jrny.browser.data.ShortcutDao
import app.jrny.browser.data.ShortcutEntity
import app.jrny.browser.profile.ProfileId
import java.util.UUID

/**
 * A Home Screen Shortcut's page and the Profile it opens in (GLOSSARY, "Home Screen Shortcut").
 * With [webApp] it opens as a web app, in a window of its own (SPEC, "Web apps").
 */
data class HomeShortcut(val id: String, val profileId: ProfileId, val url: String, val title: String, val webApp: WebApp? = null)

/** The Home Screen Shortcuts the app made, by the random id the launcher holds. */
class ShortcutRepository(private val dao: ShortcutDao, private val now: () -> Long = System::currentTimeMillis) {

    /** Keeps a new shortcut to [url] in [profile], and returns it, or null when the Profile is gone. */
    suspend fun add(profile: ProfileId, url: String, title: String, webApp: WebApp? = null): HomeShortcut? {
        val shortcut = HomeShortcut("okapi-" + UUID.randomUUID(), profile, webApp?.start ?: url, webApp?.name ?: title, webApp)
        val row = ShortcutEntity(shortcut.id, profile.value.toLong(), shortcut.url, shortcut.title, now(), webApp?.scope, webApp?.name, webApp?.themeColor, webApp?.backgroundColor, webApp?.fullscreen == true, webApp?.orientation?.keyword)
        return shortcut.takeIf { dao.add(row) }
    }

    suspend fun find(id: String): HomeShortcut? = dao.get(id)?.let { row ->
        val webApp = row.scope?.let {
            WebApp(row.url, it, row.appName ?: row.title, row.themeColor, row.backgroundColor, fullscreen = row.fullscreen, orientation = WebApp.Orientation.of(row.orientation))
        }
        HomeShortcut(row.id, ProfileId(row.profileId.toString()), row.url, row.title, webApp)
    }

    /** Forgets [shortcut], whose pin request never reached the launcher. */
    suspend fun remove(shortcut: HomeShortcut) = dao.delete(shortcut.id)

    /** The ids of [profile]'s shortcuts, to disable when it is deleted. */
    suspend fun idsOf(profile: ProfileId): List<String> = dao.idsOf(profile.value.toLong())
}

/**
 * Pins shortcuts to the launcher (SPEC, "Add to Home screen"). A shortcut's intent names only its
 * id; [MainActivity] looks it up.
 */
object HomeShortcuts {
    const val ACTION_OPEN = "app.jrny.browser.action.OPEN_SHORTCUT"
    const val EXTRA_ID = "shortcut"
    private const val ICON_PX = 192

    /** True when the launcher can pin shortcuts at all. */
    fun supported(context: Context): Boolean = ShortcutManagerCompat.isRequestPinShortcutSupported(context)

    /**
     * Asks the launcher to pin [shortcut], with the site's [siteIcon] (or its first letter on
     * [siteColor]) and a badge in the Profile's [profileColor] with its [profileMark]. A
     * [maskable] icon fills the launcher's shape.
     */
    fun pin(context: Context, shortcut: HomeShortcut, siteIcon: Bitmap?, siteLetter: String, siteColor: Int, profileColor: Int, profileMark: String, maskable: Boolean = false): Boolean {
        val intent = intent(context, shortcut)
        val info = ShortcutInfoCompat.Builder(context, shortcut.id)
            .setShortLabel(shortcut.title.ifBlank { shortcut.url }.take(25))
            .setLongLabel(shortcut.title.ifBlank { shortcut.url })
            .setIcon(IconCompat.createWithAdaptiveBitmap(icon(siteIcon, siteLetter, siteColor, profileColor, profileMark, maskable)))
            .setIntent(intent)
            .build()
        // Android refuses (throws) when the app has just left the foreground.
        return try {
            ShortcutManagerCompat.requestPinShortcut(context, info, null)
        } catch (_: IllegalStateException) {
            false
        }
    }

    /**
     * A web app's icon from the bytes its site sent, or null for none that decodes. A large image
     * is read at a fraction of its size, so a site can't make Okapi decode a huge one.
     */
    fun decodeIcon(bytes: ByteArray): Bitmap? {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > ICON_PX * 4) sample *= 2
        return android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /**
     * What [shortcut] opens: a Tab in the browser window, or for a web app a window of its own,
     * one task for each, which the intent's data names. Only the shortcut's id is in it.
     */
    fun intent(context: Context, shortcut: HomeShortcut): Intent = if (shortcut.webApp != null) {
        Intent(context, WebAppActivity::class.java).setAction(ACTION_OPEN).setData(android.net.Uri.parse("okapi-web-app:${shortcut.id}")).putExtra(EXTRA_ID, shortcut.id)
    } else {
        Intent(context, MainActivity::class.java).setAction(ACTION_OPEN).putExtra(EXTRA_ID, shortcut.id)
    }

    /** Stops [ids] from opening anything, after their Profile was deleted: the launcher says [message] instead. */
    fun disable(context: Context, ids: List<String>, message: String) {
        if (ids.isNotEmpty()) ShortcutManagerCompat.disableShortcuts(context, ids, message)
    }

    /**
     * An adaptive icon: the site's icon, or its letter, in the middle of a white square, and the
     * Profile's badge at its lower left: the launcher puts the app's own badge on the lower right.
     * A launcher may mask an adaptive icon to a circle of two thirds its width, so the site's square
     * and the badge both sit inside that circle.
     *
     * A [maskable] icon is drawn to its edges, with what matters inside a circle of 80% of its
     * width (the manifest's safe zone). It is drawn so that circle is the launcher's, on its own
     * corner color, so the launcher cuts it to its shape with nothing white around it.
     */
    internal fun icon(siteIcon: Bitmap?, letter: String, siteColor: Int, profileColor: Int, mark: String, maskable: Boolean = false): Bitmap {
        val bitmap = createBitmap(ICON_PX, ICON_PX)
        val canvas = Canvas(bitmap)
        canvas.drawColor(android.graphics.Color.WHITE)
        val center = ICON_PX / 2f
        // The circle a launcher keeps: two thirds of the icon wide.
        val visible = ICON_PX / 3f
        val half = visible * 0.6f
        val inner = RectF(center - half, center - half, center + half, center + half)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (siteIcon != null && maskable) {
            // A maskable icon fills its corners; one that leaves them clear gets white, not black.
            val corner = siteIcon.getPixel(0, 0)
            canvas.drawColor(if (android.graphics.Color.alpha(corner) == 255) corner else android.graphics.Color.WHITE)
            val side = visible / MASKABLE_SAFE_RADIUS
            canvas.drawBitmap(siteIcon, null, RectF(center - side / 2, center - side / 2, center + side / 2, center + side / 2), paint)
        } else if (siteIcon != null) {
            canvas.drawBitmap(siteIcon, null, inner, paint)
        } else {
            paint.color = siteColor
            canvas.drawRoundRect(inner, half * 0.25f, half * 0.25f, paint)
            drawCentered(canvas, letter, inner.centerX(), inner.centerY(), inner.height() * 0.55f, android.graphics.Color.WHITE)
        }
        // The Profile's badge, on the square's lower left corner, inside the kept circle.
        val radius = visible * 0.26f
        val offset = (visible - radius - BADGE_RING) / Math.sqrt(2.0).toFloat()
        val cx = center - offset
        val cy = center + offset
        paint.color = android.graphics.Color.WHITE
        canvas.drawCircle(cx, cy, radius + BADGE_RING, paint)
        paint.color = profileColor
        canvas.drawCircle(cx, cy, radius, paint)
        drawCentered(canvas, mark, cx, cy, radius * 1.1f, android.graphics.Color.WHITE)
        return bitmap
    }

    /** A maskable icon's safe zone: a circle of this radius, as a part of the icon's width. */
    private const val MASKABLE_SAFE_RADIUS = 0.4f

    /** The white ring around the badge, in pixels. */
    private const val BADGE_RING = 3f

    private fun drawCentered(canvas: Canvas, text: String, x: Float, y: Float, size: Float, color: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            textSize = size
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        val bounds = android.graphics.Rect()
        paint.getTextBounds(text, 0, text.length, bounds)
        canvas.drawText(text, x, y - bounds.exactCenterY(), paint)
    }
}
