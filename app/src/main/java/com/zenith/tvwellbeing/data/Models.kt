package com.zenith.tvwellbeing.data

enum class Stage2Action {
    GRAYSCALE,
    DIM,
    BANNER_ONLY;

    companion object {
        fun fromString(raw: String?): Stage2Action {
            return values().firstOrNull { it.name == raw } ?: GRAYSCALE
        }
    }
}

data class GlobalWellbeingConfig(
    val stage1Minutes: Int = 5,
    val stage1ChimeEnabled: Boolean = true,
    val stage2Minutes: Int = 1,
    val stage2Action: Stage2Action = Stage2Action.GRAYSCALE,
    val requirePinForOverride: Boolean = false,
    val pinSha256: String = ""
)

data class AppRule(
    val packageName: String,
    val appName: String,
    var dailyLimitMinutes: Int = 0, // 0 = no limit
    var usedSecondsToday: Int = 0,
    var graceMinutesToday: Int = 0,
    var customStage2Action: Stage2Action? = null, // null = inherit global
    var stage1NotifiedToday: Boolean = false,
    var stage2NotifiedToday: Boolean = false,
    var unlockedForToday: Boolean = false
) {
    fun totalAllowedSeconds(): Int {
        if (dailyLimitMinutes <= 0) return Int.MAX_VALUE
        return (dailyLimitMinutes + graceMinutesToday) * 60
    }

    fun remainingSeconds(): Int {
        if (dailyLimitMinutes <= 0) return Int.MAX_VALUE
        return maxOf(0, totalAllowedSeconds() - usedSecondsToday)
    }

    fun isLockedNow(): Boolean {
        if (dailyLimitMinutes <= 0 || unlockedForToday) return false
        return remainingSeconds() <= 0
    }
}
