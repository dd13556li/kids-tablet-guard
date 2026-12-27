package com.kidstablet.guard.core.security

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Pure Kotlin PIN hashing & recovery code utilities (PBKDF2WithHmacSHA256 + random salt).
 */
object PinHasher {
    private const val ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val ITERATIONS = 120_000
    private const val KEY_LENGTH_BITS = 256
    private const val SALT_BYTES = 16
    private val RECOVERY_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray()

    data class HashedSecret(
        val saltBase64: String,
        val hashBase64: String
    )

    fun isValidPinFormat(pin: String): Boolean {
        return pin.length in 4..6 && pin.all { it.isDigit() }
    }

    fun hashSecret(secret: String, random: SecureRandom = SecureRandom()): HashedSecret {
        val salt = ByteArray(SALT_BYTES)
        random.nextBytes(salt)
        val hash = pbkdf2(secret, salt)
        return HashedSecret(
            saltBase64 = Base64.getEncoder().encodeToString(salt),
            hashBase64 = Base64.getEncoder().encodeToString(hash)
        )
    }

    fun verifySecret(secret: String, saltBase64: String, expectedHashBase64: String): Boolean {
        if (saltBase64.isBlank() || expectedHashBase64.isBlank()) return false
        return try {
            val salt = Base64.getDecoder().decode(saltBase64)
            val expected = Base64.getDecoder().decode(expectedHashBase64)
            val actual = pbkdf2(secret, salt)
            MessageDigest.isEqual(actual, expected)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Generates a readable 8-char recovery code like "K7M4-9PX2" without ambiguous chars (0/O/1/I).
     */
    fun generateRecoveryCode(random: SecureRandom = SecureRandom()): String {
        val raw = CharArray(8) {
            RECOVERY_ALPHABET[random.nextInt(RECOVERY_ALPHABET.size)]
        }
        return "${String(raw, 0, 4)}-${String(raw, 4, 4)}"
    }

    fun normalizeRecoveryCode(input: String): String {
        return input.uppercase().filter { it.isLetterOrDigit() }
    }

    private fun pbkdf2(secret: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(secret.toCharArray(), salt, ITERATIONS, KEY_LENGTH_BITS)
        return try {
            SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
