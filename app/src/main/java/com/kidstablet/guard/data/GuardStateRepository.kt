package com.kidstablet.guard.data

import android.content.Context
import android.os.SystemClock
import com.kidstablet.guard.core.engine.GuardPolicyEngine
import com.kidstablet.guard.core.engine.SystemGuardClock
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

data class GuardUiSnapshot(
    val guardEnabled: Boolean = true,
    val adultPauseState: AdultPauseState = AdultPauseState(),
    val bedtimeConfig: BedtimeConfig = BedtimeConfig(),
    val rules: Map<String, AppRule> = emptyMap(),
    val dailyProgress: Map<String, DailyAppProgress> = emptyMap(),
    val activeTempGrants: Map<String, TempGrant> = emptyMap(),
    val activeCountdown: ActiveCountdownSummary? = null,
    val todayBlockEvents: List<BlockEventRecord> = emptyList(),
    val todayUsageRecords: List<DailyUsageRecord> = emptyList()
)

class GuardStateRepository(
    private val context: Context,
    val appsRepository: InstalledAppsRepository,
    private val dbHelper: GuardDatabaseHelper
) {
    companion object {
        private const val PREFS_NAME = "kids_tablet_guard_state"
        private const val KEY_GUARD_ENABLED = "guard_enabled"
        private const val KEY_RULES_JSON = "rules_json"
        private const val KEY_PROGRESS_EPOCH_DAY = "progress_epoch_day"
        private const val KEY_PROGRESS_JSON = "progress_json"
        private const val KEY_BEDTIME_JSON = "bedtime_json"
        private const val KEY_DEFAULTS_SEEDED = "defaults_seeded"
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val clock = SystemGuardClock()
    val engine = GuardPolicyEngine(clock = clock, ownPackageName = context.packageName)

    private val _uiState = MutableStateFlow(GuardUiSnapshot())
    val uiState: StateFlow<GuardUiSnapshot> = _uiState.asStateFlow()

    private var lastBlockLogPackage: String? = null
    private var lastBlockLogElapsedMs: Long = 0L
    private var ticksSinceLastPersist = 0

    init {
        refreshSystemExemptPackages()
        loadPersistedState()
        seedSmartDefaultsIfNeeded()
        publishSnapshot()
    }

    fun refreshSystemExemptPackages() {
        engine.updateDynamicExemptPackages(appsRepository.resolveDynamicSystemExemptPackages())
    }

    fun setGuardEnabled(enabled: Boolean) {
        engine.setGuardEnabled(enabled)
        prefs.edit().putBoolean(KEY_GUARD_ENABLED, enabled).commit()
        publishSnapshot()
    }

    fun grantParentSetupGrace(durationMinutes: Int = 3) {
        engine.grantParentSetupGrace(durationMinutes)
    }

    fun recordBlockAndCheckCircuitBreaker(packageName: String): Boolean {
        return engine.recordBlockAndCheckCircuitBreaker(packageName)
    }

    fun setBedtimeConfig(config: BedtimeConfig) {
        engine.setBedtimeConfig(config)
        val obj = JSONObject().apply {
            put("enabled", config.enabled)
            put("startHour", config.startHour)
            put("startMinute", config.startMinute)
            put("endHour", config.endHour)
            put("endMinute", config.endMinute)
        }
        prefs.edit().putString(KEY_BEDTIME_JSON, obj.toString()).apply()
        publishSnapshot()
    }

    fun updateRule(rule: AppRule) {
        engine.setRule(rule)
        persistRules()
        publishSnapshot()
    }

    fun grantTemporaryAccess(packageName: String, durationMinutes: Int): TempGrant {
        val grant = engine.grantTemporaryAccess(packageName, durationMinutes)
        publishSnapshot()
        return grant
    }

    fun revokeTemporaryAccess(packageName: String) {
        engine.revokeTemporaryAccess(packageName)
        publishSnapshot()
    }

    fun startAdultPause(autoResumeOnScreenOff: Boolean, durationMinutes: Int? = null) {
        engine.startAdultPause(autoResumeOnScreenOff, durationMinutes)
        publishSnapshot()
    }

    fun stopAdultPause() {
        engine.stopAdultPause()
        publishSnapshot()
    }

    fun onScreenOff(): Boolean {
        val resumed = engine.onScreenOff()
        persistProgress()
        publishSnapshot()
        return resumed
    }

    fun evaluateVisiblePackages(visiblePackages: Collection<String>): GuardDecision {
        return engine.evaluateVisiblePackages(visiblePackages)
    }

    fun confirmStartQuotaSession(packageName: String): Boolean {
        val started = engine.confirmStartQuotaSession(packageName)
        if (started) {
            persistProgress()
            publishSnapshot()
        }
        return started
    }

    fun resetTodayProgress(packageName: String) {
        engine.resetDailyProgressForPackage(packageName)
        persistProgress()
        publishSnapshot()
    }

    fun recordBlockEvent(packageName: String, reason: BlockReason, message: String) {
        val nowElapsed = SystemClock.elapsedRealtime()
        // Deduplicate rapid consecutive block events for the same app within 6 seconds
        if (lastBlockLogPackage == packageName && (nowElapsed - lastBlockLogElapsedMs) < 6_000L) {
            return
        }
        lastBlockLogPackage = packageName
        lastBlockLogElapsedMs = nowElapsed

        val label = appsRepository.getAppLabel(packageName)
        dbHelper.insertBlockEvent(
            timestampMs = System.currentTimeMillis(),
            epochDay = LocalDate.now().toEpochDay(),
            packageName = packageName,
            appLabel = label,
            reason = reason,
            message = message
        )
        publishSnapshot()
    }

    fun tick(visiblePackages: Set<String>, isScreenInteractive: Boolean, deltaSeconds: Int = 1): TickResult {
        val result = engine.tick(visiblePackages, isScreenInteractive, deltaSeconds)
        ticksSinceLastPersist++
        val shouldPersist = ticksSinceLastPersist >= 10 ||
            result.expiredQuotaPackages.isNotEmpty() ||
            result.expiredTempGrantPackages.isNotEmpty() ||
            result.adultPauseExpired

        if (shouldPersist) {
            ticksSinceLastPersist = 0
            persistProgress()
            syncUsageToDb()
        }

        publishSnapshot(activeCountdown = result.activeCountdownSummary)
        return result
    }

    private fun seedSmartDefaultsIfNeeded() {
        if (prefs.getBoolean(KEY_DEFAULTS_SEEDED, false)) return

        val installed = appsRepository.loadManageableApps()
        for (app in installed) {
            when {
                app.isSuggestedLearning -> {
                    engine.setRule(
                        AppRule(
                            packageName = app.packageName,
                            mode = AppMode.ALWAYS_ALLOWED
                        )
                    )
                }
                app.isPopularEntertainment -> {
                    // Default closed (0 sessions) under QUOTA so it appears prominently for parent quick-grant or quota setup
                    engine.setRule(
                        AppRule(
                            packageName = app.packageName,
                            mode = AppMode.QUOTA,
                            dailyMaxSessions = 0,
                            minutesPerSession = 10,
                            cooldownMinutes = 15,
                            requireStartConfirmation = true
                        )
                    )
                }
            }
        }
        persistRules()
        prefs.edit().putBoolean(KEY_DEFAULTS_SEEDED, true).apply()
    }

    private fun loadPersistedState() {
        // Default OFF on fresh install so onboarding & permission setup can never lock out Settings
        engine.setGuardEnabled(prefs.getBoolean(KEY_GUARD_ENABLED, false))

        prefs.getString(KEY_BEDTIME_JSON, null)?.let { raw ->
            runCatching {
                val obj = JSONObject(raw)
                engine.setBedtimeConfig(
                    BedtimeConfig(
                        enabled = obj.optBoolean("enabled", false),
                        startHour = obj.optInt("startHour", 21),
                        startMinute = obj.optInt("startMinute", 0),
                        endHour = obj.optInt("endHour", 7),
                        endMinute = obj.optInt("endMinute", 0)
                    )
                )
            }
        }

        prefs.getString(KEY_RULES_JSON, null)?.let { raw ->
            runCatching {
                val arr = JSONArray(raw)
                val map = linkedMapOf<String, AppRule>()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val pkg = obj.getString("packageName")
                    val mode = runCatching { AppMode.valueOf(obj.getString("mode")) }
                        .getOrDefault(AppMode.LOCKED)
                    map[pkg] = AppRule(
                        packageName = pkg,
                        mode = mode,
                        dailyMaxSessions = obj.optInt("dailyMaxSessions", 0).coerceAtLeast(0),
                        minutesPerSession = obj.optInt("minutesPerSession", 10).coerceAtLeast(1),
                        cooldownMinutes = obj.optInt("cooldownMinutes", 0).coerceAtLeast(0),
                        requireStartConfirmation = obj.optBoolean("requireStartConfirmation", true)
                    )
                }
                engine.setAllRules(map)
            }
        }

        val savedDay = prefs.getLong(KEY_PROGRESS_EPOCH_DAY, -1L)
        prefs.getString(KEY_PROGRESS_JSON, null)?.let { raw ->
            if (savedDay > 0L) {
                runCatching {
                    val arr = JSONArray(raw)
                    val map = linkedMapOf<String, DailyAppProgress>()
                    val nowMs = clock.elapsedRealtimeMs()
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val pkg = obj.getString("packageName")
                        val activeRemain = obj.optInt("activeRemainingSeconds", 0)
                        val activeTotal = obj.optInt("activeTotalSeconds", 0)
                        val activeSession = if (activeRemain > 0 && activeTotal > 0) {
                            ActiveQuotaSession(
                                packageName = pkg,
                                remainingSeconds = activeRemain,
                                totalSeconds = activeTotal,
                                startedElapsedMs = nowMs,
                                warnedOneMinute = activeRemain <= 60
                            )
                        } else {
                            null
                        }
                        map[pkg] = DailyAppProgress(
                            packageName = pkg,
                            epochDay = savedDay,
                            usedSessions = obj.optInt("usedSessions", 0).coerceAtLeast(0),
                            totalUsageSeconds = obj.optInt("totalUsageSeconds", 0).coerceAtLeast(0),
                            cooldownUntilElapsedMs = 0L,
                            activeSession = activeSession
                        )
                    }
                    engine.restoreDailyProgress(savedDay, map)
                }
            }
        }
    }

    private fun persistRules() {
        val arr = JSONArray()
        engine.getAllRules().values.forEach { rule ->
            arr.put(
                JSONObject().apply {
                    put("packageName", rule.packageName)
                    put("mode", rule.mode.name)
                    put("dailyMaxSessions", rule.dailyMaxSessions)
                    put("minutesPerSession", rule.minutesPerSession)
                    put("cooldownMinutes", rule.cooldownMinutes)
                    put("requireStartConfirmation", rule.requireStartConfirmation)
                }
            )
        }
        prefs.edit().putString(KEY_RULES_JSON, arr.toString()).apply()
    }

    private fun persistProgress() {
        val epochDay = engine.getLastKnownEpochDay()
        val arr = JSONArray()
        engine.getAllDailyProgress().values.forEach { prog ->
            arr.put(
                JSONObject().apply {
                    put("packageName", prog.packageName)
                    put("usedSessions", prog.usedSessions)
                    put("totalUsageSeconds", prog.totalUsageSeconds)
                    put("activeRemainingSeconds", prog.activeSession?.remainingSeconds ?: 0)
                    put("activeTotalSeconds", prog.activeSession?.totalSeconds ?: 0)
                }
            )
        }
        prefs.edit()
            .putLong(KEY_PROGRESS_EPOCH_DAY, epochDay)
            .putString(KEY_PROGRESS_JSON, arr.toString())
            .apply()
    }

    private fun syncUsageToDb() {
        val epochDay = engine.getLastKnownEpochDay()
        engine.getAllDailyProgress().values.forEach { prog ->
            if (prog.totalUsageSeconds > 0 || prog.usedSessions > 0) {
                dbHelper.upsertDailyUsage(
                    epochDay = epochDay,
                    packageName = prog.packageName,
                    appLabel = appsRepository.getAppLabel(prog.packageName),
                    totalSeconds = prog.totalUsageSeconds,
                    usedSessions = prog.usedSessions
                )
            }
        }
    }

    fun publishSnapshot(activeCountdown: ActiveCountdownSummary? = _uiState.value.activeCountdown) {
        val today = LocalDate.now().toEpochDay()
        _uiState.value = GuardUiSnapshot(
            guardEnabled = engine.guardEnabled,
            adultPauseState = engine.adultPauseState,
            bedtimeConfig = engine.bedtimeConfig,
            rules = engine.getAllRules(),
            dailyProgress = engine.getAllDailyProgress(),
            activeTempGrants = engine.getActiveTempGrants(),
            activeCountdown = activeCountdown,
            todayBlockEvents = dbHelper.getBlockEventsForDay(today),
            todayUsageRecords = dbHelper.getDailyUsageForDay(today)
        )
    }
}
