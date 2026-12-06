package io.github.co1lin.statusmeter

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Draws the meter in an accessibility overlay window. An accessibility service is used (rather than
 * a normal "draw over other apps" window plus a foreground service) because:
 *  - the system restarts it by itself after a reboot, with no notification and no boot receiver;
 *  - accessibility overlays sit above the status bar, and don't block touches to what's beneath.
 */
class MeterService : AccessibilityService(), SharedPreferences.OnSharedPreferenceChangeListener {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var prefs: Prefs
    private lateinit var wm: WindowManager
    private var view: MeterView? = null
    private val lp = WindowManager.LayoutParams()

    private lateinit var net: NetSampler
    private val cpu = CpuSampler()
    private lateinit var mem: MemSampler

    private var screenOn = true
    private var shadeOpen = false
    private var statusBarVisible = true
    /** Auto-placement found no gap wide enough beside the camera, even at the most compact level. */
    private var noRoom = false
    /** 0 = full, 1 = without C/M labels, 2 = first column only. Raised when space is short. */
    private var compact = 0
    private var lastCpu: Double? = null
    private var lastNet: Pair<Double, Double>? = null

    private val tick = object : Runnable {
        override fun run() {
            if (prefs.autoPlace) readWindows() // pick up status bar icons coming and going
            update()
            val interval = prefs.intervalMs.toLong().coerceAtLeast(250)
            // Align to interval boundaries so the work batches with other periodic wakeups.
            handler.postDelayed(this, interval - System.currentTimeMillis() % interval)
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            screenOn = i.action != Intent.ACTION_SCREEN_OFF
            restartSampling()
        }
    }

    override fun onServiceConnected() {
        prefs = Prefs(this)
        wm = getSystemService(WindowManager::class.java)
        net = NetSampler(this)
        mem = MemSampler(this)
        screenOn = getSystemService(PowerManager::class.java).isInteractive
        prefs.sp.registerOnSharedPreferenceChangeListener(this)
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        })
        addView()
        readWindows()
        restartSampling()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        runCatching { unregisterReceiver(screenReceiver) }
        if (::prefs.isInitialized) prefs.sp.unregisterOnSharedPreferenceChangeListener(this)
        view?.let { runCatching { wm.removeViewImmediate(it) } }
        view = null
        super.onDestroy()
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent) = readWindows()

    /**
     * Works out from the window list whether the status bar is showing and whether a large System UI
     * window (notification shade, quick settings, lock screen, power menu) covers the screen.
     * The overlay's own WindowInsets can't be used: they always report the status bar as hidden.
     */
    private fun readWindows() {
        val screen = wm.currentWindowMetrics.bounds
        val r = Rect()
        var bar: AccessibilityWindowInfo? = null
        var cover = false
        for (w in windows) {
            if (w.type != AccessibilityWindowInfo.TYPE_SYSTEM) continue
            w.getBoundsInScreen(r)
            when {
                r.height() > screen.height() / 2 -> cover = true
                r.top == 0 && r.width() >= screen.width() * 0.9 -> bar = w
            }
        }
        val shade = prefs.hideShade && cover
        val room = if (prefs.autoPlace && bar != null && !cover) autoPlace(bar) else !noRoom
        if (shade != shadeOpen || (bar != null) != statusBarVisible || room == noRoom) {
            shadeOpen = shade
            statusBarVisible = bar != null
            noRoom = !room
            applyVisibility()
        }
    }

    /**
     * Puts the meter in the free space right beside the camera cutout, on the preferred side if it
     * fits there, else on the other side. If it fits nowhere, it tries narrower forms (see [compact])
     * before giving up. Hugging the cutout (rather than the icons) keeps the meter
     * still while icons come and go. The layout comes from System UI's own views, found by id:
     *
     *   [clock + notification icons]   gap | cutout | gap   [system icons + battery]
     *    status_bar_start_side_content     cutout_space_view   status_bar_end_side_content
     *
     * With no cutout (e.g. landscape) the meter is centred in the space between the two sides.
     * Returns false when there is no room anywhere. Keeps the manual position if the ids are missing.
     */
    private fun autoPlace(bar: AccessibilityWindowInfo): Boolean {
        val v = view ?: return true
        val root = bar.root ?: return true
        fun find(id: String): Rect? = root.findAccessibilityNodeInfosByViewId("com.android.systemui:id/$id")
            .firstOrNull { it.isVisibleToUser }
            ?.let { n -> Rect().also { n.getBoundsInScreen(it) } }
            ?.takeIf { !it.isEmpty }
        val start = find("status_bar_start_side_content")
        val end = find("status_bar_end_side_content")
        val cutout = find("cutout_space_view")
        if (start == null && end == null) return true // unknown layout: leave the manual position

        val barBounds = Rect().also { bar.getBoundsInScreen(it) }
        val left = (start?.right ?: barBounds.left) + debugReserve()
        val right = end?.left ?: barBounds.right
        val m = dp(4)

        fun xFor(w: Int): Int? = if (cutout == null) {
            ((left + right - w) / 2).takeIf { it >= left + m && it + w <= right - m }
        } else {
            val rightOfCutout = (cutout.right + m).takeIf { it + w <= right - m }
            val leftOfCutout = (cutout.left - m - w).takeIf { it >= left + m }
            if (prefs.preferRight) rightOfCutout ?: leftOfCutout else leftOfCutout ?: rightOfCutout
        }

        var x: Int? = null
        var previous: List<String>? = null
        for (level in 0..MAX_COMPACT) {
            val t = templatesFor(level)
            if (t == previous) continue
            previous = t
            x = xFor(v.widthFor(t)) ?: continue
            if (level != compact) {
                compact = level
                v.setTemplates(t)
                render()
            }
            break
        }
        if (x != null && (lp.x != x || lp.gravity != Gravity.TOP or Gravity.START || lp.y != dp(prefs.offsetY))) {
            lp.gravity = Gravity.TOP or Gravity.START
            lp.x = x
            lp.y = dp(prefs.offsetY)
            runCatching { wm.updateViewLayout(v, lp) }
        }
        return x != null
    }

    /**
     * Debug builds only: `adb shell setprop debug.statusmeter.reserve 200` pretends the left-side
     * icons are 200 px wider, to exercise the narrow and no-room paths without real notifications.
     */
    private fun debugReserve(): Int {
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0) return 0
        return runCatching {
            ProcessBuilder("getprop", "debug.statusmeter.reserve").start()
                .inputStream.bufferedReader().readText().trim().toInt()
        }.getOrDefault(0)
    }

    private fun dp(x: Int) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, x.toFloat(), resources.displayMetrics).roundToInt()

    override fun onSharedPreferenceChanged(sp: SharedPreferences?, key: String?) {
        noRoom = false
        applyStyle()
        readWindows()
        restartSampling()
    }

    private fun addView() {
        val v = MeterView(this)
        lp.type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        lp.format = PixelFormat.TRANSLUCENT
        lp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        lp.fitInsetsTypes = 0 // sit *in* the status bar, not below it
        lp.width = WindowManager.LayoutParams.WRAP_CONTENT
        lp.title = "StatusMeter"
        view = v
        applyStyle(add = true)
        applyVisibility()
    }

    private fun applyStyle(add: Boolean = false) {
        val v = view ?: return
        val dm = resources.displayMetrics

        if (!prefs.autoPlace) compact = 0
        val templates = templatesFor(compact)
        v.configure(
            textSizePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, prefs.textSizeTenths / 10f, dm),
            lineSpacing = prefs.lineSpacingPct / 100f,
            dark = prefs.darkText,
            templates = templates,
        )

        val statusBarH = wm.currentWindowMetrics.windowInsets
            .getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top
            .takeIf { it > 0 } ?: dp(24)
        lp.height = statusBarH
        if (!prefs.autoPlace) {
            lp.gravity = Gravity.TOP or if (prefs.alignRight) Gravity.END else Gravity.START
            lp.x = dp(prefs.offsetX)
        }
        lp.y = dp(prefs.offsetY)
        if (add) wm.addView(v, lp) else runCatching { wm.updateViewLayout(v, lp) }
    }

    /** Widest text each column can show, at a given [compact] level. */
    private fun templatesFor(level: Int): List<String> {
        val t = buildList {
            if (prefs.showNet) add("↓\t" + if (prefs.bits) "888Mb" else "888K")
            if (prefs.showCpu || prefs.showRam) add(if (prefs.labels && level == 0) "M\t100%" else "100%")
        }
        return if (level >= 2) t.take(1) else t
    }

    private fun applyVisibility() {
        val show = prefs.enabled && screenOn && !shadeOpen && !noRoom &&
            (statusBarVisible || !prefs.hideFullscreen) &&
            (prefs.showNet || prefs.showCpu || prefs.showRam)
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "visible=$show screenOn=$screenOn shade=$shadeOpen statusBar=$statusBarVisible " +
                "noRoom=$noRoom compact=$compact x=${lp.x}")
        }
        view?.visibility = if (show) View.VISIBLE else View.GONE
    }

    private fun restartSampling() {
        handler.removeCallbacks(tick)
        net.reset(); cpu.reset(); lastCpu = null; lastNet = null
        applyVisibility()
        if (prefs.enabled && screenOn) {
            update() // prime the counters
            val interval = prefs.intervalMs.toLong().coerceAtLeast(250)
            handler.postDelayed(tick, interval + interval - System.currentTimeMillis() % interval)
        }
    }

    private fun update() {
        if (view == null) return
        val netNow = if (prefs.showNet) net.sample(prefs.excludeVpn) else null
        val cpuNow = if (prefs.showCpu) cpu.sample() else null
        if (netNow != null) lastNet = netNow
        if (cpuNow != null) lastCpu = cpuNow
        if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG, "cpu=$cpuNow net=$netNow")
        render()
    }

    private fun render() {
        val v = view ?: return
        if (v.visibility != View.VISIBLE) return

        val cols = ArrayList<Pair<String, String>>(2)
        if (prefs.showNet) {
            val (up, down) = lastNet ?: Pair(0.0, 0.0)
            cols += Pair("↑\t" + rate(up), "↓\t" + rate(down))
        }
        val cpuText = lastCpu?.let { pct(it) } ?: "–"
        val label = prefs.labels && compact == 0
        when {
            prefs.showCpu && prefs.showRam -> cols += Pair(
                if (label) "C\t$cpuText" else cpuText,
                if (label) "M\t${pct(mem.sample())}" else pct(mem.sample()),
            )
            prefs.showCpu -> cols += Pair("CPU", cpuText)
            prefs.showRam -> cols += Pair("RAM", pct(mem.sample()))
        }
        v.setColumns(if (compact >= 2) cols.take(1) else cols)
    }

    private fun pct(f: Double) = "${(f * 100).roundToInt().coerceIn(0, 100)}%"

    /** 4–5 characters, e.g. 0.0K 12K 3.4M 120M (bytes/s) or 950Kb 3.4Mb (bits/s). */
    private fun rate(bytesPerSec: Double): String {
        val bits = prefs.bits
        val base = if (bits) 1000.0 else 1024.0
        val units = if (bits) arrayOf("Kb", "Mb", "Gb") else arrayOf("K", "M", "G")
        var x = (if (bits) bytesPerSec * 8 else bytesPerSec) / base
        var i = 0
        while (x >= 999.5 && i < units.size - 1) { x /= base; i++ }
        val num = if (x < 9.95) String.format(Locale.US, "%.1f", x) else x.roundToInt().toString()
        return num + units[i]
    }

    companion object {
        private const val TAG = "StatusMeter"
        private const val MAX_COMPACT = 2
    }
}
