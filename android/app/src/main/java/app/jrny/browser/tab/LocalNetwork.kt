package app.jrny.browser.tab

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.net.toUri

/**
 * Devices on the person's own network, such as a router, a printer or a NAS (SPEC, "Data
 * protection"). From Android 17 an app reaches them only with Android's local network permission;
 * without it the connection gets no answer and the page times out. Okapi asks Android for it when
 * the person opens such a device's address, and keeps pages from reaching these devices in the
 * engine whether Android allows Okapi or not.
 */
object LocalNetwork {
    const val PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"

    /** Whether Android may refuse Okapi a connection to [address] for want of the permission. */
    fun blocked(context: Context, address: String): Boolean =
        Build.VERSION.SDK_INT >= 37 && isLocal(address.toUri().host) &&
            context.checkSelfPermission(PERMISSION) != PackageManager.PERMISSION_GRANTED

    /**
     * Whether [host] names a device on the local network: a private IPv4 or IPv6 address, or a
     * name only a local network knows (`printer.local`, `nas.lan`, `router`). Loopback and
     * `localhost` stay on this device, which Android lets through.
     */
    fun isLocal(host: String?): Boolean {
        val name = host?.lowercase()?.removePrefix("[")?.removeSuffix("]")?.trimEnd('.') ?: return false
        if (name.isEmpty() || name == "localhost" || name.endsWith(".localhost")) return false
        ipv4(name)?.let { (a, b) -> return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254) }
        if (':' in name) return name.startsWith("fc") || name.startsWith("fd") || name.startsWith("fe8") ||
            name.startsWith("fe9") || name.startsWith("fea") || name.startsWith("feb")
        return '.' !in name || LOCAL_SUFFIXES.any { name.endsWith(it) }
    }

    /** The first two parts of a dotted IPv4 address, or null for any other name. */
    private fun ipv4(name: String): Pair<Int, Int>? {
        val parts = name.split('.')
        if (parts.size != 4) return null
        val numbers = parts.map { part -> part.toIntOrNull()?.takeIf { it in 0..255 && part.all(Char::isDigit) } ?: return null }
        return numbers[0] to numbers[1]
    }

    private val LOCAL_SUFFIXES = listOf(".local", ".lan", ".home", ".home.arpa", ".internal", ".localdomain")
}
