package com.kidstablet.guard.core.engine

import com.kidstablet.guard.core.model.AppMode
import com.kidstablet.guard.core.model.AppRule
import com.kidstablet.guard.core.model.BedtimeConfig
import com.kidstablet.guard.core.model.BlockReason
import com.kidstablet.guard.core.model.GuardDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GuardPolicyEngineTest {

    private class FakeClock(
        var elapsedMs: Long = 100_000L,
        var epochDay: Long = 20_000L,
        var hour: Int = 15,
        var minute: Int = 0
    ) : GuardClock {
        override fun elapsedRealtimeMs(): Long = elapsedMs
        override fun currentEpochDay(): Long = epochDay
        override fun currentHourMinute(): Pair<Int, Int> = hour to minute
    }

    private lateinit var clock: FakeClock
    private lateinit var engine: GuardPolicyEngine

    private val pkgJoyEnglish = "com.smartschool.joyenglish"
    private val pkgTranslate = "com.google.android.apps.translate"
    private val pkgYouTube = "com.google.android.youtube"
    private val pkgChrome = "com.android.chrome"

    @Before
    fun setup() {
        clock = FakeClock()
        engine = GuardPolicyEngine(clock = clock)
        engine.setRule(AppRule(pkgJoyEnglish, AppMode.ALWAYS_ALLOWED))
        engine.setRule(AppRule(pkgTranslate, AppMode.ALWAYS_ALLOWED))
        engine.setRule(
            AppRule(
                packageName = pkgYouTube,
                mode = AppMode.QUOTA,
                dailyMaxSessions = 2,
                minutesPerSession = 10,
                cooldownMinutes = 15,
                requireStartConfirmation = true
            )
        )
    }

    @Test
    fun alwaysAllowedLearningAppsArePermittedAndUnknownAppsLocked() {
        assertEquals(GuardDecision.Allow, engine.evaluatePackage(pkgJoyEnglish))
        assertEquals(GuardDecision.Allow, engine.evaluatePackage(pkgTranslate))

        val chromeDecision = engine.evaluatePackage(pkgChrome)
        assertTrue(chromeDecision is GuardDecision.Block)
        assertEquals(BlockReason.NOT_ALLOWED, (chromeDecision as GuardDecision.Block).reason)

        val settingsDecision = engine.evaluatePackage("com.android.settings")
        assertTrue(settingsDecision is GuardDecision.Block)
        assertEquals(BlockReason.SYSTEM_PROTECTED, (settingsDecision as GuardDecision.Block).reason)
    }

    @Test
    fun multiWindowSplitScreenWithBlockedAppTriggersBlock() {
        // Simulates Samsung Split Screen or YouTube PiP alongside Joy English
        val decision = engine.evaluateVisiblePackages(listOf(pkgJoyEnglish, pkgChrome))
        assertTrue(decision is GuardDecision.Block)
        assertEquals(pkgChrome, (decision as GuardDecision.Block).packageName)
    }

    @Test
    fun quotaAppZeroSessionsActsAsDefaultClosed() {
        engine.setRule(
            AppRule(
                packageName = pkgYouTube,
                mode = AppMode.QUOTA,
                dailyMaxSessions = 0,
                minutesPerSession = 10
            )
        )
        val decision = engine.evaluatePackage(pkgYouTube)
        assertTrue(decision is GuardDecision.Block)
        assertEquals(BlockReason.QUOTA_ZERO_CLOSED, (decision as GuardDecision.Block).reason)
    }

    @Test
    fun quotaFlowRequiresConfirmationDeductsOnStartAndCountsOnlyWhileVisibleAndScreenOn() {
        // 1. Initial tap asks for accidental-tap confirmation
        val firstEval = engine.evaluatePackage(pkgYouTube)
        assertTrue(firstEval is GuardDecision.RequireQuotaConfirmation)
        val confirm = firstEval as GuardDecision.RequireQuotaConfirmation
        assertEquals(2, confirm.remainingSessionsToday)
        assertEquals(10, confirm.minutesPerSession)

        // 2. Child confirms start -> deducts 1 session immediately
        assertTrue(engine.confirmStartQuotaSession(pkgYouTube))
        assertEquals(GuardDecision.Allow, engine.evaluatePackage(pkgYouTube))
        assertEquals(1, engine.getProgress(pkgYouTube).usedSessions)

        // 3. Screen off -> timer MUST NOT count down
        engine.tick(visiblePackages = setOf(pkgYouTube), isScreenInteractive = false, deltaSeconds = 300)
        assertEquals(600, engine.getProgress(pkgYouTube).activeSession?.remainingSeconds)

        // 4. Child switches away to Google Translate -> YouTube timer pauses & returning does NOT charge a 2nd session
        engine.tick(visiblePackages = setOf(pkgTranslate), isScreenInteractive = true, deltaSeconds = 120)
        assertEquals(600, engine.getProgress(pkgYouTube).activeSession?.remainingSeconds)
        assertEquals(GuardDecision.Allow, engine.evaluatePackage(pkgYouTube))
        assertEquals(1, engine.getProgress(pkgYouTube).usedSessions)

        // 5. Watch 545 seconds -> triggers 1-minute warning once (55s left)
        val warnTick = engine.tick(visiblePackages = setOf(pkgYouTube), isScreenInteractive = true, deltaSeconds = 545)
        assertEquals(1, warnTick.oneMinuteWarningPackages.size)
        assertEquals(55, engine.getProgress(pkgYouTube).activeSession?.remainingSeconds)

        // 6. Watch remaining 55 seconds -> expires and enters 15-minute cooldown
        val expireTick = engine.tick(visiblePackages = setOf(pkgYouTube), isScreenInteractive = true, deltaSeconds = 55)
        assertEquals(listOf(pkgYouTube), expireTick.expiredQuotaPackages)
        assertEquals(null, engine.getProgress(pkgYouTube).activeSession)

        // 7. Immediate re-open is blocked by cooldown
        val cooldownDecision = engine.evaluatePackage(pkgYouTube)
        assertTrue(cooldownDecision is GuardDecision.Block)
        assertEquals(BlockReason.IN_COOLDOWN, (cooldownDecision as GuardDecision.Block).reason)

        // 8. After 15 minutes pass, 2nd session confirmation is available
        clock.elapsedMs += 15 * 60_000L + 1_000L
        val secondEval = engine.evaluatePackage(pkgYouTube)
        assertTrue(secondEval is GuardDecision.RequireQuotaConfirmation)
        assertEquals(1, (secondEval as GuardDecision.RequireQuotaConfirmation).remainingSessionsToday)

        // 9. Complete 2nd session -> daily quota exhausted
        assertTrue(engine.confirmStartQuotaSession(pkgYouTube))
        engine.tick(visiblePackages = setOf(pkgYouTube), isScreenInteractive = true, deltaSeconds = 600)
        clock.elapsedMs += 20 * 60_000L
        val exhausted = engine.evaluatePackage(pkgYouTube)
        assertTrue(exhausted is GuardDecision.Block)
        assertEquals(BlockReason.DAILY_SESSIONS_EXHAUSTED, (exhausted as GuardDecision.Block).reason)
    }

    @Test
    fun backwardClockTamperingDoesNotResetQuotaButNextDayDoes() {
        assertTrue(engine.confirmStartQuotaSession(pkgYouTube))
        engine.tick(visiblePackages = setOf(pkgYouTube), isScreenInteractive = true, deltaSeconds = 600)
        assertEquals(1, engine.getProgress(pkgYouTube).usedSessions)

        // Tamper clock backward 2 days -> must NOT reset
        clock.epochDay -= 2
        assertEquals(1, engine.getProgress(pkgYouTube).usedSessions)

        // Advance genuinely to next day -> resets
        clock.epochDay = 20_001L
        assertEquals(0, engine.getProgress(pkgYouTube).usedSessions)
    }

    @Test
    fun temporaryParentGrantOverridesLockAndAutoRelocksAfterExpiry() {
        engine.grantTemporaryAccess(pkgChrome, durationMinutes = 15)
        assertEquals(GuardDecision.Allow, engine.evaluatePackage(pkgChrome))

        // 14m 30s later -> triggers 1-minute warning
        clock.elapsedMs += 14 * 60_000L + 30_000L
        val tickWarn = engine.tick(setOf(pkgChrome), isScreenInteractive = true, deltaSeconds = 1)
        assertEquals(1, tickWarn.oneMinuteWarningPackages.size)

        // Past 15m -> automatically locked back!
        clock.elapsedMs += 31_000L
        val tickExpire = engine.tick(setOf(pkgChrome), isScreenInteractive = true, deltaSeconds = 1)
        assertEquals(listOf(pkgChrome), tickExpire.expiredTempGrantPackages)
        assertTrue(engine.evaluatePackage(pkgChrome) is GuardDecision.Block)
    }

    @Test
    fun adultPauseAutoResumesOnScreenOff() {
        engine.startAdultPause(autoResumeOnScreenOff = true)
        assertEquals(GuardDecision.Allow, engine.evaluatePackage(pkgChrome))
        assertEquals(GuardDecision.Allow, engine.evaluatePackage("com.android.settings"))

        assertTrue(engine.onScreenOff())
        assertFalse(engine.adultPauseState.active)
        assertTrue(engine.evaluatePackage(pkgChrome) is GuardDecision.Block)
    }

    @Test
    fun bedtimeBlocksQuotaAppsAcrossMidnightButKeepsLearningAllowed() {
        engine.setBedtimeConfig(
            BedtimeConfig(enabled = true, startHour = 21, startMinute = 0, endHour = 7, endMinute = 0)
        )
        clock.hour = 22
        clock.minute = 30

        assertEquals(GuardDecision.Allow, engine.evaluatePackage(pkgJoyEnglish))
        val ytDecision = engine.evaluatePackage(pkgYouTube)
        assertTrue(ytDecision is GuardDecision.Block)
        assertEquals(BlockReason.BEDTIME_ACTIVE, (ytDecision as GuardDecision.Block).reason)

        // 06:59 still in bedtime
        clock.hour = 6
        clock.minute = 59
        assertTrue(engine.evaluatePackage(pkgYouTube) is GuardDecision.Block)

        // 07:00 out of bedtime
        clock.hour = 7
        clock.minute = 0
        assertTrue(engine.evaluatePackage(pkgYouTube) is GuardDecision.RequireQuotaConfirmation)
    }

    @Test
    fun accessibilityFloatingVolumeAndSPenOverlaysAreAlwaysExempt() {
        val visibleWithAssistant = listOf(
            pkgJoyEnglish,
            "com.samsung.accessibility",
            "com.google.android.marvin.talkback",
            "com.samsung.android.service.aircommand",
            "com.samsung.android.accessibility.assistant"
        )
        assertEquals(GuardDecision.Allow, engine.evaluateVisiblePackages(visibleWithAssistant))
    }
}
