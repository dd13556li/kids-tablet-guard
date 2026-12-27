package com.kidstablet.guard.data

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.InputMethodManager
import com.kidstablet.guard.core.engine.GuardPolicyEngine

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val isSystemProtected: Boolean,
    val isPopularEntertainment: Boolean,
    val isSuggestedLearning: Boolean
)

class InstalledAppsRepository(private val context: Context) {
    private val pm: PackageManager = context.packageManager

    companion object {
        val ENTERTAINMENT_PACKAGES = setOf(
            "com.google.android.youtube",
            "com.google.android.apps.youtube.kids",
            "com.zhiliaoapp.musically",
            "com.ss.android.ugc.trill",
            "com.ss.android.ugc.aweme",
            "com.netflix.mediaclient",
            "com.disney.disneyplus",
            "com.roblox.client",
            "com.mojang.minecraftpe",
            "com.instagram.android",
            "com.facebook.katana"
        )

        val LEARNING_PACKAGES = setOf(
            "com.google.android.apps.translate",
            "com.duolingo"
        )
    }

    fun getAppLabel(packageName: String): String {
        return try {
            val appInfo = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(appInfo).toString()
        } catch (_: Exception) {
            packageName
        }
    }

    fun getAppIcon(packageName: String): Drawable? {
        return try {
            pm.getApplicationIcon(packageName)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Dynamically resolves current Home launcher, active IME, enabled Accessibility Services,
     * and non-launcher system helper components (One UI 9 Now Bar, Samsung 協助工具, dialogs, etc.)
     * so we NEVER trap the user by blocking invisible system overlays, while still locking all
     * launchable apps and PROTECTED_SYSTEM_PACKAGES.
     */
    fun resolveDynamicSystemExemptPackages(): Set<String> {
        val exempt = mutableSetOf<String>()
        exempt.add(context.packageName)
        exempt.add("android")

        // Active Home Launcher(s)
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        pm.queryIntentActivities(homeIntent, PackageManager.MATCH_DEFAULT_ONLY).forEach { ri ->
            ri.activityInfo?.packageName?.let { exempt.add(it) }
        }

        // Enabled Input Methods (Samsung Keyboard, Gboard, etc.)
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.enabledInputMethodList?.forEach { imi ->
            exempt.add(imi.packageName)
        }

        // All enabled Accessibility Services (Samsung 協助工具, Android 無障礙選單, floating volume controls, etc.)
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        am?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)?.forEach { info ->
            info.resolveInfo?.serviceInfo?.packageName?.let { exempt.add(it) }
        }

        // All pre-installed system components that have NO launcher icon (system UI helpers, One UI 9 widgets,
        // biometric/bluetooth/volume dialogs, OAuth/WebView providers, etc.)
        runCatching {
            val launcherIntent = Intent(Intent.ACTION_MAIN, null).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val launchablePackages = pm.queryIntentActivities(launcherIntent, 0)
                .mapNotNull { it.activityInfo?.packageName }
                .toSet()

            pm.getInstalledApplications(0).forEach { appInfo ->
                val isSystem = (appInfo.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
                if (isSystem && appInfo.packageName !in launchablePackages) {
                    exempt.add(appInfo.packageName)
                }
            }
        }

        // Never exempt explicitly protected high-risk system packages (Settings, Play Store, Circle to Search, etc.)
        exempt.removeAll(GuardPolicyEngine.PROTECTED_SYSTEM_PACKAGES)
        return exempt
    }

    /**
     * Returns all user-launchable apps plus protected system apps (Settings, Play Store, etc.),
     * excluding self and core invisible system components.
     */
    fun loadManageableApps(): List<InstalledAppInfo> {
        val launcherIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val dynamicExempt = resolveDynamicSystemExemptPackages()

        val seenPackages = linkedSetOf<String>()
        val result = mutableListOf<InstalledAppInfo>()

        pm.queryIntentActivities(launcherIntent, 0).forEach { ri ->
            val pkg = ri.activityInfo?.packageName ?: return@forEach
            if (pkg == context.packageName) return@forEach
            if (pkg in GuardPolicyEngine.STATIC_SYSTEM_EXEMPT_PACKAGES) return@forEach
            if (pkg in dynamicExempt && pkg !in GuardPolicyEngine.PROTECTED_SYSTEM_PACKAGES) return@forEach
            if (!seenPackages.add(pkg)) return@forEach

            val label = ri.loadLabel(pm)?.toString()?.ifBlank { pkg } ?: pkg
            result.add(buildInfo(pkg, label))
        }

        // Ensure critical protected system apps appear if installed
        GuardPolicyEngine.PROTECTED_SYSTEM_PACKAGES.forEach { pkg ->
            if (seenPackages.contains(pkg)) return@forEach
            try {
                val appInfo = pm.getApplicationInfo(pkg, 0)
                val label = pm.getApplicationLabel(appInfo).toString()
                seenPackages.add(pkg)
                result.add(buildInfo(pkg, label))
            } catch (_: PackageManager.NameNotFoundException) {
                // Not installed on this device
            }
        }

        return result.sortedWith(
            compareByDescending<InstalledAppInfo> { it.isSuggestedLearning }
                .thenByDescending { it.isPopularEntertainment }
                .thenBy { it.isSystemProtected }
                .thenBy { it.label.lowercase() }
        )
    }

    private fun buildInfo(pkg: String, label: String): InstalledAppInfo {
        val lowerLabel = label.lowercase()
        val lowerPkg = pkg.lowercase()
        val isLearning = pkg in LEARNING_PACKAGES ||
            lowerLabel.contains("joy english") ||
            lowerLabel.contains("佳音") ||
            lowerPkg.contains("joyenglish") ||
            lowerPkg.contains("joy.english") ||
            lowerPkg.contains("smartschool")
        val isEntertainment = pkg in ENTERTAINMENT_PACKAGES ||
            lowerPkg.contains("youtube") ||
            lowerPkg.contains("tiktok") ||
            lowerPkg.contains("musically") ||
            lowerPkg.contains("aweme")
        return InstalledAppInfo(
            packageName = pkg,
            label = label,
            isSystemProtected = pkg in GuardPolicyEngine.PROTECTED_SYSTEM_PACKAGES,
            isPopularEntertainment = isEntertainment,
            isSuggestedLearning = isLearning
        )
    }
}
