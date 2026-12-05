# Android Status Meter

A tiny overlay that shows **network speed, CPU load and RAM use in the status bar**. The values sit in two stacked lines, so the meter is narrow:

```
↑ 120K  C 23%
↓ 3.4M  M 62%
```

No root, no Shizuku, no persistent notification, and **it keeps working after a reboot**. The APK is about 80 KB and has no dependencies.

## How it works

| What | Source | Notes |
| --- | --- | --- |
| ↑ / ↓ | `TrafficStats` totals | Loopback (`lo`) is subtracted. VPN tunnels such as Tailscale are subtracted too (this can be turned off), so tunnelled traffic is not counted twice. |
| CPU | `/sys/devices/system/cpu/cpuN/cpuidle/stateK/time` | Apps can't read `/proc/stat` (it has been blocked since Android 8), but the per-core idle counters are still readable. Load = 1 − idle time ÷ elapsed time, averaged over online cores. On a Pixel 11 Pro this stays within about 2 points of `/proc/stat`. |
| RAM | `ActivityManager.getMemoryInfo()` | 1 − available ÷ total. |

The meter is drawn by an **accessibility service** in a `TYPE_ACCESSIBILITY_OVERLAY` window. Android restarts enabled accessibility services by itself after a reboot, so the meter comes back without needing a boot receiver or a foreground service. These overlays also sit above the status bar and don't intercept touches.

The service subscribes only to window-change events. It uses them to hide the meter while the notification shade, lock screen or a full-screen app covers the status bar. It never reads screen content.

Sampling stops while the screen is off.

## Install

```sh
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

Then turn on **Settings → Accessibility → Status Meter**. If Android says it is a *restricted setting*, open App info → ⋮ → *Allow restricted settings* first. You can also enable it over adb without removing any other enabled services:

```sh
C=io.github.co1lin.statusmeter/io.github.co1lin.statusmeter.MeterService
cur=$(adb shell settings get secure enabled_accessibility_services)
adb shell settings put secure enabled_accessibility_services "$( [ "$cur" = null ] && echo $C || echo "$cur:$C")"
```

Open the **Status Meter** app to choose what to show and to adjust the position (edge, horizontal distance, vertical nudge), text size, line spacing, text colour and update interval. Changes apply live.

## Debugging

```sh
adb shell setprop log.tag.StatusMeter DEBUG
adb logcat -s StatusMeter
```

## License

MIT
