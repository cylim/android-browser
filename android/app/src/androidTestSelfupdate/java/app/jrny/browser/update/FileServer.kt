package app.jrny.browser.update

import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * A server on 127.0.0.1 that stands in for GitHub's releases in the installer's tests: it
 * answers each path with bytes, a redirect, or bytes that stop early, as a dropped connection does.
 */
class FileServer(private val answers: Map<String, Answer>) : AutoCloseable {

    sealed interface Answer {
        /** [bytes], with a Content-Length unless [length] is false, and cut after [cutAt] bytes when given. */
        class Bytes(val bytes: ByteArray, val length: Boolean = true, val cutAt: Int? = null) : Answer

        class Redirect(val to: String) : Answer

        /** Sets a cookie, which Okapi's own requests must never send back. */
        data object SetCookie : Answer
    }

    /** Every request: its path and its header lines. */
    val requests: MutableList<Pair<String, List<String>>> = CopyOnWriteArrayList()

    private val socket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))

    fun url(path: String) = "http://127.0.0.1:${socket.localPort}$path"

    /** The same server under another host name, which Okapi's installer must not follow a redirect to. */
    fun otherHost(path: String) = "http://localhost:${socket.localPort}$path"

    init {
        thread(isDaemon = true) {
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
                    }
                }
            }
        }
    }

    private fun serve(connection: Socket): Unit = connection.use { client ->
        val input = client.getInputStream().buffered()
        // The engine may try https first: a plain server hangs up on it.
        input.mark(1)
        if (input.read() == 0x16) return
        input.reset()
        val reader = input.bufferedReader()
        val path = reader.readLine()?.split(' ')?.getOrNull(1) ?: return
        val headers = generateSequence { reader.readLine()?.takeIf { it.isNotEmpty() } }.toList()
        requests += path to headers
        val output = client.getOutputStream()
        when (val answer = answers[path]) {
            is Answer.Bytes -> {
                val length = if (answer.length) "Content-Length: ${answer.bytes.size}\r\n" else ""
                output.write("HTTP/1.1 200 OK\r\nContent-Type: application/vnd.android.package-archive\r\n${length}Connection: close\r\n\r\n".toByteArray())
                output.write(answer.bytes, 0, answer.cutAt ?: answer.bytes.size)
            }
            is Answer.Redirect -> output.write("HTTP/1.1 302 Found\r\nLocation: ${answer.to}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            Answer.SetCookie -> output.write("HTTP/1.1 200 OK\r\nSet-Cookie: id=person-1; Max-Age=3600\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok".toByteArray())
            null -> output.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
        }
        output.flush()
    }

    override fun close() = socket.close()
}
