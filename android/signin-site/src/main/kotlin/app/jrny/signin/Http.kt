package app.jrny.signin

import java.io.BufferedReader
import java.io.OutputStream
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Base64

/** One HTTP request as the site reads it. Header names are lower case. */
class Request(
    val method: String,
    val path: String,
    val query: Map<String, String>,
    val headers: Map<String, String>,
    val body: String,
) {
    /** The host the browser asked for, without its port. */
    val host: String get() = headers["host"].orEmpty().substringBefore(':').lowercase()

    val cookies: Map<String, String> = headers["cookie"].orEmpty().split(';')
        .map { it.trim() }.filter { '=' in it }
        .associate { it.substringBefore('=') to it.substringAfter('=') }

    private val form: Map<String, String> = if (headers["content-type"].orEmpty().startsWith("application/x-www-form-urlencoded")) decodeForm(body) else emptyMap()

    /** A field of the form sent, or else a query parameter. */
    fun param(name: String): String? = form[name] ?: query[name]

    val bearer: String? get() = headers["authorization"]?.takeIf { it.startsWith("Bearer ") }?.removePrefix("Bearer ")

    /** The username and password of an HTTP sign-in (Basic), or null. */
    val basic: Pair<String, String>? get() = headers["authorization"]?.takeIf { it.startsWith("Basic ") }?.let {
        val decoded = runCatching { String(Base64.getDecoder().decode(it.removePrefix("Basic "))) }.getOrNull() ?: return null
        decoded.substringBefore(':') to decoded.substringAfter(':')
    }

    companion object {
        /** Reads a request, or null when the client sent something that isn't HTTP, such as a TLS greeting. */
        fun read(reader: BufferedReader): Request? {
            val line = reader.readLine()?.split(' ') ?: return null
            if (line.size != 3 || !line[2].startsWith("HTTP/")) return null
            val headers = generateSequence { reader.readLine()?.takeIf { it.isNotEmpty() } }
                .filter { ':' in it }
                .associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
            // The reader is ISO-8859-1, one char per byte, so Content-Length counts chars too.
            val length = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 65_536) ?: 0
            val body = CharArray(length)
            var read = 0
            while (read < length) {
                val n = reader.read(body, read, length - read)
                if (n < 0) break
                read += n
            }
            return Request(line[0], line[1].substringBefore('?'), decodeForm(line[1].substringAfter('?', "")), headers, String(body, 0, read))
        }

        private fun decodeForm(text: String): Map<String, String> = text.split('&').filter { it.isNotEmpty() }
            .associate { decode(it.substringBefore('=')) to decode(it.substringAfter('=', "")) }

        private fun decode(text: String): String = URLDecoder.decode(text, Charsets.UTF_8)
    }
}

/** A response: its status, its headers and its body. */
class Response(val status: Int, val body: String = "", val type: String = "text/html; charset=utf-8") {
    val headers = mutableListOf<Pair<String, String>>()

    fun header(name: String, value: String) = apply { headers += name to value }

    fun cookie(name: String, value: String, attributes: String) = header("Set-Cookie", "$name=$value; Path=/; $attributes")

    /** Tells the browser to drop the cookie [name], set with [attributes]. */
    fun dropCookie(name: String, attributes: String) = cookie(name, "", "$attributes; Max-Age=0")

    fun write(out: OutputStream) {
        val bytes = body.toByteArray()
        val head = buildString {
            append("HTTP/1.1 $status ${REASONS[status] ?: "Status"}\r\n")
            append("Content-Type: $type\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-store\r\nConnection: close\r\n")
            headers.forEach { (name, value) -> append("$name: $value\r\n") }
            append("\r\n")
        }
        out.write(head.toByteArray() + bytes)
        out.flush()
    }

    companion object {
        private val REASONS = mapOf(200 to "OK", 302 to "Found", 303 to "See Other", 400 to "Bad Request", 401 to "Unauthorized", 403 to "Forbidden", 404 to "Not Found")

        fun redirect(location: String) = Response(303).header("Location", location)

        fun json(vararg fields: Pair<String, String?>) = Response(
            200,
            fields.joinToString(",", "{", "}") { (name, value) -> "\"$name\":" + (value?.let { "\"${jsEscape(it)}\"" } ?: "null") },
            "application/json",
        )
    }
}

/** [text] made safe inside HTML. */
fun html(text: String): String = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")

/** [text] made safe inside a JavaScript or JSON string. */
fun jsEscape(text: String): String = text.replace("\\", "\\\\").replace("\"", "\\\"").replace("'", "\\'").replace("<", "\\u003c").replace("\n", "\\n")

fun encode(text: String): String = URLEncoder.encode(text, Charsets.UTF_8)
