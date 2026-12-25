package app.jrny.browser.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Inflater

/**
 * The add dialog has words for every permission the engine itself warns about, read from the
 * engine in this APK, so a new one in a GeckoView update fails here until Okapi names it.
 */
@RunWith(AndroidJUnit4::class)
class ExtensionPermissionTextTest {

    @Test
    fun everyPermissionTheEngineWarnsAboutHasOkapisWords() {
        val messages = engineFile("modules/ExtensionPermissionMessages.sys.mjs")
        val list = Regex("""PERMISSIONS_WITH_MESSAGE\s*=\s*new Set\(\[(.*?)]\)""", RegexOption.DOT_MATCHES_ALL).find(messages)!!.groupValues[1]
        val engine = Regex(""""([^"]+)"""").findAll(list).map { it.groupValues[1] }.toSet()
        assertTrue("the engine's list was read", "tabs" in engine && engine.size >= 20)
        assertEquals("permissions without Okapi's words", emptySet<String>(), engine - PERMISSION_TEXT.keys)
        // Okapi warns about one more: the cookies an extension reads cross Profiles.
        assertEquals(setOf("cookies"), PERMISSION_TEXT.keys - engine)
    }

    /**
     * A file of the engine's omni.ja. Mozilla writes the archive with its index first, which
     * java.util.zip refuses, so the entry is found by its own header.
     */
    private fun engineFile(name: String): String {
        val omni = InstrumentationRegistry.getInstrumentation().targetContext.assets.open("omni.ja").use { it.readBytes() }
        val bytes = ByteBuffer.wrap(omni).order(ByteOrder.LITTLE_ENDIAN)
        val wanted = name.toByteArray()
        var at = 0
        while (at + 30 <= omni.size) {
            if (bytes.getInt(at) == LOCAL_HEADER) {
                val method = bytes.getShort(at + 8).toInt()
                val packed = bytes.getInt(at + 18)
                val size = bytes.getInt(at + 22)
                val nameLength = bytes.getShort(at + 26).toInt() and 0xffff
                val extraLength = bytes.getShort(at + 28).toInt() and 0xffff
                val data = at + 30 + nameLength + extraLength
                if (omni.copyOfRange(at + 30, at + 30 + nameLength).contentEquals(wanted)) {
                    if (method == 0) return String(omni, data, size)
                    val out = ByteArray(size)
                    Inflater(true).run {
                        setInput(omni, data, packed)
                        inflate(out)
                        end()
                    }
                    return String(out)
                }
                at = data + packed
            } else {
                at++
            }
        }
        error("$name isn't in the engine's omni.ja")
    }

    private companion object {
        const val LOCAL_HEADER = 0x04034b50
    }
}
