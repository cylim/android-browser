package app.jrny.browser.handoff

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * AppLink resolves a link before it offers Open only for the schemes Android shows Okapi the
 * apps of. That list is the manifest's `<queries>`: a scheme in one and not the other would offer
 * Open for no app, or say no app opens a link that one does.
 */
class ListedSchemesTest {
    @Test
    fun theListedSchemesAreTheManifestsQueries() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val queries = manifest.substring(manifest.indexOf("<queries>"), manifest.indexOf("</queries>"))
        val schemes = Regex("android:scheme=\"([^\"]+)\"").findAll(queries).map { it.groupValues[1] }.toSet() - setOf("http", "https")
        assertEquals(schemes, AppLink.LISTED_SCHEMES)
    }
}
