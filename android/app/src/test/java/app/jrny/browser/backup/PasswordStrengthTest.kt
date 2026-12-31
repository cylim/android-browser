package app.jrny.browser.backup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordStrengthTest {
    @Test
    fun aWordWithAFewDigitsOrDigitsAloneIsEasy() {
        for (easy in listOf("password", "Password1!", "superman99", "12345678", "2026-12-31", "abababab", "a1a1a1a1a1", "пароль123", "qwertyuiop", "비밀번호비밀번호")) {
            assertTrue(easy, PasswordStrength.isEasy(easy))
        }
    }

    @Test
    fun severalWordsOrMixedLettersAreNot() {
        for (fine in listOf("correct horse", "long enough", "okapi-leaf-river", "x7Kq2mV9pL", "我家的猫喜欢晒太阳", "extraordinarilylong")) {
            assertFalse(fine, PasswordStrength.isEasy(fine))
        }
    }
}
