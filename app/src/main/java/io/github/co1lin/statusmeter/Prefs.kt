package io.github.co1lin.statusmeter

import android.content.Context
import android.content.SharedPreferences

/** All user settings, stored in one SharedPreferences file that the service watches live. */
class Prefs(context: Context) {
    val sp: SharedPreferences = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var enabled by bool("enabled", true)
    var showNet by bool("show_net", true)
    var showCpu by bool("show_cpu", true)
    var showRam by bool("show_ram", true)
    var bits by bool("bits", false)
    var excludeVpn by bool("exclude_vpn", true)
    var hideFullscreen by bool("hide_fullscreen", true)
    var hideShade by bool("hide_shade", true)
    /** Place the meter automatically in the free space beside the camera cutout. */
    var autoPlace by bool("auto_place", true)
    var preferRight by bool("prefer_right", true)
    var alignRight by bool("align_right", false)
    var darkText by bool("dark_text", false)
    var labels by bool("labels", true)

    /** Horizontal distance from the chosen screen edge, in dp. */
    var offsetX by int("offset_x", 96)
    /** Vertical nudge from the centre of the status bar, in dp (may be negative). */
    var offsetY by int("offset_y", 0)
    /** Text size in tenths of an sp (so a slider can step by 0.5). */
    var textSizeTenths by int("text_size_tenths", 90)
    /** Line height as a percentage of the font's natural line height. */
    var lineSpacingPct by int("line_spacing_pct", 88)
    var intervalMs by int("interval_ms", 1000)

    private fun bool(key: String, def: Boolean) = object : kotlin.properties.ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = sp.getBoolean(key, def)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Boolean) =
            sp.edit().putBoolean(key, value).apply()
    }

    private fun int(key: String, def: Int) = object : kotlin.properties.ReadWriteProperty<Any?, Int> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = sp.getInt(key, def)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Int) =
            sp.edit().putInt(key, value).apply()
    }

    companion object {
        const val FILE = "settings"
    }
}
