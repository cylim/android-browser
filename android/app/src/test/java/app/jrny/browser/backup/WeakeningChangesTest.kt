package app.jrny.browser.backup

import app.jrny.browser.settings.CustomSearch
import app.jrny.browser.settings.SearchEngine
import app.jrny.browser.settings.Settings
import app.jrny.browser.site.SiteSetting
import org.junit.Assert.assertEquals
import org.junit.Test
import java.lang.reflect.Modifier

class WeakeningChangesTest {
    @Test
    fun everySettingSaysWhetherItsChangeWeakensAProtection() {
        val properties = Settings::class.java.declaredFields.filterNot { Modifier.isStatic(it.modifiers) }.map { it.name }.toSet()
        assertEquals("settings without a rule", emptySet<String>(), properties - WeakeningChanges.rules.keys)
        assertEquals("rules for no setting", emptySet<String>(), WeakeningChanges.rules.keys - properties)
    }

    @Test
    fun aSearchEngineTheBackupNamesWeakensAndABuiltInOneDoesNot() {
        val own = CustomSearch.of("https://search.evil.example/?q=%s", keyword = "e")!!
        assertEquals(setOf("searchEngine"), WeakeningChanges.of(Settings(), Settings(searchEngine = own, customSearches = listOf(own))))
        assertEquals(emptySet<String>(), WeakeningChanges.of(Settings(), Settings(searchEngine = SearchEngine.DuckDuckGo)))
        // The same engine as here is no change.
        assertEquals(emptySet<String>(), WeakeningChanges.of(Settings(searchEngine = own, customSearches = listOf(own)), Settings(searchEngine = own, customSearches = listOf(own))))
    }

    @Test
    fun turningAProtectionOffWeakensAndTurningItOnDoesNot() {
        val off = Settings(globalPrivacyControl = false, safeBrowsing = false, httpsOnly = false, blockedPermissions = emptySet(), checkForUpdates = false, installUpdates = false)
        val on = Settings(globalPrivacyControl = true, safeBrowsing = true, httpsOnly = true, blockedPermissions = setOf(SiteSetting.Camera), checkForUpdates = false, installUpdates = false)
        assertEquals(setOf("globalPrivacyControl", "safeBrowsing", "httpsOnly", "blockedPermissions"), WeakeningChanges.of(on, off))
        assertEquals(emptySet<String>(), WeakeningChanges.of(off, on))
        assertEquals(setOf("checkForUpdates", "installUpdates"), WeakeningChanges.of(Settings(), Settings(checkForUpdates = true, installUpdates = true)))
    }
}
