package io.github.co1lin.statusmeter

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import kotlin.reflect.KMutableProperty0

/** Plain-View settings screen. Every change is saved immediately and the overlay follows live. */
class SettingsActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var status: TextView
    private lateinit var root: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(32))
        }
        val scroll = ScrollView(this).apply {
            addView(root)
            fitsSystemWindows = true
        }
        setContentView(scroll)

        status = TextView(this).apply { textSize = 15f; setPadding(0, 0, 0, dp(8)) }
        root.addView(status)
        root.addView(Button(this).apply {
            text = "Open Accessibility settings"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })
        root.addView(TextView(this).apply {
            setTextIsSelectable(true)
            textSize = 12f
            setPadding(0, dp(4), 0, dp(8))
            text = "Or from a computer (keeps any other enabled services):\n" +
                "adb shell settings put secure enabled_accessibility_services " +
                "\"\$(adb shell settings get secure enabled_accessibility_services | sed 's/^null\$//'):$componentFlat\""
        })

        header("Show")
        switch("Meter on", prefs::enabled)
        switch("Network speed (↑ / ↓)", prefs::showNet)
        switch("CPU load", prefs::showCpu)
        switch("RAM in use", prefs::showRam)
        switch("Labels (C / M)", prefs::labels)
        switch("Bits per second instead of bytes", prefs::bits)
        switch("Don't count VPN traffic twice", prefs::excludeVpn)

        header("Position")
        switch("Auto: beside the camera, clear of icons", prefs::autoPlace)
        switch("Auto: prefer the right of the camera", prefs::preferRight)
        note("When auto is off, use these instead:")
        switch("Measure from the right edge", prefs::alignRight)
        slider("Distance from edge", prefs::offsetX, 0, 400) { "$it dp" }
        slider("Vertical nudge (auto too)", prefs::offsetY, -20, 20) { "$it dp" }

        header("Look")
        switch("Dark text (for light status bars)", prefs::darkText)
        slider("Text size", prefs::textSizeTenths, 50, 140, step = 5) { "%.1f sp".format(it / 10f) }
        slider("Line spacing", prefs::lineSpacingPct, 60, 120) { "$it%" }

        header("Behaviour")
        switch("Hide when an app is full screen", prefs::hideFullscreen)
        switch("Hide with notification shade / lock screen", prefs::hideShade)
        slider("Update every", prefs::intervalMs, 500, 5000, step = 250) { "%.2g s".format(it / 1000f) }
    }

    override fun onResume() {
        super.onResume()
        status.text = if (serviceEnabled()) {
            "✅ Meter service is on. It starts by itself after a reboot."
        } else {
            "⚠️ Meter service is off. Turn on \"Status Meter\" under Accessibility → Downloaded apps."
        }
    }

    private val componentFlat get() = ComponentName(this, MeterService::class.java).flattenToString()

    private fun serviceEnabled(): Boolean {
        val list = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val me = ComponentName(this, MeterService::class.java)
        return list.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    private fun dp(x: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, x.toFloat(), resources.displayMetrics).toInt()

    private fun header(text: String) {
        root.addView(TextView(this).apply {
            this.text = text
            textSize = 13f
            isAllCaps = true
            alpha = 0.7f
            setPadding(0, dp(20), 0, dp(4))
        })
    }

    private fun note(text: String) {
        root.addView(TextView(this).apply {
            this.text = text
            textSize = 13f
            alpha = 0.7f
            setPadding(0, dp(8), 0, 0)
        })
    }

    private fun switch(label: String, prop: KMutableProperty0<Boolean>) {
        root.addView(Switch(this).apply {
            text = label
            textSize = 16f
            isChecked = prop.get()
            setPadding(0, dp(8), 0, dp(8))
            setOnCheckedChangeListener { _, on -> prop.set(on) }
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    private fun slider(
        label: String, prop: KMutableProperty0<Int>, min: Int, max: Int, step: Int = 1, fmt: (Int) -> String,
    ) {
        val title = TextView(this).apply { textSize = 16f; setPadding(0, dp(10), 0, 0) }
        fun show(v: Int) { title.text = "$label: ${fmt(v)}" }
        show(prop.get())
        root.addView(title)
        root.addView(SeekBar(this).apply {
            this.max = (max - min) / step
            progress = ((prop.get() - min) / step).coerceIn(0, this.max)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val v = min + p * step
                    show(v)
                    prop.set(v)
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }
}
