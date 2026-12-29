package app.jrny.browser.window

import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException

/**
 * Tells the app that opened a Custom Tab where its page stands, through the callback its session
 * is (SPEC, "Custom Tabs"): a load started, finished or failed, and the Custom Tab shown
 * or hidden. Chrome tells these; like Chrome, Okapi sends the event alone, with no address, title
 * or Profile. Only a session the app made with [CustomTabsService] hears anything.
 */
object CustomTabEvents {
    const val NAVIGATION_STARTED = 1
    const val NAVIGATION_FINISHED = 2
    const val NAVIGATION_FAILED = 3
    const val TAB_SHOWN = 5
    const val TAB_HIDDEN = 6

    fun send(session: IBinder?, event: Int) {
        if (session == null || CustomTabSessions.uidOf(session) == null) return
        val data = Parcel.obtain()
        try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeInt(event)
            // The extras, as AIDL writes a Bundle that isn't null: an empty one.
            data.writeInt(1)
            Bundle().writeToParcel(data, 0)
            session.transact(ON_NAVIGATION_EVENT, data, null, IBinder.FLAG_ONEWAY)
        } catch (_: RemoteException) {
            // The app is gone.
        } finally {
            data.recycle()
        }
    }

    /**
     * The event for a page that went from [wasLoading] to [loading], with [failed] when it ended
     * on an error page, or null when nothing started or ended.
     */
    fun of(wasLoading: Boolean, loading: Boolean, failed: Boolean): Int? = when {
        !wasLoading && loading -> NAVIGATION_STARTED
        wasLoading && !loading && failed -> NAVIGATION_FAILED
        wasLoading && !loading -> NAVIGATION_FINISHED
        else -> null
    }

    private const val DESCRIPTOR = "android.support.customtabs.ICustomTabsCallback"

    /** `onNavigationEvent`, the first call of androidx.browser 1.9.0's ICustomTabsCallback. */
    private const val ON_NAVIGATION_EVENT = IBinder.FIRST_CALL_TRANSACTION + 1
}
