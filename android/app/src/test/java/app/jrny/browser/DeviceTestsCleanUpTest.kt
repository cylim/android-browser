package app.jrny.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Every device test class that opens the browser window puts the Tabs back as it found them
 * (`LeavesTabsAsFound`), so a Tab it opened can't change what the next class finds.
 */
class DeviceTestsCleanUpTest {
    private val tests = File("src/androidTest/java")

    /** Leaves its Profiles and Private Tab for its second run, in a new process, to check what outlived the app. */
    private val leavesStateOnPurpose = setOf("RestartSignInTest.kt")

    @Test
    fun everyClassThatOpensTheWindowLeavesTheTabsAsItFoundThem() {
        val windows = tests.walk().filter { it.extension == "kt" && it.readText().contains("createAndroidComposeRule<MainActivity>()") }.toList()
        assertTrue("no device test opens the window: is $tests the right folder?", windows.size > 10)
        val forgot = windows.filter { it.name !in leavesStateOnPurpose && !it.readText().contains("LeavesTabsAsFound { compose.activityRule.scenario }") }.map { it.name }
        assertEquals("classes that open the window without LeavesTabsAsFound", emptyList<String>(), forgot)
    }
}
