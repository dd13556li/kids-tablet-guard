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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.kidstablet.guard.core.security.ParentAuthManager
import com.kidstablet.guard.core.security.PinHasher
import com.kidstablet.guard.core.util.PermissionChecker
import com.kidstablet.guard.core.util.PermissionHealth

@Composable
fun SettingsScreen(
    authManager: ParentAuthManager,
    permissionHealth: PermissionHealth,
    onOpenPermissions: () -> Unit,
    onRefreshPermissions: () -> Unit
) {
    val context = LocalContext.current
    var biometricEnabled by remember { mutableStateOf(authManager.isBiometricEnabled()) }
    var showChangePinDialog by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        statusMessage?.let { msg ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text(msg, modifier = Modifier.padding(14.dp), fontWeight = FontWeight.Medium)
            }
        }

        // Security Card
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White)
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text("家長密碼與生物辨識", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("使用電源鍵指紋解鎖（推薦）", fontWeight = FontWeight.SemiBold)
                        Text(
                            if (authManager.canUseBiometric()) {
                                "在小朋友旁邊操作時可直接用指紋驗證，不怕密碼被偷看記住"
                            } else {
                                "此平板目前尚未於系統設定中註冊指紋"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = biometricEnabled,
                        enabled = authManager.canUseBiometric(),
                        onCheckedChange = {
                            biometricEnabled = it
                            authManager.setBiometricEnabled(it)
                        }
                    )
                }

                OutlinedButton(
                    onClick = { showChangePinDialog = true },
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("修改家長自訂 PIN 碼")
                }
            }
        }

        // Permissions & Uninstall Card
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White)
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("三星 Tab S9 FE 系統權限與防移除", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    text = "無障礙守護：${if (permissionHealth.accessibilityEnabled) "運作中" else "未開啟"}｜" +
                        "電池豁免：${if (permissionHealth.batteryUnrestricted) "已開啟" else "未開啟"}｜" +
                        "防刪除管理員：${if (permissionHealth.deviceAdminActive) "已啟用" else "未啟用"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(onClick = onOpenPermissions, shape = RoundedCornerShape(12.dp)) {
                    Text("開啟權限檢查清單與設定精靈")
                }

                if (permissionHealth.deviceAdminActive) {
                    OutlinedButton(
                        onClick = {
                            PermissionChecker.disableDeviceAdmin(context)
                            onRefreshPermissions()
                            statusMessage = "已關閉防解除安裝保護，現在可於系統中正常移除此應用程式。"
                        },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("停用裝置管理員（僅於需要移除本 App 時點擊）")
                    }
                }
            }
        }
    }

    if (showChangePinDialog) {
        ChangePinDialog(
            onDismiss = { showChangePinDialog = false },
            onConfirm = { newPin ->
                authManager.changePin(newPin)
                showChangePinDialog = false
                statusMessage = "家長 PIN 碼已更新完成。"
            }
        )
    }
}

@Composable
private fun ChangePinDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var newPin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("修改家長 PIN 碼") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = newPin,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) newPin = it },
                    label = { Text("輸入新密碼（4～6 位數）") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = confirmPin,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) confirmPin = it },
                    label = { Text("再次確認新密碼") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true
                )
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    when {
                        !PinHasher.isValidPinFormat(newPin) -> error = "PIN 必須為 4 到 6 位數字"
                        newPin != confirmPin -> error = "兩次輸入的新密碼不一致"
                        else -> onConfirm(newPin)
                    }
                }
            ) {
                Text("儲存新密碼")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
