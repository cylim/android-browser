package app.jrny.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Compose offers every text field and every switch to the password manager on its own
 * ([leftOutOfAutofill]). So each of Okapi's must say that it is left out, or say what a password
 * manager may fill it with, as a backup's password does.
 */
class OwnFieldsTest {
    private val sources = File("src/main/java").walk().filter { it.extension == "kt" }.map { it.name to it.readText() }.toList()

    /** Each call of [name] in the app's code: its file and line, the code before it on its line, and its arguments. */
    private fun calls(name: String): List<Triple<String, String, String>> = sources.flatMap { (file, code) ->
        Regex("(?<![A-Za-z])$name\\(").findAll(code).map { call ->
            var depth = 1
            var end = call.range.last + 1
            while (depth > 0) when (code[end++]) { '(' -> depth++; ')' -> depth-- }
            val line = code.substring(0, call.range.first)
            Triple("$file:${line.count { it == '\n' } + 1}", line.substringAfterLast('\n'), code.substring(call.range.last + 1, end))
        }
    }

    @Test
    fun everyTextFieldSaysWhetherAPasswordManagerFillsIt() {
        val fields = listOf("TextField", "OutlinedTextField", "BasicTextField").flatMap(::calls)
        assertTrue("found ${fields.size} text fields", fields.size >= 20)
        assertEquals(emptyList<String>(), fields.filter { "leftOutOfAutofill()" !in it.third && "contentType = " !in it.third }.map { it.first })
    }

    @Test
    fun everySwitchIsLeftOutOfAutofill() {
        val rows = listOf("toggleable", "triStateToggleable").flatMap(::calls)
        assertTrue("found ${rows.size} switches", rows.size >= 14)
        assertEquals(emptyList<String>(), rows.filterNot { it.second.trimEnd('.').endsWith("leftOutOfAutofill()") }.map { it.first })
        // One that a row around it switches takes no focus of its own.
        val own = listOf("Switch", "Checkbox", "IconToggleButton").flatMap(::calls).filter { "onCheckedChange = null" !in it.third }
        assertEquals(emptyList<String>(), own.filter { "leftOutOfAutofill()" !in it.third }.map { it.first })
    }
}
