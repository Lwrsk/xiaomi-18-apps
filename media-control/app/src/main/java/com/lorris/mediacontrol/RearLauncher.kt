package com.lorris.mediacontrol

import android.app.Activity
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.widget.Toast
import java.util.UUID
import kotlin.concurrent.thread

/** Puts the player on the rear display, and takes it off again. */
object RearLauncher {
    private const val DIRECT_LAUNCH_WAIT_MS = 1500L
    private val main = Handler(Looper.getMainLooper())

    fun send(activity: Activity) {
        val app = activity.applicationContext
        val rear = RearDisplays.find(activity)
        if (rear == null) {
            AppLog.i("Aucun écran arrière trouvé")
            toast(app, "Aucun écran arrière trouvé — voir Diagnostic")
            return
        }
        val existing = RearActivity.currentActivity()
        if (existing != null) {
            if (existing.isOnRear()) {
                // It may be there but hidden under Xiaomi's back screen, or on a dark back
                // screen: launch it again, which brings it to the front and wakes the screen.
                AppLog.i("Lecteur déjà sur l'écran #$rear : remise au premier plan")
            } else {
                // Stuck on the main screen: replace it (no restore, since a new launch follows).
                RearActivity.expectedToken = null
                existing.finish()
            }
        }

        val token = UUID.randomUUID().toString()
        RearActivity.expectedToken = token
        val pkg = activity.packageName

        if (Shell.ready()) {
            val locked = activity.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
            thread(name = "mc-send") {
                if (!locked) {
                    val r = Shell.startPlayer(pkg, rear, token)
                    AppLog.i("Lancement direct sur l'écran #$rear : ${r.summary()}")
                    if (r.ok) {
                        Thread.sleep(DIRECT_LAUNCH_WAIT_MS)
                        // Arrived, or opened on the main screen and moving itself: done either way.
                        if (RearActivity.currentActivity()?.token == token) return@thread
                        AppLog.i("Rien n'est apparu : ouverture sur l'écran principal puis déplacement")
                    }
                } else {
                    AppLog.i("Téléphone verrouillé : ouverture sur l'écran principal puis déplacement")
                }
                val m = Shell.startPlayer(pkg, Display.DEFAULT_DISPLAY, token)
                AppLog.i("Ouverture sur l'écran principal : ${m.summary()}")
                if (!m.ok) toast(app, "Échec du lancement — voir Diagnostic")
            }
        } else {
            // Without Shizuku: ask Android directly. HyperOS usually refuses, but it costs nothing.
            val intent = Intent(activity, RearActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(RearActivity.EXTRA_TOKEN, token)
            try {
                activity.startActivity(intent, ActivityOptions.makeBasic().setLaunchDisplayId(rear).toBundle())
                AppLog.i("Sans Shizuku : lancement demandé sur l'écran #$rear")
            } catch (e: Exception) {
                AppLog.i("Sans Shizuku : refusé (${e.javaClass.simpleName}: ${e.message})")
                toast(app, "HyperOS refuse sans Shizuku — active-le (étape 2)")
            }
        }
    }

    /** Takes the player off the back and gives the screen back to Xiaomi. */
    fun bringBack(activity: Activity) {
        val app = activity.applicationContext
        val existing = RearActivity.currentActivity()
        if (existing != null) {
            existing.finish() // its onDestroy puts Xiaomi's settings and screen back
            return
        }
        // Nothing showing: still undo anything left over (after a crash, say).
        if (!Shell.ready()) {
            toast(app, "Rien au dos")
            return
        }
        val rear = RearDisplays.find(activity)
        thread(name = "mc-restore") {
            RearTweaks.restore(app)
            if (rear != null) AppLog.i("Écran Xiaomi rétabli : ${Shell.restoreXiaomiLauncher(rear).summary()}")
        }
        toast(app, "Écran Xiaomi rétabli")
    }

    private fun toast(context: Context, message: String) {
        main.post { Toast.makeText(context, message, Toast.LENGTH_LONG).show() }
    }
}
