package app.jrny.browser.push

import android.content.Context
import android.os.SystemClock
import app.jrny.browser.data.PushSubscriptionDao
import app.jrny.browser.data.PushSubscriptionEntity
import app.jrny.browser.notify.NotificationSource
import app.jrny.browser.profile.Profile
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.site.SiteOrigin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.WebPushController
import org.mozilla.geckoview.WebPushDelegate
import org.mozilla.geckoview.WebPushSubscription
import java.util.UUID

/**
 * Push for sites whose pages are all closed, through the UnifiedPush distributor the person chose
 * (SPEC, "Push", ADR 0013). A site's service worker subscribes through the engine, which asks
 * here: only in a Profile that takes push, never a Private Tab's, and only for a site the
 * Profile allows notifications. A message comes from the distributor by broadcast; Okapi
 * decrypts it and hands the text to the engine, which wakes the site's service worker.
 *
 * Any app can send the broadcast, so a message does something only when every check passes: a
 * token Okapi made and still keeps, from the chosen distributor, for a live, unlocked Profile
 * that takes push and a site it allows, under [limits], never seen before, and encrypted to the
 * subscription's own keys. Anything else is dropped without a trace on screen.
 */
class WebPush(
    private val context: Context,
    private val scope: CoroutineScope,
    private val dao: PushSubscriptionDao,
    /** The chosen distributor, or null while push is off. */
    private val distributor: () -> String?,
    /** The live Profile with this id, or null. */
    private val profileOf: suspend (ProfileId) -> Profile?,
    /** Whether the Profile's Site settings allow the site's notifications. */
    private val allowed: suspend (ProfileId, SiteOrigin) -> Boolean,
    /** The engine's push controller; starts the engine when it isn't running. Main thread only. */
    private val controller: () -> WebPushController,
    private val limits: PushLimits = PushLimits(SystemClock::elapsedRealtime),
) : WebPushDelegate {

    /** Registrations waiting for their endpoint, by token. */
    private val waiting = mutableMapOf<String, CompletableDeferred<String?>>()

    /** One message at a time, so a message sent twice at once is still seen twice. */
    private val inbox = Mutex()

    override fun onSubscribe(scope: String, appServerKey: ByteArray?): GeckoResult<WebPushSubscription> = answer { subscribe(scope, appServerKey) }

    override fun onGetSubscription(scope: String): GeckoResult<WebPushSubscription> = answer {
        dao.byScope(scope)?.takeIf { usable(it) != null && it.endpoint != null }?.toSubscription()
    }

    override fun onUnsubscribe(scope: String): GeckoResult<Void> {
        val done = GeckoResult<Void>()
        this.scope.launch {
            dao.byScope(scope)?.let { end(it) }
            done.complete(null)
        }
        return done
    }

    private fun <T> answer(block: suspend () -> T?): GeckoResult<T> {
        val result = GeckoResult<T>()
        scope.launch { result.complete(runCatching { block() }.getOrNull()) }
        return result
    }

    /** The Profile of [row], when it may use push now: live, taking push, unlocked, the site allowed. */
    private suspend fun usable(row: PushSubscriptionEntity): Profile? {
        val source = NotificationSource.of(row.scope) ?: return null
        if (source.profile.value != row.profileId.toString()) return null
        val profile = profileOf(source.profile)?.takeIf { it.push && !it.locked } ?: return null
        return profile.takeIf { allowed(source.profile, source.site) && row.distributor == distributor() }
    }

    private suspend fun subscribe(scope: String, appServerKey: ByteArray?): WebPushSubscription? {
        val source = NotificationSource.of(scope) ?: return null
        val chosen = distributor() ?: return null
        val profile = profileOf(source.profile)?.takeIf { it.push && !it.locked } ?: return null
        if (!allowed(profile.id, source.site)) return null
        dao.byScope(scope)?.let { kept ->
            if (kept.endpoint != null && kept.distributor == chosen && kept.appServerKey.contentEquals(appServerKey)) return kept.toSubscription()
            end(kept)
        }
        val keys = PushCrypto.newKeys()
        val token = UUID.randomUUID().toString()
        dao.insert(
            PushSubscriptionEntity(
                token = token,
                profileId = profile.id.value.toLong(),
                scope = scope,
                distributor = chosen,
                endpoint = null,
                publicKey = keys.publicKey,
                privateKey = keys.privateKey,
                authSecret = keys.authSecret,
                appServerKey = appServerKey,
            ),
        )
        val answered = CompletableDeferred<String?>()
        waiting[token] = answered
        UnifiedPush.register(context, chosen, token, appServerKey)
        val endpoint = withTimeoutOrNull(REGISTER_TIMEOUT_MS) { answered.await() }
        waiting.remove(token)
        val row = dao.byToken(token)
        if (endpoint == null || row?.endpoint == null) {
            row?.let { end(it) }
            return null
        }
        return row.toSubscription()
    }

    /** The distributor gave [token] its [endpoint], at first or anew. */
    fun newEndpoint(token: String, endpoint: String, sender: String?) = scope.launch {
        if (token.length > UnifiedPush.MAX_TOKEN || endpoint.length > UnifiedPush.MAX_ENDPOINT) return@launch
        if (!endpoint.startsWith("https://")) return@launch
        val row = dao.byToken(token) ?: return@launch
        if (row.distributor != distributor() || (sender != null && sender != row.distributor)) return@launch
        if (row.endpoint != endpoint) dao.setEndpoint(token, endpoint)
        val first = waiting[token]
        if (first != null) first.complete(endpoint) else if (row.endpoint != null && row.endpoint != endpoint) controller().onSubscriptionChanged(row.scope)
    }

    /** The distributor couldn't register [token]. */
    fun registrationFailed(token: String, sender: String?) = scope.launch {
        val row = dao.byToken(token) ?: return@launch
        if (sender != null && sender != row.distributor) return@launch
        waiting[token]?.complete(null)
    }

    /** The distributor ended [token]'s registration: the site's service worker hears its subscription changed. */
    fun unregistered(token: String, sender: String?) = scope.launch {
        val row = dao.byToken(token) ?: return@launch
        if (sender != null && sender != row.distributor) return@launch
        dao.delete(token)
        controller().onSubscriptionChanged(row.scope)
    }

    /**
     * A message for [token]. When it passes every check, [wake] gets its Profile and the step that
     * hands the engine its text, to run once the Profile's service worker may wake, and this
     * returns the site and Profile it is for, so the caller can wait for its notification.
     */
    suspend fun message(
        token: String,
        message: ByteArray?,
        id: String?,
        sender: String?,
        wake: (ProfileId, () -> Unit) -> Unit = { _, go -> go() },
    ): NotificationSource? = inbox.withLock {
        if (token.length > UnifiedPush.MAX_TOKEN || message == null || message.isEmpty() || message.size > PushCrypto.MAX_MESSAGE) return null
        // A token Okapi made first, the cheapest check, so a flood of others costs little.
        val row = dao.live(token) ?: return null
        val chosen = distributor()?.takeIf { it == row.distributor } ?: return null
        if (sender != null && sender != chosen) return null
        // Counted only for a token Okapi made, so another app's flood can't use up the distributor's share.
        if (!limits.take(token)) return null
        // The distributor hears it arrived, so it doesn't send it again, even when it does nothing here.
        if (id != null && id.length <= UnifiedPush.MAX_ID) UnifiedPush.ack(context, chosen, token, id)
        usable(row) ?: return null
        val salt = PushCrypto.salt(message)?.toHex() ?: return null
        val seen = row.recentSalts.split(',').filter { it.isNotEmpty() }
        if (salt in seen) return null
        val text = PushCrypto.decrypt(message, PushKeys(row.publicKey, row.privateKey, row.authSecret)) ?: return null
        dao.setRecentSalts(token, (seen + salt).takeLast(KEPT_SALTS).joinToString(","))
        val source = NotificationSource.of(row.scope) ?: return null
        wake(source.profile) { controller().onPushEvent(row.scope, text) }
        source
    }

    /** Ends every subscription of [profile], or those of its [site] alone: push or notifications stopped there. */
    fun stop(profile: ProfileId, site: SiteOrigin? = null) = scope.launch {
        dao.ofProfile(profile.value.toLong())
            .filter { site == null || NotificationSource.of(it.scope)?.site == site }
            .forEach { end(it) }
    }

    /**
     * Ends every subscription: push was turned off, or another distributor chosen. Each site's
     * service worker hears its subscription changed, so it can subscribe again when it may.
     */
    fun stopAll() = scope.launch {
        dao.all().forEach {
            end(it)
            controller().onSubscriptionChanged(it.scope)
        }
    }

    private suspend fun end(row: PushSubscriptionEntity) {
        dao.delete(row.token)
        waiting.remove(row.token)?.complete(null)
        runCatching { UnifiedPush.unregister(context, row.distributor, row.token) }
    }

    private fun PushSubscriptionEntity.toSubscription() = WebPushSubscription(scope, endpoint!!, appServerKey, publicKey, authSecret)

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

    private companion object {
        /** How long a distributor has to give an endpoint. */
        const val REGISTER_TIMEOUT_MS = 20_000L

        /** How many messages back a message sent again is still known. */
        const val KEPT_SALTS = 64
    }
}
