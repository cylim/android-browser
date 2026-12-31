package app.jrny.browser.site

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * What plays by itself on a site that has no Autoplay choice of its own, in every Profile (SPEC,
 * "Site permissions and Site settings"). The choices are Firefox for Android's. [BlockAudible] is
 * the default: a video or sound with audio waits for a tap, one without sound plays.
 */
enum class Autoplay {
    AllowAll,

    /** Like [BlockAll] while the device is on mobile data, like [AllowAll] otherwise. */
    BlockOnCellular,
    BlockAudible,
    BlockAll,
    ;

    /**
     * Whether a site's media plays by itself: [audible] or muted, with the site's own Autoplay
     * choice [site] (null when unset), while the device is on mobile data when [cellular]. A site
     * allowed plays everything; a site blocked waits for a tap to play sound, and its muted media
     * follows this choice.
     */
    fun allows(audible: Boolean, site: Boolean?, cellular: Boolean): Boolean = when {
        site == true -> true
        site == false && audible -> false
        else -> when (this) {
            AllowAll -> true
            BlockOnCellular -> !cellular
            BlockAudible -> !audible
            BlockAll -> false
        }
    }

    companion object {
        /** Whether the device's network now is mobile data, for [BlockOnCellular]. */
        fun onCellular(context: Context): Boolean = runCatching {
            val connectivity = context.applicationContext.getSystemService(ConnectivityManager::class.java)
            connectivity.getNetworkCapabilities(connectivity.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        }.getOrDefault(false)
    }
}
