package com.kidstablet.guard.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val GuardPrimary = Color(0xFF1B5E7A)
val GuardOnPrimary = Color(0xFFFFFFFF)
val GuardPrimaryContainer = Color(0xFFD0ECF7)
val GuardOnPrimaryContainer = Color(0xFF0A3244)

val GuardSecondary = Color(0xFF0F766E)
val GuardSecondaryContainer = Color(0xFFCCFBF1)
val GuardOnSecondaryContainer = Color(0xFF064E3B)

val GuardWarningBg = Color(0xFFFEF3C7)
val GuardWarningText = Color(0xFF92400E)

val GuardDangerBg = Color(0xFFFEE2E2)
val GuardDangerText = Color(0xFFB91C1C)

val GuardSurface = Color(0xFFF8FAFC)
val GuardCardBg = Color(0xFFFFFFFF)

private val LightColors = lightColorScheme(
    primary = GuardPrimary,
    onPrimary = GuardOnPrimary,
    primaryContainer = GuardPrimaryContainer,
    onPrimaryContainer = GuardOnPrimaryContainer,
    secondary = GuardSecondary,
    onSecondary = Color.White,
    secondaryContainer = GuardSecondaryContainer,
    onSecondaryContainer = GuardOnSecondaryContainer,
    background = GuardSurface,
    surface = GuardCardBg,
    onBackground = Color(0xFF0F172A),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFF1F5F9),
    onSurfaceVariant = Color(0xFF475569),
    error = Color(0xFFDC2626)
)

@Composable
fun KidsTabletGuardTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LightColors,
        content = content
    )
}
