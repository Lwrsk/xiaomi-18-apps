package com.lorris.mediacontrol

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private const val REAR_OVERRIDE = "rear_override"
    private const val REAR_LAST = "rear_last"
    private const val KEEP_LIT = "keep_lit"
    private const val GUARD_XIAOMI = "guard_xiaomi"
    private const val BADGE = "badge_mode"
    private const val SAVED_TIMEOUT = "saved_timeout"

    private fun p(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences("media_control", Context.MODE_PRIVATE)

    /** A display id typed in by hand, overriding the automatic choice. */
    fun rearIdOverride(c: Context): Int? = p(c).getInt(REAR_OVERRIDE, -1).takeIf { it >= 0 }

    fun setRearIdOverride(c: Context, id: Int?) {
        val e = p(c).edit()
        if (id == null) e.remove(REAR_OVERRIDE) else e.putInt(REAR_OVERRIDE, id)
        e.apply()
    }

    fun lastRearId(c: Context): Int? = p(c).getInt(REAR_LAST, -1).takeIf { it >= 0 }

    fun setLastRearId(c: Context, id: Int) {
        p(c).edit().putInt(REAR_LAST, id).apply()
    }

    fun keepLit(c: Context): Boolean = p(c).getBoolean(KEEP_LIT, true)

    fun setKeepLit(c: Context, value: Boolean) {
        p(c).edit().putBoolean(KEEP_LIT, value).apply()
    }

    fun guardXiaomi(c: Context): Boolean = p(c).getBoolean(GUARD_XIAOMI, true)

    fun setGuardXiaomi(c: Context, value: Boolean) {
        p(c).edit().putBoolean(GUARD_XIAOMI, value).apply()
    }

    fun badgeMode(c: Context): Boolean = p(c).getBoolean(BADGE, false)

    fun setBadgeMode(c: Context, value: Boolean) {
        p(c).edit().putBoolean(BADGE, value).apply()
    }

    /** Xiaomi's own rear timeout before we changed it ("null" if it was unset). */
    fun savedTimeout(c: Context): String? = p(c).getString(SAVED_TIMEOUT, null)

    fun setSavedTimeout(c: Context, value: String) {
        p(c).edit().putString(SAVED_TIMEOUT, value).commit()
    }

    fun clearSavedTimeout(c: Context) {
        p(c).edit().remove(SAVED_TIMEOUT).commit()
    }
}
