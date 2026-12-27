package com.kidstablet.guard.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kidstablet.guard.core.model.AppMode
import com.kidstablet.guard.core.model.AppRule
import com.kidstablet.guard.data.GuardStateRepository
import com.kidstablet.guard.data.GuardUiSnapshot
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun UsageLogScreen(
    snapshot: GuardUiSnapshot,
    repository: GuardStateRepository
) {
    val timeFormatter = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. Blocked Attempts Log (with 1-tap Allow shortcut for helper apps!)
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White)
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Text(
                    text = "今日攔截紀錄（${snapshot.todayBlockEvents.size} 次）",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "若學習程式呼叫了必要輔助工具而被誤擋，可直接點右側「改為永遠開放」。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))

                if (snapshot.todayBlockEvents.isEmpty()) {
                    Text(
                        text = "今日尚無被攔截的嘗試，非常專心！",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    snapshot.todayBlockEvents.take(30).forEachIndexed { index, record ->
                        if (index > 0) HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                        val alreadyAllowed = snapshot.rules[record.packageName]?.mode == AppMode.ALWAYS_ALLOWED
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${timeFormatter.format(Date(record.timestampMs))}  ${record.appLabel}",
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = record.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (!alreadyAllowed) {
                                OutlinedButton(
                                    onClick = {
                                        repository.updateRule(
                                            AppRule(
                                                packageName = record.packageName,
                                                mode = AppMode.ALWAYS_ALLOWED
                                            )
                                        )
                                    },
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text("改為永遠開放")
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Today's App Usage Breakdown
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White)
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Text(
                    text = "今日各應用程式停留時間",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(12.dp))

                if (snapshot.todayUsageRecords.isEmpty()) {
                    Text(
                        text = "今日尚無紀錄。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    snapshot.todayUsageRecords.forEachIndexed { idx, usage ->
                        if (idx > 0) HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                        val mins = usage.totalSeconds / 60
                        val secs = usage.totalSeconds % 60
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(usage.appLabel, fontWeight = FontWeight.SemiBold)
                                if (usage.usedSessions > 0) {
                                    Text(
                                        text = "配額已消耗 ${usage.usedSessions} 次",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Text(
                                text = "${mins}分 ${secs}秒",
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }
}
