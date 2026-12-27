package com.kidstablet.guard.core.model

enum class AppMode {
    ALWAYS_ALLOWED,
    QUOTA,
    LOCKED
}

data class AppRule(
    val packageName: String,
    val mode: AppMode = AppMode.LOCKED,
    val dailyMaxSessions: Int = 0,
    val minutesPerSession: Int = 10,
    val cooldownMinutes: Int = 0,
    val requireStartConfirmation: Boolean = true
) {
    init {
        require(dailyMaxSessions >= 0) { "dailyMaxSessions must be >= 0" }
        require(minutesPerSession >= 1) { "minutesPerSession must be >= 1" }
        require(cooldownMinutes >= 0) { "cooldownMinutes must be >= 0" }
    }
}

data class ActiveQuotaSession(
    val packageName: String,
    val remainingSeconds: Int,
    val totalSeconds: Int,
    val startedElapsedMs: Long,
    val warnedOneMinute: Boolean = false
)

data class DailyAppProgress(
    val packageName: String,
    val epochDay: Long,
    val usedSessions: Int = 0,
    val totalUsageSeconds: Int = 0,
    val cooldownUntilElapsedMs: Long = 0L,
    val activeSession: ActiveQuotaSession? = null
)

data class TempGrant(
    val packageName: String,
    val durationMinutes: Int,
    val expiresAtElapsedMs: Long,
    val warnedOneMinute: Boolean = false
)

data class AdultPauseState(
    val active: Boolean = false,
    val autoResumeOnScreenOff: Boolean = true,
    val expiresAtElapsedMs: Long? = null
)

data class BedtimeConfig(
    val enabled: Boolean = false,
    val startHour: Int = 21,
    val startMinute: Int = 0,
    val endHour: Int = 7,
    val endMinute: Int = 0
) {
    fun isWithinBedtime(hour: Int, minute: Int): Boolean {
        if (!enabled) return false
        val now = hour * 60 + minute
        val start = startHour * 60 + startMinute
        val end = endHour * 60 + endMinute
        return if (start == end) {
            false
        } else if (start < end) {
            now in start until end
        } else {
            // Crosses midnight (e.g., 21:00 -> 07:00)
            now >= start || now < end
        }
    }
}

enum class BlockReason {
    NOT_ALLOWED,
    QUOTA_ZERO_CLOSED,
    DAILY_SESSIONS_EXHAUSTED,
    SESSION_TIME_UP,
    IN_COOLDOWN,
    BEDTIME_ACTIVE,
    SYSTEM_PROTECTED
}

sealed class GuardDecision {
    data object Allow : GuardDecision()

    data class RequireQuotaConfirmation(
        val packageName: String,
        val remainingSessionsToday: Int,
        val dailyMaxSessions: Int,
        val minutesPerSession: Int
    ) : GuardDecision()

    data class Block(
        val packageName: String,
        val reason: BlockReason,
        val message: String,
        val remainingCooldownSeconds: Int = 0
    ) : GuardDecision()
}

data class TickResult(
    val expiredQuotaPackages: List<String> = emptyList(),
    val expiredTempGrantPackages: List<String> = emptyList(),
    val oneMinuteWarningPackages: List<Pair<String, Int>> = emptyList(),
    val activeCountdownSummary: ActiveCountdownSummary? = null,
    val adultPauseExpired: Boolean = false
)

data class ActiveCountdownSummary(
    val packageName: String,
    val remainingSeconds: Int,
    val isTempGrant: Boolean
)
