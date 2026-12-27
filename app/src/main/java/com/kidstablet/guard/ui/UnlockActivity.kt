package com.kidstablet.guard.ui

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.kidstablet.guard.GuardApplication
import com.kidstablet.guard.core.model.AppMode
import com.kidstablet.guard.core.model.AppRule
import com.kidstablet.guard.core.security.PinVerifyResult
import com.kidstablet.guard.service.GuardAccessibilityService
import com.kidstablet.guard.ui.components.PinPadPanel
import com.kidstablet.guard.ui.theme.KidsTabletGuardTheme

/**
 * Lightweight translucent Activity launched directly from the Block Overlay when the parent taps
 * "家長指紋 / 密碼臨時放行". Supports 2-second Tab S9 FE power-button fingerprint unlock and
 * immediately re-opens the granted app.
 */
class UnlockActivity : FragmentActivity() {

    companion object {
        const val EXTRA_TARGET_PACKAGE = "extra_target_package"
        const val EXTRA_TARGET_LABEL = "extra_target_label"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as GuardApplication
        val targetPackage = intent.getStringExtra(EXTRA_TARGET_PACKAGE).orEmpty()
        val targetLabel = intent.getStringExtra(EXTRA_TARGET_LABEL).orEmpty().ifBlank { targetPackage }

        if (targetPackage.isBlank()) {
            finish()
            return
        }

        setContent {
            KidsTabletGuardTheme {
                UnlockDialogContent(
                    activity = this,
                    app = app,
                    targetPackage = targetPackage,
                    targetLabel = targetLabel,
                    onCancel = { finish() },
                    onGrantTemporary = { mins ->
                        app.stateRepository.grantTemporaryAccess(targetPackage, mins)
                        GuardAccessibilityService.activeInstance?.dismissOverlay()
                        launchTargetApp(targetPackage)
                        finish()
                    },
                    onAllowPermanently = {
                        app.stateRepository.updateRule(
                            AppRule(packageName = targetPackage, mode = AppMode.ALWAYS_ALLOWED)
                        )
                        GuardAccessibilityService.activeInstance?.dismissOverlay()
                        launchTargetApp(targetPackage)
                        finish()
                    },
                    onStartAdultPause = {
                        app.stateRepository.startAdultPause(autoResumeOnScreenOff = true)
                        GuardAccessibilityService.activeInstance?.dismissOverlay()
                        finish()
                    }
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Use onStart/onStop (NOT onPause) because BiometricPrompt triggers onPause while still active!
        GuardAccessibilityService.isUnlockActivityForeground = true
        GuardAccessibilityService.activeInstance?.dismissOverlay()
    }

    override fun onStop() {
        GuardAccessibilityService.isUnlockActivityForeground = false
        super.onStop()
    }

    private fun launchTargetApp(packageName: String) {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        if (launchIntent != null) {
            launchIntent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { startActivity(launchIntent) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UnlockDialogContent(
    activity: FragmentActivity,
    app: GuardApplication,
    targetPackage: String,
    targetLabel: String,
    onCancel: () -> Unit,
    onGrantTemporary: (Int) -> Unit,
    onAllowPermanently: () -> Unit,
    onStartAdultPause: () -> Unit
) {
    var authenticated by remember { mutableStateOf(false) }
    var pin by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }

    val canBiometric = remember { app.authManager.isBiometricEnabled() && app.authManager.canUseBiometric() }

    LaunchedEffect(canBiometric) {
        if (canBiometric && !authenticated) {
            app.authManager.promptBiometric(
                activity = activity,
                title = "家長現場放行：$targetLabel",
                subtitle = "請輕觸電源鍵指紋以選擇放行時間",
                onSuccess = { authenticated = true },
                onError = { msg -> errorText = msg }
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            modifier = Modifier.widthIn(max = 420.dp),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (!authenticated) {
                    PinPadPanel(
                        title = "現場放行：$targetLabel",
                        subtitle = "請輸入家長 PIN 碼或按電源鍵指紋",
                        pin = pin,
                        errorText = errorText,
                        showBiometricButton = canBiometric,
                        onBiometricClick = {
                            app.authManager.promptBiometric(
                                activity = activity,
                                title = "家長現場放行：$targetLabel",
                                subtitle = "請輕觸電源鍵指紋以選擇放行時間",
                                onSuccess = { authenticated = true },
                                onError = { msg -> errorText = msg }
                            )
                        },
                        onPinChange = {
                            errorText = null
                            pin = it
                        },
                        onSubmit = {
                            when (val res = app.authManager.verifyPin(pin)) {
                                PinVerifyResult.Success -> authenticated = true
                                is PinVerifyResult.Failed -> {
                                    errorText = "密碼錯誤（剩 ${res.remainingAttempts} 次）"
                                    pin = ""
                                }
                                is PinVerifyResult.LockedOut -> {
                                    errorText = "請等待 ${res.remainingSeconds} 秒後再試"
                                    pin = ""
                                }
                            }
                        }
                    )
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = onCancel) { Text("取消") }
                } else {
                    Text(
                        text = "選擇放行時間",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "放行「$targetLabel」，時間一到會自動鎖回原本規則。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(20.dp))

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        listOf(5, 10, 15, 30, 60).forEach { mins ->
                            Button(
                                onClick = { onGrantTemporary(mins) },
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Text("開放 ${mins} 分鐘", fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    Spacer(Modifier.height(16.dp))
                    FilledTonalButton(
                        onClick = onAllowPermanently,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("將「$targetLabel」改為永遠開放")
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onStartAdultPause,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("大人暫停守護（關螢幕自動恢復）")
                    }
                    Spacer(Modifier.height(8.dp))
                    TextButton(
                        onClick = onCancel,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("取消")
                    }
                }
            }
        }
    }
}
