package com.lorris.mediacontrol

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private const val REAR_OVERRIDE = "rear_override"
    private const val REAR_LAST = "rear_last"
    private const val KEEP_LIT = "keep_lit"
    private const val GUARD_XIAOMI = "guard_xiaomi"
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

    // Look of the rear player.

    const val STYLE = "style"
    const val ACCENT = "accent"

    /** The rear player's style. */
    enum class Style(val key: String) { AURA("aura"), GRAPHITE("graphite"), CHRONO("chrono") }

    /** The fixed accent colours; null in [accent] means Auto (from the cover or video). */
    val ACCENTS = intArrayOf(
        0xFFD9A05B.toInt(), // amber
        0xFFE0565B.toInt(), // red
        0xFF6E9BFF.toInt(), // blue
        0xFF5FB98E.toInt(), // green
        0xFFCDB38A.toInt(), // champagne
        0xFFD8D8DC.toInt(), // silver
    )

    fun shared(c: Context): SharedPreferences = p(c)

    fun style(c: Context): Style {
        val key = p(c).getString(STYLE, Style.AURA.key)
        return Style.values().firstOrNull { it.key == key } ?: Style.AURA
    }

    fun setStyle(c: Context, style: Style) {
        p(c).edit().putString(STYLE, style.key).apply()
    }

    /** The chosen accent, or null for Auto. */
    fun accent(c: Context): Int? = if (p(c).contains(ACCENT)) p(c).getInt(ACCENT, 0) else null

    fun setAccent(c: Context, color: Int?) {
        val e = p(c).edit()
        if (color == null) e.remove(ACCENT) else e.putInt(ACCENT, color)
        e.apply()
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
