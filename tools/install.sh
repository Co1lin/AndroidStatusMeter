#!/usr/bin/env bash
# Build the release APK and install it on the phone over wireless adb (e.g. via Tailscale).
#
#   tools/install.sh              # build, connect, install, check the service is running
#   tools/install.sh 45901        # same, with the wireless-debugging port shown on the phone
#   tools/install.sh --no-build
#
# The phone's address is read from .phone (git-ignored), one line: PHONE_HOST=100.x.y.z
# If no port is given and the phone isn't connected yet, the script scans for the port.
set -euo pipefail
cd "$(dirname "$0")/.."

build=1
port=""
for a in "$@"; do
  case "$a" in
    --no-build) build=0 ;;
    *) port="$a" ;;
  esac
done

[ -f .phone ] && . ./.phone
: "${PHONE_HOST:?Put PHONE_HOST=<phone IP> in .phone}"
ADB="${ANDROID_HOME:-$(sed -n 's/^sdk.dir=//p' local.properties 2>/dev/null)}/platform-tools/adb"
[ -x "$ADB" ] || ADB=adb

if [ "$build" = 1 ]; then
  ./gradlew -q assembleRelease
fi
APK=app/build/outputs/apk/release/app-release.apk

# Reuse a live connection to the phone if there is one.
serial=$("$ADB" devices | awk -v h="$PHONE_HOST:" 'index($1, h) == 1 && $2 == "device" { print $1; exit }')
if [ -z "$serial" ]; then
  if [ -z "$port" ]; then
    echo "Scanning $PHONE_HOST for the wireless-debugging port..." >&2
    port=$(python3 - "$PHONE_HOST" <<'PY'
import asyncio, sys
host = sys.argv[1]
async def probe(p, sem):
    async with sem:
        try:
            _, w = await asyncio.wait_for(asyncio.open_connection(host, p), 1.5)
            w.close()
            return p
        except Exception:
            return None
async def main():
    sem = asyncio.Semaphore(800)
    for p in await asyncio.gather(*(probe(p, sem) for p in range(30000, 50000))):
        if p:
            print(p)
asyncio.run(main())
PY
)
  fi
  # Other services may also listen in that range; a port that isn't adb fails or times out.
  to=""; command -v timeout >/dev/null && to="timeout 8"
  for p in $port; do
    if $to "$ADB" connect "$PHONE_HOST:$p" 2>&1 | grep -q "connected to"; then
      serial="$PHONE_HOST:$p"
      break
    fi
    "$ADB" disconnect "$PHONE_HOST:$p" >/dev/null 2>&1 || true
  done
  [ -n "$serial" ] || { echo "Could not connect. Is Wireless debugging on? Pass the port it shows." >&2; exit 1; }
fi

echo "Installing on $serial" >&2
"$ADB" -s "$serial" install -r "$APK"
sleep 2
if "$ADB" -s "$serial" shell dumpsys accessibility | grep -q "statusmeter.MeterService"; then
  echo "OK: Status Meter service is enabled and running."
else
  echo "Installed, but the accessibility service is not enabled. See README → Install." >&2
fi
