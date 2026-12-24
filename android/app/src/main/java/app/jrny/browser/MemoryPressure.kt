package app.jrny.browser

import android.content.ComponentCallbacks2
import android.os.Handler
import android.os.Looper

/**
 * Memory runs short while the app is in front (SPEC, "Tabs"). Since Android 14 the app hears
 * `onTrimMemory` only once it is hidden, so in front the sign Okapi still gets is the engine's
 * page process ending while the app lives on: Android ends it first when memory runs short. Each
 * listener then frees what it can, as for [ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW]: the
 * browser unloads Tabs and the windows not in front. Use it on the main thread.
 */
object MemoryPressure {
    private val listeners = mutableListOf<(Int) -> Unit>()

    /** [listener] hears each warning, with its `onTrimMemory` level. */
    fun listen(listener: (Int) -> Unit) {
        listeners += listener
    }

    fun stopListening(listener: (Int) -> Unit) {
        listeners -= listener
    }

    private val main = Handler(Looper.getMainLooper())
    private var pending = false

    /**
     * The engine's page process ended without crashing, as Android ends it for memory. Each of
     * its pages says so, one after another, so the warning goes out once, after them.
     */
    fun pageProcessEnded() {
        if (pending) return
        pending = true
        main.post {
            pending = false
            listeners.toList().forEach { it(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) }
        }
    }
}
