package com.kidstablet.guard.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kidstablet.guard.core.security.ParentAuthManager
import com.kidstablet.guard.core.security.PinHasher
import com.kidstablet.guard.core.util.PermissionChecker
import com.kidstablet.guard.service.GuardForegroundService
import com.kidstablet.guard.ui.components.PinPadPanel
import com.kidstablet.guard.ui.theme.GuardPrimaryContainer
import com.kidstablet.guard.ui.theme.GuardSecondary
import com.kidstablet.guard.ui.theme.GuardWarningBg
import com.kidstablet.guard.ui.theme.GuardWarningText

@Composable
fun OnboardingScreen(
    authManager: ParentAuthManager,
    onlyPermissionStep: Boolean = false,
    onLaunchingSystemSettings: () -> Unit = {},
    onCompleted: () -> Unit
) {
    var step by remember { mutableIntStateOf(if (onlyPermissionStep) 2 else 0) }
    var firstPin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var isConfirmingPin by remember { mutableStateOf(false) }
    var pinError by remember { mutableStateOf<String?>(null) }
    var generatedRecoveryCode by remember { mutableStateOf("") }
    var recoveryAcknowledged by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        when (step) {
            0 -> {
                Spacer(Modifier.height(16.dp))
                Text(
                    text = "歡迎使用「學習守護」",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "步驟 1 / 3：設定家長自訂密碼（4～6 位數）",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(18.dp))

                PinPadPanel(
                    title = if (!isConfirmingPin) "輸入新家長 PIN 碼" else "請再輸入一次確認",
                    subtitle = if (!isConfirmingPin) "預設顯示數字方便核對，未來亦支援指紋解鎖" else "確認兩次輸入的數字完全相同",
                    pin = if (!isConfirmingPin) firstPin else confirmPin,
                    errorText = pinError,
                    allowToggleVisibility = true,
                    onPinChange = { value ->
                        pinError = null
                        if (!isConfirmingPin) firstPin = value else confirmPin = value
                    },
                    onSubmit = {
                        if (!isConfirmingPin) {
                            if (!PinHasher.isValidPinFormat(firstPin)) {
                                pinError = "請輸入 4 到 6 位數字"
                            } else {
                                isConfirmingPin = true
                            }
                        } else {
                            if (confirmPin != firstPin) {
                                pinError = "兩次密碼不一致，請重新輸入"
                                confirmPin = ""
                                isConfirmingPin = false
                                firstPin = ""
                            } else {
                                runCatching {
                                    authManager.setupInitialPin(firstPin)
                                }.onSuccess { recovery ->
                                    generatedRecoveryCode = recovery
                                    step = 1
                                }.onFailure { err ->
                                    pinError = err.message ?: "密碼儲存失敗，請重試"
                                }
                            }
                        }
                    }
                )
            }

            1 -> {
                Spacer(Modifier.height(24.dp))
                Card(
                    modifier = Modifier.widthIn(max = 520.dp),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White)
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "步驟 2 / 3：保存離線救援碼",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "如果未來忘記家長 PIN 碼，這組一次性書面救援碼可用於重設密碼。請用手機拍下或抄寫保存（不要存在小孩看得到的相簿裡）。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(20.dp))
                        Text(
                            text = generatedRecoveryCode,
                            fontSize = 32.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .background(GuardPrimaryContainer, RoundedCornerShape(14.dp))
                                .padding(horizontal = 28.dp, vertical = 16.dp)
                        )
                        Spacer(Modifier.height(20.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Checkbox(
                                checked = recoveryAcknowledged,
                                onCheckedChange = { recoveryAcknowledged = it }
                            )
                            Text("我已妥善抄寫或用自己的手機拍下這組救援碼")
                        }
                        Spacer(Modifier.height(16.dp))
                        Button(
                            onClick = { step = 2 },
                            enabled = recoveryAcknowledged,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text("下一步：開啟三星平板守護權限")
                        }
                    }
                }
            }

            else -> {
                SamsungPermissionChecklistContent(
                    showStepHeader = !onlyPermissionStep,
                    onLaunchingSystemSettings = onLaunchingSystemSettings,
                    onDone = {
                        authManager.setOnboardingDone(true)
                        onCompleted()
                    }
                )
            }
        }
    }
}

@Composable
fun SamsungPermissionChecklistContent(
    showStepHeader: Boolean,
    onLaunchingSystemSettings: () -> Unit,
    onDone: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var health by remember { mutableStateOf(PermissionChecker.inspect(context)) }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        health = PermissionChecker.inspect(context)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                health = PermissionChecker.inspect(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun openSystemSettings(launch: () -> Unit) {
        onLaunchingSystemSettings()
        runCatching(launch)
    }

    Column(
        modifier = Modifier.widthIn(max = 680.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = if (showStepHeader) "步驟 3 / 3：Samsung 平板權限設定" else "Samsung 平板權限檢查清單",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "設定期間「學習守護」維持待機不攔截，不會反鎖系統設定；進入主控台核對規則後再由您手動啟用守護。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // Samsung One UI Restricted Settings callout
        if (!health.accessibilityEnabled) {
            Card(
                colors = CardDefaults.cardColors(containerColor = GuardWarningBg),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "三星 One UI 小提示：如果無障礙開關呈灰色無法點擊",
                        fontWeight = FontWeight.Bold,
                        color = GuardWarningText
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "1. 先點下方「開啟應用程式資訊」→ 點右上角「⋮」→ 選「允許受限制的設定」（指紋驗證）\n2. 接著點「前往無障礙設定」→「已安裝的應用程式」→ 開啟「學習守護」",
                        style = MaterialTheme.typography.bodySmall,
                        color = GuardWarningText
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = {
                            openSystemSettings {
                                context.startActivity(PermissionChecker.appDetailsIntent(context))
                            }
                        }
                    ) {
                        Text("開啟應用程式資訊（解鎖受限制的設定）")
                    }
                }
            }
        }

        PermissionItemCard(
            title = "1. 無障礙背景視窗守護（核心必開）",
            description = "即時偵測未開放 App、分割畫面與子母畫面，不會影響三星協助工具浮動音量選單。",
            granted = health.accessibilityEnabled,
            actionText = "前往無障礙設定",
            onAction = {
                openSystemSettings {
                    context.startActivity(PermissionChecker.accessibilitySettingsIntent())
                }
            }
        )

        PermissionItemCard(
            title = "2. 電池設為「不受限制」（核心必開）",
            description = "防止三星 One UI 省電機制在背景關閉倒數計時器。",
            granted = health.batteryUnrestricted,
            actionText = "開啟電池豁免",
            onAction = {
                openSystemSettings {
                    context.startActivity(PermissionChecker.batteryOptimizationIntent(context))
                }
            }
        )

        PermissionItemCard(
            title = "3. 顯示於其他應用程式上層（建議開啟）",
            description = "開啟後可直接從攔截頁使用電源鍵指紋放行（未開啟仍可用遮罩內建 PIN 碼）。",
            granted = health.overlayGranted,
            actionText = "開啟懸浮權限",
            onAction = {
                openSystemSettings {
                    context.startActivity(PermissionChecker.overlaySettingsIntent(context))
                }
            }
        )

        PermissionItemCard(
            title = "4. 使用情況存取權（建議開啟）",
            description = "作為備援偵測引擎，強化背景計時與使用統計準確度。",
            granted = health.usageStatsGranted,
            actionText = "前往使用情況存取",
            onAction = {
                openSystemSettings {
                    context.startActivity(PermissionChecker.usageAccessSettingsIntent())
                }
            }
        )

        PermissionItemCard(
            title = "5. 通知權限（建議開啟）",
            description = "於狀態列顯示剩餘分鐘數，並在最後 1 分鐘發出溫和提醒。",
            granted = health.notificationsGranted,
            actionText = "允許通知",
            onAction = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    onLaunchingSystemSettings()
                    notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        )

        PermissionItemCard(
            title = "6. 裝置管理員防解除安裝（進階選配・建議試用順暢後再開）",
            description = "開啟後無法長按圖示直接刪除 App。初次試用期間建議先略過，確認運作滿意後隨時可於設定頁開啟。",
            granted = health.deviceAdminActive,
            actionText = "選配啟用",
            onAction = {
                openSystemSettings {
                    context.startActivity(PermissionChecker.deviceAdminIntent(context))
                }
            }
        )

        Spacer(Modifier.height(8.dp))
        Button(
            onClick = {
                GuardForegroundService.start(context)
                onDone()
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(14.dp)
        ) {
            Text(
                text = if (health.coreReady) "完成設定，進入家長主控台" else "先進入主控台（稍後可於安全設定補開）",
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun PermissionItemCard(
    title: String,
    description: String,
    granted: Boolean,
    actionText: String,
    onAction: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (granted) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (granted) GuardSecondary else Color(0xFF94A3B8)
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(2.dp))
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(8.dp))
            if (granted) {
                Text(
                    text = "已開啟",
                    color = GuardSecondary,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.labelLarge
                )
            } else {
                FilledTonalButton(onClick = onAction, shape = RoundedCornerShape(12.dp)) {
                    Text(actionText)
                }
            }
        }
    }
}
