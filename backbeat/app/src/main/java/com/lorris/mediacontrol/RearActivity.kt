package com.lorris.mediacontrol

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Toast
import java.lang.ref.WeakReference
import kotlin.concurrent.thread

/**
 * The player on the rear display.
 *
 * Launched by [RearLauncher] with a one-time token. If HyperOS opens it on the main screen
 * instead (always the case while locked), it stays see-through and untouchable there and moves
 * its own task to the rear display through Shizuku; Android then rebuilds it on the rear.
 * Opened any other way (the "test" button), it's simply a full-screen player.
 */
class RearActivity : Activity() {

    companion object {
        const val EXTRA_TOKEN = "token"
        private const val STATE_ARRIVED = "arrived"
        private const val STRANDED_MS = 4000L

        /** The token of the launch we're waiting for; anything else gets no privileged steps. */
        @Volatile
        var expectedToken: String? = null

        @Volatile
        private var current: WeakReference<RearActivity>? = null

        fun currentActivity(): RearActivity? = current?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }
    }

    var token: String? = null
        private set
    private var privileged = false
    private var onRear = false
    private var arrived = false
    private val main = Handler(Looper.getMainLooper())

    private val stranded = Runnable {
        val here = display?.displayId ?: Display.DEFAULT_DISPLAY
        if (here != Display.DEFAULT_DISPLAY) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
            showPlayer(here)
        } else {
            AppLog.i("Toujours sur l'écran principal après ${STRANDED_MS / 1000} s : abandon")
            toast(R.string.toast_stranded)
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        token = intent.getStringExtra(EXTRA_TOKEN)
        privileged = token != null && token == expectedToken
        arrived = savedInstanceState?.getBoolean(STATE_ARRIVED) == true
        current = WeakReference(this)
        setShowWhenLocked(true)
        MediaHub.init(this)

        val here = display?.displayId ?: Display.DEFAULT_DISPLAY
        if (here == Display.DEFAULT_DISPLAY && privileged) {
            moveToRear()
        } else {
            showPlayer(here)
        }
    }

    fun isOnRear(): Boolean = onRear

    /** Opened on the main screen on its way to the back: move our own task there. */
    private fun moveToRear() {
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        val rear = RearDisplays.find(this)
        if (rear == null || !Shell.ready()) {
            AppLog.i("Ouvert sur l'écran principal, et ${if (rear == null) "aucun écran arrière trouvé" else "Shizuku n'est pas prêt"}")
            toast(R.string.toast_needs_shizuku)
            finish()
            return
        }
        main.postDelayed(stranded, STRANDED_MS)
        val task = taskId
        thread(name = "mc-move") {
            val r = Shell.moveTask(task, rear)
            AppLog.i("Déplacement vers l'écran #$rear : ${r.summary()}")
            if (!r.ok) {
                main.post {
                    main.removeCallbacks(stranded)
                    toast(R.string.toast_move_refused)
                    finish()
                }
            }
        }
    }

    private fun showPlayer(here: Int) {
        main.removeCallbacks(stranded)
        onRear = here != Display.DEFAULT_DISPLAY
        setTranslucent(false)
        window.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        val view = NeonPlayerView(this)
        view.mode = if (Prefs.badgeMode(this)) NeonPlayerView.Mode.BADGE else NeonPlayerView.Mode.VISUALIZER
        view.onModeChanged = { m -> Prefs.setBadgeMode(this, m == NeonPlayerView.Mode.BADGE) }
        view.longPressAction = {
            AppLog.i("Appui long : fermeture du lecteur")
            finish()
        }
        val d = display
        if (onRear && d != null) {
            // Keep clear of the camera lenses, and ring them in neon.
            val camera = RearCamera.current(d)
            view.setCamera(camera.rects, camera.width, camera.height, drawGlass = false)
            AppLog.i("Objectifs au dos : ${RearCamera.describe(camera)}")
        }
        setContentView(view)
        window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        if (onRear) {
            AppLog.i("Lecteur affiché sur l'écran arrière #$here ✔")
            if (privileged && !arrived) {
                arrived = true
                afterArrival(here)
            }
        } else {
            AppLog.i("Lecteur ouvert sur l'écran principal (test)")
        }
    }

    /** Wake the back screen, keep it lit, and stop Xiaomi's launcher from taking it back. */
    private fun afterArrival(rear: Int) {
        if (!Shell.ready()) return
        val app = applicationContext
        val pkg = packageName
        val keepLit = Prefs.keepLit(app)
        val guard = Prefs.guardXiaomi(app)
        val launchToken = token ?: return
        thread(name = "mc-arrival") {
            AppLog.i("Réveil du dos : ${Shell.wake(rear).summary()}")
            if (keepLit) RearTweaks.keepLit(app)
            Thread.sleep(700)
            var tasks = Shell.taskList()
            if (tasks == null) {
                AppLog.i("Liste des tâches illisible")
                return@thread
            }
            var onRearNow = Tasks.packagesOn(tasks, rear)
            AppLog.i("Tâches au dos (devant d'abord) : ${onRearNow.joinToString().ifBlank { "aucune" }}")
            if (onRearNow.firstOrNull() != pkg) {
                // Something (Xiaomi's back screen) is in front of the player: bring it forward.
                AppLog.i("Lecteur caché → remis devant : ${Shell.startPlayer(pkg, rear, launchToken).summary()}")
                Thread.sleep(600)
                tasks = Shell.taskList() ?: return@thread
                onRearNow = Tasks.packagesOn(tasks, rear)
                AppLog.i("Tâches au dos maintenant : ${onRearNow.joinToString().ifBlank { "aucune" }}")
            }
            if (guard && Tasks.xiaomiLauncherUnder(tasks, rear, pkg)) {
                AppLog.i("Écran Xiaomi sous le lecteur → relancé sans son launcher : ${Shell.restartXiaomiRearApp().summary()}")
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val t = intent.getStringExtra(EXTRA_TOKEN)
        AppLog.i("Lecteur relancé (écran #${display?.displayId})")
        if (t != null && t == expectedToken && t != token) {
            token = t
            privileged = true
            arrived = false
            val here = display?.displayId ?: Display.DEFAULT_DISPLAY
            if (here == Display.DEFAULT_DISPLAY) moveToRear() else showPlayer(here)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_ARRIVED, arrived)
    }

    override fun onDestroy() {
        main.removeCallbacks(stranded)
        if (current?.get() === this) current = null
        // Leaving the back for good (not just rebuilt, nor replaced by a newer launch):
        // put Xiaomi's timeout and its own back screen back.
        val leaving = isFinishing && onRear && privileged && token == expectedToken
        val rear = display?.displayId
        super.onDestroy()
        if (leaving) {
            expectedToken = null
            val app = applicationContext
            thread(name = "mc-restore") {
                RearTweaks.restore(app)
                if (rear != null && rear != Display.DEFAULT_DISPLAY) {
                    AppLog.i("Écran Xiaomi rétabli : ${Shell.restoreXiaomiLauncher(rear).summary()}")
                }
            }
        }
    }

    private fun toast(message: Int) {
        Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
    }
}
