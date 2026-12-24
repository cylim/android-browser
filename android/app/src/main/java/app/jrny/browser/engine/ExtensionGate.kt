package app.jrny.browser.engine

import app.jrny.browser.profile.ProfileId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** What the gate needs of the engine's extensions. */
interface ExtensionSwitch {
    /** The installed extensions, or null until the engine has listed them. */
    val extensions: List<GatedExtension>?

    /** Waits until the engine has listed them. */
    suspend fun awaitListed()

    /** Lets Okapi run [id] or not, apart from the person's own switch, and waits for the engine. */
    suspend fun setAppOn(id: String, on: Boolean)
}

/**
 * Live pages the gate keeps apart: the browser window's Tabs, or the pages of a Custom Tab or web
 * app window (SPEC, "Extensions").
 */
interface GatedPages {
    /** The Profiles with a live session here: a page, the one on screen too. */
    val liveProfiles: Set<ProfileId>

    /** Unloads every live page here not on screen of each Profile [keptOut] is true for. True when one was live. */
    fun unload(keptOut: (ProfileId) -> Boolean): Boolean
}

/**
 * Keeps each extension to the Profiles the person chose for it (SPEC, "Extensions", ADR 0009).
 * GeckoView has no switch per Profile, so the gate turns a limited extension off before any page
 * of a Profile it doesn't work in loads ([beforeOpening]), and turns it on again only once a
 * Profile it works in is shown ([serve]) and nothing of the other Profiles is open: the live
 * pages of every window [open] gave it are unloaded, and their files have finished coming from
 * the engine.
 *
 * One coroutine makes every change, in turn, from the state as it is then, so a page that goes
 * live while an extension is about to turn on is seen first. With no extension limited, nothing
 * waits and the engine isn't asked. Create and use it on the main thread.
 */
class ExtensionGate(
    scope: CoroutineScope,
    private val limits: StateFlow<ExtensionLimits?>,
    private val engine: ExtensionSwitch,
    /** The Profiles with a file still coming from the engine, such as a download. */
    private val openFiles: StateFlow<Set<ProfileId>>,
) {
    /** The windows whose pages the gate keeps apart. */
    private val windows = mutableListOf<GatedPages>()

    private fun live(): Set<ProfileId> = windows.flatMapTo(mutableSetOf()) { it.liveProfiles }

    /** Every window unloads what [keptOut] names; true when any page was live. */
    private fun unload(keptOut: (ProfileId) -> Boolean): Boolean = windows.map { it.unload(keptOut) }.any { it }

    /** [pages] are live while it is open, as a window's are. */
    fun open(pages: GatedPages) {
        if (pages !in windows) windows += pages
    }

    /** [pages] are gone: an extension waiting for them may start. */
    fun close(pages: GatedPages) {
        windows -= pages
        pagesChanged()
    }

    /** A window left the screen or unloaded a page: an extension waiting for it may start. */
    fun pagesChanged() {
        if (_serving.value == null) wake.trySend(Unit)
    }

    private val _serving = MutableStateFlow<ProfileId?>(null)

    /** The Profile shown whose extensions are all as chosen, or null while the gate changes them. */
    val serving: StateFlow<ProfileId?> = _serving.asStateFlow()

    /** How many times the gate asked the engine to turn an extension on or off, for tests. */
    var engineCalls = 0
        private set

    /** The Profile last shown, which the extensions follow. */
    private var target: ProfileId? = null

    /** First loads waiting for the extensions that don't work in their Profile to stop. */
    private val waiting = mutableListOf<Pair<ProfileId, () -> Unit>>()

    /** True while the gate's coroutine is changing something. */
    private var busy = false

    private val wake = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch { for (signal in wake) reconcile() }
        // A new choice reaches the shown Profile at once, and a finished file may let one start.
        scope.launch {
            limits.collect {
                if (target != null) {
                    _serving.value = null
                    wake.trySend(Unit)
                }
            }
        }
        scope.launch { openFiles.collect { if (_serving.value == null) wake.trySend(Unit) } }
    }

    /**
     * Runs [load], the first load of a page of [profile], once no extension that doesn't work in
     * [profile] runs. At once when that is already so.
     */
    fun beforeOpening(profile: ProfileId, load: () -> Unit) {
        val known = limits.value
        val extensions = engine.extensions
        if (!busy && known != null && (known.chosen.isEmpty() || (extensions != null && GatePlan.toTurnOff(extensions, known, profile).isEmpty()))) {
            return load()
        }
        if (profile != target) _serving.value = null
        waiting += profile to load
        wake.trySend(Unit)
    }

    /** [profile] is shown: the extensions that work there run, once nothing of a Profile they don't work in is open. */
    fun serve(profile: ProfileId) {
        val known = limits.value
        val extensions = engine.extensions
        target = profile
        if (!busy && known != null && extensions != null &&
            GatePlan.toTurnOff(extensions, known, profile).isEmpty() && GatePlan.toTurnOn(extensions, known, profile).isEmpty()
        ) {
            _serving.value = profile
            return
        }
        _serving.value = null
        wake.trySend(Unit)
    }

    /** Waits until [profile] is shown with its extensions as chosen, as before a download of it is fetched again. */
    suspend fun awaitServing(profile: ProfileId) {
        serving.first { it == profile }
    }

    private suspend fun reconcile() {
        busy = true
        try {
            val first = limits.filterNotNull().first()
            engine.awaitListed()
            while (true) {
                val chosen = limits.value ?: first
                // Pages waiting to load first: the extensions that don't work in their Profiles stop.
                val loads = waiting.toList()
                waiting.clear()
                loads.map { it.first }.distinct().forEach { turnOff(chosen, it) }
                loads.forEach { it.second() }
                val profile = target ?: return
                // Nothing runs beside a page or a file of a Profile it doesn't work in.
                (live() + openFiles.value + profile).forEach { turnOff(chosen, it) }
                val all = engine.extensions ?: return
                val keptOut = { other: ProfileId -> GatePlan.keepsOut(all, chosen, profile, other) }
                // A page that just unloaded may still finish a request: give it a moment.
                if (unload(keptOut)) {
                    delay(UNLOADED_SETTLE_MS)
                    continue
                }
                if (waiting.isNotEmpty() || target != profile) continue
                // The page still on screen, or a file still coming, of another Profile: wait for it.
                if ((live() + openFiles.value).any(keptOut)) return
                for (id in GatePlan.toTurnOn(all, chosen, profile)) {
                    engineCalls++
                    engine.setAppOn(id, true)
                }
                if (waiting.isNotEmpty() || target != profile) continue
                _serving.value = profile
                return
            }
        } finally {
            busy = false
        }
    }

    private suspend fun turnOff(chosen: ExtensionLimits, profile: ProfileId) {
        val all = engine.extensions ?: return
        for (id in GatePlan.toTurnOff(all, chosen, profile)) {
            engineCalls++
            engine.setAppOn(id, false)
        }
    }

    private companion object {
        const val UNLOADED_SETTLE_MS = 300L
    }
}
