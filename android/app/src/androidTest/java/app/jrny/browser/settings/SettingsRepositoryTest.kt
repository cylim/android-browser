package app.jrny.browser.settings

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The app's settings are kept on the device and come back as they were left. */
@RunWith(AndroidJUnit4::class)
class SettingsRepositoryTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = "test-settings-${System.nanoTime()}"
    private val preferences = context.getSharedPreferences(file, Context.MODE_PRIVATE)

    @After
    fun delete() {
        context.deleteSharedPreferences(file)
    }

    @Test
    fun theDefaultsAreGoogleWithSuggestionsAndSafeBrowsingOn() {
        assertEquals(
            Settings(SearchEngine.Google, suggestions = true, safeBrowsing = true, theme = ThemeChoice.System, compactTabs = false),
            SettingsRepository(preferences).settings.value,
        )
    }

    @Test
    fun changesAreKept() {
        val repository = SettingsRepository(preferences)
        repository.update { it.copy(searchEngine = SearchEngine.DuckDuckGo, suggestions = false) }
        repository.update { it.copy(safeBrowsing = false, theme = ThemeChoice.Dark, compactTabs = true) }
        repository.update { it.copy(textFollowsDevice = false, textZoom = 130, darkenPages = true, pullToRefresh = false, desktopEverywhere = true, tabGrid = true, addressBarTop = true, autoplay = app.jrny.browser.site.Autoplay.AllowAll) }
        repository.update { it.copy(checkForUpdates = true, listenRate = 150, homepage = "https://example.com/start") }
        val changed = Settings(
            SearchEngine.DuckDuckGo,
            suggestions = false,
            safeBrowsing = false,
            theme = ThemeChoice.Dark,
            compactTabs = true,
            textFollowsDevice = false,
            textZoom = 130,
            darkenPages = true,
            pullToRefresh = false,
            desktopEverywhere = true,
            tabGrid = true,
            addressBarTop = true,
            checkForUpdates = true,
            autoplay = app.jrny.browser.site.Autoplay.AllowAll,
            listenRate = 150,
            homepage = "https://example.com/start",
        )
        assertEquals(changed, repository.settings.value)
        // As after the app restarts: read again from the same file.
        assertEquals(changed, SettingsRepository(preferences).settings.value)
    }

    @Test
    fun readerViewsStyleAndTheLanguagesAlwaysTranslatedAreKept() {
        val repository = SettingsRepository(preferences)
        val reader = ReaderStyle(ReaderFont.Sans, 140, ReaderBackground.Sepia)
        repository.update { it.copy(reader = reader, alwaysTranslate = setOf("es", "zh-Hant")) }
        val again = SettingsRepository(preferences).settings.value
        assertEquals(reader, again.reader)
        assertEquals(setOf("es", "zh-Hant"), again.alwaysTranslate)
        // What this version wouldn't take falls back.
        preferences.edit().putInt("reader_size", 9_000).putString("reader_font", "Comic").putStringSet("always_translate", setOf("es", "<script>")).commit()
        val odd = SettingsRepository(preferences).settings.value
        assertEquals(ReaderStyle(ReaderFont.Serif, ReaderStyle.MAX_SIZE, ReaderBackground.Sepia), odd.reader)
        assertEquals(setOf("es"), odd.alwaysTranslate)
    }

    @Test
    fun aNewInstallHidesCookieNoticesAndHasNothingToAsk() {
        val repository = SettingsRepository(preferences)
        assertEquals(true, repository.settings.value.hideCookieNotices)
        assertEquals(true, repository.cookieOfferAnswered)
        assertEquals(Settings(), repository.settings.value)
    }

    @Test
    fun anInstallFromBeforeIsAskedAndNotChanged() {
        val repository = SettingsRepository(preferences, existingInstall = true)
        assertEquals(false, repository.settings.value.hideCookieNotices)
        assertEquals(false, repository.cookieOfferAnswered)
        repository.cookieOfferAnswered = true
        // As after the app restarts, now as an update. It is no setting, so a backup's settings never bring it back.
        assertEquals(true, SettingsRepository(preferences, existingInstall = true).cookieOfferAnswered)
        assertEquals(Settings(hideCookieNotices = false), SettingsRepository(preferences, existingInstall = true).settings.value)
    }

    @Test
    fun settingsKeptFromBeforeMeanAnInstallFromBefore() {
        preferences.edit().putString("theme", "Dark").commit()
        assertEquals(false, SettingsRepository(preferences).settings.value.hideCookieNotices)
    }

    @Test
    fun settingHideCookieNoticesAnswersTheOffer() {
        val repository = SettingsRepository(preferences, existingInstall = true)
        repository.update { it.copy(hideCookieNotices = true) }
        assertEquals(true, repository.cookieOfferAnswered)
        assertEquals(true, SettingsRepository(preferences).settings.value.hideCookieNotices)
    }

    @Test
    fun theLanguagesForWebsitesKeepTheirOrderAndDropWhatIsNoLanguage() {
        val repository = SettingsRepository(preferences)
        assertEquals(emptyList<String>(), repository.settings.value.websiteLanguages)
        repository.update { it.copy(websiteLanguages = listOf("es", "en", "zh-Hant")) }
        assertEquals(listOf("es", "en", "zh-Hant"), SettingsRepository(preferences).settings.value.websiteLanguages)
        // A comma or a header's own syntax can't get in, and a language counts once.
        preferences.edit().putString("website_languages", "fr,q=0.9,de;x,FR,it").commit()
        assertEquals(listOf("fr", "it"), SettingsRepository(preferences).settings.value.websiteLanguages)
    }

    @Test
    fun aTextSizeChosenBeforeTextFollowedAndroidStays() {
        preferences.edit().putInt("text_zoom", 130).commit()
        assertEquals(false, SettingsRepository(preferences).settings.value.textFollowsDevice)
        preferences.edit().putInt("text_zoom", 100).commit()
        assertEquals(true, SettingsRepository(preferences).settings.value.textFollowsDevice)
    }

    @Test
    fun aStoredValueThisVersionDoesNotKnowFallsBackToTheDefault() {
        preferences.edit().putString("search_engine", "AltaVista").putString("theme", "Sepia").commit()
        val settings = SettingsRepository(preferences).settings.value
        assertEquals(SearchEngine.Google, settings.searchEngine)
        assertEquals(ThemeChoice.System, settings.theme)
    }

    @Test
    fun theirOwnSearchEngineIsKeptAndAStoredOneThatIsntTakenFallsBack() {
        val kagi = CustomSearch.parse("https://kagi.com/search?q=%s")!!
        SettingsRepository(preferences).update { it.copy(searchEngine = kagi) }
        assertEquals(kagi, SettingsRepository(preferences).settings.value.searchEngine)
        assertEquals(listOf(kagi), SettingsRepository(preferences).settings.value.customSearches)
        preferences.edit().putString("search_engine", "http://kagi.com/search?q=%s").commit()
        assertEquals(SearchEngine.Google, SettingsRepository(preferences).settings.value.searchEngine)
    }

    @Test
    fun severalEnginesOfTheirOwnAreKeptWithTheirKeywordsAndAnOldOneComesAlong() {
        // A version with one engine of their own kept only its address, as the chosen engine.
        preferences.edit().putString("search_engine", "https://kagi.com/search?q=%s").commit()
        val kagi = CustomSearch.parse("https://kagi.com/search?q=%s")!!
        assertEquals(listOf(kagi), SettingsRepository(preferences).settings.value.customSearches)
        val searx = CustomSearch.of("https://searx.example.org/search?q=%s", "sx", "https://searx.example.org/ac?q=%s")!!
        SettingsRepository(preferences).update { it.copy(customSearches = it.customSearches + searx, searchEngine = searx) }
        val read = SettingsRepository(preferences).settings.value
        assertEquals(listOf(kagi, searx), read.customSearches)
        assertEquals(searx, read.searchEngine)
        assertEquals("https://searx.example.org/ac?q=%s", read.searchEngine.suggestTemplate)
        // Stored text this version can't read leaves the chosen engine, and only it.
        preferences.edit().putString("custom_searches", "not json").commit()
        assertEquals(listOf(CustomSearch.parse("https://searx.example.org/search?q=%s")), SettingsRepository(preferences).settings.value.customSearches)
    }

    @Test
    fun everySearchEngineHasAWebAddressForSearchesAndSuggestions() {
        SearchEngine.entries.forEach { engine ->
            listOf(engine.searchTemplate, engine.suggestTemplate).forEach { template ->
                assertEquals(engine.name, true, template.startsWith("https://") && template.contains("%s"))
            }
        }
    }
}
