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
        val windows = tests.walk().filter { it.extension == "kt" && it.readText().contains("patientActivityRule<MainActivity>()") }.toList()
        assertTrue("no device test opens the window: is $tests the right folder?", windows.size > 10)
        val forgot = windows.filter { it.name !in leavesStateOnPurpose && !it.readText().contains("LeavesTabsAsFound { compose.activityRule.scenario }") }.map { it.name }
        assertEquals("classes that open the window without LeavesTabsAsFound", emptyList<String>(), forgot)
    }

    /** Compose's own rules look for a node once, which on a slow machine can be before the window is laid out. */
    @Test
    fun everyComposeTestWaitsForItsNodesToShow() {
        val own = Regex("create(Android|Empty|)ComposeRule\\b")
        val impatient = tests.walk().filter { it.extension == "kt" && it.name != "PatientComposeRule.kt" && own.containsMatchIn(it.readText()) }.map { it.name }.toList()
        assertEquals("tests that use Compose's own rule instead of PatientComposeRule.kt's", emptyList<String>(), impatient)
    }

    /** Espresso picks its window once, which on a slow machine can be before a dialog has the focus. */
    @Test
    fun everyBackAndKeyboardWaitsForTheWindowOnTop() {
        val own = Regex("Espresso\\.(pressBack|closeSoftKeyboard)\\(")
        val impatient = tests.walk().filter { it.extension == "kt" && it.name != "FocusedWindow.kt" && own.containsMatchIn(it.readText()) }.map { it.name }.toList()
        assertEquals("tests that call Espresso instead of FocusedWindow.kt's pressBack and closeKeyboard", emptyList<String>(), impatient)
    }
}
