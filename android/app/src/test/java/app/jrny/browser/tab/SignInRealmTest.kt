package app.jrny.browser.tab

import org.junit.Assert.assertEquals
import org.junit.Test

class SignInRealmTest {
    /** The engine's sign-in message in each of its languages, by language: %1$S is the realm, %2$S the host. */
    private val messages: Map<String, String> =
        javaClass.getResourceAsStream("/engine/sign-in-messages.tsv")!!.bufferedReader().readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .associate { it.substringBefore('\t') to it.substringAfter('\t') }

    @Test
    fun theRealmIsFoundInEveryLanguageOfTheEngine() {
        assertEquals(99, messages.size)
        val realms = listOf("Freebox", "Router admin", "Home \"NAS\"", "Büro «2» ‘a’ „b“", "x")
        for ((language, template) in messages) {
            for (realm in realms) {
                val message = template.replace("%2\$S", "192.168.1.1").replace("%1\$S", realm)
                assertEquals("$language: $message", realm, SignInRealm.of(message))
            }
        }
    }

    @Test
    fun aMessageWithoutARealmHasNone() {
        assertEquals("", SignInRealm.of("192.168.1.1 is requesting your username and password."))
        assertEquals("", SignInRealm.of(null))
    }
}
