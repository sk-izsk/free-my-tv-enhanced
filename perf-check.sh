#!/usr/bin/env bash
# Measures Free My TV's home screen on one TV: frame smoothness while moving around, memory, how fast Home comes back
# from an app, and the home screen's CPU while idle.
# Usage: ./perf-check.sh 192.168.1.20 [label]       (also saves the numbers in perf/<label>-<ip>.txt)
#        ./perf-check.sh compare before.txt after.txt   (fails on a worse number past its limit)
# Wakes the TV to the home screen, presses the same keys every run, then prints:
#   frames, janky %, 50/90/95/99th percentile frame times (from gfxinfo) and the home process's memory (PSS).
# Run it before and after a change, with the TV otherwise idle, and compare.
set -u
if [ "${1:-}" = compare ]; then
  # [custom] Limits over run-to-run noise (after CleanYourTV's docs/workflows/perf-ab.md): janky +3 points (the bedroom TV moves that much between runs of one build), 90th
  # percentile +2 ms, PSS +2 MB, return to Home +10% and +10 ms, idle CPU +0.5 point.
  b=${2:?before file}; a=${3:?after file}
  awk -F= 'NR==FNR { before[$1] = $2; next }
    { k = $1; x = before[k]; y = $2; bad = 0
      if (k == "janky_pct" && y - x > 3) bad = 1
      if (k == "p90_ms" && y - x > 2) bad = 1
      if (k == "pss_mb" && y - x > 2) bad = 1
      if (k == "home_return_ms" && y - x > 10 && y > x * 1.1) bad = 1
      if (k == "idle_cpu_pct" && y - x > 0.5) bad = 1
      printf "%-15s %8s -> %-8s %s\n", k, x, y, bad ? "WORSE" : "ok"; fail += bad }
    END { exit fail > 0 }' "$b" "$a"
  exit $?
fi
ip=${1:?TV address}; label=${2:-run}
T=$ip:5555; P=io.freemytv
adb connect "$T" >/dev/null 2>&1
k() { adb -s "$T" shell input keyevent "$@"; }
# [custom] A TV in standby never shows Home, and the timings would wait for it: wake it (up to 20 s) before each part.
wake() {
  # [custom] Never wakes the TV: a wake key can turn on a console on HDMI through HDMI-CEC. A sleeping TV stops the run.
  adb -s "$T" shell dumpsys power | grep -q 'mWakefulness=Awake' && return 0
  echo "The TV is in standby: turn it on yourself and run again (no key is sent to wake it)." >&2; exit 1
}
home() { adb -s "$T" shell am start -a android.intent.action.MAIN -c android.intent.category.HOME >/dev/null 2>&1; }
# Just out of standby, the home screen is still loading (a Hisense restarts it): 20% janky where 14% is usual. Let it settle.
wake
home; sleep 4
home; sleep 3                      # settle on the home screen, cards loaded
pid=$(adb -s "$T" shell pidof $P:home | tr -d "\r"); adb -s "$T" shell dumpsys gfxinfo $pid reset >/dev/null
# Cards: right across and back, then down to the shelf, across and back, down to the Continue Watching row and back, then up.
for i in 1 2 3 4 5; do k KEYCODE_DPAD_RIGHT; sleep 0.6; done
for i in 1 2 3 4 5; do k KEYCODE_DPAD_LEFT; sleep 0.6; done
k KEYCODE_DPAD_DOWN; sleep 1
for i in 1 2 3 4 5 6; do k KEYCODE_DPAD_RIGHT; sleep 0.5; done
for i in 1 2 3 4 5 6; do k KEYCODE_DPAD_LEFT; sleep 0.5; done
# [custom] The Continue Watching row under the shelf (badges), across and back, then up again. With the row off, this
# walks the drawer instead: same keys, so numbers stay comparable on one TV.
k KEYCODE_DPAD_DOWN; sleep 1.5
for i in 1 2 3 4 5; do k KEYCODE_DPAD_RIGHT; sleep 0.5; done
for i in 1 2 3 4 5; do k KEYCODE_DPAD_LEFT; sleep 0.5; done
k KEYCODE_DPAD_UP; sleep 1
k KEYCODE_DPAD_UP; sleep 2
g=$(adb -s "$T" shell dumpsys gfxinfo $pid)
m=$(adb -s "$T" shell dumpsys meminfo -s $P:home | grep -m1 'TOTAL PSS' | awk '{print $3}')
echo "== $label ($ip)"
printf '%s\n' "$g" | grep -m1 -E 'Total frames rendered'
printf '%s\n' "$g" | grep -m1 -E 'Janky frames:'
printf '%s\n' "$g" | grep -m4 -E '^(50|90|95|99)th percentile'
echo "home PSS: $((m / 1024)) MB"

# [custom] Back to Home from an app, three times: the median of what Android reports (am start -W TotalTime).
times=""
for i in 1 2 3; do
  wake
  adb -s "$T" shell am start -a android.settings.SETTINGS >/dev/null 2>&1; sleep 3
  t=$(adb -s "$T" shell timeout 20 am start -W -a android.intent.action.MAIN -c android.intent.category.HOME | tr -d '\r' | awk '/TotalTime/ {print $2}')
  times="$times ${t:-0}"; sleep 3
done
home=$(echo $times | tr ' ' '\n' | sort -n | sed -n 2p)
echo "back to Home: ${home} ms (median of$times)"
wake
# [custom] The home screen's CPU over 10 s while nothing moves (its process's ticks; 100 a second per core).
sleep 5
pid=$(adb -s "$T" shell pidof $P:home | tr -d "\r")
tk() { adb -s "$T" shell cat /proc/$pid/stat | awk '{print $14 + $15}'; }
t0=$(tk); sleep 10; t1=$(tk)
cpu=$(awk -v a="$t0" -v b="$t1" 'BEGIN { printf "%.1f", (b - a) / 10 }')
echo "idle CPU: ${cpu}%"
mkdir -p perf
jank=$(printf '%s\n' "$g" | grep -m1 'Janky frames:' | sed -E 's/.*\(([0-9.]+)%\).*/\1/')
p90=$(printf '%s\n' "$g" | grep -m1 '^90th percentile' | sed -E 's/.*: *([0-9]+)ms.*/\1/')
printf 'janky_pct=%s\np90_ms=%s\npss_mb=%s\nhome_return_ms=%s\nidle_cpu_pct=%s\n' "$jank" "$p90" "$((m / 1024))" "$home" "$cpu" > "perf/$label-$ip.txt"
echo "saved perf/$label-$ip.txt"
