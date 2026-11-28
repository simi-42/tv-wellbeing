package com.zenith.tvwellbeing.utils

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable

data class InstalledTvApp(
    val packageName: String,
    val label: String,
    val icon: Drawable
)

object InstalledAppsHelper {

    val HOME_AND_SETTINGS_PACKAGES = setOf(
        "com.android.tv.settings",
        "com.android.settings",
        "com.google.android.tvlauncher",
        "com.google.android.apps.tv.launcherx",
        "com.google.android.leanbacklauncher",
        "com.android.packageinstaller",
        "com.android.vending"
    )

    val TRANSIENT_OVERLAY_PACKAGES = setOf(
        "com.android.systemui",
        "android",
        "com.google.android.inputmethod.latin",
        "com.google.android.katniss",
        "com.google.android.tts",
        "com.google.android.gms"
    )

    val PROTECTED_SYSTEM_PACKAGES = HOME_AND_SETTINGS_PACKAGES + TRANSIENT_OVERLAY_PACKAGES

    fun isTransientPackage(pkg: String): Boolean {
        if (pkg in TRANSIENT_OVERLAY_PACKAGES) return true
        val lower = pkg.lowercase()
        return lower.contains("inputmethod") || lower.contains("keyboard") || lower.contains("systemui")
    }

    fun loadLaunchableApps(context: Context): List<InstalledTvApp> {
        val pm = context.packageManager
        val found = linkedMapOf<String, InstalledTvApp>()

        val categories = listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)
        for (cat in categories) {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(cat)
            val resolved = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
            for (info in resolved) {
                val pkg = info.activityInfo?.packageName ?: continue
                if (pkg == context.packageName || pkg in PROTECTED_SYSTEM_PACKAGES) continue
                if (found.containsKey(pkg)) continue
                val label = info.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: pkg
                val icon = info.loadIcon(pm)
                found[pkg] = InstalledTvApp(packageName = pkg, label = label, icon = icon)
            }
        }

        return found.values.sortedBy { it.label.lowercase() }
    }

    fun resolveAppLabel(context: Context, packageName: String): String {
        return try {
            val pm = context.packageManager
            val info = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(info).toString()
        } catch (_: Exception) {
            packageName
        }
    }
}
