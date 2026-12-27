package com.kidstablet.guard.core.engine

import com.kidstablet.guard.core.model.ActiveCountdownSummary
import com.kidstablet.guard.core.model.ActiveQuotaSession
import com.kidstablet.guard.core.model.AdultPauseState
import com.kidstablet.guard.core.model.AppMode
import com.kidstablet.guard.core.model.AppRule
import com.kidstablet.guard.core.model.BedtimeConfig
import com.kidstablet.guard.core.model.BlockReason
import com.kidstablet.guard.core.model.DailyAppProgress
import com.kidstablet.guard.core.model.GuardDecision
import com.kidstablet.guard.core.model.TempGrant
import com.kidstablet.guard.core.model.TickResult
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.ceil

interface GuardClock {
    fun elapsedRealtimeMs(): Long
    fun currentEpochDay(): Long
    fun currentHourMinute(): Pair<Int, Int>
}

class SystemGuardClock : GuardClock {
    override fun elapsedRealtimeMs(): Long = android.os.SystemClock.elapsedRealtime()
    override fun currentEpochDay(): Long = LocalDate.now().toEpochDay()
    override fun currentHourMinute(): Pair<Int, Int> {
        val now = LocalTime.now()
        return now.hour to now.minute
    }
}

/**
 * Pure Kotlin stateful policy engine for Kids Tablet Guard.
 * Thread-safe via synchronized methods; zero Android runtime dependencies so all edge cases are unit tested.
 */
class GuardPolicyEngine(
    private val clock: GuardClock,
    private val ownPackageName: String = "com.kidstablet.guard"
) {
    var guardEnabled: Boolean = true
        private set

    var bedtimeConfig: BedtimeConfig = BedtimeConfig()
        private set

    var adultPauseState: AdultPauseState = AdultPauseState()
        private set

    private var lastKnownEpochDay: Long = clock.currentEpochDay()

    private val rules = linkedMapOf<String, AppRule>()
    private val dailyProgress = linkedMapOf<String, DailyAppProgress>()
    private val tempGrants = linkedMapOf<String, TempGrant>()
    private val dynamicExemptPackages = mutableSetOf<String>()

    companion object {
        val STATIC_SYSTEM_EXEMPT_PACKAGES = setOf(
            "com.android.systemui",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.samsung.android.biometrics.app.setting",
            "com.android.intentresolver",
            "com.android.documentsui",
            "com.google.android.documentsui",
            "com.sec.android.app.launcher",
            "com.google.android.apps.nexuslauncher",
            "com.android.launcher3",
            "com.samsung.android.honeyboard",
            "com.google.android.inputmethod.latin",
            "com.android.phone",
            "com.samsung.android.incallui",
            "com.android.server.telecom",
            "com.samsung.android.app.cocktailbarservice",
            "com.google.android.gms",
            // Accessibility / floating volume & assistant menus + Tab S9 FE S-Pen Air Command
            "com.samsung.accessibility",
            "com.google.android.marvin.talkback",
            "com.google.android.accessibility.switchaccess",
            "com.samsung.android.soundassistant",
            "com.samsung.android.service.aircommand",
            "com.samsung.android.app.smartcapture",
            "com.samsung.android.sidegesturepad",
            "com.samsung.android.app.aodservice"
        )

        val PROTECTED_SYSTEM_PACKAGES = setOf(
            "com.android.settings",
            "com.android.vending",
            "com.sec.android.app.samsungapps",
            "com.google.android.packageinstaller",
            "com.samsung.android.packageinstaller",
            "com.sec.android.app.myfiles",
            "com.google.android.googlequicksearchbox",
            "com.samsung.android.bixby.agent",
            "com.samsung.android.game.gamehome",
            "com.samsung.android.app.spage"
        )
    }

    @Synchronized
    fun setGuardEnabled(enabled: Boolean) {
        guardEnabled = enabled
    }

    @Synchronized
    fun updateDynamicExemptPackages(packages: Set<String>) {
        dynamicExemptPackages.clear()
        dynamicExemptPackages.addAll(packages)
    }

    @Synchronized
    fun setBedtimeConfig(config: BedtimeConfig) {
        bedtimeConfig = config
    }

    @Synchronized
    fun setRule(rule: AppRule) {
        rules[rule.packageName] = rule
    }

    @Synchronized
    fun setAllRules(newRules: Map<String, AppRule>) {
        rules.clear()
        rules.putAll(newRules)
    }

    @Synchronized
    fun getRule(packageName: String): AppRule {
        return rules[packageName] ?: AppRule(packageName = packageName, mode = AppMode.LOCKED)
    }

    @Synchronized
    fun getAllRules(): Map<String, AppRule> = rules.toMap()

    @Synchronized
    fun getAllDailyProgress(): Map<String, DailyAppProgress> {
        checkDayRolloverLocked()
        return dailyProgress.toMap()
    }

    @Synchronized
    fun restoreDailyProgress(savedEpochDay: Long, progressMap: Map<String, DailyAppProgress>) {
        val today = clock.currentEpochDay()
        if (savedEpochDay >= today) {
            lastKnownEpochDay = savedEpochDay
            dailyProgress.clear()
            dailyProgress.putAll(progressMap)
        } else {
            lastKnownEpochDay = today
            dailyProgress.clear()
        }
    }

    @Synchronized
    fun getLastKnownEpochDay(): Long = lastKnownEpochDay

    @Synchronized
    fun getActiveTempGrants(): Map<String, TempGrant> {
        pruneExpiredGrantsLocked(clock.elapsedRealtimeMs())
        return tempGrants.toMap()
    }

    @Synchronized
    fun grantTemporaryAccess(packageName: String, durationMinutes: Int): TempGrant {
        require(durationMinutes >= 1) { "durationMinutes must be >= 1" }
        val now = clock.elapsedRealtimeMs()
        val grant = TempGrant(
            packageName = packageName,
            durationMinutes = durationMinutes,
            expiresAtElapsedMs = now + durationMinutes * 60_000L
        )
        tempGrants[packageName] = grant
        return grant
    }

    @Synchronized
    fun revokeTemporaryAccess(packageName: String) {
        tempGrants.remove(packageName)
    }

    @Synchronized
    fun startAdultPause(autoResumeOnScreenOff: Boolean, durationMinutes: Int? = null) {
        val expiresAt = durationMinutes?.let { clock.elapsedRealtimeMs() + it * 60_000L }
        adultPauseState = AdultPauseState(
            active = true,
            autoResumeOnScreenOff = autoResumeOnScreenOff,
            expiresAtElapsedMs = expiresAt
        )
    }

    @Synchronized
    fun stopAdultPause() {
        adultPauseState = AdultPauseState(active = false)
    }

    @Synchronized
    fun onScreenOff(): Boolean {
        if (adultPauseState.active && adultPauseState.autoResumeOnScreenOff) {
            adultPauseState = AdultPauseState(active = false)
            return true
        }
        return false
    }

    @Synchronized
    fun isSystemExempt(packageName: String): Boolean {
        if (packageName == ownPackageName) return true
        if (packageName in PROTECTED_SYSTEM_PACKAGES) return false
        if (packageName in STATIC_SYSTEM_EXEMPT_PACKAGES) return true
        if (packageName in dynamicExemptPackages) return true
        if (packageName.contains("accessibility", ignoreCase = true)) return true
        return false
    }

    /**
     * Evaluate all currently visible windows (handles Samsung Split-Screen, Pop-up View, PiP, Circle to Search).
     * Returns the first violating or confirmation-requiring decision, or Allow if all visible windows are permitted.
     */
    @Synchronized
    fun evaluateVisiblePackages(visiblePackages: Collection<String>): GuardDecision {
        if (!guardEnabled) return GuardDecision.Allow
        val nowMs = clock.elapsedRealtimeMs()
        checkAdultPauseExpiryLocked(nowMs)
        if (adultPauseState.active) return GuardDecision.Allow
        checkDayRolloverLocked()
        pruneExpiredGrantsLocked(nowMs)

        var pendingConfirmation: GuardDecision.RequireQuotaConfirmation? = null
        for (pkg in visiblePackages) {
            if (pkg.isBlank()) continue
            when (val decision = evaluateSinglePackageLocked(pkg, nowMs)) {
                is GuardDecision.Block -> return decision
                is GuardDecision.RequireQuotaConfirmation -> {
                    if (pendingConfirmation == null) pendingConfirmation = decision
                }
                GuardDecision.Allow -> Unit
            }
        }
        return pendingConfirmation ?: GuardDecision.Allow
    }

    @Synchronized
    fun evaluatePackage(packageName: String): GuardDecision {
        return evaluateVisiblePackages(listOf(packageName))
    }

    private fun evaluateSinglePackageLocked(packageName: String, nowMs: Long): GuardDecision {
        if (isSystemExempt(packageName)) return GuardDecision.Allow

        // Active parent temporary grant overrides Locked / Quota / Bedtime
        val grant = tempGrants[packageName]
        if (grant != null && grant.expiresAtElapsedMs > nowMs) {
            return GuardDecision.Allow
        }

        val rule = rules[packageName] ?: AppRule(packageName = packageName, mode = AppMode.LOCKED)
        return when (rule.mode) {
            AppMode.ALWAYS_ALLOWED -> GuardDecision.Allow
            AppMode.LOCKED -> {
                val isSystemProtected = packageName in PROTECTED_SYSTEM_PACKAGES
                GuardDecision.Block(
                    packageName = packageName,
                    reason = if (isSystemProtected) BlockReason.SYSTEM_PROTECTED else BlockReason.NOT_ALLOWED,
                    message = if (isSystemProtected) {
                        "系統與商店設定已受家長保護，需家長驗證才能開啟"
                    } else {
                        "此應用程式目前未開放，請先專心完成學習"
                    }
                )
            }
            AppMode.QUOTA -> evaluateQuotaPackageLocked(rule, nowMs)
        }
    }

    private fun evaluateQuotaPackageLocked(rule: AppRule, nowMs: Long): GuardDecision {
        val (hour, minute) = clock.currentHourMinute()
        if (bedtimeConfig.isWithinBedtime(hour, minute)) {
            return GuardDecision.Block(
                packageName = rule.packageName,
                reason = BlockReason.BEDTIME_ACTIVE,
                message = "目前為晚間休息時段，娛樂應用程式暫停開放"
            )
        }

        if (rule.dailyMaxSessions <= 0) {
            return GuardDecision.Block(
                packageName = rule.packageName,
                reason = BlockReason.QUOTA_ZERO_CLOSED,
                message = "此應用程式目前設為預設關閉，完成學習後可請家長臨時開放"
            )
        }

        val progress = dailyProgress[rule.packageName]
            ?: DailyAppProgress(packageName = rule.packageName, epochDay = lastKnownEpochDay)

        // Already inside an active paid quota session
        val active = progress.activeSession
        if (active != null && active.remainingSeconds > 0) {
            return GuardDecision.Allow
        }

        // Check cooldown before allowing next session
        if (progress.cooldownUntilElapsedMs > nowMs) {
            val remainSec = ceil((progress.cooldownUntilElapsedMs - nowMs) / 1000.0).toInt().coerceAtLeast(1)
            val remainMin = ceil(remainSec / 60.0).toInt()
            return GuardDecision.Block(
                packageName = rule.packageName,
                reason = BlockReason.IN_COOLDOWN,
                message = "休息一下！還需等待約 $remainMin 分鐘才能開始下一次",
                remainingCooldownSeconds = remainSec
            )
        }

        val remainingSessions = (rule.dailyMaxSessions - progress.usedSessions).coerceAtLeast(0)
        if (remainingSessions <= 0) {
            return GuardDecision.Block(
                packageName = rule.packageName,
                reason = BlockReason.DAILY_SESSIONS_EXHAUSTED,
                message = "今日 ${rule.dailyMaxSessions} 次額度已全部用完，明天再來吧！"
            )
        }

        if (rule.requireStartConfirmation) {
            return GuardDecision.RequireQuotaConfirmation(
                packageName = rule.packageName,
                remainingSessionsToday = remainingSessions,
                dailyMaxSessions = rule.dailyMaxSessions,
                minutesPerSession = rule.minutesPerSession
            )
        }

        // Auto-start without confirmation if disabled by parent
        startQuotaSessionLocked(rule, nowMs)
        return GuardDecision.Allow
    }

    /**
     * Called when the child taps "開始使用（扣 1 次）" on the accidental-tap confirmation overlay.
     */
    @Synchronized
    fun confirmStartQuotaSession(packageName: String): Boolean {
        checkDayRolloverLocked()
        val nowMs = clock.elapsedRealtimeMs()
        val rule = rules[packageName] ?: return false
        if (rule.mode != AppMode.QUOTA || rule.dailyMaxSessions <= 0) return false

        val (hour, minute) = clock.currentHourMinute()
        if (bedtimeConfig.isWithinBedtime(hour, minute)) return false

        val progress = dailyProgress[packageName]
            ?: DailyAppProgress(packageName = packageName, epochDay = lastKnownEpochDay)

        if (progress.activeSession != null && progress.activeSession.remainingSeconds > 0) {
            return true
        }
        if (progress.cooldownUntilElapsedMs > nowMs) return false
        if (progress.usedSessions >= rule.dailyMaxSessions) return false

        startQuotaSessionLocked(rule, nowMs)
        return true
    }

    private fun startQuotaSessionLocked(rule: AppRule, nowMs: Long) {
        val current = dailyProgress[rule.packageName]
            ?: DailyAppProgress(packageName = rule.packageName, epochDay = lastKnownEpochDay)
        val totalSec = rule.minutesPerSession * 60
        dailyProgress[rule.packageName] = current.copy(
            usedSessions = current.usedSessions + 1,
            activeSession = ActiveQuotaSession(
                packageName = rule.packageName,
                remainingSeconds = totalSec,
                totalSeconds = totalSec,
                startedElapsedMs = nowMs,
                warnedOneMinute = false
            )
        )
    }

    /**
     * Advance active timers by [deltaSeconds].
     * - Quota sessions ONLY count down when [isScreenInteractive] is true AND the app is in [visiblePackages].
     * - Temporary grants use real elapsed time (wall countdown from parent's unlock moment).
     */
    @Synchronized
    fun tick(
        visiblePackages: Set<String>,
        isScreenInteractive: Boolean,
        deltaSeconds: Int = 1
    ): TickResult {
        if (deltaSeconds <= 0) return TickResult()
        val nowMs = clock.elapsedRealtimeMs()
        checkDayRolloverLocked()

        val adultPauseExpired = checkAdultPauseExpiryLocked(nowMs)

        val expiredGrants = mutableListOf<String>()
        val expiredQuotas = mutableListOf<String>()
        val warnings = mutableListOf<Pair<String, Int>>()
        var primaryCountdown: ActiveCountdownSummary? = null

        // 1. Check temporary grants (monotonic wall timer)
        val grantIterator = tempGrants.entries.iterator()
        while (grantIterator.hasNext()) {
            val (pkg, grant) = grantIterator.next()
            val remainMs = grant.expiresAtElapsedMs - nowMs
            if (remainMs <= 0L) {
                grantIterator.remove()
                expiredGrants.add(pkg)
            } else {
                val remainSec = ceil(remainMs / 1000.0).toInt()
                if (!grant.warnedOneMinute && remainSec in 1..60) {
                    tempGrants[pkg] = grant.copy(warnedOneMinute = true)
                    warnings.add(pkg to remainSec)
                }
                if (pkg in visiblePackages && primaryCountdown == null) {
                    primaryCountdown = ActiveCountdownSummary(pkg, remainSec, isTempGrant = true)
                }
            }
        }

        // 2. Track daily usage & count down active quota sessions only while screen is on & app is visible
        if (isScreenInteractive && guardEnabled && !adultPauseState.active) {
            for (pkg in visiblePackages) {
                if (pkg.isBlank() || isSystemExempt(pkg)) continue

                val current = dailyProgress[pkg]
                    ?: DailyAppProgress(packageName = pkg, epochDay = lastKnownEpochDay)
                var updated = current.copy(totalUsageSeconds = current.totalUsageSeconds + deltaSeconds)

                // If covered by a temporary grant, do not drain quota session seconds
                val hasTempGrant = tempGrants[pkg]?.let { it.expiresAtElapsedMs > nowMs } == true
                val active = updated.activeSession
                if (!hasTempGrant && active != null) {
                    val newRemain = (active.remainingSeconds - deltaSeconds).coerceAtLeast(0)
                    if (newRemain <= 0) {
                        val rule = rules[pkg]
                        val cooldownUntil = if (rule != null && rule.cooldownMinutes > 0) {
                            nowMs + rule.cooldownMinutes * 60_000L
                        } else {
                            0L
                        }
                        updated = updated.copy(
                            activeSession = null,
                            cooldownUntilElapsedMs = cooldownUntil
                        )
                        expiredQuotas.add(pkg)
                    } else {
                        var warned = active.warnedOneMinute
                        if (!warned && newRemain in 1..60) {
                            warned = true
                            warnings.add(pkg to newRemain)
                        }
                        updated = updated.copy(
                            activeSession = active.copy(
                                remainingSeconds = newRemain,
                                warnedOneMinute = warned
                            )
                        )
                        if (primaryCountdown == null) {
                            primaryCountdown = ActiveCountdownSummary(pkg, newRemain, isTempGrant = false)
                        }
                    }
                }
                dailyProgress[pkg] = updated
            }
        }

        return TickResult(
            expiredQuotaPackages = expiredQuotas,
            expiredTempGrantPackages = expiredGrants,
            oneMinuteWarningPackages = warnings,
            activeCountdownSummary = primaryCountdown,
            adultPauseExpired = adultPauseExpired
        )
    }

    @Synchronized
    fun getProgress(packageName: String): DailyAppProgress {
        checkDayRolloverLocked()
        return dailyProgress[packageName]
            ?: DailyAppProgress(packageName = packageName, epochDay = lastKnownEpochDay)
    }

    @Synchronized
    fun resetDailyProgressForPackage(packageName: String) {
        dailyProgress.remove(packageName)
    }

    private fun checkDayRolloverLocked() {
        val today = clock.currentEpochDay()
        // Only roll over forward — ignore backward wall-clock manipulation attempts!
        if (today > lastKnownEpochDay) {
            lastKnownEpochDay = today
            dailyProgress.clear()
        }
    }

    private fun pruneExpiredGrantsLocked(nowMs: Long) {
        val it = tempGrants.entries.iterator()
        while (it.hasNext()) {
            if (it.next().value.expiresAtElapsedMs <= nowMs) {
                it.remove()
            }
        }
    }

    private fun checkAdultPauseExpiryLocked(nowMs: Long): Boolean {
        val expires = adultPauseState.expiresAtElapsedMs
        if (adultPauseState.active && expires != null && nowMs >= expires) {
            adultPauseState = AdultPauseState(active = false)
            return true
        }
        return false
    }
}
