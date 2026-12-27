package com.kidstablet.guard.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kidstablet.guard.core.model.AppMode
import com.kidstablet.guard.core.model.AppRule
import com.kidstablet.guard.data.GuardStateRepository
import com.kidstablet.guard.data.GuardUiSnapshot
import com.kidstablet.guard.data.InstalledAppInfo
import com.kidstablet.guard.ui.theme.GuardDangerBg
import com.kidstablet.guard.ui.theme.GuardDangerText
import com.kidstablet.guard.ui.theme.GuardSecondary
import com.kidstablet.guard.ui.theme.GuardSecondaryContainer
import com.kidstablet.guard.ui.theme.GuardWarningBg
import com.kidstablet.guard.ui.theme.GuardWarningText

private enum class RuleFilter(val label: String) {
    ALL("全部"),
    ALLOWED("永遠開放"),
    QUOTA("每日配額"),
    LOCKED("已鎖定"),
    SYSTEM("系統防護")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppRulesScreen(
    snapshot: GuardUiSnapshot,
    installedApps: List<InstalledAppInfo>,
    repository: GuardStateRepository
) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(RuleFilter.ALL) }
    var editingApp by remember { mutableStateOf<InstalledAppInfo?>(null) }

    val filteredApps = remember(installedApps, snapshot.rules, query, filter) {
        installedApps.filter { app ->
            val rule = snapshot.rules[app.packageName] ?: AppRule(app.packageName, AppMode.LOCKED)
            val matchesQuery = query.isBlank() ||
                app.label.contains(query, ignoreCase = true) ||
                app.packageName.contains(query, ignoreCase = true)
            val matchesFilter = when (filter) {
                RuleFilter.ALL -> true
                RuleFilter.ALLOWED -> rule.mode == AppMode.ALWAYS_ALLOWED
                RuleFilter.QUOTA -> rule.mode == AppMode.QUOTA
                RuleFilter.LOCKED -> rule.mode == AppMode.LOCKED && !app.isSystemProtected
                RuleFilter.SYSTEM -> app.isSystemProtected
            }
            matchesQuery && matchesFilter
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 14.dp)
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("搜尋應用程式（例如 佳音、翻譯、YouTube、抖音）") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(10.dp))

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RuleFilter.entries.forEach { item ->
                FilterChip(
                    selected = filter == item,
                    onClick = { filter = item },
                    label = { Text(item.label) }
                )
            }
        }
        Spacer(Modifier.height(10.dp))

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(filteredApps, key = { it.packageName }) { app ->
                val rule = snapshot.rules[app.packageName] ?: AppRule(app.packageName, AppMode.LOCKED)
                val progress = snapshot.dailyProgress[app.packageName]
                AppRuleRowCard(
                    app = app,
                    rule = rule,
                    usedSessionsToday = progress?.usedSessions ?: 0,
                    iconProvider = { repository.appsRepository.getAppIcon(app.packageName) },
                    onClick = { editingApp = app }
                )
            }
        }
    }

    editingApp?.let { targetApp ->
        val existingRule = snapshot.rules[targetApp.packageName]
            ?: AppRule(targetApp.packageName, AppMode.LOCKED)
        val usedToday = snapshot.dailyProgress[targetApp.packageName]?.usedSessions ?: 0
        RuleEditorDialog(
            app = targetApp,
            initialRule = existingRule,
            usedSessionsToday = usedToday,
            onDismiss = { editingApp = null },
            onSave = { updated ->
                repository.updateRule(updated)
                editingApp = null
            },
            onResetToday = {
                repository.resetTodayProgress(targetApp.packageName)
            },
            onTempGrant = { mins ->
                repository.grantTemporaryAccess(targetApp.packageName, mins)
                editingApp = null
            }
        )
    }
}

@Composable
private fun AppRuleRowCard(
    app: InstalledAppInfo,
    rule: AppRule,
    usedSessionsToday: Int,
    iconProvider: () -> Drawable?,
    onClick: () -> Unit
) {
    val iconBitmap = remember(app.packageName) { iconProvider()?.toImageBitmap() }
    val (badgeText, badgeBg, badgeFg) = when (rule.mode) {
        AppMode.ALWAYS_ALLOWED -> Triple("永遠開放", GuardSecondaryContainer, GuardSecondary)
        AppMode.QUOTA -> {
            if (rule.dailyMaxSessions == 0) {
                Triple("配額：預設關閉", GuardWarningBg, GuardWarningText)
            } else {
                Triple(
                    "每日 ${rule.dailyMaxSessions} 次×${rule.minutesPerSession} 分（已用 $usedSessionsToday）",
                    GuardWarningBg,
                    GuardWarningText
                )
            }
        }
        AppMode.LOCKED -> Triple(
            if (app.isSystemProtected) "系統保護鎖定" else "已鎖定",
            GuardDangerBg,
            GuardDangerText
        )
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (iconBitmap != null) {
                Image(
                    bitmap = iconBitmap,
                    contentDescription = app.label,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFFE2E8F0)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(app.label.take(1), fontWeight = FontWeight.Bold)
                }
            }

            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(app.label, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
                Text(
                    app.packageName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = badgeText,
                color = badgeFg,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .background(badgeBg, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RuleEditorDialog(
    app: InstalledAppInfo,
    initialRule: AppRule,
    usedSessionsToday: Int,
    onDismiss: () -> Unit,
    onSave: (AppRule) -> Unit,
    onResetToday: () -> Unit,
    onTempGrant: (Int) -> Unit
) {
    var mode by remember { mutableStateOf(initialRule.mode) }
    var dailyMaxSessions by remember { mutableIntStateOf(initialRule.dailyMaxSessions) }
    var minutesPerSession by remember { mutableIntStateOf(initialRule.minutesPerSession) }
    var cooldownMinutes by remember { mutableIntStateOf(initialRule.cooldownMinutes) }
    var requireConfirm by remember { mutableStateOf(initialRule.requireStartConfirmation) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("設定：${app.label}", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("選擇管制模式", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = mode == AppMode.ALWAYS_ALLOWED,
                        onClick = { mode = AppMode.ALWAYS_ALLOWED },
                        label = { Text("🟢 永遠開放") }
                    )
                    FilterChip(
                        selected = mode == AppMode.QUOTA,
                        onClick = { mode = AppMode.QUOTA },
                        label = { Text("🟡 每日配額") }
                    )
                    FilterChip(
                        selected = mode == AppMode.LOCKED,
                        onClick = { mode = AppMode.LOCKED },
                        label = { Text("🔴 完全鎖定") }
                    )
                }

                if (mode == AppMode.QUOTA) {
                    Text(
                        text = "每日最多開啟次數（設為 0 ＝ 預設關閉，需由家長臨時放行）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedButton(onClick = { if (dailyMaxSessions > 0) dailyMaxSessions-- }) { Text("－") }
                        Text(
                            text = if (dailyMaxSessions == 0) "0 次（預設關閉）" else "$dailyMaxSessions 次 / 天",
                            fontWeight = FontWeight.Bold
                        )
                        OutlinedButton(onClick = { if (dailyMaxSessions < 10) dailyMaxSessions++ }) { Text("＋") }
                    }

                    Text("每次可使用分鐘數", style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(5, 10, 15, 20, 30, 45).forEach { mins ->
                            FilterChip(
                                selected = minutesPerSession == mins,
                                onClick = { minutesPerSession = mins },
                                label = { Text("${mins}分") }
                            )
                        }
                    }

                    Text("兩次之間的冷卻間隔", style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0, 15, 30, 60).forEach { cd ->
                            FilterChip(
                                selected = cooldownMinutes == cd,
                                onClick = { cooldownMinutes = cd },
                                label = { Text(if (cd == 0) "不冷卻" else "${cd}分") }
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("開啟前跳防誤觸確認視窗", modifier = Modifier.weight(1f))
                        Switch(checked = requireConfirm, onCheckedChange = { requireConfirm = it })
                    }

                    if (usedSessionsToday > 0) {
                        TextButton(onClick = onResetToday) {
                            Text("重置今日已用次數（目前 $usedSessionsToday 次）")
                        }
                    }
                }

                if (mode != AppMode.ALWAYS_ALLOWED) {
                    Text("或立即臨時放行（不改變上方永久設定）：", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(10, 15, 30).forEach { mins ->
                            OutlinedButton(onClick = { onTempGrant(mins) }) {
                                Text("開 ${mins}分")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        AppRule(
                            packageName = app.packageName,
                            mode = mode,
                            dailyMaxSessions = dailyMaxSessions,
                            minutesPerSession = minutesPerSession,
                            cooldownMinutes = cooldownMinutes,
                            requireStartConfirmation = requireConfirm
                        )
                    )
                }
            ) {
                Text("儲存規則")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

private fun Drawable.toImageBitmap(): ImageBitmap {
    if (this is BitmapDrawable && bitmap != null) {
        return bitmap.asImageBitmap()
    }
    val w = intrinsicWidth.takeIf { it > 0 } ?: 96
    val h = intrinsicHeight.takeIf { it > 0 } ?: 96
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    setBounds(0, 0, canvas.width, canvas.height)
    draw(canvas)
    return bmp.asImageBitmap()
}
