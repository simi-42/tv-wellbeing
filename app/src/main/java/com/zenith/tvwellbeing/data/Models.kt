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
    val pinSha256: String = "",
    // Whole-TV Bedtime Warm / Red Blue-Light Filter
    val bedtimeEnabled: Boolean = false,
    val bedtimeForceNow: Boolean = false,
    val bedtimeStartHour: Int = 21,   // 9:00 PM local
    val bedtimeStartMinute: Int = 0,
    val bedtimeEndHour: Int = 7,      // 7:00 AM local
    val bedtimeEndMinute: Int = 0,
    val bedtimeIntensity: Int = 45    // 10%..85% warmth/red intensity
)

data class AppRule(
    val packageName: String,
    val appName: String,
    var dailyLimitMinutes: Int = 0,
    var usedSecondsToday: Int = 0,
    var graceMinutesToday: Int = 0,
    var customStage2Action: Stage2Action? = null,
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
