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
        engine.setGuardEnabled(true)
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
    fun freshEngineDefaultsToGuardOffSoOnboardingNeverLocksOutSettings() {
        val freshEngine = GuardPolicyEngine(clock = clock)
        assertFalse(freshEngine.guardEnabled)
        assertEquals(GuardDecision.Allow, freshEngine.evaluatePackage("com.android.settings"))
        assertEquals(GuardDecision.Allow, freshEngine.evaluatePackage(pkgChrome))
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
        val firstEval = engine.evaluatePackage(pkgYouTube)
        assertTrue(firstEval is GuardDecision.RequireQuotaConfirmation)
        val confirm = firstEval as GuardDecision.RequireQuotaConfirmation
        assertEquals(2, confirm.remainingSessionsToday)
        assertEquals(10, confirm.minutesPerSession)

        assertTrue(engine.confirmStartQuotaSession(pkgYouTube))
        assertEquals(GuardDecision.Allow, engine.evaluatePackage(pkgYouTube))
        assertEquals(1, engine.getProgress(pkgYouTube).usedSessions)

        // Screen off -> timer pauses
        engine.tick(visiblePackages = setOf(pkgYouTube), isScreenInteractive = false, deltaSeconds = 300)
        assertEquals(600, engine.getProgress(pkgYouTube).activeSession?.remainingSeconds)

        // Switching to Google Translate pauses YouTube timer without charging a 2nd session
        engine.tick(visiblePackages = setOf(pkgTranslate), isScreenInteractive = true, deltaSeconds = 120)
        assertEquals(600, engine.getProgress(pkgYouTube).activeSession?.remainingSeconds)
        assertEquals(GuardDecision.Allow, engine.evaluatePackage(pkgYouTube))
        assertEquals(1, engine.getProgress(pkgYouTube).usedSessions)

        // Watch 545s -> 1-minute warning fires once
        val warnTick = engine.tick(visiblePackages = setOf(pkgYouTube), isScreenInteractive = true, deltaSeconds = 545)
        assertEquals(1, warnTick.oneMinuteWarningPackages.size)
        assertEquals(55, engine.getProgress(pkgYouTube).activeSession?.remainingSeconds)

        // Remaining 55s -> expires and enters 15-minute cooldown
        val expireTick = engine.tick(visiblePackages = setOf(pkgYouTube), isScreenInteractive = true, deltaSeconds = 55)
        assertEquals(listOf(pkgYouTube), expireTick.expiredQuotaPackages)
        assertEquals(null, engine.getProgress(pkgYouTube).activeSession)

        val cooldownDecision = engine.evaluatePackage(pkgYouTube)
        assertTrue(cooldownDecision is GuardDecision.Block)
        assertEquals(BlockReason.IN_COOLDOWN, (cooldownDecision as GuardDecision.Block).reason)

        // After 15 minutes pass, 2nd session confirmation is available
        clock.elapsedMs += 15 * 60_000L + 1_000L
        val secondEval = engine.evaluatePackage(pkgYouTube)
        assertTrue(secondEval is GuardDecision.RequireQuotaConfirmation)
        assertEquals(1, (secondEval as GuardDecision.RequireQuotaConfirmation).remainingSessionsToday)

        // Complete 2nd session -> daily quota exhausted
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

        clock.epochDay -= 2
        assertEquals(1, engine.getProgress(pkgYouTube).usedSessions)

        clock.epochDay = 20_001L
        assertEquals(0, engine.getProgress(pkgYouTube).usedSessions)
    }

    @Test
    fun temporaryParentGrantOverridesLockAndAutoRelocksAfterExpiry() {
        engine.grantTemporaryAccess(pkgChrome, durationMinutes = 15)
        assertEquals(GuardDecision.Allow, engine.evaluatePackage(pkgChrome))

        clock.elapsedMs += 14 * 60_000L + 30_000L
        val tickWarn = engine.tick(setOf(pkgChrome), isScreenInteractive = true, deltaSeconds = 1)
        assertEquals(1, tickWarn.oneMinuteWarningPackages.size)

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

        clock.hour = 6
        clock.minute = 59
        assertTrue(engine.evaluatePackage(pkgYouTube) is GuardDecision.Block)

        clock.hour = 7
        clock.minute = 0
        assertTrue(engine.evaluatePackage(pkgYouTube) is GuardDecision.RequireQuotaConfirmation)
    }

    @Test
    fun androidSystemAccessibilityAndDynamicNonLauncherComponentsAreExemptWhileProtectedStayLocked() {
        engine.updateDynamicExemptPackages(
            setOf(
                "com.samsung.android.nowbar.helper",
                "com.android.settings" // Should still be stripped because it's in PROTECTED_SYSTEM_PACKAGES
            )
        )

        val visibleWithHelpers = listOf(
            pkgJoyEnglish,
            "android",
            "com.samsung.accessibility",
            "com.google.android.marvin.talkback",
            "com.samsung.android.service.aircommand",
            "com.samsung.android.accessibility.assistant",
            "com.samsung.android.nowbar.helper"
        )
        assertEquals(GuardDecision.Allow, engine.evaluateVisiblePackages(visibleWithHelpers))

        // Settings must remain protected even if passed in dynamic exempt set
        assertTrue(engine.evaluatePackage("com.android.settings") is GuardDecision.Block)
    }

    @Test
    fun parentSetupGraceAllowsSettingsTemporarilyAndExpires() {
        assertTrue(engine.evaluatePackage("com.android.settings") is GuardDecision.Block)

        engine.grantParentSetupGrace(durationMinutes = 3)
        assertEquals(GuardDecision.Allow, engine.evaluatePackage("com.android.settings"))
        // Other entertainment/browser apps remain locked during settings grace!
        assertTrue(engine.evaluatePackage(pkgChrome) is GuardDecision.Block)

        clock.elapsedMs += 3 * 60_000L + 1_000L
        assertTrue(engine.evaluatePackage("com.android.settings") is GuardDecision.Block)
    }

    @Test
    fun loopCircuitBreakerTripsOnRapidOverlayLoopWithoutTrippingNormalChildTaps() {
        val stuckOverlayPkg = "com.vendor.unknown.floatingbar"

        // Normal child taps (spaced 1.5s apart, 4 taps = 4.5s) -> must NOT trip breaker
        repeat(4) {
            assertFalse(engine.recordBlockAndCheckCircuitBreaker(pkgChrome))
            clock.elapsedMs += 1_500L
        }
        assertFalse(engine.isCircuitBreakerActive(pkgChrome))
        assertTrue(engine.evaluatePackage(pkgChrome) is GuardDecision.Block)

        // Unclosable overlay loop: 6 blocks in 1.25s -> MUST trip breaker and exempt for 60s!
        var tripped = false
        repeat(6) {
            tripped = engine.recordBlockAndCheckCircuitBreaker(stuckOverlayPkg)
            clock.elapsedMs += 250L
        }
        assertTrue(tripped)
        assertTrue(engine.isCircuitBreakerActive(stuckOverlayPkg))
        assertEquals(GuardDecision.Allow, engine.evaluatePackage(stuckOverlayPkg))

        // After 60 seconds, breaker resets automatically
        clock.elapsedMs += 61_000L
        assertFalse(engine.isCircuitBreakerActive(stuckOverlayPkg))
        assertTrue(engine.evaluatePackage(stuckOverlayPkg) is GuardDecision.Block)
    }
}
