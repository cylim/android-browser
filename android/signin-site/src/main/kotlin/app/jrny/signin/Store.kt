package app.jrny.signin

import java.io.File
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

/** A made-up person who can sign in. None of them is real, and neither is any password here. */
data class Account(val username: String, val name: String, val password: String)

/** Every Account the site knows. Each password is the username and "-password". */
val ACCOUNTS: List<Account> = listOf(
    Account("ana", "Ana Alder", "ana-password"),
    Account("ben", "Ben Birch", "ben-password"),
    Account("cleo", "Cleo Cedar", "cleo-password"),
    Account("dev", "Dev Dogwood", "dev-password"),
    Account("eli", "Eli Elm", "eli-password"),
    Account("fay", "Fay Fir", "fay-password"),
)

/** The code the two-step page accepts, for every Account. */
const val TWO_STEP_CODE = "246810"

/** The Account [username] signs in to with [password], or null. */
fun accountFor(username: String?, password: String?): Account? =
    ACCOUNTS.firstOrNull { it.username == username?.trim()?.lowercase() && it.password == password }

/**
 * A session the server keeps for a cookie of [host]. [accounts] has one Account on a site you
 * sign in to, and may have several at the identity provider, which lets a person add Accounts.
 * [how] names the flow that started it; a "pending" session has passed the password but not the
 * two-step code.
 */
data class Session(val id: String, val host: String, val accounts: List<String>, val how: String, val persistent: Boolean)

/**
 * A token a page keeps itself, for [account] at [host]: a short-lived access token, or the
 * refresh token that gets a new pair. A pair shares its [family], so revoking ends both.
 */
data class Token(val value: String, val refresh: Boolean, val account: String, val host: String, val family: String, val expiresAt: Long)

/** One request the server answered: the names of the cookies it carried, and the Accounts whose sessions or tokens it carried. */
data class Seen(val host: String, val path: String, val probe: String?, val cookies: Set<String>, val accounts: Set<String>)

/**
 * Everything the server remembers: sessions, tokens and sign-in codes, and every request it saw.
 * With a [file] the sessions and tokens are written there on each change and read back at the
 * start, so a server started again keeps its sign-ins.
 */
class Store(private val file: File?, private val tokenMillis: Long) {
    private val random = SecureRandom()
    private val sessions = LinkedHashMap<String, Session>()
    private val tokens = LinkedHashMap<String, Token>()

    /** A sign-in code: who it signs in, for which site, and until when. */
    private data class Code(val account: String, val client: String, val expiresAt: Long)

    private val codes = HashMap<String, Code>()

    val seen: MutableList<Seen> = CopyOnWriteArrayList()

    /** How many times a refresh token got a new pair. */
    @Volatile var refreshes = 0
        private set

    init {
        file?.takeIf { it.exists() }?.readLines()?.forEach { line ->
            val f = line.split('\t')
            when (f[0]) {
                "S" -> sessions[f[1]] = Session(f[1], f[2], f[3].split(','), f[4], f[5].toBoolean())
                "T" -> tokens[f[1]] = Token(f[1], f[2].toBoolean(), f[3], f[4], f[5], f[6].toLong())
            }
        }
    }

    /** 32 random bytes, as text. */
    fun randomId(): String = ByteArray(32).also(random::nextBytes).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }

    @Synchronized fun start(host: String, account: String, how: String, persistent: Boolean): Session =
        Session(randomId(), host, listOf(account), how, persistent).also { sessions[it.id] = it; save() }

    /** The session [id] names, if it is one of [host]'s. */
    @Synchronized fun session(id: String?, host: String): Session? = sessions[id]?.takeIf { it.host == host }

    /** Adds [account] to session [id], or moves it to the front when it's there. */
    @Synchronized fun addAccount(id: String, account: String): Session {
        val old = sessions.getValue(id)
        return old.copy(accounts = listOf(account) + (old.accounts - account)).also { sessions[id] = it; save() }
    }

    /** Turns a pending session into a signed-in one, under a new id. */
    @Synchronized fun complete(id: String, persistent: Boolean): Session? {
        val pending = sessions.remove(id)?.takeIf { it.how == "pending" } ?: return null
        return Session(randomId(), pending.host, pending.accounts, "two-step", persistent).also { sessions[it.id] = it; save() }
    }

    @Synchronized fun end(id: String) {
        sessions.remove(id)
        save()
    }

    /** Ends every session and token of [accounts], on every site. */
    @Synchronized fun endEverywhere(accounts: Collection<String>) {
        sessions.values.removeAll { session -> session.accounts.any { it in accounts } }
        tokens.values.removeAll { it.account in accounts }
        save()
    }

    @Synchronized fun sessions(): List<Session> = sessions.values.toList()

    @Synchronized fun tokens(): List<Token> = tokens.values.toList()

    /** A new access and refresh token for [account] at [host]. */
    @Synchronized fun issue(account: String, host: String, family: String = randomId()): Pair<Token, Token> {
        val now = System.currentTimeMillis()
        val access = Token(randomId(), false, account, host, family, now + tokenMillis)
        val refresh = Token(randomId(), true, account, host, family, now + 30L * 24 * 3600 * 1000)
        tokens[access.value] = access
        tokens[refresh.value] = refresh
        save()
        return access to refresh
    }

    /** The Account token [value], access or refresh, signs in to at [host]. */
    @Synchronized fun owner(value: String?, host: String): String? = tokens[value]?.takeIf { it.host == host }?.account

    /** The access token [value] at [host], with whether it has expired, or null when it's unknown. */
    @Synchronized fun access(value: String?, host: String): Pair<Token, Boolean>? =
        tokens[value]?.takeIf { !it.refresh && it.host == host }?.let { it to (it.expiresAt < System.currentTimeMillis()) }

    /** A new pair for the refresh token [value]. The old refresh token and access tokens stop working. */
    @Synchronized fun refresh(value: String?, host: String): Pair<Token, Token>? {
        val old = tokens[value]?.takeIf { it.refresh && it.host == host } ?: return null
        tokens.values.removeAll { it.family == old.family }
        refreshes++
        return issue(old.account, host, old.family)
    }

    /** Revokes the pair that refresh token [value] belongs to. */
    @Synchronized fun revoke(value: String) {
        val family = tokens[value]?.family ?: return
        tokens.values.removeAll { it.family == family }
        save()
    }

    /** A one-use code that signs [account] in to [client], good for a minute. */
    @Synchronized fun code(account: String, client: String): String =
        randomId().also { codes[it] = Code(account, client, System.currentTimeMillis() + 60_000) }

    /** The Account code [value] signs in to [client], once. */
    @Synchronized fun exchange(value: String?, client: String): String? =
        codes.remove(value)?.takeIf { it.client == client && it.expiresAt > System.currentTimeMillis() }?.account

    private fun save() {
        file ?: return
        val lines = sessions.values.map { "S\t${it.id}\t${it.host}\t${it.accounts.joinToString(",")}\t${it.how}\t${it.persistent}" } +
            tokens.values.map { "T\t${it.value}\t${it.refresh}\t${it.account}\t${it.host}\t${it.family}\t${it.expiresAt}" }
        file.writeText(lines.joinToString("\n"))
    }
}
