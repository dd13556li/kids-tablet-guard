package com.kidstablet.guard.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import com.kidstablet.guard.GuardApplication
import com.kidstablet.guard.core.engine.GuardPolicyEngine
import com.kidstablet.guard.core.model.AppMode
import com.kidstablet.guard.core.model.AppRule
import com.kidstablet.guard.core.model.BlockReason
import com.kidstablet.guard.core.model.GuardDecision
import com.kidstablet.guard.ui.UnlockActivity
import java.lang.ref.WeakReference

/**
 * Primary real-time window monitor with multi-layer anti-soft-brick defenses:
 * 1. Never blocks while initial onboarding is unfinished.
 * 2. Only inspects TYPE_APPLICATION windows (plus explicit PROTECTED_SYSTEM_PACKAGES like Circle to Search),
 *    so random Samsung One UI 9 TYPE_SYSTEM overlays (volume, Assistant Menu, Now Bar, power menu) can never trigger blocks.
 * 3. Automatic Loop Circuit Breaker trips if any package fires >= 6 blocks within 4 seconds.
 * 4. Smart parent unlock: uses UnlockActivity (fingerprint) when overlay permission is granted, or
 *    seamlessly switches to the zero-BAL inline PIN keypad inside the overlay itself.
 */
class GuardAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        private var instanceRef: WeakReference<GuardAccessibilityService>? = null

        @Volatile
        var isUnlockActivityForeground: Boolean = false

        val activeInstance: GuardAccessibilityService?
            get() = instanceRef?.get()
    }

    private lateinit var overlayController: GuardOverlayController
    private var lastEventPackage: String? = null
    private var unlockTransitionGraceUntilMs: Long = 0L

    private val app: GuardApplication
        get() = application as GuardApplication

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        overlayController = GuardOverlayController(this)
        app.stateRepository.refreshSystemExemptPackages()
        if (app.authManager.isOnboardingDone()) {
            GuardForegroundService.start(this)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString()
        if (!pkg.isNullOrBlank()) {
            lastEventPackage = pkg
        }
        if (pkg == packageName) return

        enforceNow(hintPackage = pkg)
    }

    override fun onInterrupt() {
        overlayController.dismiss()
    }

    override fun onDestroy() {
        overlayController.dismiss()
        if (instanceRef?.get() === this) {
            instanceRef = null
        }
        super.onDestroy()
    }

    fun dismissOverlay() {
        if (::overlayController.isInitialized) {
            overlayController.dismiss()
        }
    }

    /**
     * Collects package names of currently visible APPLICATION windows (including Split Screen,
     * Pop-up View, and YouTube PiP), plus explicitly protected system overlays (e.g. Circle to Search).
     * Deliberately skips general TYPE_SYSTEM, TYPE_ACCESSIBILITY_OVERLAY, TYPE_INPUT_METHOD, etc.
     */
    fun collectVisiblePackages(hintPackage: String? = null): Set<String> {
        val packages = linkedSetOf<String>()

        runCatching {
            val allWindows = windows ?: emptyList()
            for (win in allWindows) {
                val rootPkg = win.root?.packageName?.toString()
                if (rootPkg.isNullOrBlank()) continue

                when (win.type) {
                    AccessibilityWindowInfo.TYPE_APPLICATION -> {
                        packages.add(rootPkg)
                    }
                    AccessibilityWindowInfo.TYPE_SYSTEM -> {
                        // Only catch explicitly guarded system overlays (e.g. Circle to Search / Google App / Bixby)
                        if (rootPkg in GuardPolicyEngine.PROTECTED_SYSTEM_PACKAGES) {
                            packages.add(rootPkg)
                        }
                    }
                    else -> {
                        // Skip Accessibility overlays, IME, split divider, magnification overlays
                    }
                }
            }
        }

        // Include active window only if we haven't found our own app and it isn't a filtered system window
        runCatching {
            val activeWin = rootInActiveWindow
            val activePkg = activeWin?.packageName?.toString()
            if (!activePkg.isNullOrBlank()) {
                val winType = activeWin.window?.type
                if (activePkg == packageName ||
                    winType == null ||
                    winType == AccessibilityWindowInfo.TYPE_APPLICATION ||
                    activePkg in GuardPolicyEngine.PROTECTED_SYSTEM_PACKAGES
                ) {
                    packages.add(activePkg)
                }
            }
        }

        if (packages.isEmpty() && !hintPackage.isNullOrBlank()) {
            packages.add(hintPackage)
        }
        if (packages.isEmpty() && !lastEventPackage.isNullOrBlank()) {
            packages.add(lastEventPackage!!)
        }

        return packages
    }

    fun enforceNow(hintPackage: String? = null) {
        if (!::overlayController.isInitialized) return

        // Safety gate 1: Never block anything before first-time onboarding finishes
        if (!app.authManager.isOnboardingDone()) {
            overlayController.dismiss()
            return
        }

        // Safety gate 2: Never interrupt parent while using UnlockActivity or inline PIN keypad
        if (isUnlockActivityForeground ||
            overlayController.isShowingInlineAuth() ||
            SystemClock.elapsedRealtime() < unlockTransitionGraceUntilMs
        ) {
            if (!overlayController.isShowingInlineAuth()) {
                overlayController.dismiss()
            }
            return
        }

        val repo = app.stateRepository
        val visible = collectVisiblePackages(hintPackage)
        if (visible.isEmpty()) return

        // Safety gate 3: Always allow our own app without interruption
        if (packageName in visible) {
            overlayController.dismiss()
            return
        }

        when (val decision = repo.evaluateVisiblePackages(visible)) {
            GuardDecision.Allow -> {
                overlayController.dismiss()
            }

            is GuardDecision.RequireQuotaConfirmation -> {
                val targetPkg = decision.packageName
                val appLabel = app.appsRepository.getAppLabel(targetPkg)
                overlayController.showQuotaConfirmationOverlay(
                    packageName = targetPkg,
                    appLabel = appLabel,
                    remainingSessions = decision.remainingSessionsToday,
                    dailyMaxSessions = decision.dailyMaxSessions,
                    minutesPerSession = decision.minutesPerSession,
                    onConfirmStart = {
                        repo.confirmStartQuotaSession(targetPkg)
                    },
                    onCancel = {
                        performGlobalAction(GLOBAL_ACTION_HOME)
                    }
                )
            }

            is GuardDecision.Block -> {
                val targetPkg = decision.packageName
                val appLabel = app.appsRepository.getAppLabel(targetPkg)

                // Safety gate 4: Automatic Loop Circuit Breaker!
                // If the exact same package triggers >= 6 blocks within 4 seconds, it's an unclosable
                // system overlay loop — auto-exempt it for 60s and dismiss overlay immediately.
                if (repo.recordBlockAndCheckCircuitBreaker(targetPkg)) {
                    overlayController.dismiss()
                    repo.recordBlockEvent(
                        targetPkg,
                        decision.reason,
                        "偵測到異常連續攔截，已啟動防鎖死熔斷（暫停攔截此項目 60 秒）"
                    )
                    return
                }

                repo.recordBlockEvent(targetPkg, decision.reason, decision.message)
                performGlobalAction(GLOBAL_ACTION_HOME)

                val titleSuffix = when (decision.reason) {
                    BlockReason.SESSION_TIME_UP -> "時間到了"
                    BlockReason.DAILY_SESSIONS_EXHAUSTED -> "今日次數已用完"
                    BlockReason.IN_COOLDOWN -> "冷卻休息中"
                    BlockReason.BEDTIME_ACTIVE -> "晚間暫停使用"
                    BlockReason.QUOTA_ZERO_CLOSED -> "目前預設關閉"
                    BlockReason.SYSTEM_PROTECTED -> "已受家長保護"
                    BlockReason.NOT_ALLOWED -> "尚未開放"
                }

                val inlineCallbacks = buildInlinePinCallbacks(targetPkg)

                overlayController.showBlockOverlay(
                    packageName = targetPkg,
                    appLabel = appLabel,
                    title = titleSuffix,
                    message = decision.message,
                    onGoHome = {
                        performGlobalAction(GLOBAL_ACTION_HOME)
                    },
                    onParentUnlock = {
                        launchParentUnlockOrInlinePin(targetPkg, appLabel, inlineCallbacks)
                    },
                    inlinePinCallbacks = inlineCallbacks
                )
            }
        }
    }

    private fun buildInlinePinCallbacks(targetPackage: String): InlinePinCallbacks {
        val repo = app.stateRepository
        return InlinePinCallbacks(
            onVerifyPin = { pin -> app.authManager.verifyPin(pin) },
            onGrantTemporary15Min = {
                repo.grantTemporaryAccess(targetPackage, 15)
                launchAppIfLaunchable(targetPackage)
            },
            onAllowPermanently = {
                repo.updateRule(AppRule(packageName = targetPackage, mode = AppMode.ALWAYS_ALLOWED))
                launchAppIfLaunchable(targetPackage)
            },
            onStartAdultPause = {
                repo.startAdultPause(autoResumeOnScreenOff = true)
            },
            onDisableGuardCompletely = {
                repo.setGuardEnabled(false)
            }
        )
    }

    private fun launchParentUnlockOrInlinePin(
        targetPackage: String,
        appLabel: String,
        inlineCallbacks: InlinePinCallbacks
    ) {
        // Android 14–17 BAL check: only launch UnlockActivity (with Fingerprint) if overlay permission is granted.
        // Otherwise seamlessly show the zero-BAL inline PIN keypad directly inside the overlay!
        if (!Settings.canDrawOverlays(this)) {
            overlayController.showInlinePinOverlay(
                packageName = targetPackage,
                appLabel = appLabel,
                subtitle = "請輸入家長 PIN 碼驗證（於設定開啟「懸浮視窗」後即可直接改用指紋放行）",
                callbacks = inlineCallbacks,
                onCancel = { performGlobalAction(GLOBAL_ACTION_HOME) }
            )
            return
        }

        unlockTransitionGraceUntilMs = SystemClock.elapsedRealtime() + 5_000L
        overlayController.dismiss()
        val intent = Intent(this, UnlockActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(UnlockActivity.EXTRA_TARGET_PACKAGE, targetPackage)
            putExtra(UnlockActivity.EXTRA_TARGET_LABEL, appLabel)
        }
        val launched = runCatching { startActivity(intent) }.isSuccess
        if (!launched) {
            overlayController.showInlinePinOverlay(
                packageName = targetPackage,
                appLabel = appLabel,
                subtitle = "請直接在此輸入家長 PIN 碼",
                callbacks = inlineCallbacks,
                onCancel = { performGlobalAction(GLOBAL_ACTION_HOME) }
            )
        }
    }

    private fun launchAppIfLaunchable(packageName: String) {
        val intent = packageManager.getLaunchIntentForPackage(packageName) ?: return
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(intent) }
    }
}
