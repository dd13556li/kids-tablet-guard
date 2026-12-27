package com.kidstablet.guard.ui

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kidstablet.guard.GuardApplication
import com.kidstablet.guard.core.security.PinHasher
import com.kidstablet.guard.core.security.PinVerifyResult
import com.kidstablet.guard.core.util.PermissionChecker
import com.kidstablet.guard.service.GuardForegroundService
import com.kidstablet.guard.ui.components.PinPadPanel
import com.kidstablet.guard.ui.screens.AppRulesScreen
import com.kidstablet.guard.ui.screens.DashboardScreen
import com.kidstablet.guard.ui.screens.OnboardingScreen
import com.kidstablet.guard.ui.screens.SettingsScreen
import com.kidstablet.guard.ui.screens.UsageLogScreen
import com.kidstablet.guard.ui.theme.KidsTabletGuardTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : FragmentActivity() {

    private var unlockedState = mutableStateOf(false)
    private var suppressAutoLockOnce = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as GuardApplication
        app.stateRepository.refreshSystemExemptPackages()
        if (app.authManager.isOnboardingDone()) {
            GuardForegroundService.start(this)
        }

        setContent {
            KidsTabletGuardTheme {
                MainRoot(
                    activity = this,
                    app = app,
                    isUnlocked = unlockedState.value,
                    onUnlocked = { unlockedState.value = true },
                    onLaunchingSystemSettings = {
                        suppressAutoLockOnce = true
                        app.stateRepository.grantParentSetupGrace(3)
                    }
                )
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // Automatically lock parent console whenever app moves to background,
        // except when completing initial onboarding or jumping directly into Android Settings to grant permissions.
        val app = application as GuardApplication
        if (suppressAutoLockOnce) {
            suppressAutoLockOnce = false
            return
        }
        if (app.authManager.isOnboardingDone()) {
            unlockedState.value = false
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainRoot(
    activity: FragmentActivity,
    app: GuardApplication,
    isUnlocked: Boolean,
    onUnlocked: () -> Unit,
    onLaunchingSystemSettings: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var onboardingDone by remember { mutableStateOf(app.authManager.isPinConfigured() && app.authManager.isOnboardingDone()) }
    var showPermissionSheet by remember { mutableStateOf(false) }
    var permissionHealth by remember { mutableStateOf(PermissionChecker.inspect(context)) }

    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionHealth = PermissionChecker.inspect(context)
                app.stateRepository.refreshSystemExemptPackages()
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    if (!onboardingDone) {
        OnboardingScreen(
            authManager = app.authManager,
            onLaunchingSystemSettings = onLaunchingSystemSettings,
            onCompleted = {
                onboardingDone = true
                onUnlocked()
            }
        )
        return
    }

    if (!isUnlocked) {
        ParentAuthGate(
            activity = activity,
            app = app,
            onUnlocked = onUnlocked
        )
        return
    }

    if (showPermissionSheet) {
        OnboardingScreen(
            authManager = app.authManager,
            onlyPermissionStep = true,
            onLaunchingSystemSettings = onLaunchingSystemSettings,
            onCompleted = {
                permissionHealth = PermissionChecker.inspect(context)
                showPermissionSheet = false
            }
        )
        return
    }

    val snapshot by app.stateRepository.uiState.collectAsState()
    var installedApps by remember { mutableStateOf(emptyList<com.kidstablet.guard.data.InstalledAppInfo>()) }
    LaunchedEffect(Unit) {
        installedApps = withContext(Dispatchers.IO) {
            app.appsRepository.loadManageableApps()
        }
    }

    var selectedTab by remember { mutableIntStateOf(0) }
    val titles = listOf("學習守護主控台", "應用程式規則", "使用與攔截紀錄", "安全與系統設定")

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(titles[selectedTab], fontWeight = FontWeight.Bold) }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Dashboard, contentDescription = null) },
                    label = { Text("主控台") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.Apps, contentDescription = null) },
                    label = { Text("應用規則") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.History, contentDescription = null) },
                    label = { Text("紀錄") }
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text("設定") }
                )
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (selectedTab) {
                0 -> DashboardScreen(
                    snapshot = snapshot,
                    installedApps = installedApps,
                    permissionHealth = permissionHealth,
                    repository = app.stateRepository,
                    onOpenPermissions = { showPermissionSheet = true },
                    onNavigateToRules = { selectedTab = 1 },
                    onNavigateToLogs = { selectedTab = 2 }
                )
                1 -> AppRulesScreen(
                    snapshot = snapshot,
                    installedApps = installedApps,
                    repository = app.stateRepository
                )
                2 -> UsageLogScreen(
                    snapshot = snapshot,
                    repository = app.stateRepository
                )
                3 -> SettingsScreen(
                    authManager = app.authManager,
                    permissionHealth = permissionHealth,
                    onOpenPermissions = { showPermissionSheet = true },
                    onRefreshPermissions = { permissionHealth = PermissionChecker.inspect(context) }
                )
            }
        }
    }
}

@Composable
private fun ParentAuthGate(
    activity: FragmentActivity,
    app: GuardApplication,
    onUnlocked: () -> Unit
) {
    var pin by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }
    var showRecoveryDialog by remember { mutableStateOf(false) }

    val canBiometric = remember { app.authManager.isBiometricEnabled() && app.authManager.canUseBiometric() }

    LaunchedEffect(canBiometric) {
        if (canBiometric) {
            app.authManager.promptBiometric(
                activity = activity,
                onSuccess = onUnlocked,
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
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            PinPadPanel(
                title = "家長身份驗證",
                subtitle = "請輸入家長 PIN 碼或輕觸平板電源鍵指紋",
                pin = pin,
                errorText = errorText,
                showBiometricButton = canBiometric,
                onBiometricClick = {
                    app.authManager.promptBiometric(
                        activity = activity,
                        onSuccess = onUnlocked,
                        onError = { msg -> errorText = msg }
                    )
                },
                onPinChange = {
                    errorText = null
                    pin = it
                },
                onSubmit = {
                    when (val result = app.authManager.verifyPin(pin)) {
                        PinVerifyResult.Success -> onUnlocked()
                        is PinVerifyResult.Failed -> {
                            errorText = "密碼錯誤，還剩 ${result.remainingAttempts} 次嘗試機會"
                            pin = ""
                        }
                        is PinVerifyResult.LockedOut -> {
                            errorText = "輸入錯誤次數過多，請等待 ${result.remainingSeconds} 秒後再試"
                            pin = ""
                        }
                    }
                }
            )
            Spacer(Modifier.height(12.dp))
            TextButton(onClick = { showRecoveryDialog = true }) {
                Text("忘記密碼？使用書面救援碼重設")
            }
        }
    }

    if (showRecoveryDialog) {
        RecoveryResetDialog(
            onDismiss = { showRecoveryDialog = false },
            onReset = { code, newPin ->
                val ok = app.authManager.verifyRecoveryCodeAndResetPin(code, newPin)
                if (ok) {
                    showRecoveryDialog = false
                    onUnlocked()
                }
                ok
            }
        )
    }
}

@Composable
private fun RecoveryResetDialog(
    onDismiss: () -> Unit,
    onReset: (String, String) -> Boolean
) {
    var recoveryInput by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("使用救援碼重設 PIN 碼") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = recoveryInput,
                    onValueChange = { recoveryInput = it },
                    label = { Text("輸入 8 碼救援碼（例如 K7M4-9PX2）") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = newPin,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) newPin = it },
                    label = { Text("設定新的 4～6 位數 PIN 碼") },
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
                    if (!PinHasher.isValidPinFormat(newPin)) {
                        error = "新密碼必須為 4 到 6 位數字"
                    } else if (!onReset(recoveryInput, newPin)) {
                        error = "救援碼不正確，請再次核對"
                    }
                }
            ) {
                Text("驗證並重設")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
