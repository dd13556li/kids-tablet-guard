package com.kidstablet.guard.ui.screens

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kidstablet.guard.core.model.AppMode
import com.kidstablet.guard.core.model.BedtimeConfig
import com.kidstablet.guard.core.util.PermissionHealth
import com.kidstablet.guard.data.GuardStateRepository
import com.kidstablet.guard.data.GuardUiSnapshot
import com.kidstablet.guard.data.InstalledAppInfo
import com.kidstablet.guard.ui.theme.GuardDangerBg
import com.kidstablet.guard.ui.theme.GuardDangerText
import com.kidstablet.guard.ui.theme.GuardPrimaryContainer
import com.kidstablet.guard.ui.theme.GuardSecondary
import com.kidstablet.guard.ui.theme.GuardSecondaryContainer
import com.kidstablet.guard.ui.theme.GuardWarningBg
import com.kidstablet.guard.ui.theme.GuardWarningText
import kotlin.math.ceil

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(
    snapshot: GuardUiSnapshot,
    installedApps: List<InstalledAppInfo>,
    permissionHealth: PermissionHealth,
    repository: GuardStateRepository,
    onOpenPermissions: () -> Unit,
    onNavigateToRules: () -> Unit,
    onNavigateToLogs: () -> Unit
) {
    val labelMap = remember(installedApps) { installedApps.associate { it.packageName to it.label } }

    // Highlight quota/entertainment apps for 1-tap post-study temporary grant
    val quickGrantApps = remember(installedApps, snapshot.rules) {
        installedApps.filter { app ->
            val rule = snapshot.rules[app.packageName]
            rule?.mode == AppMode.QUOTA || app.isPopularEntertainment
        }.take(6)
    }

    val alwaysAllowedCount = snapshot.rules.values.count { it.mode == AppMode.ALWAYS_ALLOWED }
    val quotaCount = snapshot.rules.values.count { it.mode == AppMode.QUOTA }
    val totalLearningSec = snapshot.todayUsageRecords
        .filter { snapshot.rules[it.packageName]?.mode == AppMode.ALWAYS_ALLOWED }
        .sumOf { it.totalSeconds }
    val totalBlockedToday = snapshot.todayBlockEvents.size

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. Permission Warning Banner if core permissions are off
        if (!permissionHealth.coreReady) {
            Card(
                colors = CardDefaults.cardColors(containerColor = GuardDangerBg),
                shape = RoundedCornerShape(16.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = GuardDangerText)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("核心守護權限尚未完整開啟", fontWeight = FontWeight.Bold, color = GuardDangerText)
                        Text(
                            "請先開啟「無障礙服務」與「電池不受限制」，攔截功能才會生效。",
                            style = MaterialTheme.typography.bodySmall,
                            color = GuardDangerText
                        )
                    }
                    Button(
                        onClick = onOpenPermissions,
                        colors = ButtonDefaults.buttonColors(containerColor = GuardDangerText)
                    ) {
                        Text("前往設定")
                    }
                }
            }
        }

        // 2. Master Guard Switch Card
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(
                containerColor = if (snapshot.guardEnabled && !snapshot.adultPauseState.active) {
                    GuardPrimaryContainer
                } else {
                    GuardWarningBg
                }
            )
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Shield,
                        contentDescription = null,
                        tint = if (snapshot.guardEnabled && !snapshot.adultPauseState.active) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            GuardWarningText
                        }
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        val statusHeadline = when {
                            !snapshot.guardEnabled -> "學習守護待機中（尚未啟動）"
                            snapshot.adultPauseState.active -> "大人使用模式（守護暫停中）"
                            else -> "學習守護運作中"
                        }
                        val statusDetail = when {
                            !snapshot.guardEnabled -> "請先至「應用規則」確認佳音英語、Google 翻譯為永遠開放，再點下方開啟守護"
                            snapshot.adultPauseState.active && snapshot.adultPauseState.autoResumeOnScreenOff ->
                                "關閉平板螢幕並鎖屏後，將自動恢復守護"
                            snapshot.adultPauseState.active -> "暫停期間不攔截任何應用程式"
                            else -> "永遠開放 $alwaysAllowedCount 個學習程式｜配額管制 $quotaCount 個｜其餘預設鎖定"
                        }
                        Text(statusHeadline, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text(statusDetail, style = MaterialTheme.typography.bodyMedium)
                    }
                    Switch(
                        checked = snapshot.guardEnabled,
                        onCheckedChange = { repository.setGuardEnabled(it) }
                    )
                }

                if (!snapshot.guardEnabled && permissionHealth.coreReady) {
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { repository.setGuardEnabled(true) },
                            colors = ButtonDefaults.buttonColors(containerColor = GuardSecondary),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("確認無誤，開始啟動學習守護", fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = onNavigateToRules,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("先檢查允許清單")
                        }
                    }
                }
            }
        }

        // 3. Today's Summary Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SummaryStatCard(
                label = "今日學習使用",
                value = "${totalLearningSec / 60} 分鐘",
                modifier = Modifier.weight(1f),
                onClick = onNavigateToLogs
            )
            SummaryStatCard(
                label = "今日攔截次數",
                value = "$totalBlockedToday 次",
                modifier = Modifier.weight(1f),
                onClick = onNavigateToLogs
            )
            SummaryStatCard(
                label = "永遠開放清單",
                value = "$alwaysAllowedCount 個",
                modifier = Modifier.weight(1f),
                onClick = onNavigateToRules
            )
        }

        // 4. Adult Pause Mode Card (Shared Tablet Convenience)
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White)
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.LockOpen, contentDescription = null, tint = GuardSecondary)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "大人共用暫停模式",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "家長自己要使用平板或系統設定時可一鍵暫停守護，關閉螢幕後自動鎖回，不怕忘記開回來。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                if (snapshot.adultPauseState.active) {
                    Button(
                        onClick = { repository.stopAdultPause() },
                        colors = ButtonDefaults.buttonColors(containerColor = GuardSecondary),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("立即恢復學習守護")
                    }
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = { repository.startAdultPause(autoResumeOnScreenOff = true) },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("暫停守護（關螢幕自動恢復）")
                        }
                        OutlinedButton(
                            onClick = {
                                repository.startAdultPause(autoResumeOnScreenOff = true, durationMinutes = 60)
                            },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("暫停 60 分鐘")
                        }
                    }
                }
            }
        }

        // 5. Active Temporary Grants & One-Tap Post-Study Unlock
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White)
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Text(
                    "學完一鍵「臨時放行」",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "不改動原本「預設關閉」規則，直接放行指定分鐘數，時間到自動鎖回。（也可在攔截畫面直接按電源鍵指紋放行）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Active grants list
                if (snapshot.activeTempGrants.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    val nowMs = SystemClock.elapsedRealtime()
                    snapshot.activeTempGrants.values.forEach { grant ->
                        val remainMin = ceil((grant.expiresAtElapsedMs - nowMs).coerceAtLeast(0L) / 60_000.0).toInt()
                        val appName = labelMap[grant.packageName] ?: repository.appsRepository.getAppLabel(grant.packageName)
                        Card(
                            colors = CardDefaults.cardColors(containerColor = GuardSecondaryContainer),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "$appName 臨時放行中（剩約 $remainMin 分鐘）",
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { repository.revokeTemporaryAccess(grant.packageName) }) {
                                    Text("立即收回", color = GuardDangerText)
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                if (quickGrantApps.isEmpty()) {
                    Text(
                        text = "請至「應用規則」分頁將 YouTube、抖音等設為配額模式，便會顯示於此處快速放行。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    quickGrantApps.forEachIndexed { idx, app ->
                        if (idx > 0) HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                        val rule = snapshot.rules[app.packageName]
                        val progress = snapshot.dailyProgress[app.packageName]
                        val statusSub = if (rule?.mode == AppMode.QUOTA) {
                            if (rule.dailyMaxSessions == 0) {
                                "預設關閉（0 次）"
                            } else {
                                "每日 ${rule.dailyMaxSessions} 次 × ${rule.minutesPerSession} 分（今日已用 ${progress?.usedSessions ?: 0} 次）"
                            }
                        } else {
                            "目前鎖定"
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(app.label, fontWeight = FontWeight.SemiBold)
                                Text(
                                    statusSub,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(10, 15, 30).forEach { mins ->
                                    FilledTonalButton(
                                        onClick = { repository.grantTemporaryAccess(app.packageName, mins) },
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Text("${mins}分")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 6. Bedtime Quiet Hours Card
        val bedtime = snapshot.bedtimeConfig
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White)
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Bedtime, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("晚間就寢禁區", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "禁區內所有娛樂配額 App 暫停開放（%02d:%02d – %02d:%02d）".format(
                                bedtime.startHour,
                                bedtime.startMinute,
                                bedtime.endHour,
                                bedtime.endMinute
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = bedtime.enabled,
                        onCheckedChange = { enabled ->
                            repository.setBedtimeConfig(bedtime.copy(enabled = enabled))
                        }
                    )
                }
                if (bedtime.enabled) {
                    Spacer(Modifier.height(10.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            "20:30–07:00" to BedtimeConfig(true, 20, 30, 7, 0),
                            "21:00–07:00" to BedtimeConfig(true, 21, 0, 7, 0),
                            "21:30–07:00" to BedtimeConfig(true, 21, 30, 7, 0),
                            "22:00–07:00" to BedtimeConfig(true, 22, 0, 7, 0)
                        ).forEach { (label, preset) ->
                            val selected = bedtime.startHour == preset.startHour && bedtime.startMinute == preset.startMinute
                            if (selected) {
                                Button(onClick = { repository.setBedtimeConfig(preset) }) { Text(label) }
                            } else {
                                OutlinedButton(onClick = { repository.setBedtimeConfig(preset) }) { Text(label) }
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun SummaryStatCard(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
    }
}
