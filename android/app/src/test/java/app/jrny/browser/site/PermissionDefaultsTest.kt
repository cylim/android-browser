package app.jrny.browser.site

import app.jrny.browser.settings.permissionsOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Settings → Site permissions against a site's own answers (SPEC, "Site permissions and Site settings"). */
class PermissionDefaultsTest {
    private val blocked = setOf(SiteSetting.Location, SiteSetting.Camera)
    private val never: (SiteSetting) -> Boolean = { false }

    @Test
    fun aBlockedPermissionIsRefusedToASiteWithoutAnAnswer() {
        assertTrue(refusedByDefault(setOf(SiteSetting.Location), blocked, emptyMap(), never))
        // Camera and microphone come as one ask: a blocked camera refuses it.
        assertTrue(refusedByDefault(setOf(SiteSetting.Camera, SiteSetting.Microphone), blocked, emptyMap(), never))
        assertFalse(refusedByDefault(setOf(SiteSetting.Microphone), blocked, emptyMap(), never))
        assertFalse(refusedByDefault(setOf(SiteSetting.Notifications), emptySet(), emptyMap(), never))
    }

    @Test
    fun theSitesOwnAnswerComesFirst() {
        assertFalse(refusedByDefault(setOf(SiteSetting.Location), blocked, mapOf(SiteSetting.Location to true), never))
        assertFalse(refusedByDefault(setOf(SiteSetting.Location), blocked, emptyMap()) { it == SiteSetting.Location })
        // A site the Profile blocked is refused anyway, by its own answer.
        assertFalse(refusedByDefault(setOf(SiteSetting.Location), blocked, mapOf(SiteSetting.Location to false), never))
    }

    @Test
    fun onlyPermissionsAreKept() {
        assertEquals(setOf(SiteSetting.Notifications, SiteSetting.Camera), permissionsOf(listOf("notifications", "camera", "javascript", "unknown")))
    }
}
