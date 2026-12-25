package app.jrny.browser.ui

import android.hardware.biometrics.BiometricPrompt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which of Android's checks asks for the unlock (SPEC, "Locks"). */
class UnlockRouteTest {

    @Test
    fun android10WithoutASensorAsksTheScreenLock() {
        assertEquals(UnlockRoute.ScreenLock, unlockRoute(sdk = 29, hasBiometricSensor = false))
    }

    @Test
    fun android10WithASensorAndLaterAndroidShowThePrompt() {
        assertEquals(UnlockRoute.Prompt, unlockRoute(sdk = 29, hasBiometricSensor = true))
        assertEquals(UnlockRoute.Prompt, unlockRoute(sdk = 30, hasBiometricSensor = false))
        assertEquals(UnlockRoute.Prompt, unlockRoute(sdk = 37, hasBiometricSensor = true))
    }

    @Test
    fun aSensorErrorOnAndroid10FallsBackToTheScreenLock() {
        listOf(BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE, BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT, BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS).forEach {
            assertEquals(UnlockRoute.ScreenLock, unlockRouteAfter(29, it))
            assertNull("Android 11 and later fall back in the prompt itself", unlockRouteAfter(30, it))
        }
    }

    @Test
    fun backingOutOrALockoutLeavesTheLockClosed() {
        listOf(BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED, BiometricPrompt.BIOMETRIC_ERROR_CANCELED, BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT).forEach {
            assertNull(unlockRouteAfter(29, it))
        }
    }
}
