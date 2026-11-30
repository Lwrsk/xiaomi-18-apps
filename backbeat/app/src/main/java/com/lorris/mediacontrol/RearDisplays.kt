package com.lorris.mediacontrol

import android.content.Context
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display

/** Finds which display is the back screen. */
object RearDisplays {
    // The 17 Pro Max back screen measures 976 x 596 (either way round); the 18 Pro Max is
    // reported with the same resolution. Other sizes still work through the fallbacks.
    private const val LONG_SIDE = 976
    private const val SHORT_SIDE = 596

    data class Info(
        val id: Int,
        val name: String,
        val width: Int,
        val height: Int,
        val flags: Int,
        val state: Int = Display.STATE_UNKNOWN,
        val cutout: String = "",
    ) {
        val isPrivate: Boolean get() = (flags and Display.FLAG_PRIVATE) != 0

        fun describe(): String {
            val tags = buildList {
                if (id == Display.DEFAULT_DISPLAY) add("principal")
                if (isPrivate) add("privé")
                if ((flags and Display.FLAG_PRESENTATION) != 0) add("présentation")
                if ((flags and Display.FLAG_SECURE) != 0) add("sécurisé")
            }
            val power = when (state) {
                Display.STATE_ON -> "allumé"
                Display.STATE_OFF -> "éteint"
                Display.STATE_DOZE, Display.STATE_DOZE_SUSPEND -> "veille"
                else -> "état $state"
            }
            val base = "#$id  $name  ${width}×$height  $power" + if (tags.isEmpty()) "" else "  [${tags.joinToString()}]"
            return if (cutout.isEmpty()) base else "$base\n    découpe : $cutout"
        }
    }

    @Suppress("DEPRECATION")
    fun list(context: Context): List<Info> {
        val dm = context.getSystemService(DisplayManager::class.java) ?: return emptyList()
        return dm.displays.map { d ->
            val m = DisplayMetrics()
            d.getRealMetrics(m)
            val cutout = d.cutout?.boundingRects.orEmpty().joinToString { it.toShortString() }
            Info(d.displayId, d.name ?: "?", m.widthPixels, m.heightPixels, d.flags, d.state, cutout)
        }
    }

    /** The back screen's id, or null if none is found. */
    fun find(context: Context): Int? {
        Prefs.rearIdOverride(context)?.let { return it }
        val others = list(context).filter { it.id != Display.DEFAULT_DISPLAY && !it.isPrivate }
        val sized = others.filter {
            maxOf(it.width, it.height) == LONG_SIDE && minOf(it.width, it.height) == SHORT_SIDE
        }
        val remembered = Prefs.lastRearId(context)
        val id = sized.firstOrNull { it.id == remembered }?.id
            ?: sized.minByOrNull { it.id }?.id
            ?: others.firstOrNull { it.id == remembered }?.id
            ?: others.minByOrNull { it.id }?.id
        if (id != null && id != remembered) Prefs.setLastRearId(context, id)
        return id
    }
}
