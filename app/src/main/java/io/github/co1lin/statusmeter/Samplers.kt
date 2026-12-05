package io.github.co1lin.statusmeter

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.lang.reflect.Method

private const val TAG = "StatusMeter"

/**
 * Whole-device upload/download rate.
 *
 * TrafficStats totals include loopback ("lo", traffic between apps on the phone itself), and count
 * a VPN's traffic twice: once on the tunnel interface and once on the physical interface under it.
 * We subtract loopback always, and tunnel interfaces when [excludeVpn] is on, using TrafficStats'
 * per-interface counters (hidden methods, but on the greylist so apps may call them).
 */
class NetSampler(context: Context) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private val rxByIface: Method? = hidden("getRxBytes")
    private val txByIface: Method? = hidden("getTxBytes")

    private var lastRx = -1L
    private var lastTx = -1L
    private var lastNs = 0L

    /** Bytes per second, (up, down); null on the first call after a reset. */
    fun sample(excludeVpn: Boolean): Pair<Double, Double>? {
        var rx = TrafficStats.getTotalRxBytes()
        var tx = TrafficStats.getTotalTxBytes()
        if (rxByIface != null && txByIface != null) {
            val skip = if (excludeVpn) vpnIfaces() + "lo" else listOf("lo")
            for (iface in skip) {
                rx -= (rxByIface.invoke(null, iface) as Long).coerceAtLeast(0)
                tx -= (txByIface.invoke(null, iface) as Long).coerceAtLeast(0)
            }
        }
        val now = SystemClock.elapsedRealtimeNanos()
        val prevRx = lastRx
        val prevTx = lastTx
        val dt = (now - lastNs) / 1e9
        lastRx = rx; lastTx = tx; lastNs = now
        if (prevRx < 0 || dt <= 0) return null
        // A VPN going away mid-interval makes the corrected total jump; never show negative rates.
        return Pair(((tx - prevTx) / dt).coerceAtLeast(0.0), ((rx - prevRx) / dt).coerceAtLeast(0.0))
    }

    fun reset() { lastRx = -1; lastTx = -1 }

    private fun vpnIfaces(): List<String> = cm.allNetworks.mapNotNull { n ->
        val caps = cm.getNetworkCapabilities(n) ?: return@mapNotNull null
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return@mapNotNull null
        cm.getLinkProperties(n)?.interfaceName
    }

    private fun hidden(name: String): Method? = try {
        TrafficStats::class.java.getMethod(name, String::class.java)
    } catch (t: Throwable) {
        Log.w(TAG, "TrafficStats.$name(String) unavailable; VPN traffic may be counted twice", t)
        null
    }
}

/**
 * Whole-device CPU load without root, Shizuku or adb.
 *
 * Apps may not read /proc/stat, but they can read each core's cpuidle residency counters under
 * /sys/devices/system/cpu/cpuN/cpuidle/stateK/{time,usage}. Busy fraction = 1 - idle / elapsed.
 *
 * The kernel only adds an idle period to `time` when the core wakes up, so a core that sleeps
 * through a whole sample shows no change in `usage` or `time`, which looks the same as a core
 * that never idled. For such cores we keep the previous verdict: mostly idle stays idle,
 * mostly busy stays busy.
 */
class CpuSampler {
    private class Core(val index: Int, val states: List<File>) {
        var lastTime = -1L
        var lastUsage = -1L
        var lastBusy = 0.0
    }

    private val cores: List<Core> = (File("/sys/devices/system/cpu").listFiles() ?: emptyArray())
        .mapNotNull { f -> Regex("cpu(\\d+)").matchEntire(f.name)?.groupValues?.get(1)?.toInt()?.let { it to f } }
        .sortedBy { it.first }
        .map { (i, dir) ->
            Core(i, (File(dir, "cpuidle").listFiles() ?: emptyArray()).filter { it.name.startsWith("state") })
        }
        .filter { it.states.isNotEmpty() }

    private var lastNs = 0L

    val available: Boolean get() = cores.isNotEmpty()

    /** Average busy fraction over online cores, 0..1; null on the first call after a reset. */
    fun sample(): Double? {
        val now = SystemClock.elapsedRealtimeNanos()
        val elapsedUs = (now - lastNs) / 1000.0
        val first = lastNs == 0L
        lastNs = now
        val online = onlineCores()
        var sum = 0.0
        var n = 0
        for (c in cores) {
            if (online != null && c.index !in online) { c.lastTime = -1; continue }
            var time = 0L
            var usage = 0L
            try {
                for (s in c.states) {
                    time += File(s, "time").readText().trim().toLong()
                    usage += File(s, "usage").readText().trim().toLong()
                }
            } catch (t: Throwable) {
                c.lastTime = -1; continue
            }
            if (!first && c.lastTime >= 0 && elapsedUs > 0) {
                val dUsage = usage - c.lastUsage
                val busy = if (dUsage == 0L) {
                    if (c.lastBusy > 0.9) 1.0 else 0.0
                } else {
                    (1.0 - (time - c.lastTime) / elapsedUs).coerceIn(0.0, 1.0)
                }
                c.lastBusy = busy
                sum += busy
                n++
            }
            c.lastTime = time
            c.lastUsage = usage
        }
        return if (n == 0) null else sum / n
    }

    fun reset() { lastNs = 0L }

    private fun onlineCores(): Set<Int>? = try {
        val out = HashSet<Int>()
        for (part in File("/sys/devices/system/cpu/online").readText().trim().split(',')) {
            val ends = part.split('-').map { it.trim().toInt() }
            for (i in ends.first()..ends.last()) out += i
        }
        out
    } catch (t: Throwable) {
        null
    }
}

/** Fraction of RAM in use, as the system defines "available". */
class MemSampler(context: Context) {
    private val am = context.getSystemService(ActivityManager::class.java)
    private val info = ActivityManager.MemoryInfo()

    fun sample(): Double {
        am.getMemoryInfo(info)
        return 1.0 - info.availMem.toDouble() / info.totalMem
    }
}
