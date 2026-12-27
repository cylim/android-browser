package app.jrny.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/**
 * The built-in extension comes in two copies: the release one (`src/main/assets/okapi`) and the
 * debug one (`src/debug/assets/okapi`), which also lets tests run scripts in a page, read and
 * remove cookies, list the Tabs, and ask which process shows a page. Only that may differ
 * between them.
 */
class BridgeManifestTest {
    // Gradle runs unit tests from the module's folder.
    private val release = File("src/main/assets/okapi/manifest.json").readText()
    private val debug = File("src/debug/assets/okapi/manifest.json").readText()

    @Test
    fun releaseCantRunCodeItIsSent() {
        assertFalse(release.contains("unsafe-eval"))
        assertFalse(release.contains("test.js"))
        assertFalse(release.contains("test-background.js"))
        assertFalse(release.contains("\"cookies\""))
        assertFalse(release.contains("\"tabs\""))
        assertFalse(release.contains("okapiTest"))
        assertFalse(File("src/main/assets/okapi/page.js").readText().contains("eval("))
    }

    @Test
    fun debugDiffersOnlyByTheTestScripts() {
        val expected = release
            .replace("\"script-src 'self'; object-src 'self'\"", "\"script-src 'self' 'unsafe-eval'; object-src 'self'\"")
            .replace("\"reader.js\"]", "\"reader.js\", \"test.js\"]")
            .replace("\"scripts\": [\"background.js\"]", "\"scripts\": [\"background.js\", \"test-background.js\"]")
            .replace("\"geckoViewAddons\", \"<all_urls>\"]", "\"geckoViewAddons\", \"<all_urls>\", \"cookies\", \"tabs\"]")
            .replace(
                "        \"paths\": [[\"okapiEngine\"]]\n      }\n    }\n",
                "        \"paths\": [[\"okapiEngine\"]]\n      }\n    },\n    \"okapiTest\": {\n      \"schema\": \"test-engine/schema.json\",\n" +
                    "      \"parent\": {\n        \"scopes\": [\"addon_parent\"],\n        \"script\": \"test-engine/api.js\",\n" +
                    "        \"paths\": [[\"okapiTest\"]]\n      }\n    }\n",
            )
        assertEquals(expected, debug)
    }

    /**
     * Reader view runs Mozilla's Readability 0.6.0 unchanged, as npm's `@mozilla/readability`
     * release has it (Apache 2.0, its license in `readability/LICENSE.md` and in the app's list of
     * open-source licenses). To update, copy both files from the new release and change these.
     */
    @Test
    fun readabilityIsThePinnedRelease() {
        fun sha256(name: String) = java.security.MessageDigest.getInstance("SHA-256")
            .digest(File("src/main/assets/okapi/readability/$name").readBytes()).joinToString("") { "%02x".format(it) }
        assertEquals("34dcab3d0832d0019f02990eed6b6124e029e8c32b9f0c6f2550544ff8dff174", sha256("Readability.js"))
        assertEquals("a98d28805804c1986ceed470678a3f409f150ee7f1d227f8c8239c005d21de65", sha256("Readability-readerable.js"))
        assertFalse(File("src/main/assets/okapi/reader.js").readText().contains("eval("))
    }
}
