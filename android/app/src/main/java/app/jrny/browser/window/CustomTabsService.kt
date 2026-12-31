package app.jrny.browser.window

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Parcel

/**
 * The Custom Tabs service another app binds to before it opens a Custom Tab (SPEC, "Custom
 * Tabs"). Its presence is how apps find a browser that shows Custom Tabs.
 *
 * It speaks the protocol's binder interface by hand, without androidx.browser, and does as
 * little as the protocol lets it: a session only records which app made it, so that the Custom
 * Tab can tell whether the caller's menu items are its own. Nothing a caller sends here reaches a
 * Profile: it can't load or preload a page ("may launch", prefetch), open a message channel to a
 * page or hand over a file. Okapi calls the caller's callback only with the navigation events
 * Chrome sends, without an address ([CustomTabEvents]).
 *
 * Warming up is answered yes and needs nothing more: binding starts Okapi's process, whose
 * Application starts the engine, so the Custom Tab that follows doesn't wait for it. A preload
 * stays refused, as it would load a page of the caller's choice in a Profile unseen.
 */
class CustomTabsService : Service() {
    override fun onBind(intent: Intent?): IBinder = Stub()

    private class Stub : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) {
                reply?.writeString(DESCRIPTOR)
                return true
            }
            if (code !in KNOWN) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(DESCRIPTOR)
            reply?.writeNoException()
            when (code) {
                WARMUP -> reply?.writeInt(1)
                NEW_SESSION, NEW_SESSION_WITH_EXTRAS -> {
                    val callback = data.readStrongBinder()
                    if (callback != null) CustomTabSessions.add(callback, getCallingUid())
                    reply?.writeInt(if (callback != null) 1 else 0)
                }
                // A Bundle that is null.
                EXTRA_COMMAND -> reply?.writeInt(0)
                POST_MESSAGE -> reply?.writeInt(RESULT_FAILURE_DISALLOWED)
                // Nothing to reply for these.
                PREFETCH, PREFETCH_MANY -> Unit
                // Refused: may launch, update visuals, message channels, relationships, files,
                // engagement signals and Auth Tab sessions.
                else -> reply?.writeInt(0)
            }
            return true
        }
    }

    companion object {
        const val ACTION = "android.support.customtabs.action.CustomTabsService"
        private const val DESCRIPTOR = "android.support.customtabs.ICustomTabsService"

        // The protocol's transaction codes, from androidx.browser 1.9.0's ICustomTabsService.
        private const val WARMUP = 2
        private const val NEW_SESSION = 3
        private const val EXTRA_COMMAND = 5
        private const val POST_MESSAGE = 8
        private const val NEW_SESSION_WITH_EXTRAS = 10
        private const val PREFETCH = 15
        private const val PREFETCH_MANY = 16
        private val KNOWN = (2..16) + 18
        private const val RESULT_FAILURE_DISALLOWED = -1
    }
}

/**
 * The sessions apps made with [CustomTabsService], each with the app that made it. A session is
 * the caller's own callback object, which only the caller can hand over, so a Custom Tab that
 * names one is that app's. Kept in memory until the caller's object goes, at most [MAX] of them.
 */
object CustomTabSessions {
    private const val MAX = 64

    /** Held, so this process keeps one proxy for each session, the one the Custom Tab's intent brings too. */
    private val sessions = LinkedHashMap<IBinder, Int>()

    @Synchronized
    fun add(session: IBinder, uid: Int) {
        try {
            session.linkToDeath({ remove(session) }, 0)
        } catch (_: android.os.RemoteException) {
            return
        }
        sessions[session] = uid
        if (sessions.size > MAX) sessions.remove(sessions.keys.first())
    }

    @Synchronized
    private fun remove(session: IBinder) {
        sessions.remove(session)
    }

    /** The app that made [session], or null for a session no app made here. */
    @Synchronized
    fun uidOf(session: IBinder?): Int? = session?.let { sessions[it] }
}
