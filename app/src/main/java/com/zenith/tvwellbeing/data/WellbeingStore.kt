package com.zenith.tvwellbeing.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.LocalDate

object WellbeingStore {

    private const val PREFS_NAME = "zenith_tv_wellbeing_prefs"
    private const val KEY_RULES = "rules_json"
    private const val KEY_CONFIG = "global_config_json"
    private const val KEY_LAST_DATE = "last_reset_date"
    private const val KEY_PINNED = "custom_pinned_pkgs"
    private const val KEY_UNPINNED = "custom_unpinned_pkgs"

    private val lock = Any()
    private val rules = mutableMapOf<String, AppRule>()
    private val customPinned = mutableSetOf<String>()
    private val customUnpinned = mutableSetOf<String>()
    private var globalConfig = GlobalWellbeingConfig()
    private var initialized = false

    fun init(context: Context) {
        synchronized(lock) {
            if (initialized) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

            prefs.getString(KEY_CONFIG, null)?.let { raw ->
                runCatching {
                    val obj = JSONObject(raw)
                    val s1 = obj.optInt("stage1Minutes", 5).coerceIn(2, 30)
                    val s2 = obj.optInt("stage2Minutes", 1).coerceIn(1, s1 - 1)
                    globalConfig = GlobalWellbeingConfig(
                        stage1Minutes = s1,
                        stage1ChimeEnabled = obj.optBoolean("stage1ChimeEnabled", true),
                        stage2Minutes = s2,
                        stage2Action = Stage2Action.fromString(obj.optString("stage2Action")),
                        requirePinForOverride = obj.optBoolean("requirePinForOverride", false),
                        pinSha256 = obj.optString("pinSha256", ""),
                        bedtimeEnabled = obj.optBoolean("bedtimeEnabled", false),
                        bedtimeForceNow = obj.optBoolean("bedtimeForceNow", false),
                        bedtimeStartHour = obj.optInt("bedtimeStartHour", 21).coerceIn(0, 23),
                        bedtimeStartMinute = obj.optInt("bedtimeStartMinute", 0).coerceIn(0, 59),
                        bedtimeEndHour = obj.optInt("bedtimeEndHour", 7).coerceIn(0, 23),
                        bedtimeEndMinute = obj.optInt("bedtimeEndMinute", 0).coerceIn(0, 59),
                        bedtimeIntensity = obj.optInt("bedtimeIntensity", 45).coerceIn(10, 85)
                    )
                }
            }

            prefs.getString(KEY_RULES, null)?.let { raw ->
                runCatching {
                    val arr = JSONArray(raw)
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val pkg = o.getString("packageName")
                        val customActionStr = o.optString("customStage2Action", "")
                        rules[pkg] = AppRule(
                            packageName = pkg,
                            appName = o.optString("appName", pkg),
                            dailyLimitMinutes = o.optInt("dailyLimitMinutes", 0).coerceAtLeast(0),
                            usedSecondsToday = o.optInt("usedSecondsToday", 0).coerceAtLeast(0),
                            graceMinutesToday = o.optInt("graceMinutesToday", 0).coerceAtLeast(0),
                            customStage2Action = if (customActionStr.isBlank()) null else Stage2Action.fromString(customActionStr),
                            stage1NotifiedToday = o.optBoolean("stage1NotifiedToday", false),
                            stage2NotifiedToday = o.optBoolean("stage2NotifiedToday", false),
                            unlockedForToday = o.optBoolean("unlockedForToday", false)
                        )
                    }
                }
            }

            prefs.getStringSet(KEY_PINNED, null)?.let { customPinned.addAll(it) }
            prefs.getStringSet(KEY_UNPINNED, null)?.let { customUnpinned.addAll(it) }

            initialized = true
            ensureMidnightReset(context)
        }
    }

    fun isUserPinned(context: Context, packageName: String): Boolean {
        init(context)
        synchronized(lock) { return packageName in customPinned }
    }

    fun isUserUnpinned(context: Context, packageName: String): Boolean {
        init(context)
        synchronized(lock) { return packageName in customUnpinned }
    }

    fun setPriorityOverride(context: Context, packageName: String, pinned: Boolean) {
        init(context)
        synchronized(lock) {
            if (pinned) {
                customPinned.add(packageName)
                customUnpinned.remove(packageName)
            } else {
                customPinned.remove(packageName)
                customUnpinned.add(packageName)
            }
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putStringSet(KEY_PINNED, customPinned.toSet())
                .putStringSet(KEY_UNPINNED, customUnpinned.toSet())
                .apply()
        }
    }

    fun ensureMidnightReset(context: Context) {
        synchronized(lock) {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val today = LocalDate.now().toString()
            val lastDate = prefs.getString(KEY_LAST_DATE, null)
            if (lastDate != today) {
                rules.values.forEach {
                    it.usedSecondsToday = 0
                    it.graceMinutesToday = 0
                    it.stage1NotifiedToday = false
                    it.stage2NotifiedToday = false
                    it.unlockedForToday = false
                }
                prefs.edit().putString(KEY_LAST_DATE, today).apply()
                persistRulesLocked(context)
            }
        }
    }

    fun getGlobalConfig(context: Context): GlobalWellbeingConfig {
        init(context)
        synchronized(lock) { return globalConfig }
    }

    fun saveGlobalConfig(context: Context, config: GlobalWellbeingConfig) {
        init(context)
        synchronized(lock) {
            val safeS1 = config.stage1Minutes.coerceIn(2, 30)
            val safeS2 = config.stage2Minutes.coerceIn(1, safeS1 - 1)
            globalConfig = config.copy(
                stage1Minutes = safeS1,
                stage2Minutes = safeS2,
                bedtimeStartHour = config.bedtimeStartHour.coerceIn(0, 23),
                bedtimeStartMinute = config.bedtimeStartMinute.coerceIn(0, 59),
                bedtimeEndHour = config.bedtimeEndHour.coerceIn(0, 23),
                bedtimeEndMinute = config.bedtimeEndMinute.coerceIn(0, 59),
                bedtimeIntensity = config.bedtimeIntensity.coerceIn(10, 85)
            )
            val obj = JSONObject().apply {
                put("stage1Minutes", globalConfig.stage1Minutes)
                put("stage1ChimeEnabled", globalConfig.stage1ChimeEnabled)
                put("stage2Minutes", globalConfig.stage2Minutes)
                put("stage2Action", globalConfig.stage2Action.name)
                put("requirePinForOverride", globalConfig.requirePinForOverride)
                put("pinSha256", globalConfig.pinSha256)
                put("bedtimeEnabled", globalConfig.bedtimeEnabled)
                put("bedtimeForceNow", globalConfig.bedtimeForceNow)
                put("bedtimeStartHour", globalConfig.bedtimeStartHour)
                put("bedtimeStartMinute", globalConfig.bedtimeStartMinute)
                put("bedtimeEndHour", globalConfig.bedtimeEndHour)
                put("bedtimeEndMinute", globalConfig.bedtimeEndMinute)
                put("bedtimeIntensity", globalConfig.bedtimeIntensity)
            }
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_CONFIG, obj.toString())
                .apply()
        }
    }

    fun hashPin(pin: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest("zenith-tv-pin:$pin".toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun verifyPin(context: Context, candidatePin: String): Boolean {
        val cfg = getGlobalConfig(context)
        if (!cfg.requirePinForOverride || cfg.pinSha256.isBlank()) return true
        val candidateHash = hashPin(candidatePin)
        return MessageDigest.isEqual(candidateHash.toByteArray(), cfg.pinSha256.toByteArray())
    }

    fun getRule(context: Context, packageName: String): AppRule? {
        init(context)
        synchronized(lock) { return rules[packageName]?.copy() }
    }

    fun getAllRules(context: Context): List<AppRule> {
        init(context)
        synchronized(lock) { return rules.values.map { it.copy() } }
    }

    fun upsertRule(
        context: Context,
        packageName: String,
        appName: String,
        dailyLimitMinutes: Int,
        customStage2Action: Stage2Action?
    ) {
        init(context)
        synchronized(lock) {
            val existing = rules[packageName]
            if (existing != null) {
                existing.dailyLimitMinutes = dailyLimitMinutes.coerceAtLeast(0)
                existing.customStage2Action = customStage2Action
                existing.stage1NotifiedToday = false
                existing.stage2NotifiedToday = false
                existing.unlockedForToday = false
                existing.graceMinutesToday = 0
            } else {
                rules[packageName] = AppRule(
                    packageName = packageName,
                    appName = appName,
                    dailyLimitMinutes = dailyLimitMinutes.coerceAtLeast(0),
                    customStage2Action = customStage2Action
                )
            }
            persistRulesLocked(context)
        }
    }

    fun incrementUsage(context: Context, packageName: String, appName: String, seconds: Int) {
        init(context)
        synchronized(lock) {
            val rule = rules.getOrPut(packageName) { AppRule(packageName = packageName, appName = appName) }
            rule.usedSecondsToday += seconds
            if (rule.usedSecondsToday % 10 == 0) {
                persistRulesLocked(context)
            }
        }
    }

    fun markStage1Notified(context: Context, packageName: String) {
        synchronized(lock) {
            rules[packageName]?.let {
                it.stage1NotifiedToday = true
                persistRulesLocked(context)
            }
        }
    }

    fun markStage2Notified(context: Context, packageName: String) {
        synchronized(lock) {
            rules[packageName]?.let {
                it.stage2NotifiedToday = true
                persistRulesLocked(context)
            }
        }
    }

    fun grantGraceMinutes(context: Context, packageName: String, extraMinutes: Int) {
        init(context)
        synchronized(lock) {
            rules[packageName]?.let {
                it.graceMinutesToday += extraMinutes.coerceAtLeast(1)
                it.unlockedForToday = false
                it.stage1NotifiedToday = false
                it.stage2NotifiedToday = false
                persistRulesLocked(context)
            }
        }
    }

    fun unlockForRestOfToday(context: Context, packageName: String) {
        init(context)
        synchronized(lock) {
            rules[packageName]?.let {
                it.unlockedForToday = true
                persistRulesLocked(context)
            }
        }
    }

    fun resetAllUsageToday(context: Context) {
        init(context)
        synchronized(lock) {
            rules.values.forEach {
                it.usedSecondsToday = 0
                it.graceMinutesToday = 0
                it.stage1NotifiedToday = false
                it.stage2NotifiedToday = false
                it.unlockedForToday = false
            }
            persistRulesLocked(context)
        }
    }

    fun flush(context: Context) {
        synchronized(lock) { persistRulesLocked(context) }
    }

    private fun persistRulesLocked(context: Context) {
        val arr = JSONArray()
        rules.values.forEach { r ->
            arr.put(JSONObject().apply {
                put("packageName", r.packageName)
                put("appName", r.appName)
                put("dailyLimitMinutes", r.dailyLimitMinutes)
                put("usedSecondsToday", r.usedSecondsToday)
                put("graceMinutesToday", r.graceMinutesToday)
                put("customStage2Action", r.customStage2Action?.name ?: "")
                put("stage1NotifiedToday", r.stage1NotifiedToday)
                put("stage2NotifiedToday", r.stage2NotifiedToday)
                put("unlockedForToday", r.unlockedForToday)
            })
        }
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RULES, arr.toString())
            .apply()
    }
}
