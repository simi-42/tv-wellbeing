package com.zenith.tvwellbeing.utils

import android.content.ContentResolver
import android.provider.Settings

object DaltonizerHelper {
    private const val KEY_DALTONIZER = "accessibility_display_daltonizer"
    private const val KEY_DALTONIZER_ENABLED = "accessibility_display_daltonizer_enabled"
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

    fun canControlGrayscale(resolver: ContentResolver): Boolean {
        return try {
            val current = Settings.Secure.getInt(resolver, KEY_DALTONIZER_ENABLED, 0)
            Settings.Secure.putInt(resolver, KEY_DALTONIZER_ENABLED, current)
            true
        } catch (_: SecurityException) {
            false
        }
    }
}
