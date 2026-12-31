package app.jrny.browser

import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.Base64
import kotlin.concurrent.thread

/**
 * A tiny HTTP server on this device's own network address, for tests that need `http://` pages
 * without the network. It answers every path in [pages] with that HTML, and 404 otherwise.
 * Special pages:
 * - `redirect:/other` answers with a 302 redirect to `/other`;
 * - `bounce:name=value:address` sets that cookie and redirects to `address`, as a bounce tracker does;
 * - `set-cookie:name=value` sets that cookie, and its title is "cookie set";
 * - `echo-cookies` has the Cookie header it received as its title, "cookies: …";
 * - `echo-agent` has the User-Agent header it received as its title, "agent: …";
 * - `download:name:content` answers with `content` as a file to save under `name`;
 * - `ranged:name:content` does the same with the ETag `"v1"`, and answers a `Range: bytes=N-`
 *   whose `If-Range` is that ETag with only what follows the first N bytes (206);
 * - `script:code` answers with `code` as JavaScript, such as a service worker;
 * - `xpi:content` answers with `content` as an extension to install (`application/x-xpinstall`);
 * - `auth:user:password:html` answers with `html` only to that HTTP sign-in, and asks for one
 *   (realm "Test realm") otherwise;
 * - `no-content` answers 204 No Content, a response with no page;
 * - `slow:millis:html` answers with `html` after waiting `millis` milliseconds.
 * - `status:code:seconds:body` answers with that HTTP status code, `Retry-After: seconds` and `body`;
 * - `cut:name:length:content` answers with `content` as a file to save under `name`, saying it is
 *   `length` bytes long, and then hangs up, as a connection cut short;
 * - `stall:name:content` does the same, then sends nothing more and keeps the connection open
 *   until the server closes, as a stalled network.
 *
 * With [loopback] the server listens on 127.0.0.1 instead, which pages treat as a secure origin:
 * only there may they ask for the camera or location.
 *
 * With [keepAlive] a connection stays open for more requests, as real servers keep it, so a test
 * can see which client reuses which connection in [ports].
 *
 * With [tls] it answers over https only, with a certificate it signs itself, which no authority
 * vouches for and which names no site ([TestCertificate]). With [clientAuth] as well it asks the
 * browser for a certificate that identifies the person, and takes the connection without one.
 */
class TestServer(
    private val pages: Map<String, String>,
    loopback: Boolean = false,
    private val keepAlive: Boolean = false,
    private val tls: Boolean = false,
    private val clientAuth: Boolean = false,
    /** With [tls], the sockets that answer, by default with [TestCertificate]'s. */
    private val sockets: () -> javax.net.ssl.SSLServerSocketFactory = TestCertificate::serverSockets,
    /** The port to listen on, or 0 for any free one. */
    port: Int = 0,
) : AutoCloseable {

    /** Every request so far: its path and the `Cookie` header it carried (empty when none). */
    val requests: MutableList<Pair<String, String>> = java.util.concurrent.CopyOnWriteArrayList()

    /** How many connections clients opened so far, a request on them or not, such as a page's preconnect. */
    val connections = java.util.concurrent.atomic.AtomicInteger()

    /** Every request so far: its path and the `Referer` header it carried (empty when none). */
    val referrers: MutableList<Pair<String, String>> = java.util.concurrent.CopyOnWriteArrayList()

    /** Every request so far: its path and the `Authorization` header it carried (empty when none). */
    val authorizations: MutableList<Pair<String, String>> = java.util.concurrent.CopyOnWriteArrayList()

    /** Every request so far: its path and every header line it carried, in order. */
    val headers: MutableList<Pair<String, List<String>>> = java.util.concurrent.CopyOnWriteArrayList()

    /** Every request so far: its path, its method and the body it carried (empty when none). */
    val bodies: MutableList<Triple<String, String, String>> = java.util.concurrent.CopyOnWriteArrayList()

    /** Every request so far: its path and the client's port, which names the connection it came on. */
    val ports: MutableList<Pair<String, Int>> = java.util.concurrent.CopyOnWriteArrayList()

    /**
     * The device's own network address, not 127.0.0.1: Android lets cleartext to localhost
     * through even when it blocks it everywhere else, so a loopback test would prove nothing.
     */
    private val host: InetAddress = if (loopback) {
        InetAddress.getByName("127.0.0.1")
    } else {
        NetworkInterface.getNetworkInterfaces().asSequence()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.asSequence() }
            .first { it is Inet4Address }
    }

    private val socket: ServerSocket =
        if (tls) {
            (sockets().createServerSocket(port, 16, host) as javax.net.ssl.SSLServerSocket).also { it.wantClientAuth = clientAuth }
        } else {
            ServerSocket(port, 16, host)
        }

    /** The address of [path] on this server, for example `http://10.0.2.15:40949/popup`. */
    fun url(path: String): String = "${if (tls) "https" else "http"}://${host.hostAddress}:${socket.localPort}$path"

    init {
        thread(isDaemon = true) {
            // WebView may open spare connections, so keep answering until the test closes us.
            while (!socket.isClosed) {
                val connection = try {
                    socket.accept().also { connections.incrementAndGet() }
                } catch (_: SocketException) {
                    break
                }
                thread(isDaemon = true) {
                    // A client may hang up mid-request. Only that request ends: an exception
                    // escaping this thread would kill the test process.
                    try {
                        serve(connection)
                    } catch (_: IOException) {
                    }
                }
            }
        }
    }

    private fun serve(connection: Socket) {
        connection.use { client ->
            val input = client.getInputStream().buffered()
            // A plain server hangs up on a try over https, as a site whose https someone blocks
            // does, so the browser gives up at once instead of waiting for an answer.
            input.mark(1)
            if (!tls && input.read() == TLS_HANDSHAKE) return
            input.reset()
            val reader = input.bufferedReader()
            while (answer(client, reader) && keepAlive) Unit
        }
    }

    /** Answers one request on [client]; false when the client sent none and hung up. */
    private fun answer(client: Socket, reader: java.io.BufferedReader): Boolean {
        val requestLine = reader.readLine()?.split(' ') ?: return false
        val path = requestLine.getOrNull(1) ?: return false
        var cookies = ""
        var authorization = ""
        var agent = ""
        var referrer = ""
        var range = ""
        var ifRange = ""
        val lines = mutableListOf<String>()
        while (true) {
            val header = reader.readLine()
            if (header.isNullOrEmpty()) break
            lines += header
            if (header.startsWith("Cookie:", ignoreCase = true)) cookies = header.substringAfter(':').trim()
            if (header.startsWith("Authorization:", ignoreCase = true)) authorization = header.substringAfter(':').trim()
            if (header.startsWith("User-Agent:", ignoreCase = true)) agent = header.substringAfter(':').trim()
            if (header.startsWith("Referer:", ignoreCase = true)) referrer = header.substringAfter(':').trim()
            if (header.startsWith("Range:", ignoreCase = true)) range = header.substringAfter(':').trim()
            if (header.startsWith("If-Range:", ignoreCase = true)) ifRange = header.substringAfter(':').trim()
        }
        val length = lines.firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }?.substringAfter(':')?.trim()?.toIntOrNull() ?: 0
        val requestBody = if (length > 0) CharArray(length).let { chars -> String(chars, 0, reader.read(chars, 0, length).coerceAtLeast(0)) } else ""
        bodies += Triple(path, requestLine[0], requestBody)
        requests += path to cookies
        headers += path to lines.toList()
        referrers += path to referrer
        authorizations += path to authorization
        ports += path to client.port
        // A key "POST /path" answers only that method at the path; "/path" answers any.
        val page = (pages["${requestLine[0]} $path"] ?: pages[path])?.let { found ->
            if (!found.startsWith("slow:")) return@let found
            val slow = found.removePrefix("slow:")
            Thread.sleep(slow.substringBefore(':').toLong())
            slow.substringAfter(':')
        }
        val bounce = page?.removePrefix("bounce:")?.takeIf { page.startsWith("bounce:") }?.split(':', limit = 2)
        val redirect = page?.removePrefix("redirect:")?.takeIf { page.startsWith("redirect:") } ?: bounce?.get(1)
        val setCookie = page?.removePrefix("set-cookie:")?.takeIf { page.startsWith("set-cookie:") }
        val ranged = page?.removePrefix("ranged:")?.takeIf { page.startsWith("ranged:") }
        val download = page?.removePrefix("download:")?.takeIf { page.startsWith("download:") } ?: ranged
        val from = range.removePrefix("bytes=").removeSuffix("-").toIntOrNull()?.takeIf { ranged != null && ifRange == "\"v1\"" }
        val script = page?.removePrefix("script:")?.takeIf { page.startsWith("script:") }
        val xpi = page?.removePrefix("xpi:")?.takeIf { page.startsWith("xpi:") }
        val coded = page?.removePrefix("status:")?.takeIf { page.startsWith("status:") }?.split(':', limit = 3)
        // "type:text/css:..." answers the text after the type with that type.
        val typed = page?.removePrefix("type:")?.takeIf { page.startsWith("type:") }?.split(':', limit = 2)
        val auth = page?.removePrefix("auth:")?.takeIf { page.startsWith("auth:") }?.split(':', limit = 3)
        // "encoding:gzip:..." says the text after it is gzip, which it isn't: a damaged page.
        val encoded = page?.removePrefix("encoding:")?.takeIf { page.startsWith("encoding:") }?.split(':', limit = 2)
        val signedIn = auth != null &&
            authorization == "Basic " + Base64.getEncoder().encodeToString("${auth[0]}:${auth[1]}".toByteArray())
        val status = when {
            coded != null -> "${coded[0]} Answer\r\nRetry-After: ${coded[1]}"
            auth != null && !signedIn -> "401 Unauthorized\r\nWWW-Authenticate: Basic realm=\"Test realm\""
            bounce != null -> "302 Found\r\nSet-Cookie: ${bounce[0]}; Path=/; Max-Age=600\r\nLocation: $redirect"
            redirect != null -> "302 Found\r\nLocation: $redirect"
            setCookie != null -> "200 OK\r\nSet-Cookie: $setCookie; Path=/; Max-Age=600"
            from != null -> "206 Partial Content\r\nETag: \"v1\"\r\nContent-Range: bytes $from-${download!!.substringAfter(':').length - 1}/${download.substringAfter(':').length}" +
                "\r\nContent-Disposition: attachment; filename=\"${download.substringBefore(':')}\""
            ranged != null -> "200 OK\r\nETag: \"v1\"\r\nContent-Disposition: attachment; filename=\"${download!!.substringBefore(':')}\""
            page == "no-content" -> "204 No Content"
            encoded != null -> "200 OK\r\nContent-Encoding: ${encoded[0]}"
            download != null -> "200 OK\r\nContent-Disposition: attachment; filename=\"${download.substringBefore(':')}\""
            page != null -> "200 OK"
            else -> "404 Not Found"
        }
        val body = when {
            redirect != null -> ""
            setCookie != null -> "<title>cookie set</title>"
            page == "echo-cookies" -> "<title>cookies: $cookies</title>"
            page == "echo-agent" -> "<title>agent: $agent</title>"
            page == "no-content" -> ""
            auth != null -> if (signedIn) auth[2] else "<title>unauthorized</title>"
            coded != null -> coded[2]
            download != null -> download.substringAfter(':').substring(from ?: 0)
            script != null -> script
            xpi != null -> xpi
            typed != null -> typed[1]
            encoded != null -> encoded[1]
            else -> page.orEmpty()
        }
        val cut = page?.removePrefix("cut:")?.takeIf { page.startsWith("cut:") }?.split(':', limit = 3)
            ?: page?.removePrefix("stall:")?.takeIf { page.startsWith("stall:") }?.split(':', limit = 2)?.let { listOf(it[0], "1000000", it[1]) }
        if (cut != null) {
            client.getOutputStream().write(
                ("HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Disposition: attachment; filename=\"${cut[0]}\"\r\n" +
                    "Content-Length: ${cut[1]}\r\nConnection: close\r\n\r\n${cut[2]}").toByteArray(),
            )
            client.getOutputStream().flush()
            // A stalled connection stays open, sending nothing, for as long as the test runs.
            if (page!!.startsWith("stall:")) while (!socket.isClosed) Thread.sleep(100)
            return false
        }
        val bytes = body.toByteArray()
        client.getOutputStream().write(
            ("HTTP/1.1 $status\r\nContent-Type: ${when {
                download != null -> "application/octet-stream"
                script != null -> "text/javascript"
                xpi != null -> "application/x-xpinstall"
                typed != null -> typed[0]
                else -> "text/html; charset=utf-8"
            }}\r\n" +
                "Content-Length: ${bytes.size}\r\nConnection: ${if (keepAlive) "keep-alive" else "close"}\r\n\r\n").toByteArray() + bytes,
        )
        client.getOutputStream().flush()
        return true
    }

    override fun close() = socket.close()
}

/** The first byte of a TLS connection: a handshake record. */
private const val TLS_HANDSHAKE = 0x16
