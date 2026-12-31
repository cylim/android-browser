package app.jrny.browser.rules

import app.jrny.browser.address.WebAddress
import java.util.Base64

/**
 * Proofpoint URL Defense links, which a work mail's protection puts in place of each link, read
 * through to the address they carry, as Proofpoint's own published decoder (`urldecoder.py`,
 * help.proofpoint.com) reads them. Unlike a Link Wrapper's parameter, the address is encoded in a
 * format of Proofpoint's, so it is built in and not something a person types:
 *
 * - v1, `https://urldefense.proofpoint.com/v1/url?u=<percent-encoded address>&k=…`;
 * - v2, `https://urldefense.proofpoint.com/v2/url?u=<address>&d=…`, with `-` for `%` and `_` for `/`;
 * - v3, `https://urldefense.com/v3/__<address>__;<base64url>!…$`, where each `*` in the address
 *   stands for the next character of the base64url text after `__;`, and `**` with a letter for a
 *   run of 2 or more of them.
 *
 * Only the link is read; nothing is fetched. Anything that doesn't follow the format exactly
 * carries no address.
 */
object ProofpointLinks {
    private const val V1_V2_HOST = "urldefense.proofpoint.com"
    private const val V3_HOST = "urldefense.com"

    /** The characters that name a run's length after `**`: `A` is 2, `B` 3, up to `_` 65. */
    private const val RUNS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    private val V3 = Regex("^/v3/__(.+?)__;([A-Za-z0-9_-]*)!")
    private val SINGLE_SLASH = Regex("^([a-z0-9+.-]+:/)([^/].+)", RegexOption.IGNORE_CASE)

    /**
     * True for a link of URL Defense's own hosts, which [carried] reads. A link with a `\`, a
     * tab or a line break is none: a browser reads `\` as `/` and drops the others, so the site it
     * loads may not be the host written here. Nor is one with a user before its host, which URL
     * Defense never writes.
     */
    fun covers(url: String): Boolean {
        if (!url.startsWith("https://", ignoreCase = true)) return false
        if (url.any { it == '\\' || it == '\t' || it == '\n' || it == '\r' }) return false
        if ('@' in url.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')) return false
        val host = WebAddress.hostOf(url).lowercase()
        return host == V1_V2_HOST || host == V3_HOST
    }

    /** The address a URL Defense link carries, or null when [url] is none or doesn't follow its format. */
    fun carried(url: String): String? {
        if (!covers(url)) return null
        val host = WebAddress.hostOf(url).lowercase()
        // What follows the host: its path and query, never the fragment, which the site doesn't get.
        val rest = url.substringAfter("://").let { it.substring(it.indexOf('/').takeIf { i -> i >= 0 } ?: return null) }
        val address = when {
            host == V1_V2_HOST && rest.startsWith("/v1/url?") -> parameterU(rest)?.let(LinkWrappers::percentDecode)
            host == V1_V2_HOST && rest.startsWith("/v2/url?") -> parameterU(rest)?.replace('-', '%')?.replace('_', '/')?.let(LinkWrappers::percentDecode)
            host == V3_HOST -> v3(rest)
            else -> null
        }?.let(::unescapeHtml) ?: return null
        return address.takeIf { it.length <= MAX_URL && WebAddress.isWebAddress(it) && WebAddress.hostOf(it).isNotEmpty() }
    }

    /** The one `u` of the query, as it is written, or null when there is none or more than one. */
    private fun parameterU(rest: String): String? =
        rest.substringBefore('#').substringAfter('?').split('&').filter { it.startsWith("u=") }.singleOrNull()?.removePrefix("u=")?.takeIf { it.isNotEmpty() }

    private fun v3(rest: String): String? {
        val match = V3.find(rest.substringBefore('#')) ?: return null
        var encoded = match.groupValues[1]
        // URL Defense may write the scheme with one slash, "https:/example.com".
        SINGLE_SLASH.matchEntire(encoded)?.let { encoded = it.groupValues[1] + "/" + it.groupValues[2] }
        val text = LinkWrappers.percentDecode(encoded) ?: return null
        val table = runCatching { String(Base64.getUrlDecoder().decode(match.groupValues[2]), Charsets.UTF_8) }.getOrNull() ?: return null
        // Code points, as Proofpoint's decoder reads the table: a character outside the BMP counts once.
        val replacements = table.codePoints().toArray()
        var next = 0
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            if (text[i] != '*') {
                out.append(text[i++])
                continue
            }
            val length = if (text.getOrNull(i + 1) == '*') {
                val run = RUNS.indexOf(text.getOrNull(i + 2) ?: return null)
                if (run < 0) return null
                i += 3
                run + 2
            } else {
                i += 1
                1
            }
            if (next + length > replacements.size) return null
            for (k in next until next + length) out.appendCodePoint(replacements[k])
            next += length
        }
        return out.toString()
    }

    /** The character references Proofpoint's decoder turns back, as a mail's HTML may leave them in a link. */
    private fun unescapeHtml(text: String): String {
        if ('&' !in text) return text
        return text.replace(ENTITY) { match ->
            val name = match.groupValues[1]
            when {
                name.startsWith("#x", ignoreCase = true) -> name.drop(2).toIntOrNull(16)
                name.startsWith("#") -> name.drop(1).toIntOrNull()
                else -> NAMED[name]
            }?.takeIf { Character.isValidCodePoint(it) && it != 0 }?.let { String(Character.toChars(it)) } ?: match.value
        }
    }

    private val ENTITY = Regex("&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|amp|lt|gt|quot|apos);")
    private val NAMED = mapOf("amp" to '&'.code, "lt" to '<'.code, "gt" to '>'.code, "quot" to '"'.code, "apos" to '\''.code)

    /** A carried address longer than any page gives isn't read. */
    private const val MAX_URL = 64 * 1024
}
