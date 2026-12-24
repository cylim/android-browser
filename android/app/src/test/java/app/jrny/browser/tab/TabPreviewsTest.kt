package app.jrny.browser.tab

import app.jrny.browser.profile.ProfileId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The Tab Overview's previews, kept in memory within a budget (SPEC, "Tab Overview"). */
class TabPreviewsTest {

    private val work = ProfileId("work")
    private val home = ProfileId("home")

    /** A preview of [bytes] bytes, named so the test can tell them apart. */
    private data class Image(val name: String, val bytes: Long)

    private val previews = TabPreviews<Image>(maxBytes = 100, sizeOf = Image::bytes)

    private fun tab(id: Long, url: String?, profile: ProfileId = work) =
        SavedTab(TabId(id), profile, url, "t", scrollY = 0, selected = false, isPrivate = id < 0)

    @Test
    fun aPreviewShowsOnlyWhileItsTabShowsTheAddressItWasTakenOf() {
        previews.keep(TabId(1), work, "https://a.example/", Image("a", 10))
        assertEquals(Image("a", 10), previews.of(tab(1, "https://a.example/")))
        assertNull(previews.of(tab(1, "https://b.example/")))
        assertNull(previews.of(tab(1, null)))
        assertNull(previews.of(tab(2, "https://a.example/")))
    }

    @Test
    fun pastTheBudgetTheLeastRecentlyKeptOrShownGoFirst() {
        previews.keep(TabId(1), work, "https://1.example/", Image("1", 40))
        previews.keep(TabId(2), work, "https://2.example/", Image("2", 40))
        // Shown, so 2 is now the least recently used.
        previews.of(tab(1, "https://1.example/"))
        previews.keep(TabId(3), work, "https://3.example/", Image("3", 40))
        assertNull(previews.of(tab(2, "https://2.example/")))
        assertEquals(Image("1", 40), previews.of(tab(1, "https://1.example/")))
        assertEquals(Image("3", 40), previews.of(tab(3, "https://3.example/")))
        // A new preview of a Tab replaces its old one, and frees its room.
        previews.keep(TabId(3), work, "https://3.example/next", Image("3b", 40))
        assertEquals(2, previews.size)
        // One larger than the whole budget isn't kept at all.
        previews.keep(TabId(4), work, "https://4.example/", Image("4", 101))
        assertNull(previews.of(tab(4, "https://4.example/")))
        assertEquals(2, previews.size)
    }

    @Test
    fun previewsGoWithTheirTabTheirProfileThePrivateTabsAndAMemoryWarning() {
        previews.keep(TabId(1), work, "https://1.example/", Image("1", 20))
        previews.keep(TabId(2), home, "https://2.example/", Image("2", 20))
        previews.keep(TabId(-3), home, "https://3.example/", Image("3", 20))
        previews.keep(TabId(4), home, "https://4.example/", Image("4", 20))

        previews.remove(TabId(1))
        assertNull(previews.of(tab(1, "https://1.example/")))
        previews.removePrivate()
        assertNull(previews.of(tab(-3, "https://3.example/", home)))
        assertEquals(2, previews.size)

        previews.trim(0.2)
        assertEquals(1, previews.size)
        previews.removeProfile(home)
        assertEquals(0, previews.size)
    }
}
