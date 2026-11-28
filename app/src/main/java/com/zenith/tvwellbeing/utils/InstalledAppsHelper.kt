package com.zenith.tvwellbeing.utils

import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import com.zenith.tvwellbeing.data.WellbeingStore

data class InstalledTvApp(
    val packageName: String,
    val label: String,
    val icon: Drawable,
    val isPriority: Boolean = false,
    val recentUsageMinutes: Long = 0L,
    val priorityRank: Int = Int.MAX_VALUE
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

    // Priority streaming apps in preferred default tie-break order:
    // SmartTube, YouTube, Plex, Stremio, JustWatch, Netflix, HBO Go / Max, Disney+
    private val PRIORITY_GROUPS: List<List<String>> = listOf(
        listOf("smarttube", "teamsmart.videomanager", "liskovsoft"),
        listOf("youtube"),
        listOf("plex"),
        listOf("stremio"),
        listOf("justwatch"),
        listOf("netflix"),
        listOf("hbo", "com.wbd.stream"),
        listOf("disney")
    )

    fun isTransientPackage(pkg: String): Boolean {
        if (pkg in TRANSIENT_OVERLAY_PACKAGES) return true
        val lower = pkg.lowercase()
        return lower.contains("inputmethod") || lower.contains("keyboard") || lower.contains("systemui")
    }

    fun defaultPriorityRank(packageName: String, label: String): Int {
        val pkgLower = packageName.lowercase()
        val labelLower = label.lowercase()
        PRIORITY_GROUPS.forEachIndexed { idx, keywords ->
            if (keywords.any { kw -> pkgLower.contains(kw) || labelLower.contains(kw) }) {
                return idx
            }
        }
        return Int.MAX_VALUE
    }

    private fun loadRecentUsageMinutes(context: Context): Map<String, Long> {
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return emptyMap()
        val now = System.currentTimeMillis()
        val fourteenDaysAgo = now - 14L * 24L * 60L * 60L * 1000L
        val stats = runCatching {
            usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, fourteenDaysAgo, now)
        }.getOrNull() ?: return emptyMap()

        val totalsMs = mutableMapOf<String, Long>()
        for (s in stats) {
            if (s.totalTimeInForeground > 0L) {
                totalsMs[s.packageName] = (totalsMs[s.packageName] ?: 0L) + s.totalTimeInForeground
            }
        }
        return totalsMs.mapValues { (_, ms) -> ms / 60_000L }
    }

    fun loadGroupedAndSortedApps(context: Context): Pair<List<InstalledTvApp>, List<InstalledTvApp>> {
        val pm = context.packageManager
        val found = linkedMapOf<String, Pair<String, Drawable>>()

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
                found[pkg] = label to icon
            }
        }

        val recentMinsMap = loadRecentUsageMinutes(context)
        val rulesByPkg = WellbeingStore.getAllRules(context).associateBy { it.packageName }

        val priorityList = mutableListOf<InstalledTvApp>()
        val otherList = mutableListOf<InstalledTvApp>()

        for ((pkg, pair) in found) {
            val (label, icon) = pair
            val rule = rulesByPkg[pkg]
            val defaultRank = defaultPriorityRank(pkg, label)
            val hasTimer = (rule?.dailyLimitMinutes ?: 0) > 0
            val userPinned = WellbeingStore.isUserPinned(context, pkg)
            val userUnpinned = WellbeingStore.isUserUnpinned(context, pkg)

            val isPriority = when {
                userPinned -> true
                userUnpinned -> hasTimer
                else -> (defaultRank != Int.MAX_VALUE) || hasTimer
            }

            val todayMins = ((rule?.usedSecondsToday ?: 0) / 60).toLong()
            val recentMins = maxOf(recentMinsMap[pkg] ?: 0L, todayMins)

            val item = InstalledTvApp(
                packageName = pkg,
                label = label,
                icon = icon,
                isPriority = isPriority,
                recentUsageMinutes = recentMins,
                priorityRank = defaultRank
            )
            if (isPriority) priorityList.add(item) else otherList.add(item)
        }

        val comparator = compareByDescending<InstalledTvApp> { it.recentUsageMinutes }
            .thenBy { it.priorityRank }
            .thenBy { it.label.lowercase() }

        return priorityList.sortedWith(comparator) to otherList.sortedWith(comparator)
    }

    fun loadLaunchableApps(context: Context): List<InstalledTvApp> {
        val (prio, others) = loadGroupedAndSortedApps(context)
        return prio + others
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
