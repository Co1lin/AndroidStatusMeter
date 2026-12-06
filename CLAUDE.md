# AndroidStatusMeter: notes for agents

- What it is, and how each value is measured: see README.md. All code is in `app/src/main/java/io/github/co1lin/statusmeter/`.
  The repo is public, so never commit IPs, ports or anything personal. The phone's address lives in the git-ignored `.phone`.
- Build and install on the phone: `tools/install.sh [port]`. It builds the release APK, connects over wireless adb
  (Tailscale) and installs. If the phone isn't connected, it scans for the wireless-debugging port. If that fails, ask the
  user for the port shown under Developer options → Wireless debugging. Plain `adb install -r` is fine for this app.
- Signing: release builds are signed with `~/.android/debug.keystore`. The installed app uses that key, so a build signed
  with any other key cannot update it.
- After installing, look at the result: `adb exec-out screencap -p > /tmp/s.png`, then crop the top ~180 px.
  Debug logs: `adb shell setprop log.tag.StatusMeter DEBUG; adb logcat -s StatusMeter`.
  Set the tag back to `INFO` when done.
- The phone is the user's daily phone, and may be in use (Android Auto in the car). Don't tap, type or launch apps
  through adb without asking. Read-only adb (dumpsys, logcat, screencap) is fine.
- Test hooks: in **debug** builds, `adb shell setprop debug.statusmeter.reserve 200` makes auto-placement pretend the
  left-side icons are 200 px wider, to test the narrow forms. Set it back to 0 afterwards. A debug build is signed with
  the same key, so it can be installed over the release build.
- `cmd notification post` test notifications can't be cancelled with `cmd`. Clear them with `am force-stop com.android.shell`.
- Validate CPU numbers against `adb shell cat /proc/stat` over the same window, not a different one: the phone's load
  changes a lot from second to second.
- Commit messages end with a `Co-Authored-By` line. Push to `main` only when the user asks.
