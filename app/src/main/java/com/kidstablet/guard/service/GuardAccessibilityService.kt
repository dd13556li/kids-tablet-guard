package com.kidstablet.guard.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import com.kidstablet.guard.GuardApplication
import com.kidstablet.guard.core.model.BlockReason
import com.kidstablet.guard.core.model.GuardDecision
import com.kidstablet.guard.ui.UnlockActivity
import java.lang.ref.WeakReference

/**
 * Primary real-time window monitor.
 * Scans ALL interactive windows simultaneously so Samsung Split Screen, Pop-up View,
 * YouTube Picture-in-Picture (PiP), and Circle to Search overlays are all caught instantly.
 */
class GuardAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        private var instanceRef: WeakReference<GuardAccessibilityService>? = null

        val activeInstance: GuardAccessibilityService?
            get() = instanceRef?.get()
    }

    private lateinit var overlayController: GuardOverlayController
    private var lastEventPackage: String? = null

    private val app: GuardApplication
        get() = application as GuardApplication

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        overlayController = GuardOverlayController(this)
        app.stateRepository.refreshSystemExemptPackages()
        GuardForegroundService.start(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString()
        if (!pkg.isNullOrBlank()) {
            lastEventPackage = pkg
        }
        // Avoid reacting to our own overlay window events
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
     * Collects package names of all currently visible application/overlay windows.
     */
    fun collectVisiblePackages(hintPackage: String? = null): Set<String> {
        val packages = linkedSetOf<String>()

        runCatching {
            val allWindows = windows ?: emptyList()
            for (win in allWindows) {
                if (win.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue
                val rootPkg = win.root?.packageName?.toString()
                if (!rootPkg.isNullOrBlank()) {
                    packages.add(rootPkg)
                }
            }
        }

        runCatching {
            val activePkg = rootInActiveWindow?.packageName?.toString()
            if (!activePkg.isNullOrBlank()) {
                packages.add(activePkg)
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
        val repo = app.stateRepository
        val visible = collectVisiblePackages(hintPackage)
        if (visible.isEmpty()) return

        // If parent is inside our own app (MainActivity or UnlockActivity), never show overlay
        if (packageName in visible && visible.all { it == packageName || repo.engine.isSystemExempt(it) }) {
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
                repo.recordBlockEvent(targetPkg, decision.reason, decision.message)

                // Immediately kick blocked app (and split-screen/PiP) back to launcher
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

                overlayController.showBlockOverlay(
                    packageName = targetPkg,
                    appLabel = appLabel,
                    title = titleSuffix,
                    message = decision.message,
                    onGoHome = {
                        performGlobalAction(GLOBAL_ACTION_HOME)
                    },
                    onParentUnlock = {
                        launchParentUnlock(targetPkg, appLabel)
                    }
                )
            }
        }
    }

    private fun launchParentUnlock(targetPackage: String, appLabel: String) {
        val intent = Intent(this, UnlockActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(UnlockActivity.EXTRA_TARGET_PACKAGE, targetPackage)
            putExtra(UnlockActivity.EXTRA_TARGET_LABEL, appLabel)
        }
        startActivity(intent)
    }
}
