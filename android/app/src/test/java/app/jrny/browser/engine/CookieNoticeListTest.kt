package app.jrny.browser.engine

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.URLDecoder
import java.util.zip.ZipFile

/**
 * "Hide cookie notices" opens uBlock Origin's page for one list's address. uBlock Origin turns it
 * into its own stock list only when one of the list's addresses ends with it, so this checks the
 * address against the copy of uBlock Origin the build puts in the APK.
 */
class CookieNoticeListTest {
    private val address = Extensions.cookieNoticesAddress("moz-extension://id/")

    @Test
    fun theAddressOpensUblockOriginsSubscribePage() {
        assertTrue(address, address.startsWith("moz-extension://id/asset-viewer.html?url="))
        assertTrue(address, address.endsWith("&subscribe=1"))
    }

    @Test
    fun itIsAStockCookieNoticeListOfTheBundledUblockOrigin() {
        // Gradle runs unit tests from the module's folder; fetchUblock puts the release file here.
        val xpi = File("build/generated/ublock/extensions/uBlock0@raymondhill.net.xpi")
        val assets = ZipFile(xpi).use { zip -> zip.getInputStream(zip.getEntry("assets/assets.json")).reader().readText() }
        val list = URLDecoder.decode(address.substringAfter("url=").substringBefore('&'), "UTF-8")
        val stock = Json.parseToJsonElement(assets).jsonObject.filterValues { asset ->
            val urls = asset.jsonObject["contentURL"]
            val all = (urls as? JsonArray)?.map { it.jsonPrimitive.content } ?: listOfNotNull(urls?.jsonPrimitive?.content)
            all.any { it.endsWith(list.removePrefix("https:")) }
        }
        assertEquals(setOf("fanboy-cookiemonster"), stock.keys)
    }
}
