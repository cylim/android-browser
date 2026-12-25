package app.jrny.browser.site

import org.junit.Assert.assertEquals
import org.junit.Test

class AutoplayTest {

    /** What plays by itself under [choice] for a site with [site]: "sound+muted", "muted" or "none". */
    private fun plays(choice: Autoplay, site: Boolean? = null, cellular: Boolean = false): String {
        val sound = choice.allows(audible = true, site = site, cellular = cellular)
        val muted = choice.allows(audible = false, site = site, cellular = cellular)
        return when {
            sound && muted -> "sound+muted"
            muted -> "muted"
            sound -> "sound"
            else -> "none"
        }
    }

    @Test
    fun aSiteWithoutItsOwnChoiceFollowsTheSetting() {
        assertEquals("sound+muted", plays(Autoplay.AllowAll))
        assertEquals("muted", plays(Autoplay.BlockAudible))
        assertEquals("none", plays(Autoplay.BlockAll))
        assertEquals("sound+muted", plays(Autoplay.BlockOnCellular, cellular = false))
        assertEquals("none", plays(Autoplay.BlockOnCellular, cellular = true))
    }

    @Test
    fun aSiteAllowedPlaysEverythingWhateverTheSetting() {
        Autoplay.entries.forEach { choice ->
            assertEquals(choice.name, "sound+muted", plays(choice, site = true, cellular = true))
        }
    }

    @Test
    fun aSiteBlockedWaitsForATapForSoundAndItsMutedMediaFollowsTheSetting() {
        assertEquals("muted", plays(Autoplay.AllowAll, site = false))
        assertEquals("muted", plays(Autoplay.BlockAudible, site = false))
        assertEquals("none", plays(Autoplay.BlockAll, site = false))
        assertEquals("none", plays(Autoplay.BlockOnCellular, site = false, cellular = true))
    }

    @Test
    fun theDefaultIsFirefoxsBlockAudioOnly() {
        assertEquals(Autoplay.BlockAudible, app.jrny.browser.settings.Settings().autoplay)
    }
}
