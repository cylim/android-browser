package app.jrny.browser.engine

import app.jrny.browser.profile.ProfileId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the gate does for each Profile shown (SPEC, "Extensions"). */
class ExtensionLimitsTest {
    private val personal = ProfileId("1")
    private val work = ProfileId("2")
    private val school = ProfileId("3")
    private val limits = ExtensionLimits(mapOf("pm" to setOf(work), "gone" to emptySet()))

    @Test
    fun anExtensionWorksEverywhereUntilThePersonChooses() {
        assertTrue(limits.allows("ublock", personal))
        assertTrue(limits.allows("pm", work))
        assertFalse(limits.allows("pm", personal))
        // Its chosen Profiles were all deleted: it works in none.
        assertFalse(limits.allows("gone", work))
    }

    @Test
    fun anExtensionThatReadsCookiesCantBeLimited() {
        assertFalse(ExtensionLimits.canLimit(listOf("tabs", "cookies")))
        assertTrue(ExtensionLimits.canLimit(listOf("tabs", "storage", "webRequest")))
    }

    @Test
    fun aLimitedExtensionStopsBeforeAnotherProfilesPageAndStartsInItsOwn() {
        val running = listOf(GatedExtension("ublock", appOn = true), GatedExtension("pm", appOn = true))
        assertEquals(listOf("pm"), GatePlan.toTurnOff(running, limits, personal))
        assertEquals(emptyList<String>(), GatePlan.toTurnOff(running, limits, work))

        val stopped = listOf(GatedExtension("ublock", appOn = true), GatedExtension("pm", appOn = false))
        assertEquals(listOf("pm"), GatePlan.toTurnOn(stopped, limits, work))
        assertEquals(emptyList<String>(), GatePlan.toTurnOn(stopped, limits, personal))
    }

    @Test
    fun anExtensionWhoseLimitEndedStartsAgain() {
        val stopped = listOf(GatedExtension("pm", appOn = false))
        assertEquals(listOf("pm"), GatePlan.toTurnOn(stopped, ExtensionLimits.NONE, personal))
    }

    @Test
    fun onlyTheProfilesALimitedExtensionDoesntWorkInAreKeptOut() {
        val all = listOf(GatedExtension("ublock", appOn = true), GatedExtension("pm", appOn = false))
        assertTrue(GatePlan.keepsOut(all, limits, work, personal))
        assertTrue(GatePlan.keepsOut(all, limits, work, school))
        assertFalse(GatePlan.keepsOut(all, limits, work, work))
        // Shown Personal, where it doesn't work, the other Profiles' pages stay.
        assertFalse(GatePlan.keepsOut(all, limits, personal, work))
        // Limited to two, it keeps out only the third.
        val two = ExtensionLimits(mapOf("pm" to setOf(work, school)))
        assertFalse(GatePlan.keepsOut(all, two, work, school))
        assertTrue(GatePlan.keepsOut(all, two, work, personal))
        // Nothing limited: nothing is kept out, so a switch reloads nothing.
        assertFalse(GatePlan.keepsOut(all, ExtensionLimits.NONE, work, personal))
    }
}
