package com.kidstablet.guard.core.security

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlin.math.ceil

sealed class PinVerifyResult {
    data object Success : PinVerifyResult()
    data class Failed(val remainingAttempts: Int) : PinVerifyResult()
    data class LockedOut(val remainingSeconds: Int) : PinVerifyResult()
}

class ParentAuthManager(private val context: Context) {
    companion object {
        private const val PREF_NAME = "guard_parent_auth_secure"
        private const val KEY_PIN_SALT = "pin_salt"
        private const val KEY_PIN_HASH = "pin_hash"
        private const val KEY_RECOVERY_SALT = "recovery_salt"
        private const val KEY_RECOVERY_HASH = "recovery_hash"
        private const val KEY_BIOMETRIC_ENABLED = "biometric_enabled"
        private const val KEY_ONBOARDING_DONE = "onboarding_done"

        private const val MAX_ATTEMPTS = 5
        private const val COOLDOWN_MS = 30_000L
    }

    private val prefs: SharedPreferences by lazy {
        try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                PREF_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (_: Exception) {
            // Fallback to private SharedPreferences if Android Keystore fails after OS restore
            context.getSharedPreferences("${PREF_NAME}_fallback", Context.MODE_PRIVATE)
        }
    }

    private var failedAttempts = 0
    private var lockoutUntilElapsedMs = 0L

    fun isPinConfigured(): Boolean {
        return !prefs.getString(KEY_PIN_HASH, null).isNullOrBlank()
    }

    fun isOnboardingDone(): Boolean = prefs.getBoolean(KEY_ONBOARDING_DONE, false)

    fun setOnboardingDone(done: Boolean) {
        prefs.edit().putBoolean(KEY_ONBOARDING_DONE, done).commit()
    }

    fun isBiometricEnabled(): Boolean = prefs.getBoolean(KEY_BIOMETRIC_ENABLED, true)

    fun setBiometricEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BIOMETRIC_ENABLED, enabled).commit()
    }

    fun canUseBiometric(): Boolean {
        val manager = BiometricManager.from(context)
        val result = manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK)
        return result == BiometricManager.BIOMETRIC_SUCCESS
    }

    /**
     * Configures a new PIN and generates a one-time displayable recovery code.
     */
    fun setupInitialPin(pin: String): String {
        require(PinHasher.isValidPinFormat(pin)) { "PIN 必須為 4 到 6 位數字" }
        val pinHashed = PinHasher.hashSecret(pin)
        val recoveryCode = PinHasher.generateRecoveryCode()
        val recoveryHashed = PinHasher.hashSecret(PinHasher.normalizeRecoveryCode(recoveryCode))

        prefs.edit()
            .putString(KEY_PIN_SALT, pinHashed.saltBase64)
            .putString(KEY_PIN_HASH, pinHashed.hashBase64)
            .putString(KEY_RECOVERY_SALT, recoveryHashed.saltBase64)
            .putString(KEY_RECOVERY_HASH, recoveryHashed.hashBase64)
            .commit()

        failedAttempts = 0
        lockoutUntilElapsedMs = 0L
        return recoveryCode
    }

    fun changePin(newPin: String) {
        require(PinHasher.isValidPinFormat(newPin)) { "PIN 必須為 4 到 6 位數字" }
        val pinHashed = PinHasher.hashSecret(newPin)
        prefs.edit()
            .putString(KEY_PIN_SALT, pinHashed.saltBase64)
            .putString(KEY_PIN_HASH, pinHashed.hashBase64)
            .commit()
        failedAttempts = 0
        lockoutUntilElapsedMs = 0L
    }

    fun getLockoutRemainingSeconds(): Int {
        val remainMs = lockoutUntilElapsedMs - SystemClock.elapsedRealtime()
        return if (remainMs > 0L) ceil(remainMs / 1000.0).toInt() else 0
    }

    fun verifyPin(pin: String): PinVerifyResult {
        val lockoutSec = getLockoutRemainingSeconds()
        if (lockoutSec > 0) {
            return PinVerifyResult.LockedOut(lockoutSec)
        }

        val salt = prefs.getString(KEY_PIN_SALT, "").orEmpty()
        val hash = prefs.getString(KEY_PIN_HASH, "").orEmpty()
        return if (PinHasher.verifySecret(pin, salt, hash)) {
            failedAttempts = 0
            lockoutUntilElapsedMs = 0L
            PinVerifyResult.Success
        } else {
            failedAttempts++
            if (failedAttempts >= MAX_ATTEMPTS) {
                failedAttempts = 0
                lockoutUntilElapsedMs = SystemClock.elapsedRealtime() + COOLDOWN_MS
                PinVerifyResult.LockedOut((COOLDOWN_MS / 1000L).toInt())
            } else {
                PinVerifyResult.Failed(MAX_ATTEMPTS - failedAttempts)
            }
        }
    }

    fun verifyRecoveryCodeAndResetPin(recoveryCodeInput: String, newPin: String): Boolean {
        if (!PinHasher.isValidPinFormat(newPin)) return false
        val salt = prefs.getString(KEY_RECOVERY_SALT, "").orEmpty()
        val hash = prefs.getString(KEY_RECOVERY_HASH, "").orEmpty()
        val normalized = PinHasher.normalizeRecoveryCode(recoveryCodeInput)
        if (!PinHasher.verifySecret(normalized, salt, hash)) return false

        changePin(newPin)
        return true
    }

    fun promptBiometric(
        activity: FragmentActivity,
        title: String = "家長身份驗證",
        subtitle: String = "請輕觸平板電源鍵指紋以繼續",
        onSuccess: () -> Unit,
        onError: (String) -> Unit = {}
    ) {
        if (!isBiometricEnabled() || !canUseBiometric()) {
            onError("此裝置尚未啟用指紋辨識")
            return
        }
        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    failedAttempts = 0
                    lockoutUntilElapsedMs = 0L
                    onSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                        errorCode != BiometricPrompt.ERROR_USER_CANCELED
                    ) {
                        onError(errString.toString())
                    }
                }
            }
        )
        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setNegativeButtonText("改用 PIN 密碼")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
            .build()
        prompt.authenticate(promptInfo)
    }
}
