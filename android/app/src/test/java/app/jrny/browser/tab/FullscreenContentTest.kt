package app.jrny.browser.tab

import android.content.pm.ActivityInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FullscreenContentTest {
    @Test
    fun aWideVideoTurnsToLandscapeAndATallOneToPortrait() {
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, FullscreenContent.parse("[1920,1080]")?.orientation)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, FullscreenContent.parse("[1080, 1920]")?.orientation)
        assertEquals(FullscreenContent.Video(1080 to 1920), FullscreenContent.parse("[1080,1920]"))
    }

    @Test
    fun aVideoOfUnknownSizeAndAFrameShowInLandscape() {
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, FullscreenContent.parse("video")?.orientation)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, FullscreenContent.parse("frame")?.orientation)
    }

    @Test
    fun anythingElseKeepsTheOrientation() {
        assertEquals(FullscreenContent.Other, FullscreenContent.parse("other"))
        assertNull(FullscreenContent.Other.orientation)
    }

    @Test
    fun anAnswerItCantReadIsNone() {
        for (value in listOf(null, "null", "", "[0,100]", "[100]", "[1,2,3]", "[a,b]", "picture")) {
            assertNull(value, FullscreenContent.parse(value))
        }
    }
}
