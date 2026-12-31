package app.jrny.browser

import org.junit.Assert.assertArrayEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

class StreamsTest {
    @Test
    fun readsUpToTheLimit() {
        val bytes = ByteArray(20_000) { it.toByte() }
        assertArrayEquals(bytes.copyOf(10_001), ByteArrayInputStream(bytes).readAtMost(10_001))
    }

    @Test
    fun readsAShorterStreamWhole() {
        val bytes = ByteArray(300) { it.toByte() }
        assertArrayEquals(bytes, ByteArrayInputStream(bytes).readAtMost(10_000))
    }

    @Test
    fun keepsReadingAStreamThatGivesLittleAtATime() {
        val bytes = ByteArray(50) { it.toByte() }
        val trickle = object : InputStream() {
            var at = 0
            override fun read(): Int = if (at < bytes.size) bytes[at++].toInt() and 0xff else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int = if (at < bytes.size) { b[off] = bytes[at++]; 1 } else -1
        }
        assertArrayEquals(bytes.copyOf(40), trickle.readAtMost(40))
    }
}
