package com.lorris.mediacontrol

import android.app.Activity
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku
import kotlin.concurrent.thread

/** Setup and testing, on the main screen. */
class MainActivity : Activity() {

    private companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        const val REQUEST_SHIZUKU = 42
        val BG = 0xFF050816.toInt()
        val CARD = 0xFF0E1440.toInt()
        val CARD_STROKE = 0xFF27307A.toInt()
        val CYAN = 0xFF00E5FF.toInt()
        val LILAC = 0xFFB9A6FF.toInt()
        val DIM = 0xFF8C95C4.toInt()
        val OK = 0xFF4CFFB0.toInt()
        val WARN = 0xFFFF6B9A.toInt()
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var accessStatus: TextView
    private lateinit var shizukuStatus: TextView
    private lateinit var rearStatus: TextView
    private lateinit var displaysView: TextView
    private lateinit var logView: TextView
    private lateinit var overrideInput: EditText

    private val binderReceived = Shizuku.OnBinderReceivedListener { main.post { refreshStatus() } }
    private val binderDead = Shizuku.OnBinderDeadListener { main.post { refreshStatus() } }
    private val permissionResult = Shizuku.OnRequestPermissionResultListener { _, grantResult ->
        main.post {
            val granted = grantResult == PackageManager.PERMISSION_GRANTED
            AppLog.i(if (granted) "Shizuku : accès accordé" else "Shizuku : accès refusé")
            refreshStatus()
        }
    }
    private val logListener: () -> Unit = {
        if (::logView.isInitialized) logView.text = AppLog.text()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MediaHub.init(this)
        setContentView(buildUi())
        Shizuku.addBinderReceivedListenerSticky(binderReceived)
        Shizuku.addBinderDeadListener(binderDead)
        Shizuku.addRequestPermissionResultListener(permissionResult)
        AppLog.addListener(logListener)
    }

    override fun onResume() {
        super.onResume()
        MediaHub.refresh()
        refreshStatus()
    }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(binderReceived)
        Shizuku.removeBinderDeadListener(binderDead)
        Shizuku.removeRequestPermissionResultListener(permissionResult)
        AppLog.removeListener(logListener)
        super.onDestroy()
    }

    // UI

    private fun buildUi(): View {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(BG)
            isFillViewport = true
            clipToPadding = false
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(28))
        }
        scroll.addView(col, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        col.addView(label("Media Control", 26f, Color.WHITE, bold = true))
        col.addView(label("Lecteur néon pour l'écran arrière", 14f, LILAC))

        // Live preview, with the rear display's proportions (976 × 596).
        val frame = object : FrameLayout(this@MainActivity) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val w = MeasureSpec.getSize(widthMeasureSpec)
                val h = w * 596 / 976
                super.onMeasure(
                    MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY),
                )
            }
        }
        frame.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, view.height * 0.17f)
            }
        }
        frame.clipToOutline = true
        val preview = NeonPlayerView(this)
        preview.mode = if (Prefs.badgeMode(this)) NeonPlayerView.Mode.BADGE else NeonPlayerView.Mode.VISUALIZER
        preview.onModeChanged = { m -> Prefs.setBadgeMode(this, m == NeonPlayerView.Mode.BADGE) }
        frame.addView(preview, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        col.addView(frame, lp(top = 16))
        col.addView(
            label("Aperçu en direct · touche le fond : visualiseur ⇄ badge · glisse ← → : ±10 s", 12f, DIM),
            lp(top = 6),
        )

        // 1. Notification access
        val c1 = card(col, "1 · Accès aux notifications")
        accessStatus = label("", 14f, Color.WHITE)
        c1.addView(accessStatus, lp(top = 6))
        c1.addView(label("Android l'exige pour lire et piloter la lecture en cours (Brave, Spotify, VLC…). Rien n'est lu d'autre.", 12f, DIM), lp(top = 4))
        c1.addView(button("Autoriser l'accès", primary = true) { grantNotificationAccess() }, lp(top = 10))

        // 2. Shizuku
        val c2 = card(col, "2 · Shizuku (droits ADB, sans root)")
        shizukuStatus = label("", 14f, Color.WHITE)
        c2.addView(shizukuStatus, lp(top = 6))
        c2.addView(label("HyperOS n'autorise pas les applis normales sur l'écran arrière : Shizuku permet de l'y placer. À relancer après chaque redémarrage du téléphone.", 12f, DIM), lp(top = 4))
        c2.addView(row(button("Autoriser", primary = true) { requestShizuku() }, button("Ouvrir Shizuku") { openShizuku() }), lp(top = 10))

        // 3. Rear display
        val c3 = card(col, "3 · Écran arrière")
        rearStatus = label("", 14f, Color.WHITE)
        c3.addView(rearStatus, lp(top = 6))
        c3.addView(checkBox("Garder le dos allumé 5 min", Prefs.keepLit(this)) { Prefs.setKeepLit(this, it) }, lp(top = 6))
        c3.addView(checkBox("Empêcher l'écran Xiaomi de reprendre la main", Prefs.guardXiaomi(this)) { Prefs.setGuardXiaomi(this, it) })
        c3.addView(row(button("Envoyer au dos ▶", primary = true) { RearLauncher.send(this) }, button("Ramener") { RearLauncher.bringBack(this) }), lp(top = 10))
        c3.addView(label("Au dos : appui long n'importe où pour fermer.", 12f, DIM), lp(top = 6))
        overrideInput = EditText(this).apply {
            hint = "auto"
            inputType = InputType.TYPE_CLASS_NUMBER
            setTextColor(Color.WHITE)
            setHintTextColor(DIM)
            setText(Prefs.rearIdOverride(this@MainActivity)?.toString() ?: "")
        }
        c3.addView(label("Numéro d'écran forcé (vide = automatique)", 12f, DIM), lp(top = 12))
        c3.addView(row(overrideInput, button("Appliquer") { applyOverride() }))

        // Diagnostic
        val c4 = card(col, "Diagnostic")
        displaysView = label("", 12f, Color.WHITE, mono = true)
        c4.addView(displaysView, lp(top = 6))
        c4.addView(label("Journal", 13f, CYAN, bold = true), lp(top = 12))
        logView = label(AppLog.text(), 11f, LILAC, mono = true)
        c4.addView(logView, lp(top = 4))
        c4.addView(
            row(
                button("Copier le diagnostic") { copyDiagnostic() },
                button("Lecteur plein écran") { startActivity(Intent(this, RearActivity::class.java)) },
            ),
            lp(top = 10),
        )
        return scroll
    }

    private fun refreshStatus() {
        val component = ComponentName(this, MediaListenerService::class.java)
        val granted = getSystemService(NotificationManager::class.java)?.isNotificationListenerAccessGranted(component) == true
        setStatus(accessStatus, if (granted) "✔ Accès accordé" else "✖ Pas encore autorisé", granted)

        val (shizukuText, shizukuOk) = shizukuState()
        setStatus(shizukuStatus, shizukuText, shizukuOk)

        val displays = RearDisplays.list(this)
        val rear = RearDisplays.find(this)
        val info = displays.firstOrNull { it.id == rear }
        val forced = Prefs.rearIdOverride(this) != null
        val rearText = when {
            rear == null -> "✖ Aucun écran arrière détecté"
            info != null -> "✔ Écran #${info.id} · ${info.width}×${info.height}" + if (forced) " (forcé)" else ""
            else -> "✖ Écran #$rear forcé, mais introuvable"
        }
        setStatus(rearStatus, rearText, rear != null && info != null)
        displaysView.text = "Écrans vus par Android :\n" + displays.joinToString("\n") { it.describe() }
        logView.text = AppLog.text()
    }

    private fun shizukuState(): Pair<String, Boolean> {
        val installed = try {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
        if (!Shell.available()) {
            return (if (installed) "✖ Shizuku installé mais pas démarré" else "✖ Shizuku n'est pas installé") to false
        }
        return try {
            when {
                Shizuku.isPreV11() -> "✖ Version de Shizuku trop ancienne" to false
                Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> "✖ Media Control pas encore autorisé" to false
                else -> "✔ Prêt" to true
            }
        } catch (e: Throwable) {
            "✖ ${e.message}" to false
        }
    }

    // Actions

    private fun grantNotificationAccess() {
        val component = ComponentName(this, MediaListenerService::class.java)
        if (Shell.ready()) {
            thread(name = "mc-listener") {
                val r = Shell.allowNotificationListener(component.flattenToString())
                AppLog.i("Accès aux notifications via Shizuku : ${r.summary()}")
                main.postDelayed({
                    MediaHub.refresh()
                    refreshStatus()
                }, 600)
            }
            return
        }
        val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component.flattenToString())
        try {
            startActivity(detail)
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        Toast.makeText(
            this,
            "Option grisée ? Infos de l'appli → ⋮ → Autoriser les paramètres restreints. Ou autorise d'abord Shizuku : un tap suffit.",
            Toast.LENGTH_LONG,
        ).show()
    }

    private fun requestShizuku() {
        if (!Shell.available()) {
            openShizuku()
            return
        }
        try {
            when {
                Shizuku.isPreV11() -> Toast.makeText(this, "Mets Shizuku à jour", Toast.LENGTH_LONG).show()
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> refreshStatus()
                else -> Shizuku.requestPermission(REQUEST_SHIZUKU)
            }
        } catch (e: Throwable) {
            AppLog.i("Shizuku : ${e.message}")
        }
    }

    private fun openShizuku() {
        val launch = packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
        val intent = launch ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/"))
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "Installe Shizuku depuis le Play Store", Toast.LENGTH_LONG).show()
        }
    }

    private fun applyOverride() {
        val id = overrideInput.text.toString().trim().toIntOrNull()
        Prefs.setRearIdOverride(this, id)
        AppLog.i(if (id == null) "Écran arrière : automatique" else "Écran arrière forcé : #$id")
        refreshStatus()
    }

    private fun copyDiagnostic() {
        val text = buildString {
            appendLine("Media Control — diagnostic")
            appendLine("Notifications : ${accessStatus.text}")
            appendLine("Shizuku : ${shizukuStatus.text}")
            appendLine("Écran arrière : ${rearStatus.text}")
            appendLine()
            appendLine(displaysView.text)
            appendLine()
            append(AppLog.text())
        }
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Media Control", text))
        Toast.makeText(this, "Diagnostic copié", Toast.LENGTH_SHORT).show()
    }

    // Small view helpers

    private fun card(parent: LinearLayout, title: String): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(14))
            background = GradientDrawable().apply {
                setColor(CARD)
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), CARD_STROKE)
            }
        }
        c.addView(label(title, 16f, CYAN, bold = true))
        parent.addView(c, lp(top = 14))
        return c
    }

    private fun label(s: String, sizeSp: Float, color: Int, bold: Boolean = false, mono: Boolean = false): TextView =
        TextView(this).apply {
            text = s
            textSize = sizeSp
            setTextColor(color)
            typeface = when {
                mono -> Typeface.MONOSPACE
                bold -> Typeface.DEFAULT_BOLD
                else -> Typeface.DEFAULT
            }
        }

    private fun button(s: String, primary: Boolean = false, onClick: () -> Unit): Button =
        Button(this).apply {
            text = s
            isAllCaps = false
            textSize = 14f
            setTextColor(if (primary) BG else Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                if (primary) setColor(CYAN) else setStroke(dp(1), CYAN)
            }
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { onClick() }
        }

    private fun checkBox(s: String, checked: Boolean, onChange: (Boolean) -> Unit): CheckBox =
        CheckBox(this).apply {
            text = s
            setTextColor(Color.WHITE)
            buttonTintList = ColorStateList.valueOf(CYAN)
            isChecked = checked
            setOnCheckedChangeListener { _, value -> onChange(value) }
        }

    private fun row(vararg views: View): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        views.forEachIndexed { i, v ->
            addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i > 0) marginStart = dp(8)
            })
        }
    }

    private fun lp(top: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(top)
        }

    private fun setStatus(view: TextView, text: String, ok: Boolean) {
        view.text = text
        view.setTextColor(if (ok) OK else WARN)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
