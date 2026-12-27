package com.kidstablet.guard.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.kidstablet.guard.GuardApplication
import com.kidstablet.guard.R
import com.kidstablet.guard.core.model.ActiveCountdownSummary
import com.kidstablet.guard.core.util.PermissionChecker
import com.kidstablet.guard.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Persistent foreground service keeping countdowns accurate on Samsung One UI,
 * providing UsageStatsManager fallback detection, 1-minute expiry notifications,
 * and automatic re-arming of Adult Pause mode when the tablet screen turns off.
 */
class GuardForegroundService : Service() {

    companion object {
        private const val CHANNEL_STATUS = "guard_status_channel"
        private const val CHANNEL_WARNING = "guard_warning_channel"
        private const val NOTIFICATION_ID_STATUS = 1001
        private const val NOTIFICATION_ID_WARNING = 1002

        fun start(context: Context) {
            val intent = Intent(context, GuardForegroundService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var tickerJob: Job? = null
    private var lastStatusText: String = ""

    private val app: GuardApplication
        get() = application as GuardApplication

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    GuardAccessibilityService.activeInstance?.dismissOverlay()
                    val rearmed = app.stateRepository.onScreenOff()
                    if (rearmed) {
                        updateStatusNotification("螢幕已關閉，已自動恢復學習守護")
                    }
                }
                Intent.ACTION_SCREEN_ON -> {
                    GuardAccessibilityService.activeInstance?.enforceNow()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()

        val initialNotification = buildStatusNotification("學習守護背景運行中")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID_STATUS,
                initialNotification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID_STATUS, initialNotification)
        }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        ContextCompat.registerReceiver(this, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

        startTickerLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        runCatching { unregisterReceiver(screenReceiver) }
        tickerJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startTickerLoop() {
        tickerJob?.cancel()
        tickerJob = serviceScope.launch {
            val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            while (isActive) {
                delay(1000L)
                val isInteractive = powerManager.isInteractive
                val visiblePackages = detectVisiblePackages(isInteractive)
                val tickResult = app.stateRepository.tick(
                    visiblePackages = visiblePackages,
                    isScreenInteractive = isInteractive,
                    deltaSeconds = 1
                )

                // Post gentle 1-minute countdown warning
                tickResult.oneMinuteWarningPackages.forEach { (pkg, remainSec) ->
                    val label = app.appsRepository.getAppLabel(pkg)
                    postOneMinuteWarning(label, remainSec)
                }

                // Immediately enforce whenever a quota, temp grant, or adult pause expires
                val needImmediateEnforce =
                    tickResult.expiredQuotaPackages.isNotEmpty() ||
                        tickResult.expiredTempGrantPackages.isNotEmpty() ||
                        tickResult.adultPauseExpired

                if (needImmediateEnforce && isInteractive) {
                    GuardAccessibilityService.activeInstance?.enforceNow()
                }

                // Update persistent notification text only when text changes
                val statusText = formatStatusText(tickResult.activeCountdownSummary)
                if (statusText != lastStatusText) {
                    lastStatusText = statusText
                    updateStatusNotification(statusText)
                }
            }
        }
    }

    private fun detectVisiblePackages(isInteractive: Boolean): Set<String> {
        if (!isInteractive) return emptySet()

        val accessibility = GuardAccessibilityService.activeInstance
        if (accessibility != null) {
            val packages = accessibility.collectVisiblePackages()
            if (packages.isNotEmpty()) return packages
        }

        // Fallback via UsageStatsManager if AccessibilityService is temporarily unavailable
        if (PermissionChecker.hasUsageStatsPermission(this)) {
            val topPkg = queryTopPackageViaUsageStats()
            if (!topPkg.isNullOrBlank()) return setOf(topPkg)
        }
        return emptySet()
    }

    private fun queryTopPackageViaUsageStats(): String? {
        val usm = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return null
        val endTime = System.currentTimeMillis()
        val startTime = endTime - 15_000L
        val events = usm.queryEvents(startTime, endTime)
        val event = UsageEvents.Event()
        var latestPkg: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED) {
                latestPkg = event.packageName
            }
        }
        return latestPkg
    }

    private fun formatStatusText(countdown: ActiveCountdownSummary?): String {
        val snapshot = app.stateRepository.uiState.value
        if (!snapshot.guardEnabled) {
            return "守護已暫停（家長手動關閉）"
        }
        if (snapshot.adultPauseState.active) {
            return if (snapshot.adultPauseState.autoResumeOnScreenOff) {
                "大人使用模式中（關閉螢幕將自動恢復守護）"
            } else {
                "大人使用模式中（守護暫停）"
            }
        }
        if (countdown != null) {
            val label = app.appsRepository.getAppLabel(countdown.packageName)
            val mins = countdown.remainingSeconds / 60
            val secs = countdown.remainingSeconds % 60
            val prefix = if (countdown.isTempGrant) "臨時放行" else "配額倒數"
            return "$prefix：$label 剩餘 %02d:%02d".format(mins, secs)
        }
        return "學習守護運行中"
    }

    private fun createNotificationChannels() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val statusChannel = NotificationChannel(
            CHANNEL_STATUS,
            "學習守護常駐狀態",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "顯示目前學習守護與配額倒數狀態"
            setShowBadge(false)
        }

        val warningChannel = NotificationChannel(
            CHANNEL_WARNING,
            "倒數結束提醒",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "應用程式配額或臨時放行剩下最後 1 分鐘時提醒"
        }

        nm.createNotificationChannel(statusChannel)
        nm.createNotificationChannel(warningChannel)
    }

    private fun buildStatusNotification(contentText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_stat_guard)
            .setContentTitle("學習守護")
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun updateStatusNotification(contentText: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID_STATUS, buildStatusNotification(contentText))
    }

    private fun postOneMinuteWarning(appLabel: String, remainSeconds: Int) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notification = NotificationCompat.Builder(this, CHANNEL_WARNING)
            .setSmallIcon(R.drawable.ic_stat_guard)
            .setContentTitle("時間快到了喔！")
            .setContentText("$appLabel 還剩約 $remainSeconds 秒，請準備收尾")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIFICATION_ID_WARNING, notification)
    }
}
