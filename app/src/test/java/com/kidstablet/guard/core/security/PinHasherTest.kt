package com.kidstablet.guard.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PinHasherTest {

    @Test
    fun pinFormatValidationRequires4To6Digits() {
        assertFalse(PinHasher.isValidPinFormat("123"))
        assertTrue(PinHasher.isValidPinFormat("1234"))
        assertTrue(PinHasher.isValidPinFormat("123456"))
        assertFalse(PinHasher.isValidPinFormat("1234567"))
        assertFalse(PinHasher.isValidPinFormat("12a4"))
    }

    @Test
    fun pbkdf2HashUsesRandomSaltAndVerifiesCorrectly() {
        val h1 = PinHasher.hashSecret("2580")
        val h2 = PinHasher.hashSecret("2580")

        assertNotEquals(h1.saltBase64, h2.saltBase64)
        assertNotEquals(h1.hashBase64, h2.hashBase64)

        assertTrue(PinHasher.verifySecret("2580", h1.saltBase64, h1.hashBase64))
        assertFalse(PinHasher.verifySecret("2581", h1.saltBase64, h1.hashBase64))
    }

    @Test
    fun recoveryCodeFormatAndNormalizationWork() {
        val code = PinHasher.generateRecoveryCode()
        assertEquals(9, code.length)
        assertEquals('-', code[4])
        val normalized = PinHasher.normalizeRecoveryCode(" ${code.lowercase()} ")
        assertEquals(8, normalized.length)
        assertFalse(normalized.contains('-'))
    }
}
