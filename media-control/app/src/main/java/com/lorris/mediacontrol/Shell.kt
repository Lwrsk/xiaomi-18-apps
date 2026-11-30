package com.lorris.mediacontrol

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import java.lang.reflect.InvocationTargetException
import kotlin.concurrent.thread

/**
 * The few privileged commands the app runs, through Shizuku (shell / ADB identity).
 * Arguments go straight to the process, never through a shell, so nothing can be injected.
 *
 * The commands and Xiaomi package names come from the open source Mi Back Screen app
 * (MIT licence, github.com/totallynotkasai/mi-back-screen), tested on the Xiaomi 17 Pro Max.
 * Call these off the main thread.
 */
object Shell {
    private const val AM = "/system/bin/am"
    private const val CMD = "/system/bin/cmd"
    private const val INPUT = "/system/bin/input"

    const val XIAOMI_REAR_PACKAGE = "com.xiaomi.subscreencenter"
    private const val REAR_TIMEOUT_SETTING = "subscreen_display_time"

    // Xiaomi's back screen launcher has had different names across HyperOS builds.
    private val XIAOMI_REAR_LAUNCHERS = listOf(
        "$XIAOMI_REAR_PACKAGE/.SubScreenLauncher",
        "$XIAOMI_REAR_PACKAGE/.subscreenlauncher.SubScreenLauncherActivity",
        "com.xiaomi.mirror/.SubscreenLauncher",
    )

    data class Result(val code: Int?, val out: String, val err: String) {
        /** `am start` can exit 0 yet print "Error: ..." when it started nothing. */
        val ok: Boolean
            get() = code == 0 && (out + "\n" + err).lineSequence().none { it.trimStart().startsWith("Error") }

        fun summary(): String = when {
            code == null -> "délai dépassé"
            ok -> "ok"
            else -> {
                val last = (out.trim() + "\n" + err.trim()).trim().lines().lastOrNull().orEmpty()
                "échec ($code) : $last"
            }
        }
    }

    /** Shizuku is running (its binder answers). */
    fun available(): Boolean = try {
        Shizuku.pingBinder()
    } catch (e: Throwable) {
        false
    }

    /** Shizuku is running and this app may use it. */
    fun ready(): Boolean = try {
        Shizuku.pingBinder() &&
            !Shizuku.isPreV11() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: Throwable) {
        false
    }

    // Shizuku.newProcess isn't public in API 13, but it's the simplest way to run a command.
    private val newProcessMethod by lazy {
        Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java,
        ).apply { isAccessible = true }
    }

    fun run(vararg command: String, timeoutMs: Long = 5000L): Result {
        if (!ready()) return Result(-1, "", "Shizuku n'est pas prêt")
        return try {
            val process = newProcessMethod.invoke(null, arrayOf(*command), null, null) as Process
            try {
                process.outputStream.close()
            } catch (e: Exception) {
                // Nothing to send anyway.
            }
            val out = StringBuffer()
            val err = StringBuffer()
            val outReader = thread(isDaemon = true, name = "mc-out") {
                try {
                    out.append(process.inputStream.bufferedReader().readText())
                } catch (e: Exception) {
                    // Closed after a timeout.
                }
            }
            val errReader = thread(isDaemon = true, name = "mc-err") {
                try {
                    err.append(process.errorStream.bufferedReader().readText())
                } catch (e: Exception) {
                    // Closed after a timeout.
                }
            }
            var code: Int? = null
            val waiter = thread(isDaemon = true, name = "mc-wait") {
                try {
                    code = process.waitFor()
                } catch (e: Exception) {
                    // Shizuku went away.
                }
            }
            waiter.join(timeoutMs)
            if (waiter.isAlive) {
                try {
                    process.destroy()
                } catch (e: Exception) {
                    // Gone already.
                }
            }
            outReader.join(500)
            errReader.join(500)
            Result(code, out.toString(), err.toString())
        } catch (e: Throwable) {
            val cause = (e as? InvocationTargetException)?.targetException ?: e
            Result(-1, "", "Error: ${cause.javaClass.simpleName}: ${cause.message}")
        }
    }

    /** Opens the player ([RearActivity]) on [displayId]. */
    fun startPlayer(packageName: String, displayId: Int, token: String) = run(
        AM, "start", "--display", displayId.toString(),
        "-n", "$packageName/.RearActivity",
        "--es", RearActivity.EXTRA_TOKEN, token,
    )

    /** Moves a whole task (our player) to another display. */
    fun moveTask(taskId: Int, displayId: Int) =
        run(AM, "display", "move-stack", taskId.toString(), displayId.toString())

    /** Lights a display up, as if it had been tapped. */
    fun wake(displayId: Int) = run(INPUT, "-d", displayId.toString(), "keyevent", "KEYCODE_WAKEUP")

    /** Grants Notification access, as the switch in Settings does (works around "restricted settings"). */
    fun allowNotificationListener(component: String) = run(CMD, "notification", "allow_listener", component)

    /** What `am stack list` prints, or null. */
    fun taskList(): String? = run(AM, "stack", "list", timeoutMs = 3000L).let { if (it.code == 0) it.out else null }

    /** Xiaomi's back screen app restarts itself straight away, without its launcher. */
    fun restartXiaomiRearApp() = run(AM, "force-stop", XIAOMI_REAR_PACKAGE)

    /** Puts Xiaomi's own back screen (clock, widgets) in front again. */
    fun restoreXiaomiLauncher(displayId: Int): Result {
        var last = Result(-1, "", "aucun launcher Xiaomi trouvé")
        for (launcher in XIAOMI_REAR_LAUNCHERS) {
            val r = run(AM, "start", "--display", displayId.toString(), "-n", launcher)
            if (r.ok) return r
            last = r
        }
        return last
    }

    /** How long Xiaomi keeps the back screen lit, in ms; "null" if unset. */
    fun rearTimeout(): String? =
        run(CMD, "settings", "get", "system", REAR_TIMEOUT_SETTING).let { if (it.code == 0) it.out.trim() else null }

    fun setRearTimeout(ms: Long) = run(CMD, "settings", "put", "system", REAR_TIMEOUT_SETTING, ms.toString())

    fun clearRearTimeout() = run(CMD, "settings", "delete", "system", REAR_TIMEOUT_SETTING)
}

/** Reads `am stack list` (parsing adapted from Mi Back Screen's TaskList, MIT). */
object Tasks {
    private val ROOT_TASK = Regex("""^RootTask id=\d+ .*\bdisplayId=(\d+)\b""")
    private val TASK = Regex("""^\s+taskId=(\d+): ([^/\s]+)/""")

    /** The packages with a task on [displayId], the one in front first. */
    fun packagesOn(output: String, displayId: Int): List<String> {
        val found = mutableListOf<String>()
        var display: Int? = null
        for (line in output.lineSequence()) {
            val root = ROOT_TASK.find(line)
            if (root != null) {
                display = root.groupValues[1].toInt()
                continue
            }
            val task = TASK.find(line) ?: continue
            if (display == displayId) found += task.groupValues[2]
        }
        return found.distinct()
    }

    /**
     * Whether Xiaomi's back screen launcher is under [frontPackage] on [displayId]. Once it is,
     * Xiaomi removes whatever is on top the first time the back screen dims; restarting
     * Xiaomi's app once brings it back without its launcher.
     */
    fun xiaomiLauncherUnder(output: String, displayId: Int, frontPackage: String): Boolean {
        val packages = packagesOn(output, displayId)
        return packages.firstOrNull() == frontPackage && Shell.XIAOMI_REAR_PACKAGE in packages
    }
}

/** Xiaomi settings changed while the player is on the back, always put back afterwards. */
object RearTweaks {
    private const val KEEP_LIT_MS = 5 * 60_000L

    /** Shell thread. */
    fun keepLit(c: android.content.Context) {
        if (Prefs.savedTimeout(c) == null) {
            val current = Shell.rearTimeout()
            if (current == null) {
                AppLog.i("Délai d'extinction du dos illisible : inchangé")
                return
            }
            Prefs.setSavedTimeout(c, current)
        }
        AppLog.i("Dos allumé ${KEEP_LIT_MS / 60_000} min : ${Shell.setRearTimeout(KEEP_LIT_MS).summary()}")
    }

    /** Shell thread. */
    fun restore(c: android.content.Context) {
        val saved = Prefs.savedTimeout(c) ?: return
        val value = saved.trim().toLongOrNull()
        val r = if (value == null) Shell.clearRearTimeout() else Shell.setRearTimeout(value)
        AppLog.i("Délai d'extinction rétabli (${value?.let { "$it ms" } ?: "par défaut"}) : ${r.summary()}")
        if (r.ok) Prefs.clearSavedTimeout(c)
    }
}
