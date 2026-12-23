package app.jrny.signin

import app.jrny.signin.Pages.Header
import app.jrny.signin.Pages.page
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import kotlin.concurrent.thread

/** The site people sign in to. */
const val APP = "app.localhost"

/** A second site that signs in through the same provider, for signing out of one site only. */
const val FORUM = "forum.localhost"

/** The identity provider, on a registrable domain of its own. */
const val PROVIDER = "accounts.localhost"

/**
 * A sign-in test site on 127.0.0.1 with made-up Accounts, for checking that each Profile keeps
 * its own Account. One server answers three sites by the host a request names: [APP] and [FORUM],
 * which people sign in to, and [PROVIDER], the identity provider both use. Gecko sends every
 * `*.localhost` name to the loopback address, and each is a site of its own there.
 *
 * Sessions live on the server: a cookie holds only a random id, and signing out ends the session
 * there. Access tokens last [tokenSeconds]. With [stateFile] the server keeps its sessions and
 * tokens across a restart.
 */
class SignInSite(port: Int = 0, tokenSeconds: Long = 60, stateFile: File? = null) : AutoCloseable {

    val store = Store(stateFile, tokenSeconds * 1000)

    private val socket = ServerSocket(port, 50, InetAddress.getLoopbackAddress())

    val port: Int get() = socket.localPort

    /** The address of [path] on [host], such as `http://app.localhost:8790/`. */
    fun url(host: String, path: String = "/"): String = "http://$host:$port$path"

    private fun origin(host: String) = url(host, "")

    init {
        thread(isDaemon = true, name = "sign-in site") {
            while (!socket.isClosed) {
                val connection = try {
                    socket.accept()
                } catch (_: SocketException) {
                    break
                }
                thread(isDaemon = true) {
                    try {
                        serve(connection)
                    } catch (_: IOException) {
                        // The browser hung up. Only this request ends.
                    }
                }
            }
        }
    }

    override fun close() = socket.close()

    private fun serve(connection: Socket): Unit = connection.use { client ->
        val input = BufferedInputStream(client.getInputStream())
        input.mark(1)
        // A TLS greeting (HTTPS-First trying https): close, so the browser falls back to http.
        if (input.read() == 0x16) return
        input.reset()
        val request = Request.read(input.bufferedReader(Charsets.ISO_8859_1)) ?: return
        store.seen += Seen(request.host, request.path, request.query["probe"], request.cookies.keys, accountsIn(request))
        route(request).write(client.getOutputStream())
    }

    /** Every Account whose session, token or HTTP sign-in [request] carries. */
    private fun accountsIn(request: Request): Set<String> {
        val host = request.host
        val sessions = request.cookies.values.flatMap { store.session(it, host)?.accounts.orEmpty() }
        val tokens = (listOf(request.bearer, request.param("refresh")) + request.param("revoke").orEmpty().split(','))
            .mapNotNull { store.owner(it, host) }
        val basic = request.basic?.let { accountFor(it.first, it.second)?.username }
        return (sessions + tokens + listOfNotNull(basic)).toSet()
    }

    private fun route(request: Request): Response = when (request.host) {
        PROVIDER -> provider(request)
        APP, FORUM -> relyingParty(request)
        else -> index()
    }

    private fun index() = page(
        "Sign-in test sites",
        Header("Sign-in test sites", "localhost", "index"),
        "<p>Three sites on this one server, each a site of its own in the browser:</p><ul>" +
            "<li><a href='${url(APP)}'>App</a>, $APP</li><li><a href='${url(FORUM)}'>Forum</a>, $FORUM</li>" +
            "<li><a href='${url(PROVIDER)}'>Accounts</a>, $PROVIDER, the identity provider of both</li></ul>${Pages.accountList}",
    )

    // The sites people sign in to: App and Forum.

    private fun siteName(host: String) = if (host == APP) "App" else "Forum"

    private fun header(host: String) = Header(siteName(host), host, if (host == APP) "app" else "forum")

    /** The cookies a session id goes in, each with other attributes, so the status page shows which the browser keeps and sends. */
    private val sessionCookies = listOf(
        "sid" to "HttpOnly; SameSite=Lax",
        "__Host-sid" to "Secure; HttpOnly; SameSite=Lax",
        "strict_sid" to "HttpOnly; SameSite=Strict",
        "none_sid" to "Secure; HttpOnly; SameSite=None",
    )

    private val stateCookie = "oauth_state"
    private val stateAttributes = "HttpOnly; SameSite=Lax; Max-Age=600"
    private val pendingCookie = "pending"
    private val pendingAttributes = "HttpOnly; SameSite=Lax; Max-Age=600"

    private fun relyingParty(r: Request): Response {
        val host = r.host
        return when ("${r.method} ${r.path}") {
            "GET /" -> status(r)
            "GET /signin/password" -> passwordPage(host, null)
            "POST /signin/password" -> accountFor(r.param("username"), r.param("password"))
                ?.let { signedIn(host, it.username, "password", r.param("stay") != null) }
                ?: passwordPage(host, "Wrong username or password.")
            "GET /signin/twostep" -> twoStepPage(host, null)
            "POST /signin/twostep" -> accountFor(r.param("username"), r.param("password"))?.let {
                Response.redirect("/signin/twostep/code").cookie(pendingCookie, store.start(host, it.username, "pending", false).id, pendingAttributes)
            } ?: twoStepPage(host, "Wrong username or password.")
            "GET /signin/twostep/code" -> codePage(host, null)
            "POST /signin/twostep/code" -> {
                val pending = store.session(r.cookies[pendingCookie], host)?.takeIf { it.how == "pending" }
                when {
                    pending == null -> twoStepPage(host, "That sign-in has ended. Start again.")
                    r.param("code")?.trim() != TWO_STEP_CODE -> codePage(host, "Wrong code.")
                    else -> sessionResponse(store.complete(pending.id, false)!!).dropCookie(pendingCookie, pendingAttributes)
                }
            }
            "GET /signin/redirect" -> {
                val state = store.randomId()
                Response.redirect(authorizeUrl(host, state, "redirect")).cookie(stateCookie, state, stateAttributes)
            }
            "GET /callback" -> codeSignIn(r, "redirect") { Response.redirect("/") }
                ?: refused(host, "The code or the state doesn't match a sign-in that started here.")
            "POST /callback/message" -> codeSignIn(r, r.param("how")?.takeIf { it == "popup" || it == "frame" } ?: "message") { Response(200, "{}", "application/json") }
                ?: Response(400, "{}", "application/json")
            "GET /signin/popup" -> popupPage(host)
            "GET /signin/frame" -> framePage(host)
            "GET /signin/token" -> page(
                "${siteName(host)}: sign in for tokens",
                header(host),
                "<h1>Sign in, keeping tokens in the page</h1><p>One token pair goes to localStorage, one to IndexedDB and one to a service worker. Access tokens are short-lived and are refreshed.</p>" +
                    signInForm("signin", "/api/login", stay = false) + "<p id=error class=error></p>" + Pages.accountList,
                Pages.TOKENS_JS + Pages.TOKEN_SIGNIN_JS,
            )
            "POST /api/login" -> accountFor(r.param("username"), r.param("password"))?.let { account ->
                val pairs = listOf("local", "idb", "sw").joinToString(",", "{", "}") { name -> "\"$name\":" + pairJson(store.issue(account.username, host)) }
                Response(200, pairs, "application/json")
            } ?: Response(401, "{\"error\":\"wrong username or password\"}", "application/json")
            "POST /api/refresh" -> store.refresh(r.param("refresh"), host)?.let { Response(200, pairJson(it), "application/json") }
                ?: Response(401, "{\"error\":\"invalid\"}", "application/json")
            "POST /api/revoke" -> {
                r.param("refresh")?.let(store::revoke)
                Response(200, "{}", "application/json")
            }
            "GET /api/me" -> when (val token = store.access(r.bearer, host)) {
                null -> Response(401, "{\"error\":\"invalid\"}", "application/json")
                else -> if (token.second) Response(401, "{\"error\":\"expired\"}", "application/json") else Response.json("account" to token.first.account)
            }
            "GET /tokens.js" -> Response(200, Pages.TOKENS_JS, "text/javascript")
            "GET /sw.js" -> Response(200, Pages.SW_JS, "text/javascript")
            // Reached only when no service worker answers it.
            "GET /sw/me" -> Response.json("account" to null)
            "GET /basic/" -> when (val account = r.basic?.let { accountFor(it.first, it.second) }) {
                null -> Response(401, "<title>${siteName(host)}: HTTP sign-in refused</title><p>HTTP sign-in refused.</p>")
                    .header("WWW-Authenticate", "Basic realm=\"${siteName(host)} test realm\"")
                else -> page(
                    "${siteName(host)}: HTTP sign-in as ${account.username}",
                    header(host),
                    "<h1>Signed in by HTTP sign-in as ${html(account.name)}</h1><p>The browser sends this sign-in with every request to /basic/ until it forgets it. No server session ends it.</p><p><a href='/'>Status</a></p>",
                )
            }
            "GET /basic/me" -> Response.json("account" to r.basic?.let { accountFor(it.first, it.second) }?.username)
            "POST /signout" -> {
                r.cookies.values.mapNotNull { store.session(it, host) }.forEach { store.end(it.id) }
                r.param("revoke").orEmpty().split(',').filter { it.isNotEmpty() }.forEach(store::revoke)
                dropSessionCookies(Response.redirect("/"))
            }
            "POST /signout/everywhere" -> {
                store.endEverywhere(accountsIn(r))
                dropSessionCookies(Response.redirect("/"))
            }
            else -> Response(404, "<title>Not found</title><p>Not found. <a href='/'>Status</a></p>")
        }
    }

    /** The status page: which Account each cookie, token store and HTTP sign-in holds here. */
    private fun status(r: Request): Response {
        val host = r.host
        val rows = sessionCookies.joinToString("") { (name, attributes) ->
            val value = r.cookies[name]
            val account = store.session(value, host)?.accounts?.single()
            val text = when {
                account != null -> html(ACCOUNTS.first { it.username == account }.name) + " ($account)"
                value == null -> "not sent"
                else -> "session ended"
            }
            "<tr data-kind='$name'><th>Cookie <code>$name</code>, $attributes</th><td data-account='${account.orEmpty()}'>$text</td></tr>"
        } + listOf("local" to "Token in localStorage", "idb" to "Token in IndexedDB", "sw" to "Token in a service worker", "basic" to "HTTP sign-in (/basic/)")
            .joinToString("") { (kind, label) -> "<tr data-kind='$kind'><th>$label</th><td>checking</td></tr>" }
        val session = store.session(r.cookies["sid"], host) ?: store.session(r.cookies["__Host-sid"], host)
        val how = session?.let { "<p class=note>This cookie session began with: ${it.how}. Stays signed in after the browser closes: ${if (it.persistent) "yes" else "no"}.</p>" }.orEmpty()
        val other = if (host == APP) FORUM else APP
        val flows = listOf(
            "/signin/password" to "Password, with \"Stay signed in\"",
            "/signin/twostep" to "Password and a two-step code",
            "/signin/redirect" to "Accounts, through a redirect",
            "/signin/popup" to "Accounts, in a window",
            "/signin/frame" to "Accounts, a button in a frame",
            "/signin/token" to "Tokens in localStorage, IndexedDB and a service worker",
            "/basic/" to "HTTP sign-in",
        ).joinToString("") { (path, label) -> "<li><a href='$path'>$label</a></li>" }
        return page(
            "${siteName(host)}: checking",
            header(host),
            "<h1 id=summary>Checking</h1><table>$rows</table>$how<h2>Sign in</h2><ul>$flows</ul>" +
                "<form id=signout method=post action='/signout'><input type=hidden name=revoke><button>Sign out of ${siteName(host)}</button></form>" +
                "<form id=everywhere method=post action='/signout/everywhere'><button>Sign out everywhere</button></form>" +
                "<p><a href='${url(other)}'>${siteName(other)}</a> · <a href='${url(PROVIDER)}'>Accounts</a></p>",
            Pages.vars("SITE" to siteName(host)) + Pages.names + Pages.TOKENS_JS + Pages.STATUS_JS,
        )
    }

    private fun signInForm(id: String, action: String, stay: Boolean, hidden: Map<String, String> = emptyMap()) =
        "<form id=$id method=post action='$action'>" +
            hidden.entries.joinToString("") { "<input type=hidden name='${it.key}' value='${html(it.value)}'>" } +
            "<label>Username<input name=username autocomplete=username autocapitalize=none></label>" +
            "<label>Password<input name=password type=password autocomplete=current-password></label>" +
            (if (stay) "<label><input type=checkbox name=stay value=1> Stay signed in</label>" else "") +
            "<button>Sign in</button></form>"

    private fun errorLine(error: String?) = error?.let { "<p class=error>${html(it)}</p>" }.orEmpty()

    private fun passwordPage(host: String, error: String?) = page(
        "${siteName(host)}: sign in" + (if (error != null) ", refused" else ""),
        header(host),
        "<h1>Sign in to ${siteName(host)}</h1>${errorLine(error)}${signInForm("signin", "/signin/password", stay = true)}${Pages.accountList}",
    )

    private fun twoStepPage(host: String, error: String?) = page(
        "${siteName(host)}: two-step sign-in" + (if (error != null) ", refused" else ""),
        header(host),
        "<h1>Sign in to ${siteName(host)}, step 1 of 2</h1>${errorLine(error)}${signInForm("signin", "/signin/twostep", stay = false)}${Pages.accountList}",
    )

    private fun codePage(host: String, error: String?) = page(
        "${siteName(host)}: two-step code" + (if (error != null) ", refused" else ""),
        header(host),
        "<h1>Step 2 of 2: the code</h1>${errorLine(error)}<form id=code method=post action='/signin/twostep/code'>" +
            "<label>Code<input name=code inputmode=numeric autocomplete=one-time-code></label><button>Continue</button></form>" +
            "<p class=note>The code is $TWO_STEP_CODE for every Account.</p>",
    )

    private fun refused(host: String, why: String) =
        page("${siteName(host)}: sign-in refused", header(host), "<h1>Sign-in refused</h1><p class=error>${html(why)}</p><p><a href='/'>Status</a></p>", status = 400)

    /** A new session for [account] at [host], its cookies set, and the status page next. */
    private fun signedIn(host: String, account: String, how: String, persistent: Boolean) =
        sessionResponse(store.start(host, account, how, persistent))

    private fun sessionResponse(session: Session, response: Response = Response.redirect("/")): Response {
        val lifetime = if (session.persistent) "; Max-Age=2592000" else ""
        sessionCookies.forEach { (name, attributes) -> response.cookie(name, session.id, attributes + lifetime) }
        return response
    }

    private fun dropSessionCookies(response: Response) = response.apply {
        sessionCookies.forEach { (name, attributes) -> dropCookie(name, attributes) }
    }

    /** Signs in with the code a request brings, once its state matches this browser's state cookie. */
    private fun codeSignIn(r: Request, how: String, response: () -> Response): Response? {
        val state = r.param("state")
        if (state == null || state != r.cookies[stateCookie]) return null
        val account = store.exchange(r.param("code"), r.host) ?: return null
        return sessionResponse(store.start(r.host, account, how, false), response()).dropCookie(stateCookie, stateAttributes)
    }

    private fun authorizeUrl(host: String, state: String, mode: String) =
        url(PROVIDER, "/authorize?client=${encode(host)}&redirect_uri=${encode(url(host, "/callback"))}&state=${encode(state)}&mode=$mode")

    private fun popupPage(host: String): Response {
        val state = store.randomId()
        return page(
            "${siteName(host)}: sign in in a window",
            header(host),
            "<h1>Sign in with Accounts in a window</h1><button id=go class=big>Sign in with Accounts</button><p id=result></p>",
            Pages.vars("AUTHORIZE" to authorizeUrl(host, state, "popup"), "PROVIDER" to origin(PROVIDER), "TITLE" to "${siteName(host)}: window", "HOW" to "popup") +
                Pages.POPUP_JS + Pages.MESSAGE_SIGNIN_JS,
        ).cookie(stateCookie, state, stateAttributes)
    }

    private fun framePage(host: String): Response {
        val state = store.randomId()
        val frame = url(PROVIDER, "/button?client=${encode(host)}&state=${encode(state)}")
        return page(
            "${siteName(host)}: sign in in a frame",
            header(host),
            "<h1>Sign in with the Accounts button below</h1><iframe class=frame src='${html(frame)}'></iframe><p id=result></p>",
            Pages.vars("PROVIDER" to origin(PROVIDER), "TITLE" to "${siteName(host)}: frame", "HOW" to "frame") +
                Pages.MESSAGE_SIGNIN_JS,
        ).cookie(stateCookie, state, stateAttributes)
    }

    private fun pairJson(pair: Pair<Token, Token>) = "{\"access\":\"${pair.first.value}\",\"refresh\":\"${pair.second.value}\"}"

    // The identity provider: Accounts.

    private val providerHeader = Header("Accounts", PROVIDER, "accounts")

    /** The provider's session cookie. SameSite=None, so its button in another site's frame can use it once allowed. */
    private val providerCookie = "id_sid"
    private val providerAttributes = "Secure; HttpOnly; SameSite=None; Max-Age=2592000"

    /** A client the provider signs in to, if [client] and [redirect] are one it knows. */
    private fun client(client: String?, redirect: String?): String? =
        client?.takeIf { (it == APP || it == FORUM) && redirect == url(it, "/callback") }

    private fun provider(r: Request): Response {
        val session = store.session(r.cookies[providerCookie], PROVIDER)
        return when ("${r.method} ${r.path}") {
            "GET /" -> {
                val list = session?.accounts.orEmpty().joinToString("") { "<li data-account='$it'>${html(nameOf(it))} ($it)</li>" }
                page(
                    "Accounts: " + (session?.accounts?.joinToString(" + ") ?: "signed out"),
                    providerHeader,
                    (if (session == null) "<h1>Signed out of Accounts</h1>" else "<h1>Signed in to Accounts</h1><ul id=accounts>$list</ul>") +
                        "<p><a href='/signin'>${if (session == null) "Sign in" else "Add another Account"}</a></p>" +
                        (if (session == null) "" else "<form id=signout method=post action='/signout'><button>Sign out of Accounts</button></form>") +
                        "<form id=everywhere method=post action='/signout/everywhere'><button>Sign out everywhere</button></form>" +
                        "<p><a href='${url(APP)}'>App</a> · <a href='${url(FORUM)}'>Forum</a></p>",
                )
            }
            "GET /signin" -> providerSignInPage(r.param("then"), null)
            "POST /signin" -> {
                val account = accountFor(r.param("username"), r.param("password")) ?: return providerSignInPage(r.param("then"), "Wrong username or password.")
                val then = r.param("then")?.takeIf { it.startsWith("/") && !it.startsWith("//") } ?: "/"
                val signedIn = session?.let { store.addAccount(it.id, account.username) } ?: store.start(PROVIDER, account.username, "password", true)
                Response.redirect(then).cookie(providerCookie, signedIn.id, providerAttributes)
            }
            "GET /authorize" -> {
                val client = client(r.param("client"), r.param("redirect_uri")) ?: return badRequest("This site isn't one Accounts signs in to.")
                val here = "/authorize?client=${encode(client)}&redirect_uri=${encode(r.param("redirect_uri")!!)}&state=${encode(r.param("state").orEmpty())}&mode=${encode(r.param("mode").orEmpty())}"
                if (session == null) return Response.redirect("/signin?then=${encode(here)}")
                val fields = listOf("client", "redirect_uri", "state", "mode").joinToString("") { "<input type=hidden name=$it value='${html(r.param(it).orEmpty())}'>" }
                val choices = session.accounts.joinToString("") {
                    "<form method=post action='/authorize/choose'>$fields<input type=hidden name=account value='$it'><button data-account='$it'>Continue as ${html(nameOf(it))}</button></form>"
                }
                page(
                    "Accounts: choose an Account for ${siteName(client)}",
                    providerHeader,
                    "<h1>Choose an Account</h1><p>to continue to ${siteName(client)} ($client)</p>$choices<p><a id=another href='/signin?then=${html(encode(here))}'>Use another Account</a></p>",
                )
            }
            "POST /authorize/choose" -> {
                val client = client(r.param("client"), r.param("redirect_uri")) ?: return badRequest("This site isn't one Accounts signs in to.")
                val account = r.param("account")?.takeIf { session != null && it in session.accounts } ?: return badRequest("That Account isn't signed in here.")
                val code = store.code(account, client)
                val state = r.param("state").orEmpty()
                if (r.param("mode") == "popup") {
                    page(
                        "Accounts: signed in",
                        providerHeader,
                        "<h1>Signed in as ${html(nameOf(account))}</h1><p id=result>This window closes by itself.</p>",
                        Pages.vars("CODE" to code, "STATE" to state, "CLIENT" to origin(client)) + Pages.POPUP_DONE_JS,
                    )
                } else {
                    Response.redirect("${r.param("redirect_uri")}?code=${encode(code)}&state=${encode(state)}")
                }
            }
            "GET /button" -> {
                val client = r.param("client")?.takeIf { it == APP || it == FORUM } ?: return badRequest("This site isn't one Accounts signs in to.")
                page(
                    "Accounts button",
                    providerHeader,
                    "<style>header{display:none}body{margin:0;padding:0}</style><button id=go style='position:fixed;inset:0;width:100%;height:100%;margin:0'>Sign in with Accounts</button>" +
                        "<p id=result style='position:fixed;bottom:0;margin:8px'></p>",
                    Pages.vars("CLIENT" to origin(client), "CLIENT_HOST" to client, "STATE" to r.param("state").orEmpty()) + Pages.BUTTON_JS,
                )
            }
            "GET /button/code" -> {
                val client = r.param("client")?.takeIf { it == APP || it == FORUM }
                val account = session?.accounts?.firstOrNull()
                if (client == null || account == null) Response.json("error" to "signed out") else Response.json("code" to store.code(account, client), "account" to account)
            }
            "POST /signout" -> {
                session?.let { store.end(it.id) }
                Response.redirect("/").dropCookie(providerCookie, providerAttributes)
            }
            "POST /signout/everywhere" -> {
                session?.let { store.endEverywhere(it.accounts) }
                Response.redirect("/").dropCookie(providerCookie, providerAttributes)
            }
            else -> Response(404, "<title>Not found</title><p>Not found. <a href='/'>Accounts</a></p>")
        }
    }

    private fun providerSignInPage(then: String?, error: String?) = page(
        "Accounts: sign in" + (if (error != null) ", refused" else ""),
        providerHeader,
        "<h1>Sign in to Accounts</h1>${errorLine(error)}${signInForm("signin", "/signin", stay = false, hidden = then?.let { mapOf("then" to it) }.orEmpty())}${Pages.accountList}",
    )

    private fun badRequest(why: String) = Response(400, "<title>Accounts: refused</title><p class=error>${html(why)}</p>")

    private fun nameOf(username: String) = ACCOUNTS.first { it.username == username }.name
}
