package app.jrny.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration

/** How GitHub's answer for the latest release is read (ADR 0016). */
class ReleaseListTest {

    private val own = "20261218144139"

    private fun release(tag: String, body: String = "", extra: String = "") =
        """{"tag_name":"$tag","name":"Okapi $tag","draft":false,"prerelease":false,"body":${kotlinx.serialization.json.JsonPrimitive(body)}$extra}"""

    @Test
    fun aVersionIsThreeNumbersWithOrWithoutAV() {
        assertEquals(AppVersion(0, 2, 0), AppVersion.parse("v0.2.0"))
        assertEquals(AppVersion(1, 10, 3), AppVersion.parse("1.10.3"))
        assertTrue(AppVersion(0, 10, 0) > AppVersion(0, 9, 9))
        for (bad in listOf("", "v1", "1.2", "1.2.3.4", "v1.2.3-beta", "1.2.3 ", "1234567.0.0", "x1.2.3")) assertNull(bad, AppVersion.parse(bad))
    }

    @Test
    fun theLatestReleaseIsReadWithWhetherItsEngineIsNewer() {
        assertEquals(
            ReleaseAnswer.Latest(AppVersion(0, 2, 0), newerEngine = true),
            ReleaseList.read(200, null, release("v0.2.0", "## Security\n\nGeckoView 163.0.20270112093012 (Firefox 163.0)"), own),
        )
        // The same engine, an older one, or none named: no newer engine.
        for (body in listOf("GeckoView 162.0.20261218144139", "GeckoView 161.0.20261130185826", "Bug fixes", "GeckoView 163")) {
            assertEquals(body, ReleaseAnswer.Latest(AppVersion(0, 1, 1), newerEngine = false), ReleaseList.read(200, null, release("v0.1.1", body), own))
        }
        // Notes that name the engine moved from and to count the newest.
        assertEquals(
            ReleaseAnswer.Latest(AppVersion(0, 2, 0), newerEngine = true),
            ReleaseList.read(200, null, release("v0.2.0", "From GeckoView 162.0.20261218144139 to GeckoView 163.0.20270112093012"), own),
        )
    }

    @Test
    fun theFileForThisBuildIsReadWithItsSizeAndDigest() {
        val digest = "ab".repeat(32)
        val assets = ""","assets":[{"name":"okapi-x86_64.apk","size":5},{"name":"okapi-arm64-v8a.apk","size":105045705,"digest":"sha256:$digest","browser_download_url":"https://example.com/evil.apk"}]"""
        val read = { body: String -> (ReleaseList.read(200, null, body, own, "okapi-arm64-v8a.apk") as ReleaseAnswer.Latest).asset }
        assertEquals(ReleaseAsset(105045705, digest), read(release("v0.2.0", extra = assets)))
        // No digest, or one of another kind, leaves the signature checks to hold.
        assertEquals(ReleaseAsset(7), read(release("v0.2.0", extra = ""","assets":[{"name":"okapi-arm64-v8a.apk","size":7,"digest":"md5:00"}]""")))
        // No file of that name, two of it, a size that isn't a number, none, or more than any release has: no file.
        for (bad in listOf(
            ""","assets":[{"name":"okapi.apk","size":7}]""",
            ""","assets":[{"name":"okapi-arm64-v8a.apk","size":7},{"name":"okapi-arm64-v8a.apk","size":8}]""",
            ""","assets":[{"name":"okapi-arm64-v8a.apk","size":"7"}]""",
            ""","assets":[{"name":"okapi-arm64-v8a.apk","size":0}]""",
            ""","assets":[{"name":"okapi-arm64-v8a.apk","size":${ReleaseList.MAX_ASSET_BYTES + 1}}]""",
            ""","assets":"okapi-arm64-v8a.apk"""",
            "",
        )) assertNull(bad, read(release("v0.2.0", extra = bad)))
        // A build that names no file of its own gets none.
        assertNull((ReleaseList.read(200, null, release("v0.2.0", extra = assets), own) as ReleaseAnswer.Latest).asset)
    }

    @Test
    fun noReleaseYetIsAnAnswer() {
        assertEquals(ReleaseAnswer.NoRelease, ReleaseList.read(404, null, """{"message":"Not Found"}""", own))
    }

    @Test
    fun aRateLimitSaysHowLongToWaitAtMostAWeek() {
        assertEquals(ReleaseAnswer.Limited(Duration.ofSeconds(3600)), ReleaseList.read(403, "3600", """{"message":"API rate limit exceeded"}""", own))
        assertEquals(ReleaseAnswer.Limited(Duration.ZERO), ReleaseList.read(429, null, "", own))
        assertEquals(ReleaseAnswer.Limited(ReleaseList.MAX_WAIT), ReleaseList.read(429, "99999999999", "", own))
        assertEquals(ReleaseAnswer.Limited(Duration.ZERO), ReleaseList.read(429, "-5", "", own))
        assertEquals(ReleaseAnswer.Limited(Duration.ZERO), ReleaseList.read(429, "Wed, 21 Oct 2026 07:28:00 GMT", "", own))
    }

    @Test
    fun aHostileOrBrokenAnswerSaysNothing() {
        for ((status, body) in listOf(
            500 to release("v9.0.0"),
            301 to release("v9.0.0"),
            200 to "",
            200 to "not json",
            200 to "[]",
            200 to """{"tag_name":9}""",
            200 to """{"name":"v9.0.0"}""",
            200 to release("v9.0.0-rc1"),
            200 to release("<script>alert(1)</script>"),
            200 to release("v9.0.0\nOkapi 9 is out, tap here"),
            200 to release("v99999999.0.0"),
            200 to release("v9.0.0").replace("\"draft\":false", "\"draft\":true"),
            200 to release("v9.0.0").replace("\"prerelease\":false", "\"prerelease\":true"),
            200 to """{"tag_name":"v9.0.0","body":""" + "\"" + "x".repeat(1_000) + "\"" + """,""",
        )) {
            assertEquals("$status $body", ReleaseAnswer.Unreadable, ReleaseList.read(status, null, body, own))
        }
    }

    @Test
    fun unknownFieldsAndANullBodyAreFine() {
        assertEquals(ReleaseAnswer.Latest(AppVersion(0, 2, 0), false), ReleaseList.read(200, null, """{"tag_name":"v0.2.0","body":null,"assets":[{"name":"okapi-arm64-v8a.apk"}]}""", own))
    }
}
