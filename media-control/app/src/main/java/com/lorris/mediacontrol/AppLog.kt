package com.lorris.mediacontrol

import android.os.Handler
import android.os.Looper
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A short in-memory log, shown in the app's Diagnostic card (handy to copy and share). */
object AppLog {
    private const val MAX_LINES = 80
    private val lines = ArrayDeque<String>()
    private val time = SimpleDateFormat("HH:mm:ss", Locale.ROOT)
    private val listeners = LinkedHashSet<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun i(message: String) {
        Log.i("MediaControl", message)
        synchronized(lines) {
            lines.addLast("${time.format(Date())}  $message")
            while (lines.size > MAX_LINES) lines.removeFirst()
        }
        main.post { for (l in listeners.toList()) l() }
    }

    fun text(): String = synchronized(lines) {
        if (lines.isEmpty()) "(vide)" else lines.joinToString("\n")
    }

    /** Main thread only. */
    fun addListener(l: () -> Unit) {
        listeners += l
    }

    /** Main thread only. */
    fun removeListener(l: () -> Unit) {
        listeners -= l
    }
}
