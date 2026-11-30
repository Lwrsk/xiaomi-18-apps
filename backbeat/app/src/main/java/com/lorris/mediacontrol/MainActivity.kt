package com.lorris.mediacontrol

import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku
import kotlin.concurrent.thread

/** Setup and testing, on the main screen, laid out like HyperOS's own settings. */
class MainActivity : Activity() {

    private companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        const val REQUEST_SHIZUKU = 42
    }

    /** A settings row: title, summary under it, and a value or a switch on the right. */
    private class Row(val view: View, val summary: TextView, val value: TextView?, val switch: HyperSwitch?)

    private enum class ShizukuState { MISSING, STOPPED, OLD, DENIED, READY }

    private val main = Handler(Looper.getMainLooper())

    private val colorBg by lazy { getColor(R.color.hyper_bg) }
    private val colorCard by lazy { getColor(R.color.hyper_card) }
    private val colorText by lazy { getColor(R.color.hyper_text) }
    private val colorSummary by lazy { getColor(R.color.hyper_summary) }
    private val colorAccent by lazy { getColor(R.color.hyper_accent) }
    private val colorOnAccent by lazy { getColor(R.color.hyper_on_accent) }
    private val colorSecondary by lazy { getColor(R.color.hyper_secondary) }
    private val colorPress by lazy { getColor(R.color.hyper_press) }
    private val colorSegmentOn by lazy { getColor(R.color.hyper_segment_on) }
    private val medium by lazy { Typeface.create(Typeface.DEFAULT, 500, false) }
    private val semibold by lazy { Typeface.create(Typeface.DEFAULT, 600, false) }

    private lateinit var preview: RearPlayerView
    private lateinit var notifRow: Row
    private lateinit var shizukuRow: Row
    private lateinit var rearRow: Row
    private lateinit var diagRow: Row
    private lateinit var diagCard: View
    private lateinit var displaysView: TextView
    private lateinit var logView: TextView
    private val styleButtons = mutableListOf<Pair<Prefs.Style, TextView>>()
    private val swatchViews = mutableListOf<Pair<Int?, SwatchView>>()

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
        applySystemBarStyle()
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

    // Layout

    private fun buildUi(): View {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(colorBg)
            isFillViewport = true
            clipToPadding = false
            isVerticalScrollBarEnabled = false
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(32))
        }
        scroll.addView(col, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        // Large title, as in HyperOS's apps.
        col.addView(text(getString(R.string.app_name), 30f, colorText, semibold), margins(start = 26, top = 36, end = 26))
        col.addView(text(getString(R.string.subtitle), 14f, colorSummary), margins(start = 26, top = 4, end = 26))

        // Rear screen preview.
        val previewCard = card()
        previewCard.setPadding(dp(14), dp(14), dp(14), dp(12))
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
        frame.setBackgroundColor(getColor(R.color.hyper_preview_frame))
        frame.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                // The rear display's corners: 101 px of its 596 px height.
                outline.setRoundRect(0, 0, view.width, view.height, view.height * 0.17f)
            }
        }
        frame.clipToOutline = true
        preview = RearPlayerView(this)
        frame.addView(preview, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        updatePreviewCamera()
        previewCard.addView(frame)
        previewCard.addView(
            text(getString(R.string.preview_caption), 12f, colorSummary).apply { gravity = Gravity.CENTER },
            margins(top = 10),
        )
        col.addView(previewCard, margins(start = 14, top = 22, end = 14))

        // Main actions.
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(
            pillButton(getString(R.string.action_send), primary = true) { RearLauncher.send(this) },
            LinearLayout.LayoutParams(0, dp(50), 1.4f),
        )
        actions.addView(
            pillButton(getString(R.string.action_bring_back), primary = false) { RearLauncher.bringBack(this) },
            LinearLayout.LayoutParams(0, dp(50), 1f).apply { marginStart = dp(10) },
        )
        col.addView(actions, margins(start = 14, top = 14, end = 14))

        // Appearance: style and colour of the player on the back.
        col.addView(sectionHeader(getString(R.string.section_appearance)))
        val look = card()
        look.setPadding(dp(20), dp(16), dp(20), dp(18))
        look.addView(text(getString(R.string.style_title), 16f, colorText))
        look.addView(styleSelector(), margins(top = 12))
        look.addView(text(getString(R.string.color_title), 16f, colorText), margins(top = 20))
        look.addView(text(getString(R.string.color_auto_sum), 12.5f, colorSummary), margins(top = 2))
        look.addView(colorSelector(), margins(top = 10))
        col.addView(look, margins(start = 14, end = 14))
        updateLook()

        // Setup.
        col.addView(sectionHeader(getString(R.string.section_setup)))
        val setup = card()
        notifRow = row(setup, getString(R.string.notif_title), withValue = true) { grantNotificationAccess() }
        shizukuRow = row(setup, getString(R.string.shizuku_title), withValue = true) { onShizukuRow() }
        rearRow = row(setup, getString(R.string.rear_title), withValue = true) { chooseRearDisplay() }
        col.addView(setup, margins(start = 14, end = 14))

        // Options.
        col.addView(sectionHeader(getString(R.string.section_options)))
        val options = card()
        switchRow(options, getString(R.string.opt_keep_lit), getString(R.string.opt_keep_lit_sum), Prefs.keepLit(this)) {
            Prefs.setKeepLit(this, it)
        }
        switchRow(options, getString(R.string.opt_guard), getString(R.string.opt_guard_sum), Prefs.guardXiaomi(this)) {
            Prefs.setGuardXiaomi(this, it)
        }
        col.addView(options, margins(start = 14, end = 14))

        // Troubleshooting.
        col.addView(sectionHeader(getString(R.string.section_troubleshooting)))
        val trouble = card()
        row(trouble, getString(R.string.diag_open_player), getString(R.string.diag_open_player_sum), chevron = true) {
            startActivity(Intent(this, RearActivity::class.java))
        }
        diagRow = row(trouble, getString(R.string.diag_title), getString(R.string.diag_sum), withValue = true) { toggleDiagnostic() }
        row(trouble, getString(R.string.diag_copy), getString(R.string.diag_copy_sum), chevron = true) { copyDiagnostic() }
        col.addView(trouble, margins(start = 14, end = 14))

        val diag = card()
        diag.setPadding(dp(20), dp(16), dp(20), dp(18))
        diag.addView(text(getString(R.string.diag_displays), 13f, colorText, medium))
        displaysView = text("", 11f, colorSummary).apply { typeface = Typeface.MONOSPACE }
        diag.addView(displaysView, margins(top = 4))
        diag.addView(text(getString(R.string.diag_log), 13f, colorText, medium), margins(top = 14))
        logView = text(AppLog.text(), 11f, colorSummary).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        diag.addView(logView, margins(top = 4))
        diag.visibility = View.GONE
        diagCard = diag
        col.addView(diag, margins(start = 14, top = 10, end = 14))
        diagRow.value?.text = getString(R.string.value_show)

        col.addView(text(getString(R.string.footer), 12f, colorSummary), margins(start = 28, top = 18, end = 28))
        return scroll
    }

    /** Shows the rear camera's lenses in the preview, where they are on the real thing. */
    private fun updatePreviewCamera() {
        val id = RearDisplays.find(this) ?: return
        val display = getSystemService(DisplayManager::class.java)?.getDisplay(id) ?: return
        val camera = RearCamera.natural(display)
        preview.setCamera(camera.rects, camera.width, camera.height, drawGlass = true)
    }

    /** HyperOS-style segmented control: Aura · Graphite · Chrono. */
    private fun styleSelector(): View {
        val track = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = GradientDrawable().apply {
                setColor(colorSecondary)
                cornerRadius = dp(14).toFloat()
            }
        }
        val choices = listOf(
            Prefs.Style.AURA to R.string.style_aura,
            Prefs.Style.GRAPHITE to R.string.style_graphite,
            Prefs.Style.CHRONO to R.string.style_chrono,
        )
        for ((choice, label) in choices) {
            val button = text(getString(label), 14f, colorText, medium)
            button.gravity = Gravity.CENTER
            button.isClickable = true
            button.setOnClickListener {
                Prefs.setStyle(this, choice)
                updateLook()
            }
            styleButtons += choice to button
            track.addView(button, LinearLayout.LayoutParams(0, dp(38), 1f))
        }
        return track
    }

    /** Auto and the fixed accents, as round swatches. */
    private fun colorSelector(): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val options: List<Int?> = listOf<Int?>(null) + Prefs.ACCENTS.toList()
        val names = listOf(
            R.string.color_auto, R.string.color_amber, R.string.color_red, R.string.color_blue,
            R.string.color_green, R.string.color_champagne, R.string.color_silver,
        )
        for ((i, option) in options.withIndex()) {
            val swatch = SwatchView(this, option, colorAccent)
            swatch.contentDescription = getString(names[i])
            swatch.isClickable = true
            swatch.setOnClickListener {
                Prefs.setAccent(this, option)
                updateLook()
            }
            swatchViews += option to swatch
            val cell = FrameLayout(this)
            cell.addView(
                swatch,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER),
            )
            row.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        return row
    }

    /** Shows the chosen style and colour. The player picks the change up by itself. */
    private fun updateLook() {
        val style = Prefs.style(this)
        for ((choice, button) in styleButtons) {
            val on = choice == style
            button.background = if (on) {
                GradientDrawable().apply {
                    setColor(colorSegmentOn)
                    cornerRadius = dp(11).toFloat()
                }
            } else {
                null
            }
            button.setTextColor(if (on) colorText else colorSummary)
            button.typeface = if (on) semibold else Typeface.DEFAULT
        }
        val accent = Prefs.accent(this)
        for ((option, swatch) in swatchViews) swatch.isChosen = option == accent
    }

    private fun applySystemBarStyle() {
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (night) 0 else light, light)
    }

    // State

    private fun refreshStatus() {
        if (!::notifRow.isInitialized) return

        val component = ComponentName(this, MediaListenerService::class.java)
        val granted = getSystemService(NotificationManager::class.java)?.isNotificationListenerAccessGranted(component) == true
        notifRow.summary.text = getString(if (granted) R.string.notif_sum_on else R.string.notif_sum_off)
        setValue(notifRow, getString(if (granted) R.string.value_allowed else R.string.value_allow), action = !granted)

        when (shizukuState()) {
            ShizukuState.MISSING -> setShizuku(R.string.shizuku_sum_missing, R.string.value_get, true)
            ShizukuState.STOPPED -> setShizuku(R.string.shizuku_sum_stopped, R.string.value_open, true)
            ShizukuState.OLD -> setShizuku(R.string.shizuku_sum_old, R.string.value_update, true)
            ShizukuState.DENIED -> setShizuku(R.string.shizuku_sum_denied, R.string.value_allow, true)
            ShizukuState.READY -> setShizuku(R.string.shizuku_sum_ready, R.string.value_ready, false)
        }

        val displays = RearDisplays.list(this)
        val rear = RearDisplays.find(this)
        val info = displays.firstOrNull { it.id == rear }
        val manual = Prefs.rearIdOverride(this) != null
        if (info != null) {
            rearRow.summary.text = getString(R.string.rear_sum_found, info.id, info.width, info.height)
            setValue(rearRow, getString(if (manual) R.string.value_manual else R.string.value_auto), action = false)
        } else {
            rearRow.summary.text = getString(R.string.rear_sum_missing)
            setValue(rearRow, getString(R.string.value_choose), action = true)
        }

        displaysView.text = displays.joinToString("\n") { it.describe() }
        logView.text = AppLog.text()
    }

    private fun setShizuku(summary: Int, value: Int, action: Boolean) {
        shizukuRow.summary.text = getString(summary)
        setValue(shizukuRow, getString(value), action)
    }

    private fun setValue(row: Row, value: String, action: Boolean) {
        val v = row.value ?: return
        v.text = value
        v.setTextColor(if (action) colorAccent else colorSummary)
        v.typeface = if (action) medium else Typeface.DEFAULT
    }

    private fun shizukuState(): ShizukuState {
        if (!Shell.available()) {
            val installed = try {
                @Suppress("DEPRECATION")
                packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
                true
            } catch (e: PackageManager.NameNotFoundException) {
                false
            }
            return if (installed) ShizukuState.STOPPED else ShizukuState.MISSING
        }
        return try {
            when {
                Shizuku.isPreV11() -> ShizukuState.OLD
                Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> ShizukuState.DENIED
                else -> ShizukuState.READY
            }
        } catch (e: Throwable) {
            ShizukuState.STOPPED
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
        Toast.makeText(this, R.string.toast_restricted, Toast.LENGTH_LONG).show()
    }

    private fun onShizukuRow() {
        when (shizukuState()) {
            ShizukuState.DENIED -> try {
                Shizuku.requestPermission(REQUEST_SHIZUKU)
            } catch (e: Throwable) {
                AppLog.i("Shizuku : ${e.message}")
            }
            ShizukuState.READY -> refreshStatus()
            else -> openShizuku()
        }
    }

    private fun openShizuku() {
        val launch = packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
        val intent = launch ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/"))
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, R.string.toast_get_shizuku, Toast.LENGTH_LONG).show()
        }
    }

    private fun chooseRearDisplay() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = getString(R.string.value_auto)
            setText(Prefs.rearIdOverride(this@MainActivity)?.toString() ?: "")
        }
        val box = FrameLayout(this).apply {
            setPadding(dp(24), dp(4), dp(24), 0)
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.dialog_rear_title)
            .setMessage(R.string.dialog_rear_msg)
            .setView(box)
            .setPositiveButton(R.string.dialog_ok) { _, _ -> setRearOverride(input.text.toString().trim().toIntOrNull()) }
            .setNeutralButton(R.string.dialog_auto) { _, _ -> setRearOverride(null) }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    private fun setRearOverride(id: Int?) {
        Prefs.setRearIdOverride(this, id)
        AppLog.i(if (id == null) "Écran arrière : automatique" else "Écran arrière forcé : #$id")
        updatePreviewCamera()
        refreshStatus()
    }

    private fun toggleDiagnostic() {
        val show = diagCard.visibility != View.VISIBLE
        diagCard.visibility = if (show) View.VISIBLE else View.GONE
        diagRow.value?.text = getString(if (show) R.string.value_hide else R.string.value_show)
        if (show) refreshStatus()
    }

    private fun copyDiagnostic() {
        refreshStatus()
        val text = buildString {
            appendLine("Backbeat — diagnostic")
            appendLine("${getString(R.string.notif_title)} : ${notifRow.value?.text} · ${notifRow.summary.text}")
            appendLine("Shizuku : ${shizukuRow.value?.text} · ${shizukuRow.summary.text}")
            appendLine("${getString(R.string.rear_title)} : ${rearRow.summary.text} (${rearRow.value?.text})")
            appendLine()
            appendLine(getString(R.string.diag_displays) + " :")
            appendLine(displaysView.text)
            appendLine()
            append(AppLog.text())
        }
        // Android shows its own "copied" confirmation.
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Backbeat", text))
    }

    // HyperOS-style building blocks

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(colorCard)
            cornerRadius = dp(20).toFloat()
        }
        clipToOutline = true // keeps the rows' press highlight inside the rounded corners
    }

    private fun sectionHeader(title: String): TextView =
        text(title, 13f, colorSummary).apply {
            setPadding(dp(28), dp(24), dp(28), dp(8))
        }

    private fun row(
        parent: LinearLayout,
        title: String,
        summary: String = "",
        withValue: Boolean = false,
        chevron: Boolean = false,
        onClick: () -> Unit,
    ): Row = buildRow(parent, title, summary, withValue, chevron, null, onClick)

    private fun switchRow(
        parent: LinearLayout,
        title: String,
        summary: String,
        checked: Boolean,
        onChange: (Boolean) -> Unit,
    ): Row {
        val sw = HyperSwitch(this)
        sw.setChecked(checked, false)
        return buildRow(parent, title, summary, withValue = false, chevron = false, switch = sw) {
            val now = !sw.isChecked
            sw.setChecked(now, true)
            onChange(now)
        }
    }

    private fun buildRow(
        parent: LinearLayout,
        title: String,
        summary: String,
        withValue: Boolean,
        chevron: Boolean,
        switch: HyperSwitch?,
        onClick: () -> Unit,
    ): Row {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            setPadding(dp(20), dp(14), dp(18), dp(14))
            background = RippleDrawable(ColorStateList.valueOf(colorPress), null, ColorDrawable(colorCard))
            isClickable = true
            setOnClickListener { onClick() }
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(text(title, 16f, colorText))
        val summaryView = text(summary, 12.5f, colorSummary)
        summaryView.visibility = if (summary.isEmpty() && !withValue) View.GONE else View.VISIBLE
        texts.addView(summaryView, margins(top = 2))
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        var valueView: TextView? = null
        if (withValue) {
            valueView = text("", 14f, colorSummary).apply { maxLines = 1 }
            row.addView(valueView, wrap(start = 12))
        }
        if (chevron || withValue) {
            val icon = ImageView(this).apply { setImageResource(R.drawable.ic_chevron) }
            row.addView(icon, LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginStart = dp(4) })
        }
        if (switch != null) {
            row.addView(switch, wrap(start = 12))
        }
        parent.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return Row(row, summaryView, valueView, switch)
    }

    private fun pillButton(label: String, primary: Boolean, onClick: () -> Unit): TextView =
        text(label, 16f, if (primary) colorOnAccent else colorText, medium).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            val shape = GradientDrawable().apply {
                setColor(if (primary) colorAccent else colorSecondary)
                cornerRadius = dp(18).toFloat()
            }
            background = RippleDrawable(ColorStateList.valueOf(colorPress), shape, null)
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun text(s: String, sizeSp: Float, color: Int, face: Typeface = Typeface.DEFAULT): TextView =
        TextView(this).apply {
            text = s
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            setTextColor(color)
            typeface = face
        }

    private fun margins(start: Int = 0, top: Int = 0, end: Int = 0, bottom: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(start)
            topMargin = dp(top)
            marginEnd = dp(end)
            bottomMargin = dp(bottom)
        }

    private fun wrap(start: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(start)
        }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
