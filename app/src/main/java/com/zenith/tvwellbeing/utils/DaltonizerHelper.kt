package com.zenith.tvwellbeing.utils

import android.content.ContentResolver
import android.provider.Settings

object DaltonizerHelper {
    private const val KEY_DALTONIZER = "accessibility_display_daltonizer"
    private const val KEY_DALTONIZER_ENABLED = "accessibility_display_daltonizer_enabled"
    private const val KEY_NIGHT_DISPLAY = "night_display_activated"
    private const val KEY_NIGHT_TEMP = "night_display_color_temperature"
    private const val MONOCHROMACY = 0

    fun setGrayscaleEnabled(resolver: ContentResolver, enabled: Boolean): Boolean {
        return try {
            if (enabled) {
                Settings.Secure.putInt(resolver, KEY_DALTONIZER, MONOCHROMACY)
                Settings.Secure.putInt(resolver, KEY_DALTONIZER_ENABLED, 1)
            } else {
                Settings.Secure.putInt(resolver, KEY_DALTONIZER_ENABLED, 0)
            }
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun isGrayscaleCurrentlyOn(resolver: ContentResolver): Boolean {
        return try {
            Settings.Secure.getInt(resolver, KEY_DALTONIZER_ENABLED, 0) == 1 &&
                Settings.Secure.getInt(resolver, KEY_DALTONIZER, -1) == MONOCHROMACY
        } catch (_: Exception) {
            false
        }
    }

    fun canControlGrayscale(resolver: ContentResolver): Boolean {
        return try {
            val current = Settings.Secure.getInt(resolver, KEY_DALTONIZER_ENABLED, 0)
            Settings.Secure.putInt(resolver, KEY_DALTONIZER_ENABLED, current)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    /**
     * Bonus hardware blue-light filter using Android's native Night Display setting
     * when supported by the TV firmware (paired with TYPE_ACCESSIBILITY_OVERLAY tint).
     */
    fun setNightDisplay(resolver: ContentResolver, enabled: Boolean, intensityPercent: Int) {
        runCatching {
            if (enabled) {
                val clamped = intensityPercent.coerceIn(10, 85)
                val kelvin = (4200 - (clamped * 36)).coerceIn(1200, 4000)
                Settings.Secure.putInt(resolver, KEY_NIGHT_TEMP, kelvin)
                Settings.Secure.putInt(resolver, KEY_NIGHT_DISPLAY, 1)
            } else {
                Settings.Secure.putInt(resolver, KEY_NIGHT_DISPLAY, 0)
            }
        }
    }
}
