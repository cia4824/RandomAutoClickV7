package com.randomautoclicker

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

object ClickerPreferences {
    private const val PREFS_NAME = "random_auto_clicker_prefs_v2"
    private const val KEY_APP_MODE = "app_mode"
    private const val KEY_MACRO_STEPS = "macro_steps"
    private const val KEY_MIN_INTERVAL = "min_interval_ms"
    private const val KEY_MAX_INTERVAL = "max_interval_ms"
    private const val KEY_RADIUS = "random_radius_px"
    private const val KEY_MIN_HOLD = "min_hold_ms"
    private const val KEY_MAX_HOLD = "max_hold_ms"
    private const val KEY_RANDOM_ORDER = "random_point_order"
    private const val KEY_STOP_MODE = "stop_mode"
    private const val KEY_START_DELAY = "start_delay_sec"
    private const val KEY_RUN_DURATION = "run_duration_sec"
    private const val KEY_STOP_CYCLES = "stop_cycles"
    private const val KEY_ANTI_DETECT = "anti_detection_enabled"
    private const val KEY_ANTI_INT_JITTER = "anti_detect_interval_jitter_ms"
    private const val KEY_ANTI_RADIUS = "anti_detect_radius_px"
    private const val KEY_ANTI_HOLD_JITTER = "anti_detect_hold_jitter_ms"

    const val APP_MODE_STANDARD = "standard"
    const val APP_MODE_MACRO = "macro"

    const val MODE_INFINITE = "infinite"
    const val MODE_DURATION = "duration"
    const val MODE_CYCLES = "cycles"

    const val MIN_INTERVAL_MS = 0L
    const val MIN_HOLD_MS = 10L
    const val MAX_STEPS = 15

    const val DEFAULT_APP_MODE = "standard"
    const val DEFAULT_MACRO_STEPS_RAW = "100,100,15,25;100,100,15,25;100,100,15,25"
    const val DEFAULT_MIN_INTERVAL = 110L
    const val DEFAULT_MAX_INTERVAL = 110L
    const val DEFAULT_RADIUS = 10f
    const val DEFAULT_MIN_HOLD = 15L
    const val DEFAULT_MAX_HOLD = 15L
    const val DEFAULT_RANDOM_ORDER = false
    const val DEFAULT_STOP_MODE = "cycles"
    const val DEFAULT_START_DELAY = 3L
    const val DEFAULT_RUN_DURATION = 10L
    const val DEFAULT_STOP_CYCLES = 10L
    const val DEFAULT_ANTI_DETECT = true
    const val DEFAULT_ANTI_INT_JITTER = 1L
    const val DEFAULT_ANTI_RADIUS = 2f
    const val DEFAULT_ANTI_HOLD_JITTER = 1L

    data class MacroStep(
        val minDelayMs: Long,
        val maxDelayMs: Long,
        val minHoldMs: Long,
        val maxHoldMs: Long
    ) {
        fun normalized(): MacroStep {
            val minD = minDelayMs.coerceIn(MIN_INTERVAL_MS, 60000L)
            val maxD = maxDelayMs.coerceIn(minD, 60000L)
            val minH = minHoldMs.coerceIn(MIN_HOLD_MS, 2000L)
            val maxH = maxHoldMs.coerceIn(minH, 2000L)
            return MacroStep(minD, maxD, minH, maxH)
        }
    }

    data class Config(
        val appMode: String,
        val macroSteps: List<MacroStep>,
        val minIntervalMs: Long,
        val maxIntervalMs: Long,
        val radiusPx: Float,
        val minHoldMs: Long,
        val maxHoldMs: Long,
        val randomPointOrder: Boolean,
        val stopMode: String,
        val startDelaySec: Long,
        val runDurationSec: Long,
        val stopCycles: Long,
        val antiDetectionEnabled: Boolean,
        val antiDetectIntervalJitterMs: Long,
        val antiDetectRadiusPx: Float,
        val antiDetectHoldJitterMs: Long
    ) {
        fun isMacroMode(): Boolean = appMode == APP_MODE_MACRO
        fun effectiveRadiusPx(): Float =
            if (antiDetectionEnabled) max(radiusPx, antiDetectRadiusPx) else radiusPx
    }

    fun defaultMacroSteps(): List<MacroStep> = parseMacroSteps(DEFAULT_MACRO_STEPS_RAW)

    fun parseMacroSteps(raw: String): List<MacroStep> {
        val parsed = raw.split(";").mapNotNull { token ->
            val parts = token.trim().split(",")
            if (parts.size < 4) return@mapNotNull null
            val minD = parts[0].toLongOrNull() ?: return@mapNotNull null
            val maxD = parts[1].toLongOrNull() ?: minD
            val minH = parts[2].toLongOrNull() ?: 15L
            val maxH = parts[3].toLongOrNull() ?: max(minH, 25L)
            MacroStep(minD, maxD, minH, maxH).normalized()
        }.take(MAX_STEPS)
        return if (parsed.isNotEmpty()) parsed else listOf(
            MacroStep(15L, 15L, 15L, 25L),
            MacroStep(110L, 110L, 15L, 25L)
        )
    }

    fun serializeMacroSteps(steps: List<MacroStep>): String {
        val safe = (if (steps.isEmpty()) defaultMacroSteps() else steps).take(MAX_STEPS)
        return safe.joinToString(";") { s ->
            val n = s.normalized()
            "${n.minDelayMs},${n.maxDelayMs},${n.minHoldMs},${n.maxHoldMs}"
        }
    }

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun safeLong(p: SharedPreferences, key: String, def: Long): Long =
        runCatching { p.getLong(key, def) }.getOrElse { def }

    private fun safeFloat(p: SharedPreferences, key: String, def: Float): Float =
        runCatching { p.getFloat(key, def) }.getOrElse { def }

    private fun safeBool(p: SharedPreferences, key: String, def: Boolean): Boolean =
        runCatching { p.getBoolean(key, def) }.getOrElse { def }

    private fun safeStr(p: SharedPreferences, key: String, def: String): String =
        runCatching { p.getString(key, def) ?: def }.getOrElse { def }

    fun load(context: Context): Config {
        val p = prefs(context)
        val appMode = if (safeStr(p, KEY_APP_MODE, DEFAULT_APP_MODE) == APP_MODE_MACRO) APP_MODE_MACRO else APP_MODE_STANDARD
        val macroSteps = parseMacroSteps(safeStr(p, KEY_MACRO_STEPS, DEFAULT_MACRO_STEPS_RAW))
        val minInt = safeLong(p, KEY_MIN_INTERVAL, DEFAULT_MIN_INTERVAL).coerceAtLeast(MIN_INTERVAL_MS)
        val maxInt = safeLong(p, KEY_MAX_INTERVAL, DEFAULT_MAX_INTERVAL).coerceAtLeast(minInt)
        val minHold = safeLong(p, KEY_MIN_HOLD, DEFAULT_MIN_HOLD).coerceAtLeast(MIN_HOLD_MS)
        val maxHold = safeLong(p, KEY_MAX_HOLD, DEFAULT_MAX_HOLD).coerceAtLeast(minHold)
        val radius = safeFloat(p, KEY_RADIUS, DEFAULT_RADIUS).coerceIn(0f, 250f)
        val order = safeBool(p, KEY_RANDOM_ORDER, DEFAULT_RANDOM_ORDER)
        val stopMode = safeStr(p, KEY_STOP_MODE, DEFAULT_STOP_MODE)
        val startDelay = safeLong(p, KEY_START_DELAY, DEFAULT_START_DELAY).coerceIn(0L, 3600L)
        val duration = safeLong(p, KEY_RUN_DURATION, DEFAULT_RUN_DURATION).coerceIn(1L, 86400L)
        val cycles = safeLong(p, KEY_STOP_CYCLES, DEFAULT_STOP_CYCLES).coerceIn(1L, 99999L)
        val antiDetect = safeBool(p, KEY_ANTI_DETECT, DEFAULT_ANTI_DETECT)
        val antiIntJitter = safeLong(p, KEY_ANTI_INT_JITTER, DEFAULT_ANTI_INT_JITTER).coerceIn(0L, 500L)
        val antiRad = safeFloat(p, KEY_ANTI_RADIUS, DEFAULT_ANTI_RADIUS).coerceIn(0f, 100f)
        val antiHoldJitter = safeLong(p, KEY_ANTI_HOLD_JITTER, DEFAULT_ANTI_HOLD_JITTER).coerceIn(0L, 300L)
        return Config(
            appMode, macroSteps,
            minInt, maxInt, radius, minHold, maxHold, order,
            stopMode, startDelay, duration, cycles,
            antiDetect, antiIntJitter, antiRad, antiHoldJitter
        )
    }

    fun save(
        context: Context,
        rawAppMode: String,
        rawMacroSteps: List<MacroStep>,
        rawMinInt: Long,
        rawMaxInt: Long,
        rawRadius: Float,
        rawMinHold: Long,
        rawMaxHold: Long,
        randomOrder: Boolean,
        rawStopMode: String,
        rawStartDelaySec: Long,
        rawDurationSec: Long,
        rawStopCycles: Long,
        antiDetect: Boolean,
        rawAntiIntJitter: Long,
        rawAntiRadius: Float,
        rawAntiHoldJitter: Long
    ): Config {
        val appMode = if (rawAppMode == APP_MODE_MACRO) APP_MODE_MACRO else APP_MODE_STANDARD
        val cleanSteps = (if (rawMacroSteps.isEmpty()) defaultMacroSteps() else rawMacroSteps)
            .take(MAX_STEPS)
            .map { it.normalized() }
        val minInt = rawMinInt.coerceAtLeast(MIN_INTERVAL_MS)
        val maxInt = rawMaxInt.coerceAtLeast(minInt)
        val minHold = rawMinHold.coerceAtLeast(MIN_HOLD_MS)
        val maxHold = rawMaxHold.coerceAtLeast(minHold)
        val radius = rawRadius.coerceIn(0f, 250f)
        val stopMode = when (rawStopMode) {
            MODE_DURATION, MODE_CYCLES -> rawStopMode
            else -> MODE_INFINITE
        }
        val startDelay = rawStartDelaySec.coerceIn(0L, 3600L)
        val duration = rawDurationSec.coerceIn(1L, 86400L)
        val cycles = rawStopCycles.coerceIn(1L, 99999L)
        val antiIntJitter = rawAntiIntJitter.coerceIn(0L, 500L)
        val antiRad = rawAntiRadius.coerceIn(0f, 100f)
        val antiHoldJitter = rawAntiHoldJitter.coerceIn(0L, 300L)

        prefs(context).edit()
            .putString(KEY_APP_MODE, appMode)
            .putString(KEY_MACRO_STEPS, serializeMacroSteps(cleanSteps))
            .putLong(KEY_MIN_INTERVAL, minInt)
            .putLong(KEY_MAX_INTERVAL, maxInt)
            .putFloat(KEY_RADIUS, radius)
            .putLong(KEY_MIN_HOLD, minHold)
            .putLong(KEY_MAX_HOLD, maxHold)
            .putBoolean(KEY_RANDOM_ORDER, randomOrder)
            .putString(KEY_STOP_MODE, stopMode)
            .putLong(KEY_START_DELAY, startDelay)
            .putLong(KEY_RUN_DURATION, duration)
            .putLong(KEY_STOP_CYCLES, cycles)
            .putBoolean(KEY_ANTI_DETECT, antiDetect)
            .putLong(KEY_ANTI_INT_JITTER, antiIntJitter)
            .putFloat(KEY_ANTI_RADIUS, antiRad)
            .putLong(KEY_ANTI_HOLD_JITTER, antiHoldJitter)
            .apply()

        return Config(
            appMode, cleanSteps,
            minInt, maxInt, radius, minHold, maxHold, randomOrder,
            stopMode, startDelay, duration, cycles,
            antiDetect, antiIntJitter, antiRad, antiHoldJitter
        )
    }

    fun saveMacroStepsOnly(context: Context, steps: List<MacroStep>): Config {
        val c = load(context)
        return save(
            context, c.appMode, steps,
            c.minIntervalMs, c.maxIntervalMs, c.radiusPx,
            c.minHoldMs, c.maxHoldMs, c.randomPointOrder,
            c.stopMode, c.startDelaySec, c.runDurationSec, c.stopCycles,
            c.antiDetectionEnabled, c.antiDetectIntervalJitterMs,
            c.antiDetectRadiusPx, c.antiDetectHoldJitterMs
        )
    }
}

class FloatingOverlayManager(
    private val context: Context,
    private val onToggleRun: () -> Unit,
    private val onToggleOrder: () -> Boolean,
    private val onStepTapped: (Int) -> Unit,
    private val onTargetCountChanged: (Int) -> Unit,
    private val onCloseRequested: () -> Unit
) {
    companion object {
        const val MAX_POINTS = 15
    }

    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var barView: LinearLayout? = null
    private var popupView: View? = null
    private var btnPlayPause: TextView? = null
    private var btnAdd: TextView? = null
    private var btnRemove: TextView? = null
    private var btnOrder: TextView? = null
    private var tvTapCount: TextView? = null
    private val targets = mutableListOf<TargetEntry>()

    private var visible = false
    private var running = false
    private var countingDown = false
    private var targetsPassThrough = false
    private var radiusPx = 45f
    private var randomOrder = false
    private var macroMode = false
    @Volatile
    private var cachedCenters: List<PointF> = emptyList()
    private val colorOk = Color.parseColor("#4ADE80")
    private val colorFail = Color.parseColor("#FCA5A5")
    private val colorIdle = Color.parseColor("#94A3B8")
    private val colorCountdown = Color.parseColor("#60A5FA")
    private val bgPlayIdle by lazy { roundedBg("#16A34A", 9) }
    private val bgPlayCountdown by lazy { roundedBg("#2563EB", 9) }
    private val bgPlayRun by lazy { roundedBg("#EA580C", 9) }

    private data class TargetEntry(
        val id: Int,
        val view: TargetCircleView,
        val params: WindowManager.LayoutParams
    )

    fun isOverlayVisible(): Boolean = visible

    fun show(radius: Float, order: Boolean, isMacro: Boolean, desiredCount: Int) {
        radiusPx = radius
        randomOrder = order
        macroMode = isMacro
        if (visible) {
            refreshRadius(radius)
            syncModeAndTargets(isMacro, desiredCount)
            return
        }
        createControlBar()
        val countToSpawn = if (isMacro) desiredCount.coerceIn(1, MAX_POINTS) else max(1, targets.size)
        while (targets.size < countToSpawn) addPointInternal(notifyService = false)
        while (targets.size > countToSpawn) removePointInternal(notifyService = false)
        visible = true
        updateOrderIcon(order)
        updateVisuals()
    }

    fun hide() {
        dismissStepPopup()
        if (!visible) return
        running = false
        countingDown = false
        targetsPassThrough = false
        cachedCenters = emptyList()
        barView?.let { runCatching { wm.removeView(it) } }
        barView = null
        targets.forEach { runCatching { wm.removeView(it.view) } }
        targets.clear()
        visible = false
    }

    fun syncModeAndTargets(isMacro: Boolean, desiredCount: Int) {
        macroMode = isMacro
        if (!visible) return
        if (isMacro && !running && !countingDown) {
            val safe = desiredCount.coerceIn(1, MAX_POINTS)
            while (targets.size < safe) addPointInternal(notifyService = false)
            while (targets.size > safe) removePointInternal(notifyService = false)
        }
        updateOrderIcon(randomOrder)
        targets.forEach { it.view.update(it.id, radiusPx, running, macroMode) }
        refreshCachedCenters()
    }

    fun prewarmForStart() {
        dismissStepPopup()
        if (!visible || running || countingDown || targetsPassThrough) return
        targetsPassThrough = true
        targets.forEach { entry ->
            entry.view.alpha = 0.25f
            entry.params.flags = passThroughFlags()
            runCatching { wm.updateViewLayout(entry.view, entry.params) }
        }
        refreshCachedCenters()
    }

    fun cancelPrewarm() {
        if (!visible || running || countingDown || !targetsPassThrough) return
        targetsPassThrough = false
        targets.forEach { entry ->
            entry.view.alpha = 1.0f
            entry.params.flags = interactiveFlags()
            runCatching { wm.updateViewLayout(entry.view, entry.params) }
        }
    }

    fun setCountdown(secLeft: Int) {
        dismissStepPopup()
        running = false
        countingDown = true
        btnPlayPause?.text = "${secLeft}s"
        btnPlayPause?.background = bgPlayCountdown
        btnAdd?.alpha = 0.4f
        btnRemove?.alpha = 0.4f
        if (!targetsPassThrough) {
            targetsPassThrough = true
            targets.forEach { entry ->
                entry.view.alpha = 0.25f
                entry.params.flags = passThroughFlags()
                runCatching { wm.updateViewLayout(entry.view, entry.params) }
            }
            refreshCachedCenters()
        }
        tvTapCount?.let { tv ->
            tv.text = "..${secLeft}s"
            tv.setTextColor(colorCountdown)
        }
    }

    fun setRunning(isRun: Boolean) {
        if (isRun) dismissStepPopup()
        val wasCountingDown = countingDown
        countingDown = false
        running = isRun
        updateVisuals()
        if (!isRun && wasCountingDown) {
            tvTapCount?.let { tv ->
                tv.text = "0"
                tv.setTextColor(colorIdle)
            }
        }
    }

    fun updateTapStatus(okCount: Long, failCount: Long, lastOk: Boolean) {
        tvTapCount?.let { tv ->
            tv.text = if (lastOk) okCount.toString() else "!${failCount}"
            tv.setTextColor(if (lastOk) colorOk else colorFail)
        }
    }

    fun refreshRadius(radius: Float) {
        radiusPx = radius
        targets.forEach { entry ->
            val oldW = if (entry.view.width > 0) entry.view.width else entry.params.width
            val oldH = if (entry.view.height > 0) entry.view.height else entry.params.height
            val cx = entry.params.x + oldW / 2f
            val cy = entry.params.y + oldH / 2f
            val box = boxSize(radius)
            entry.view.update(entry.id, radius, running, macroMode)
            entry.params.width = box
            entry.params.height = box
            entry.params.x = (cx - box / 2f).roundToInt()
            entry.params.y = (cy - box / 2f).roundToInt()
            runCatching { wm.updateViewLayout(entry.view, entry.params) }
        }
        refreshCachedCenters()
    }

    fun updateOrderIcon(order: Boolean) {
        randomOrder = order
        if (macroMode) {
            btnOrder?.text = "M"
            btnOrder?.background = roundedBg("#4F46E5", 10)
        } else {
            btnOrder?.text = if (order) "🎲" else "➡️"
            btnOrder?.background = roundedBg(if (order) "#2563EB" else "#1E293B", 10)
        }
    }

    fun showStepPopup(
        stepIndex: Int,
        step: ClickerPreferences.MacroStep,
        onSave: (ClickerPreferences.MacroStep) -> Unit
    ) {
        dismissStepPopup()
        if (!visible || running || countingDown) return

        val scrim = FrameLayout(context).apply {
            setBackgroundColor(Color.parseColor("#8C000000"))
            isClickable = true
            setOnClickListener { dismissStepPopup() }
        }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
            background = roundedBg("#1E293B", 16, "#475569")
            isClickable = true
            layoutParams = FrameLayout.LayoutParams(dp(296), FrameLayout.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER
            }
        }

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val badge = TextView(context).apply {
            text = (stepIndex + 1).toString()
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, Typeface.BOLD)
            background = roundedBg("#4F46E5", 14, "#FFFFFF")
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
        }
        val title = TextView(context).apply {
            text = "Cai dat Buoc ${stepIndex + 1}"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(10) }
        }
        headerRow.addView(badge); headerRow.addView(title)
        card.addView(headerRow)

        fun popupLabel(t: String, topDp: Int): TextView = TextView(context).apply {
            text = t
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(topDp) }
        }

        fun popupInput(value: Long, hintText: String): EditText = EditText(context).apply {
            setText(value.toString())
            hint = hintText
            inputType = InputType.TYPE_CLASS_NUMBER
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = roundedBg("#0F172A", 10, "#475569")
        }

        fun pairRow(left: View, right: View): LinearLayout = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
            left.layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
            right.layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { leftMargin = dp(10) }
            addView(left); addView(right)
        }

        card.addView(popupLabel("Thoi gian tre sau buoc nay (Min - Max ms, tu 0):", 12))
        val edtMinD = popupInput(step.minDelayMs, "Tre Min")
        val edtMaxD = popupInput(step.maxDelayMs, "Tre Max")
        card.addView(pairRow(edtMinD, edtMaxD))

        card.addView(popupLabel("Thoi gian cham (Toi thieu - Toi da ms, tu 10):", 12))
        val edtMinH = popupInput(step.minHoldMs, "Cham Min")
        val edtMaxH = popupInput(step.maxHoldMs, "Cham Max")
        card.addView(pairRow(edtMinH, edtMaxH))

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        }
        val btnCancel = TextView(context).apply {
            text = "HUY"
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#FDA4AF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { dismissStepPopup() }
        }
        val btnOk = TextView(context).apply {
            text = "LUU"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, Typeface.BOLD)
            background = roundedBg("#4F46E5", 10)
            setPadding(dp(18), dp(8), dp(18), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(10) }
            setOnClickListener {
                val minD = edtMinD.text.toString().toLongOrNull() ?: step.minDelayMs
                val maxD = edtMaxD.text.toString().toLongOrNull() ?: minD
                val minH = edtMinH.text.toString().toLongOrNull() ?: step.minHoldMs
                val maxH = edtMaxH.text.toString().toLongOrNull() ?: max(minH, 25L)
                dismissStepPopup()
                onSave(ClickerPreferences.MacroStep(minD, maxD, minH, maxH).normalized())
            }
        }
        btnRow.addView(btnCancel); btnRow.addView(btnOk)
        card.addView(btnRow)
        scrim.addView(card)

        val primaryType = overlayWindowType()
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            primaryType,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }

        val added = runCatching { wm.addView(scrim, params) }.isSuccess
        if (!added) {
            params.type = if (primaryType == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY) {
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            } else {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            }
            if (runCatching { wm.addView(scrim, params) }.isSuccess) {
                popupView = scrim
            }
        } else {
            popupView = scrim
        }
    }

    fun dismissStepPopup() {
        popupView?.let { v ->
            runCatching { wm.removeView(v) }
        }
        popupView = null
    }

    fun refreshCachedCenters(): List<PointF> {
        val loc = IntArray(2)
        val list = targets.map { entry ->
            if (entry.view.width > 0 && entry.view.height > 0) {
                entry.view.getLocationOnScreen(loc)
                PointF(loc[0] + entry.view.width / 2f, loc[1] + entry.view.height / 2f)
            } else {
                PointF(entry.params.x + entry.params.width / 2f, entry.params.y + entry.params.height / 2f)
            }
        }
        cachedCenters = list
        return list
    }

    fun getTargetCenters(): List<PointF> = cachedCenters

    fun clampToBounds(maxW: Int, maxH: Int) {
        barView?.let { bar ->
            val p = bar.layoutParams as? WindowManager.LayoutParams
            if (p != null) {
                val bw = if (bar.width > 0) bar.width else dp(52)
                val bh = if (bar.height > 0) bar.height else dp(260)
                p.x = p.x.coerceIn(0, (maxW - bw).coerceAtLeast(0))
                p.y = p.y.coerceIn(0, (maxH - bh).coerceAtLeast(0))
                runCatching { wm.updateViewLayout(bar, p) }
            }
        }
        targets.forEach { entry ->
            val w = entry.params.width
            val h = entry.params.height
            entry.params.x = entry.params.x.coerceIn(0, (maxW - w).coerceAtLeast(0))
            entry.params.y = entry.params.y.coerceIn(0, (maxH - h).coerceAtLeast(0))
            runCatching { wm.updateViewLayout(entry.view, entry.params) }
        }
        refreshCachedCenters()
    }

    private fun overlayWindowType(): Int =
        if (Settings.canDrawOverlays(context)) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY

    private fun interactiveFlags(): Int =
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

    private fun passThroughFlags(): Int =
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

    private fun boxSize(radius: Float): Int = max(dp(48), (radius * 2f + dp(16)).roundToInt())

    @SuppressLint("ClickableViewAccessibility")
    private fun createControlBar() {
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = roundedBg("#F20F172A", 16, "#334155")
        }
        val primaryType = overlayWindowType()
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            primaryType,
            interactiveFlags(),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(160)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val drag = makeBtn("⠿", "#00000000", "#94A3B8")
        var ix = 0; var iy = 0; var tx = 0f; var ty = 0f
        drag.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> { ix = params.x; iy = params.y; tx = ev.rawX; ty = ev.rawY; true }
                MotionEvent.ACTION_MOVE -> {
                    params.x = ix + (ev.rawX - tx).roundToInt()
                    params.y = iy + (ev.rawY - ty).roundToInt()
                    runCatching { wm.updateViewLayout(bar, params) }
                    true
                }
                else -> false
            }
        }
        bar.addView(drag)

        val play = makeBtn("▶", "#16A34A", "#FFFFFF").apply {
            setOnTouchListener { v, ev ->
                when (ev.action) {
                    MotionEvent.ACTION_DOWN -> {
                        if (!running && !countingDown) prewarmForStart()
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        val inside = ev.x >= 0f && ev.x <= v.width && ev.y >= 0f && ev.y <= v.height
                        if (inside) {
                            v.performClick()
                            onToggleRun()
                        } else if (!running && !countingDown) {
                            cancelPrewarm()
                        }
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        if (!running && !countingDown) cancelPrewarm()
                        false
                    }
                    else -> false
                }
            }
        }
        btnPlayPause = play; bar.addView(play)

        val add = makeBtn("+", "#1E293B", "#F8FAFC").apply {
            setOnClickListener { if (!running && !countingDown) addPointInternal(notifyService = true) }
        }
        btnAdd = add; bar.addView(add)

        val rem = makeBtn("-", "#1E293B", "#F8FAFC").apply {
            setOnClickListener { if (!running && !countingDown) removePointInternal(notifyService = true) }
        }
        btnRemove = rem; bar.addView(rem)

        val ord = makeBtn(
            if (macroMode) "M" else if (randomOrder) "🎲" else "➡️",
            if (macroMode) "#4F46E5" else if (randomOrder) "#2563EB" else "#1E293B",
            "#FFFFFF"
        ).apply {
            setOnClickListener { updateOrderIcon(onToggleOrder()) }
        }
        btnOrder = ord; bar.addView(ord)

        val gear = makeBtn("⚙", "#1E293B", "#CBD5E1").apply {
            setOnClickListener {
                dismissStepPopup()
                runCatching {
                    val intent = Intent(context, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    }
                    context.startActivity(intent)
                }
            }
        }
        bar.addView(gear)

        val close = makeBtn("✕", "#4C0519", "#FDA4AF", bottomMarginDp = 3).apply {
            setOnClickListener { onCloseRequested() }
        }
        bar.addView(close)

        val counter = TextView(context).apply {
            text = "0"
            maxLines = 1
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(18))
        }
        tvTapCount = counter
        bar.addView(counter)

        barView = bar
        val added = runCatching { wm.addView(bar, params) }.isSuccess
        if (!added) {
            params.type = if (primaryType == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY) {
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            } else {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            }
            runCatching { wm.addView(bar, params) }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun addPointInternal(notifyService: Boolean) {
        if (targets.size >= MAX_POINTS) return
        val id = targets.size + 1
        val size = boxSize(radiusPx)
        val locked = running || countingDown
        val view = TargetCircleView(context).apply { update(id, radiusPx, running, macroMode) }
        val dm = context.resources.displayMetrics
        val primaryType = overlayWindowType()
        val params = WindowManager.LayoutParams(
            size, size,
            primaryType,
            if (locked) passThroughFlags() else interactiveFlags(),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (dm.widthPixels / 2 - size / 2 + ((id - 1) * dp(26)) % dp(140) - dp(24))
                .coerceIn(0, (dm.widthPixels - size).coerceAtLeast(0))
            y = (dm.heightPixels / 2 - size / 2 + ((id - 1) * dp(32)) % dp(160))
                .coerceIn(0, (dm.heightPixels - size).coerceAtLeast(0))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val slopPx = dp(8).toFloat()
        var ix = 0; var iy = 0; var tx = 0f; var ty = 0f; var moved = false
        view.setOnTouchListener { v, ev ->
            if (running || countingDown) return@setOnTouchListener false
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    ix = params.x; iy = params.y; tx = ev.rawX; ty = ev.rawY; moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dist = hypot((ev.rawX - tx).toDouble(), (ev.rawY - ty).toDouble()).toFloat()
                    if (dist >= slopPx) moved = true
                    if (moved) {
                        params.x = ix + (ev.rawX - tx).roundToInt()
                        params.y = iy + (ev.rawY - ty).roundToInt()
                        runCatching { wm.updateViewLayout(view, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved && macroMode) {
                        v.performClick()
                        onStepTapped(id - 1)
                    } else {
                        refreshCachedCenters()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    refreshCachedCenters()
                    true
                }
                else -> false
            }
        }
        val added = runCatching { wm.addView(view, params) }.isSuccess
        if (!added) {
            params.type = if (primaryType == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY) {
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            } else {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            }
            runCatching { wm.addView(view, params) }
        }
        targets.add(TargetEntry(id, view, params))
        refreshCachedCenters()
        view.post { refreshCachedCenters() }
        if (notifyService) onTargetCountChanged(targets.size)
    }

    private fun removePointInternal(notifyService: Boolean) {
        if (targets.size <= 1) return
        val last = targets.removeAt(targets.lastIndex)
        runCatching { wm.removeView(last.view) }
        refreshCachedCenters()
        if (notifyService) onTargetCountChanged(targets.size)
    }

    private fun updateVisuals() {
        btnPlayPause?.text = if (running) "⏸" else "▶"
        btnPlayPause?.background = if (running) bgPlayRun else bgPlayIdle
        val locked = running || countingDown
        btnAdd?.alpha = if (locked) 0.4f else 1f
        btnRemove?.alpha = if (locked) 0.4f else 1f
        val needWindowUpdate = (locked != targetsPassThrough)
        targetsPassThrough = locked
        targets.forEach { entry ->
            entry.view.update(entry.id, radiusPx, running, macroMode)
            if (needWindowUpdate) {
                entry.view.alpha = if (locked) 0.25f else 1.0f
                entry.params.flags = if (locked) passThroughFlags() else interactiveFlags()
                runCatching { wm.updateViewLayout(entry.view, entry.params) }
            }
        }
        if (locked && needWindowUpdate) refreshCachedCenters()
    }

    private fun makeBtn(label: String, bgHex: String, textHex: String, bottomMarginDp: Int = 3): TextView =
        TextView(context).apply {
            text = label
            setTextColor(Color.parseColor(textHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            background = roundedBg(bgHex, 9)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { bottomMargin = dp(bottomMarginDp) }
        }

    private fun roundedBg(fillHex: String, radDp: Int, strokeHex: String? = null): GradientDrawable =
        GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = dp(radDp).toFloat()
            if (strokeHex != null) setStroke(dp(1), Color.parseColor(strokeHex))
        }

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics
    ).roundToInt()

    private class TargetCircleView(context: Context) : View(context) {
        private var id = 1; private var radius = 45f; private var run = false; private var isMacro = false
        private val density = context.resources.displayMetrics.density
        private val coreRadius = 15f * density
        private val colorGreen = Color.parseColor("#16A34A")
        private val colorGreenFill = Color.parseColor("#1F16A34A")
        private val colorBlue = Color.parseColor("#2563EB")
        private val colorBlueFill = Color.parseColor("#1F2563EB")
        private val colorIndigo = Color.parseColor("#4F46E5")
        private val colorIndigoFill = Color.parseColor("#1F4F46E5")
        private val core = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; color = Color.WHITE; strokeWidth = 2f * density
        }
        private val dashed = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 1.8f * density
            pathEffect = DashPathEffect(floatArrayOf(6f * density, 4f * density), 0f)
        }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textAlign = Paint.Align.CENTER; isFakeBoldText = true; textSize = 14f * density
        }

        fun update(n: Int, r: Float, isRun: Boolean, macro: Boolean) {
            id = n; radius = r; run = isRun; isMacro = macro; invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f; val cy = height / 2f
            val strokeColor = if (run) colorGreen else if (isMacro) colorIndigo else colorBlue
            val fillColor = if (run) colorGreenFill else if (isMacro) colorIndigoFill else colorBlueFill
            if (radius > 0f) {
                fill.color = fillColor; dashed.color = strokeColor
                canvas.drawCircle(cx, cy, radius, fill); canvas.drawCircle(cx, cy, radius, dashed)
            }
            core.color = strokeColor
            canvas.drawCircle(cx, cy, coreRadius, core); canvas.drawCircle(cx, cy, coreRadius, border)
            canvas.drawText(id.toString(), cx, cy - (txt.descent() + txt.ascent()) / 2f, txt)
        }
    }
}

class RandomAutoClickService : AccessibilityService() {
    companion object {
        const val ACTION_APPLY_CONFIG = "com.randomautoclicker.APPLY_CONFIG"
        var instance: RandomAutoClickService? = null
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val clickThread = HandlerThread("AutoClickEngine", Process.THREAD_PRIORITY_URGENT_DISPLAY).apply { start() }
    private val clickHandler = Handler(clickThread.looper)

    @Volatile private var running = false
    @Volatile private var countingDown = false
    @Volatile private var countdownTargetUptimeMs = 0L
    private val sessionId = AtomicLong(0L)
    private val gestureSeq = AtomicLong(0L)

    // Engine-thread confined state (only accessed on clickHandler)
    private var activeWatchdog: Runnable? = null
    private var seqIndex = 0
    private var tapsInCycle = 0
    private var completedCycles = 0L
    @Volatile private var okTaps = 0L
    @Volatile private var failTaps = 0L
    private var consecutiveCancels = 0
    private var startedAtUptimeMs = 0L
    private var lastUiStatusAtMs = 0L

    @Volatile private var cachedBounds: Pair<Float, Float> = Pair(1080f, 1920f)
    @Volatile private lateinit var cfg: ClickerPreferences.Config
    private var overlay: FloatingOverlayManager? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_APPLY_CONFIG) reloadConfig()
        }
    }

    private val uiCountdownTick = object : Runnable {
        override fun run() {
            if (!countingDown) return
            val leftMs = countdownTargetUptimeMs - SystemClock.uptimeMillis()
            if (leftMs <= 40L) return
            val secLeft = ((leftMs + 500L) / 1000L).toInt().coerceAtLeast(1)
            overlay?.setCountdown(secLeft)
            val nextDelay = (leftMs - (secLeft - 1) * 1000L).coerceIn(50L, 1000L)
            mainHandler.postDelayed(this, nextDelay)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        cfg = ClickerPreferences.load(this)
        cachedBounds = screenBounds()
        overlay = FloatingOverlayManager(
            context = this,
            onToggleRun = { if (running || countingDown) stopClicking() else startClicking() },
            onToggleOrder = {
                if (cfg.isMacroMode()) {
                    Toast.makeText(
                        this,
                        "Dang o che do Macro trinh tu · Cham vao tung so (1)(2)... de sua thoi gian",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@FloatingOverlayManager cfg.randomPointOrder
                }
                val next = !cfg.randomPointOrder
                cfg = ClickerPreferences.save(
                    this, cfg.appMode, cfg.macroSteps,
                    cfg.minIntervalMs, cfg.maxIntervalMs, cfg.radiusPx,
                    cfg.minHoldMs, cfg.maxHoldMs, next,
                    cfg.stopMode, cfg.startDelaySec, cfg.runDurationSec, cfg.stopCycles,
                    cfg.antiDetectionEnabled, cfg.antiDetectIntervalJitterMs,
                    cfg.antiDetectRadiusPx, cfg.antiDetectHoldJitterMs
                )
                next
            },
            onStepTapped = { stepIdx -> openStepPopup(stepIdx) },
            onTargetCountChanged = { newCount -> syncMacroStepsCount(newCount) },
            onCloseRequested = { stopClicking(); overlay?.hide() }
        )
        ContextCompat.registerReceiver(this, receiver, IntentFilter(ACTION_APPLY_CONFIG), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun openStepPopup(stepIdx: Int) {
        if (!cfg.isMacroMode() || running || countingDown) return
        val steps = cfg.macroSteps.toMutableList()
        while (steps.size <= stepIdx && steps.size < ClickerPreferences.MAX_STEPS) {
            val prev = steps.lastOrNull() ?: ClickerPreferences.MacroStep(110L, 110L, 15L, 25L)
            steps.add(prev)
        }
        val current = steps.getOrNull(stepIdx) ?: return
        overlay?.showStepPopup(stepIdx, current) { updated ->
            val nextList = cfg.macroSteps.toMutableList()
            while (nextList.size <= stepIdx && nextList.size < ClickerPreferences.MAX_STEPS) {
                nextList.add(updated)
            }
            if (stepIdx in nextList.indices) {
                nextList[stepIdx] = updated
            }
            cfg = ClickerPreferences.saveMacroStepsOnly(this, nextList)
            Toast.makeText(
                this,
                "Buoc ${stepIdx + 1}: Tre ${updated.minDelayMs}-${updated.maxDelayMs}ms · Cham ${updated.minHoldMs}-${updated.maxHoldMs}ms",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun syncMacroStepsCount(newCount: Int) {
        if (!cfg.isMacroMode()) return
        val safe = newCount.coerceIn(1, ClickerPreferences.MAX_STEPS)
        val next = cfg.macroSteps.toMutableList()
        while (next.size < safe) {
            val prev = next.lastOrNull() ?: ClickerPreferences.MacroStep(110L, 110L, 15L, 25L)
            next.add(prev)
        }
        while (next.size > safe) {
            next.removeAt(next.lastIndex)
        }
        cfg = ClickerPreferences.saveMacroStepsOnly(this, next)
    }

    fun toggleOverlay() {
        val mgr = overlay ?: return
        cfg = ClickerPreferences.load(this)
        cachedBounds = screenBounds()
        if (mgr.isOverlayVisible()) { stopClicking(); mgr.hide() }
        else mgr.show(cfg.effectiveRadiusPx(), cfg.randomPointOrder, cfg.isMacroMode(), cfg.macroSteps.size)
    }

    fun reloadConfig() {
        cfg = ClickerPreferences.load(this)
        overlay?.refreshRadius(cfg.effectiveRadiusPx())
        overlay?.syncModeAndTargets(cfg.isMacroMode(), cfg.macroSteps.size)
        overlay?.updateOrderIcon(cfg.randomPointOrder)
    }

    private fun startClicking() {
        val activeSession = sessionId.incrementAndGet()
        gestureSeq.incrementAndGet()
        mainHandler.removeCallbacks(uiCountdownTick)
        clickHandler.removeCallbacksAndMessages(null)

        val delaySec = cfg.startDelaySec
        if (delaySec > 0L) {
            val deadline = SystemClock.uptimeMillis() + delaySec * 1000L
            countdownTargetUptimeMs = deadline
            running = false
            countingDown = true
            overlay?.setCountdown(delaySec.toInt())
            mainHandler.postDelayed(uiCountdownTick, 1000L)
            clickHandler.postAtTime({
                if (countingDown && sessionId.get() == activeSession) {
                    beginActualClickingOnEngine(activeSession)
                }
            }, deadline)
        } else {
            countingDown = false
            running = true
            clickHandler.postAtFrontOfQueue {
                if (running && sessionId.get() == activeSession) {
                    beginActualClickingOnEngine(activeSession)
                }
            }
        }
    }

    private fun beginActualClickingOnEngine(activeSession: Long) {
        if (sessionId.get() != activeSession) return
        activeWatchdog = null
        seqIndex = 0
        tapsInCycle = 0
        completedCycles = 0L
        okTaps = 0L
        failTaps = 0L
        consecutiveCancels = 0
        countingDown = false
        running = true
        startedAtUptimeMs = SystemClock.uptimeMillis()
        lastUiStatusAtMs = startedAtUptimeMs

        // Dispatch Tap #1 immediately BEFORE updating overlay UI so zero rendering stalls the first shot
        executeTapOnEngine(activeSession)

        val activeCfg = cfg
        if (activeCfg.stopMode == ClickerPreferences.MODE_DURATION && activeCfg.runDurationSec > 0L) {
            val stopDeadline = startedAtUptimeMs + activeCfg.runDurationSec * 1000L
            clickHandler.postAtTime({
                if (running && sessionId.get() == activeSession) {
                    mainHandler.post {
                        if (sessionId.get() == activeSession) {
                            stopClicking()
                            Toast.makeText(
                                this@RandomAutoClickService,
                                "Da het gio bat tu dong (${activeCfg.runDurationSec}s)",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            }, stopDeadline)
        }

        mainHandler.postDelayed({
            if (running && sessionId.get() == activeSession) {
                overlay?.setRunning(true)
            }
        }, 35L)
    }

    private fun stopClicking() {
        running = false
        countingDown = false
        countdownTargetUptimeMs = 0L
        sessionId.incrementAndGet()
        gestureSeq.incrementAndGet()
        mainHandler.removeCallbacks(uiCountdownTick)
        clickHandler.removeCallbacksAndMessages(null)
        val finalOk = okTaps
        val finalFail = failTaps
        val updateUi = Runnable {
            overlay?.setRunning(false)
            if (finalOk > 0L || finalFail > 0L) {
                overlay?.updateTapStatus(finalOk, finalFail, true)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            updateUi.run()
        } else {
            mainHandler.post(updateUi)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        cachedBounds = screenBounds()
        overlay?.clampToBounds(cachedBounds.first.roundToInt(), cachedBounds.second.roundToInt())
    }

    private fun screenBounds(): Pair<Float, Float> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.maximumWindowMetrics.bounds
            Pair((b.width() - 4).coerceAtLeast(100).toFloat(), (b.height() - 4).coerceAtLeast(100).toFloat())
        } else {
            val pt = android.graphics.Point()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealSize(pt)
            Pair((pt.x - 4).coerceAtLeast(100).toFloat(), (pt.y - 4).coerceAtLeast(100).toFloat())
        }
    }

    private fun executeTapOnEngine(activeSession: Long) {
        if (!running || sessionId.get() != activeSession) return
        val activeCfg = cfg
        if (activeCfg.stopMode == ClickerPreferences.MODE_DURATION &&
            (SystemClock.uptimeMillis() - startedAtUptimeMs) >= activeCfg.runDurationSec * 1000L
        ) {
            mainHandler.post {
                if (sessionId.get() == activeSession) {
                    stopClicking()
                    Toast.makeText(this@RandomAutoClickService, "Da het gio chay tu dong", Toast.LENGTH_SHORT).show()
                }
            }
            return
        }

        val centers = overlay?.getTargetCenters().orEmpty()
        if (centers.isEmpty()) {
            mainHandler.post { if (sessionId.get() == activeSession) stopClicking() }
            return
        }

        val isMacro = activeCfg.isMacroMode()
        val chosenIdx = if (!isMacro && activeCfg.randomPointOrder && centers.size > 1) {
            Random.nextInt(centers.size)
        } else {
            val i = seqIndex % centers.size
            seqIndex = (i + 1) % centers.size
            i
        }
        val pt = centers[chosenIdx]

        val (maxW, maxH) = cachedBounds
        val tap = sampleCircle(pt.x, pt.y, activeCfg.effectiveRadiusPx())
        val startX = tap.x.coerceIn(4f, maxW)
        val startY = tap.y.coerceIn(4f, maxH)

        val holdMs = if (isMacro) {
            val step = activeCfg.macroSteps.getOrNull(chosenIdx)
            if (step != null) sampleHoldRangeWithAntiDetect(step.minHoldMs, step.maxHoldMs, activeCfg)
            else sampleHoldRangeWithAntiDetect(activeCfg.minHoldMs, activeCfg.maxHoldMs, activeCfg)
        } else {
            sampleHoldRangeWithAntiDetect(activeCfg.minHoldMs, activeCfg.maxHoldMs, activeCfg)
        }

        val path = Path().apply { moveTo(startX, startY) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, holdMs))
            .build()

        val token = gestureSeq.incrementAndGet()
        activeWatchdog?.let { clickHandler.removeCallbacks(it) }
        val watchdog = Runnable {
            if (running && sessionId.get() == activeSession && gestureSeq.get() == token) {
                onGestureDoneOnEngine(activeSession, token, centers.size, chosenIdx, succeeded = false)
            }
        }
        activeWatchdog = watchdog

        val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                onGestureDoneOnEngine(activeSession, token, centers.size, chosenIdx, succeeded = true)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                onGestureDoneOnEngine(activeSession, token, centers.size, chosenIdx, succeeded = false)
            }
        }, clickHandler)

        if (dispatched) {
            clickHandler.postDelayed(watchdog, holdMs + 220L)
        } else {
            activeWatchdog = null
            onGestureDoneOnEngine(activeSession, token, centers.size, chosenIdx, succeeded = false)
        }
    }

    private fun onGestureDoneOnEngine(
        activeSession: Long,
        token: Long,
        centersCount: Int,
        stepIdx: Int,
        succeeded: Boolean
    ) {
        if (!running || sessionId.get() != activeSession || gestureSeq.get() != token) return
        gestureSeq.incrementAndGet()
        activeWatchdog?.let { clickHandler.removeCallbacks(it) }
        activeWatchdog = null

        val activeCfg = cfg
        if (succeeded) {
            consecutiveCancels = 0
            okTaps += 1L
            tapsInCycle += 1
            if (tapsInCycle >= centersCount) {
                tapsInCycle = 0
                completedCycles += 1L
                if (activeCfg.stopMode == ClickerPreferences.MODE_CYCLES && completedCycles >= activeCfg.stopCycles) {
                    val okSnapshot = okTaps
                    val failSnapshot = failTaps
                    mainHandler.post {
                        overlay?.updateTapStatus(okSnapshot, failSnapshot, true)
                        if (sessionId.get() == activeSession) {
                            stopClicking()
                            Toast.makeText(this@RandomAutoClickService, "Da hoan thanh ${activeCfg.stopCycles} vong", Toast.LENGTH_SHORT).show()
                        }
                    }
                    return
                }
            }
        } else {
            consecutiveCancels += 1
            failTaps += 1L
        }

        val sampledWaitMs = if (activeCfg.isMacroMode()) {
            val step = activeCfg.macroSteps.getOrNull(stepIdx)
            if (step != null) sampleDelayRangeWithAntiDetect(step.minDelayMs, step.maxDelayMs, activeCfg)
            else sampleDelayRangeWithAntiDetect(activeCfg.minIntervalMs, activeCfg.maxIntervalMs, activeCfg)
        } else {
            sampleDelayRangeWithAntiDetect(activeCfg.minIntervalMs, activeCfg.maxIntervalMs, activeCfg)
        }

        val waitMs = if (succeeded) {
            sampledWaitMs
        } else if (okTaps == 0L && consecutiveCancels == 1) {
            10L
        } else {
            val retryFloor = if (consecutiveCancels >= 2) 220L else 20L
            max(sampledWaitMs, retryFloor)
        }

        if (waitMs <= 0L) {
            clickHandler.post { executeTapOnEngine(activeSession) }
        } else {
            clickHandler.postDelayed({ executeTapOnEngine(activeSession) }, waitMs)
        }

        // Throttle floating bar counter redraws (>= 300ms) so SurfaceFlinger stays at max game FPS
        val nowUi = SystemClock.uptimeMillis()
        if (!succeeded || (nowUi - lastUiStatusAtMs) >= 300L) {
            lastUiStatusAtMs = nowUi
            val okSnapshot = okTaps
            val failSnapshot = failTaps
            mainHandler.post {
                if (running && sessionId.get() == activeSession) {
                    overlay?.updateTapStatus(okSnapshot, failSnapshot, succeeded)
                }
            }
        }
    }

    private fun sampleDelayRangeWithAntiDetect(minMs: Long, maxMs: Long, c: ClickerPreferences.Config): Long {
        val base = randLong(minMs, maxMs)
        if (!c.antiDetectionEnabled || c.antiDetectIntervalJitterMs <= 0L) return base
        val jitter = randLong(-c.antiDetectIntervalJitterMs, c.antiDetectIntervalJitterMs)
        return (base + jitter).coerceAtLeast(ClickerPreferences.MIN_INTERVAL_MS)
    }

    private fun sampleHoldRangeWithAntiDetect(minMs: Long, maxMs: Long, c: ClickerPreferences.Config): Long {
        val base = randLong(minMs, maxMs)
        if (!c.antiDetectionEnabled || c.antiDetectHoldJitterMs <= 0L) return base
        val jitter = randLong(-c.antiDetectHoldJitterMs, c.antiDetectHoldJitterMs)
        return (base + jitter).coerceAtLeast(ClickerPreferences.MIN_HOLD_MS)
    }

    private fun randLong(min: Long, max: Long): Long = if (max <= min) min else Random.nextLong(min, max + 1L)

    private fun sampleCircle(cx: Float, cy: Float, rPx: Float): PointF {
        if (rPx <= 0f) return PointF(cx, cy)
        val r = sqrt(Random.nextDouble()) * rPx
        val theta = Random.nextDouble() * 2.0 * PI
        return PointF((cx + r * cos(theta)).toFloat(), (cy + r * sin(theta)).toFloat())
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() { stopClicking() }
    override fun onDestroy() {
        super.onDestroy()
        stopClicking()
        overlay?.hide()
        clickThread.quitSafely()
        runCatching { unregisterReceiver(receiver) }
        instance = null
    }
}

class MainActivity : AppCompatActivity() {
    private lateinit var statusBox: LinearLayout
    private lateinit var tvStatusTitle: TextView
    private lateinit var tvStatusDesc: TextView
    private lateinit var btnModeStandard: TextView
    private lateinit var btnModeMacro: TextView
    private lateinit var standardSection: LinearLayout
    private lateinit var macroSection: LinearLayout
    private lateinit var macroStepsContainer: LinearLayout
    private lateinit var tvMacroCount: TextView

    private lateinit var edtMinInt: EditText
    private lateinit var edtMaxInt: EditText
    private lateinit var seekRadius: SeekBar
    private lateinit var edtRadius: EditText
    private lateinit var edtMinHold: EditText
    private lateinit var edtMaxHold: EditText
    private lateinit var edtStartDelaySec: EditText
    private lateinit var rgStopMode: RadioGroup
    private lateinit var rbInfinite: RadioButton
    private lateinit var rbDuration: RadioButton
    private lateinit var rbCycles: RadioButton
    private lateinit var edtDurationSec: EditText
    private lateinit var edtStopCycles: EditText
    private lateinit var chkAntiDetect: CheckBox
    private lateinit var antiDetectPanel: LinearLayout
    private lateinit var edtAntiIntJitter: EditText
    private lateinit var edtAntiRadius: EditText
    private lateinit var edtAntiHoldJitter: EditText
    private lateinit var chkRandomOrder: CheckBox

    private var currentAppMode: String = ClickerPreferences.APP_MODE_STANDARD
    private val macroStepsDraft = mutableListOf<ClickerPreferences.MacroStep>()
    private data class StepRowInputs(
        val minD: EditText,
        val maxD: EditText,
        val minH: EditText,
        val maxH: EditText
    )
    private val stepRowInputs = mutableListOf<StepRowInputs>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            buildUi()
            loadToUi()
        } catch (t: Throwable) {
            val errScroll = ScrollView(this).apply {
                setBackgroundColor(Color.parseColor("#FEF2F2"))
                setPadding(dp(16), dp(24), dp(16), dp(24))
            }
            val errTxt = TextView(this).apply {
                text = "Loi khoi tao giao dien:\n${t.stackTraceToString()}"
                setTextColor(Color.parseColor("#991B1B"))
                setTextIsSelectable(true)
            }
            errScroll.addView(errTxt)
            setContentView(errScroll)
        }
    }

    override fun onResume() {
        super.onResume()
        if (!::statusBox.isInitialized || !::chkRandomOrder.isInitialized) return
        refreshStatus()
        val latest = ClickerPreferences.load(this)
        chkRandomOrder.isChecked = latest.randomPointOrder
        if (latest.macroSteps != macroStepsDraft) {
            macroStepsDraft.clear()
            macroStepsDraft.addAll(latest.macroSteps)
            renderMacroStepRows()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildUi() {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#F8FAFC"))
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
            background = boxBg("#FFFFFF", "#E2E8F0", 16)
        }

        card.addView(label("Random Auto Clicker", 20f, true, "#0F172A"))
        card.addView(label("Auto Click ngau nhien & Macro trinh tu rieng biet · Thong nhat chong phat hien & hen gio", 13f, false, "#64748B", topDp = 4))

        statusBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            layoutParams = marginLp(topDp = 16)
        }
        tvStatusTitle = label("", 14f, true, "#0F172A")
        tvStatusDesc = label("", 12f, false, "#475569", topDp = 4)
        statusBox.addView(tvStatusTitle); statusBox.addView(tvStatusDesc)
        card.addView(statusBox)

        card.addView(actionBtn("1. Bat Dich vu Tro nang (Accessibility)", "#0F172A", topDp = 14) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })

        card.addView(actionBtn("2. Hien / An Thanh dieu khien noi", "#2563EB", topDp = 8) {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Vui long cap quyen Hien thi tren ung dung khac", Toast.LENGTH_SHORT).show()
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                return@actionBtn
            }
            val svc = RandomAutoClickService.instance
            if (svc == null) {
                Toast.makeText(this, "Hay bam nut 1 de bat Dich vu Tro nang truoc", Toast.LENGTH_SHORT).show()
                return@actionBtn
            }
            svc.toggleOverlay()
            refreshStatus()
        })

        // Mode switcher: Standard vs Sequential Macro
        card.addView(label("Chon che do hoat dong", 13f, true, "#475569", topDp = 14))
        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = boxBg("#F1F5F9", "#CBD5E1", 12)
            layoutParams = marginLp(topDp = 6)
        }
        btnModeStandard = TextView(this).apply {
            text = "Auto Click Thuong"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
            setOnClickListener { switchAppMode(ClickerPreferences.APP_MODE_STANDARD) }
        }
        btnModeMacro = TextView(this).apply {
            text = "Macro Trinh Tu (1->2->3)"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { leftMargin = dp(4) }
            setOnClickListener { switchAppMode(ClickerPreferences.APP_MODE_MACRO) }
        }
        modeRow.addView(btnModeStandard); modeRow.addView(btnModeMacro)
        card.addView(modeRow)

        var testTapCount = 0
        val testPad = TextView(this).apply {
            text = "O thu nghiem cham tai cho: 0 luot (keo diem so 1 vao day de test)"
            isClickable = true
            isFocusable = true
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.parseColor("#1E40AF"))
            background = boxBg("#EFF6FF", "#93C5FD", 12)
            layoutParams = marginLp(topDp = 10)
            setOnTouchListener { v, ev ->
                if (ev.action == MotionEvent.ACTION_DOWN) {
                    testTapCount += 1
                    this.text = "Da nhan ${testTapCount} luot cham · Toa do (${ev.rawX.roundToInt()}, ${ev.rawY.roundToInt()})"
                    v.performClick()
                }
                true
            }
        }
        card.addView(testPad)

        // ===== STANDARD SECTION =====
        standardSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = marginLp(topDp = 4)
        }
        standardSection.addView(actionBtn("Nap cau hinh FPS / Macro chuan (104ms · Cham 15-25ms)", "#0F766E", topDp = 10) {
            edtMinInt.setText("104")
            edtMaxInt.setText("104")
            edtRadius.setText("0")
            seekRadius.progress = 0
            edtMinHold.setText("15")
            edtMaxHold.setText("25")
            chkAntiDetect.isChecked = true
            edtAntiIntJitter.setText("12")
            edtAntiRadius.setText("4")
            edtAntiHoldJitter.setText("5")
            saveAndApply()
        })

        standardSection.addView(label("Khoang thoi gian nghi ngau nhien (ms, tu 0 ms)", 14f, true, "#0F172A", topDp = 16))
        edtMinInt = numInput("Min (tu 0 ms)")
        edtMaxInt = numInput("Max (ms)")
        standardSection.addView(twoColRow(edtMinInt, edtMaxInt))

        standardSection.addView(label("Thoi gian cham - giu ngon tay (ms, tu 10 ms)", 14f, true, "#0F172A", topDp = 14))
        edtMinHold = numInput("Cham Min (ms)")
        edtMaxHold = numInput("Cham Max (ms)")
        standardSection.addView(twoColRow(edtMinHold, edtMaxHold))

        chkRandomOrder = CheckBox(this).apply {
            text = "Cham ngau nhien giua cac diem"
            setTextColor(Color.parseColor("#0F172A"))
            layoutParams = marginLp(topDp = 10)
        }
        standardSection.addView(chkRandomOrder)
        card.addView(standardSection)

        // ===== MACRO SEQUENCE SECTION =====
        macroSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = boxBg("#EEF2FF", "#C7D2FE", 12)
            layoutParams = marginLp(topDp = 12)
        }
        tvMacroCount = label("Danh sach buoc Macro theo trinh tu", 14f, true, "#1E1B4B")
        macroSection.addView(tvMacroCount)
        macroSection.addView(label("Chay dung thu tu 1->2->3. Chinh truoc o day hoac cham truc tiep vao tung so tren man hinh de mo popup sua nhanh.", 11f, false, "#3730A3", topDp = 3))

        val presetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = marginLp(topDp = 8)
        }
        val btnPreset2 = TextView(this).apply {
            text = "Mau 15ms -> 110ms"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor("#312E81"))
            background = boxBg("#FFFFFF", "#A5B4FC", 8)
            layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f)
            setOnClickListener {
                macroStepsDraft.clear()
                macroStepsDraft.add(ClickerPreferences.MacroStep(15L, 15L, 15L, 25L))
                macroStepsDraft.add(ClickerPreferences.MacroStep(110L, 110L, 15L, 25L))
                renderMacroStepRows()
            }
        }
        val btnPreset3 = TextView(this).apply {
            text = "Mau 15 -> 110 -> 110ms"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor("#312E81"))
            background = boxBg("#FFFFFF", "#A5B4FC", 8)
            layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply { leftMargin = dp(8) }
            setOnClickListener {
                macroStepsDraft.clear()
                macroStepsDraft.add(ClickerPreferences.MacroStep(15L, 15L, 15L, 25L))
                macroStepsDraft.add(ClickerPreferences.MacroStep(110L, 110L, 15L, 25L))
                macroStepsDraft.add(ClickerPreferences.MacroStep(110L, 110L, 15L, 25L))
                renderMacroStepRows()
            }
        }
        presetRow.addView(btnPreset2); presetRow.addView(btnPreset3)
        macroSection.addView(presetRow)

        macroStepsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = marginLp(topDp = 8)
        }
        macroSection.addView(macroStepsContainer)

        macroSection.addView(actionBtn("+ Them buoc thao tac moi", "#4F46E5", topDp = 10) {
            syncDraftFromStepInputs()
            if (macroStepsDraft.size >= ClickerPreferences.MAX_STEPS) {
                Toast.makeText(this, "Toi da ${ClickerPreferences.MAX_STEPS} buoc", Toast.LENGTH_SHORT).show()
                return@actionBtn
            }
            val last = macroStepsDraft.lastOrNull() ?: ClickerPreferences.MacroStep(110L, 110L, 15L, 25L)
            macroStepsDraft.add(last)
            renderMacroStepRows()
        })
        card.addView(macroSection)

        // ===== SHARED UNIFIED SETTINGS =====
        card.addView(label("Ban kinh cham ngau nhien quanh diem (px)", 14f, true, "#0F172A", topDp = 16))
        seekRadius = SeekBar(this).apply {
            max = 250
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        edtRadius = numInput("px").apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(80), dp(48)).apply { leftMargin = dp(10) }
        }
        seekRadius.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser) edtRadius.setText(p.toString())
            }
            override fun onStartTrackingTouch(s: SeekBar?) = Unit
            override fun onStopTrackingTouch(s: SeekBar?) = Unit
        })
        card.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutParams = marginLp(topDp = 8)
            addView(seekRadius); addView(edtRadius)
        })

        card.addView(label("Hen gio bat dau chay (giay, 0 = chay ngay)", 14f, true, "#0F172A", topDp = 16))
        edtStartDelaySec = numInput("Cho truoc khi bat (giay, vi du 3)").apply {
            layoutParams = marginLp(topDp = 6, heightDp = 48)
        }
        card.addView(edtStartDelaySec)

        card.addView(label("Bat trong bao nhieu giay / Dieu kien dung (Chon 1)", 14f, true, "#0F172A", topDp = 16))
        rbInfinite = RadioButton(this).apply { id = View.generateViewId(); text = "Chay vo han"; setTextColor(Color.parseColor("#0F172A")) }
        rbDuration = RadioButton(this).apply { id = View.generateViewId(); text = "Bat trong khoang thoi gian (giay)"; setTextColor(Color.parseColor("#0F172A")) }
        rbCycles = RadioButton(this).apply { id = View.generateViewId(); text = "So vong"; setTextColor(Color.parseColor("#0F172A")) }
        rgStopMode = RadioGroup(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = marginLp(topDp = 6)
            addView(rbInfinite); addView(rbDuration); addView(rbCycles)
        }
        card.addView(rgStopMode)

        edtDurationSec = numInput("Thoi gian bat (giay, vi du 300)").apply {
            layoutParams = marginLp(topDp = 6, heightDp = 48)
        }
        edtStopCycles = numInput("So vong chay (vi du 10)").apply {
            layoutParams = marginLp(topDp = 6, heightDp = 48)
        }
        card.addView(edtDurationSec)
        card.addView(edtStopCycles)

        rgStopMode.setOnCheckedChangeListener { _, checkedId ->
            edtDurationSec.visibility = if (checkedId == rbDuration.id) View.VISIBLE else View.GONE
            edtStopCycles.visibility = if (checkedId == rbCycles.id) View.VISIBLE else View.GONE
        }

        chkAntiDetect = CheckBox(this).apply {
            text = "Chong phat hien (Anti-detection)"
            setTextColor(Color.parseColor("#0F172A"))
            setTypeface(null, Typeface.BOLD)
            layoutParams = marginLp(topDp = 14)
        }
        card.addView(chkAntiDetect)

        antiDetectPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(12))
            background = boxBg("#ECFDF5", "#A7F3D0", 12)
            layoutParams = marginLp(topDp = 6)
        }
        antiDetectPanel.addView(label("Nhieu nhip nghi (±ms), lech toa do toi thieu (px), giu ngon (±ms):", 11f, false, "#065F46"))
        edtAntiIntJitter = numInput("±ms nghi")
        edtAntiRadius = numInput("px lech")
        edtAntiHoldJitter = numInput("±ms giu")
        val antiRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = marginLp(topDp = 6)
            edtAntiIntJitter.layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
            edtAntiRadius.layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(8) }
            edtAntiHoldJitter.layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(8) }
            addView(edtAntiIntJitter); addView(edtAntiRadius); addView(edtAntiHoldJitter)
        }
        antiDetectPanel.addView(antiRow)
        card.addView(antiDetectPanel)

        chkAntiDetect.setOnCheckedChangeListener { _, isChecked ->
            antiDetectPanel.visibility = if (isChecked) View.VISIBLE else View.GONE
        }

        card.addView(actionBtn("Luu & Ap dung cai dat", "#2563EB", topDp = 18) { saveAndApply() })

        scroll.addView(card)
        setContentView(scroll)
    }

    private fun switchAppMode(mode: String) {
        syncDraftFromStepInputs()
        currentAppMode = mode
        updateModeUi()
        saveAndApply()
    }

    private fun updateModeUi() {
        val isMacro = currentAppMode == ClickerPreferences.APP_MODE_MACRO
        standardSection.visibility = if (isMacro) View.GONE else View.VISIBLE
        macroSection.visibility = if (isMacro) View.VISIBLE else View.GONE

        btnModeStandard.background = if (!isMacro) boxBg("#FFFFFF", "#CBD5E1", 9) else null
        btnModeStandard.setTextColor(Color.parseColor(if (!isMacro) "#0F172A" else "#64748B"))

        btnModeMacro.background = if (isMacro) boxBg("#4F46E5", "#4F46E5", 9) else null
        btnModeMacro.setTextColor(Color.parseColor(if (isMacro) "#FFFFFF" else "#64748B"))
    }

    private fun syncDraftFromStepInputs() {
        if (stepRowInputs.size != macroStepsDraft.size) return
        for (i in stepRowInputs.indices) {
            val row = stepRowInputs[i]
            val cur = macroStepsDraft[i]
            val minD = row.minD.text.toString().toLongOrNull() ?: cur.minDelayMs
            val maxD = row.maxD.text.toString().toLongOrNull() ?: minD
            val minH = row.minH.text.toString().toLongOrNull() ?: cur.minHoldMs
            val maxH = row.maxH.text.toString().toLongOrNull() ?: max(minH, 25L)
            macroStepsDraft[i] = ClickerPreferences.MacroStep(minD, maxD, minH, maxH).normalized()
        }
    }

    private fun renderMacroStepRows() {
        macroStepsContainer.removeAllViews()
        stepRowInputs.clear()
        tvMacroCount.text = "Danh sach buoc Macro theo trinh tu (${macroStepsDraft.size}/${ClickerPreferences.MAX_STEPS} buoc)"

        macroStepsDraft.forEachIndexed { idx, step ->
            val rowCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(10), dp(10), dp(10))
                background = boxBg("#FFFFFF", "#C7D2FE", 10)
                layoutParams = marginLp(topDp = if (idx == 0) 0 else 8)
            }

            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val badge = TextView(this).apply {
                text = (idx + 1).toString()
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, Typeface.BOLD)
                background = boxBg("#4F46E5", "#4F46E5", 12)
                layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
            }
            val title = TextView(this).apply {
                text = "Buoc ${idx + 1}"
                setTextColor(Color.parseColor("#0F172A"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTypeface(typeface, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(8) }
            }
            fun miniBtn(sym: String, colorHex: String, enabled: Boolean, action: () -> Unit): TextView = TextView(this).apply {
                text = sym
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor(if (enabled) colorHex else "#CBD5E1"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTypeface(typeface, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(dp(30), dp(28)).apply { leftMargin = dp(4) }
                if (enabled) setOnClickListener { action() }
            }
            val btnUp = miniBtn("↑", "#334155", idx > 0) {
                syncDraftFromStepInputs()
                val item = macroStepsDraft.removeAt(idx)
                macroStepsDraft.add(idx - 1, item)
                renderMacroStepRows()
            }
            val btnDown = miniBtn("↓", "#334155", idx < macroStepsDraft.lastIndex) {
                syncDraftFromStepInputs()
                val item = macroStepsDraft.removeAt(idx)
                macroStepsDraft.add(idx + 1, item)
                renderMacroStepRows()
            }
            val btnDel = miniBtn("✕", "#DC2626", macroStepsDraft.size > 1) {
                syncDraftFromStepInputs()
                macroStepsDraft.removeAt(idx)
                renderMacroStepRows()
            }
            topRow.addView(badge); topRow.addView(title); topRow.addView(btnUp); topRow.addView(btnDown); topRow.addView(btnDel)
            rowCard.addView(topRow)

            rowCard.addView(label("Tre sau buoc nay (Min - Max ms, tu 0):", 11f, false, "#475569", topDp = 6))
            val edtMinD = numInput("Tre Min").apply { setText(step.minDelayMs.toString()) }
            val edtMaxD = numInput("Tre Max").apply { setText(step.maxDelayMs.toString()) }
            rowCard.addView(twoColRow(edtMinD, edtMaxD))

            rowCard.addView(label("Thoi gian cham (Toi thieu - Toi da ms, tu 10):", 11f, false, "#475569", topDp = 6))
            val edtMinH = numInput("Cham Min").apply { setText(step.minHoldMs.toString()) }
            val edtMaxH = numInput("Cham Max").apply { setText(step.maxHoldMs.toString()) }
            rowCard.addView(twoColRow(edtMinH, edtMaxH))

            stepRowInputs.add(StepRowInputs(edtMinD, edtMaxD, edtMinH, edtMaxH))
            macroStepsContainer.addView(rowCard)
        }
    }

    private fun refreshStatus() {
        val ready = RandomAutoClickService.instance != null
        statusBox.background = boxBg(
            if (ready) "#ECFDF5" else "#FEF2F2",
            if (ready) "#A7F3D0" else "#FECACA",
            12
        )
        tvStatusTitle.text = if (ready) "Trang thai Tro nang: Da san sang hoat dong"
        else "Trang thai Tro nang: Chua duoc cap quyen chay ngam"
        tvStatusDesc.text = if (ready) "Dich vu Tro nang dang bat. Ban co the mo thanh noi va chay auto click hoac macro."
        else "Bam nut 1. Bat Dich vu Tro nang de cap quyen truoc khi chay."
    }

    private fun loadToUi() {
        val c = ClickerPreferences.load(this)
        currentAppMode = c.appMode
        macroStepsDraft.clear()
        macroStepsDraft.addAll(c.macroSteps)
        renderMacroStepRows()
        updateModeUi()

        edtMinInt.setText(c.minIntervalMs.toString())
        edtMaxInt.setText(c.maxIntervalMs.toString())
        val r = c.radiusPx.toInt().coerceIn(0, 250)
        edtRadius.setText(r.toString()); seekRadius.progress = r
        edtMinHold.setText(c.minHoldMs.toString())
        edtMaxHold.setText(c.maxHoldMs.toString())

        edtStartDelaySec.setText(c.startDelaySec.toString())
        edtDurationSec.setText(c.runDurationSec.toString())
        edtStopCycles.setText(c.stopCycles.toString())
        when (c.stopMode) {
            ClickerPreferences.MODE_DURATION -> rgStopMode.check(rbDuration.id)
            ClickerPreferences.MODE_CYCLES -> rgStopMode.check(rbCycles.id)
            else -> rgStopMode.check(rbInfinite.id)
        }
        edtDurationSec.visibility = if (c.stopMode == ClickerPreferences.MODE_DURATION) View.VISIBLE else View.GONE
        edtStopCycles.visibility = if (c.stopMode == ClickerPreferences.MODE_CYCLES) View.VISIBLE else View.GONE

        chkAntiDetect.isChecked = c.antiDetectionEnabled
        antiDetectPanel.visibility = if (c.antiDetectionEnabled) View.VISIBLE else View.GONE
        edtAntiIntJitter.setText(c.antiDetectIntervalJitterMs.toString())
        edtAntiRadius.setText(c.antiDetectRadiusPx.toInt().toString())
        edtAntiHoldJitter.setText(c.antiDetectHoldJitterMs.toString())

        chkRandomOrder.isChecked = c.randomPointOrder
    }

    private fun saveAndApply() {
        syncDraftFromStepInputs()
        val minInt = edtMinInt.text.toString().toLongOrNull() ?: ClickerPreferences.DEFAULT_MIN_INTERVAL
        val maxInt = edtMaxInt.text.toString().toLongOrNull() ?: minInt
        val rad = edtRadius.text.toString().toFloatOrNull() ?: 0f
        val minH = edtMinHold.text.toString().toLongOrNull() ?: ClickerPreferences.DEFAULT_MIN_HOLD
        val maxH = edtMaxHold.text.toString().toLongOrNull() ?: minH
        val startDelay = edtStartDelaySec.text.toString().toLongOrNull() ?: ClickerPreferences.DEFAULT_START_DELAY
        val stopMode = when (rgStopMode.checkedRadioButtonId) {
            rbDuration.id -> ClickerPreferences.MODE_DURATION
            rbCycles.id -> ClickerPreferences.MODE_CYCLES
            else -> ClickerPreferences.MODE_INFINITE
        }
        val dur = edtDurationSec.text.toString().toLongOrNull() ?: 300L
        val cycles = edtStopCycles.text.toString().toLongOrNull() ?: 10L
        val antiInt = edtAntiIntJitter.text.toString().toLongOrNull() ?: 12L
        val antiRad = edtAntiRadius.text.toString().toFloatOrNull() ?: 4f
        val antiHold = edtAntiHoldJitter.text.toString().toLongOrNull() ?: 5L

        val saved = ClickerPreferences.save(
            this, currentAppMode, macroStepsDraft,
            minInt, maxInt, rad, minH, maxH, chkRandomOrder.isChecked,
            stopMode, startDelay, dur, cycles, chkAntiDetect.isChecked, antiInt, antiRad, antiHold
        )
        macroStepsDraft.clear()
        macroStepsDraft.addAll(saved.macroSteps)
        renderMacroStepRows()

        edtMinInt.setText(saved.minIntervalMs.toString())
        edtMaxInt.setText(saved.maxIntervalMs.toString())
        edtRadius.setText(saved.radiusPx.toInt().toString())
        seekRadius.progress = saved.radiusPx.toInt().coerceIn(0, 250)
        edtMinHold.setText(saved.minHoldMs.toString())
        edtMaxHold.setText(saved.maxHoldMs.toString())
        edtStartDelaySec.setText(saved.startDelaySec.toString())
        edtDurationSec.setText(saved.runDurationSec.toString())
        edtStopCycles.setText(saved.stopCycles.toString())
        edtAntiIntJitter.setText(saved.antiDetectIntervalJitterMs.toString())
        edtAntiRadius.setText(saved.antiDetectRadiusPx.toInt().toString())
        edtAntiHoldJitter.setText(saved.antiDetectHoldJitterMs.toString())

        sendBroadcast(Intent(RandomAutoClickService.ACTION_APPLY_CONFIG).setPackage(packageName))
        RandomAutoClickService.instance?.reloadConfig()

        val modeTxt = if (saved.isMacroMode()) "Macro ${saved.macroSteps.size} buoc" else "Auto Click"
        val delayTxt = if (saved.startDelaySec > 0L) " · Cho ${saved.startDelaySec}s" else ""
        val durTxt = if (saved.stopMode == ClickerPreferences.MODE_DURATION) " · Bat ${saved.runDurationSec}s" else ""
        Toast.makeText(
            this,
            "Da luu [${modeTxt}]${delayTxt}${durTxt} · Chong phat hien: ${if (saved.antiDetectionEnabled) "BAT" else "TAT"}",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun label(text: String, sp: Float, bold: Boolean, hex: String, topDp: Int = 0): TextView =
        TextView(this).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            setTextColor(Color.parseColor(hex))
            if (bold) setTypeface(typeface, Typeface.BOLD)
            if (topDp > 0) layoutParams = marginLp(topDp = topDp)
        }

    private fun numInput(hintText: String): EditText = EditText(this).apply {
        hint = hintText
        inputType = InputType.TYPE_CLASS_NUMBER
        setTextColor(Color.parseColor("#0F172A"))
        setHintTextColor(Color.parseColor("#94A3B8"))
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = boxBg("#FFFFFF", "#CBD5E1", 12)
    }

    private fun twoColRow(left: View, right: View): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = marginLp(topDp = 6)
        left.layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
        right.layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(10) }
        addView(left); addView(right)
    }

    private fun actionBtn(text: String, bgHex: String, topDp: Int, onClick: () -> Unit): TextView =
        TextView(this).apply {
            this.text = text
            isClickable = true
            isFocusable = true
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = boxBg(bgHex, bgHex, 12)
            layoutParams = marginLp(topDp = topDp, heightDp = 48)
            setOnClickListener { onClick() }
        }

    private fun boxBg(fillHex: String, strokeHex: String, radDp: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            setStroke(dp(1), Color.parseColor(strokeHex))
            cornerRadius = dp(radDp).toFloat()
        }

    private fun marginLp(topDp: Int = 0, heightDp: Int? = null): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            if (heightDp != null) dp(heightDp) else LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(topDp) }

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).roundToInt()
}
