#!/usr/bin/env bash
# [custom] Measures what perf-check.sh can't reach without OK: the picks' cards, All Apps, a folder opening and closing, the Settings
# panel and TV Status. The home screen opens them on a broadcast only adb may send; the only keys sent are D-pad moves.
# Usage: ./perf-panels.sh 192.168.1.20 [label] [folder|cards]     saves perf/<label>-<part>-<ip>.txt; one part only
#        ./perf-check.sh compare before.txt after.txt
set -u
ip=${1:?TV address}; label=${2:-run}; only=${3:-}
T=$ip:5555; P=io.freemytv
adb connect "$T" >/dev/null 2>&1
awake() {   # never wakes the TV
  adb -s "$T" shell dumpsys power | grep -q 'mWakefulness=Awake' && return 0
  echo "The TV is in standby: turn it on yourself and run again." >&2; exit 1
}
home() { adb -s "$T" shell am start -a android.intent.action.MAIN -c android.intent.category.HOME >/dev/null 2>&1; }
k() { adb -s "$T" shell input keyevent "$1"; sleep 0.5; }
step() {   # step <what> <expected answer>: stops the run on anything else
  r=$(adb -s "$T" shell am broadcast -a $P.PERF -p $P --es do "$1" | tr -d '\r' | sed -nE 's/.*data="(.*)".*/\1/p')
  [ "$r" = "$2" ] && return 0
  echo "step '$1': wanted '$2', got '${r:-no answer (home screen not in front, or a build without the test hook)}'" >&2
  home; exit 1
}
front() {   # front <activity>: no D-pad move goes to a screen that isn't the one meant
  adb -s "$T" shell dumpsys activity activities | grep -m1 -E 'mResumedActivity|topResumedActivity' | grep -q "$1" && return 0
  echo "$1 is not in front" >&2; home; exit 1
}
pid() { adb -s "$T" shell pidof $P:home | tr -d '\r'; }
begin() { awake; adb -s "$T" shell dumpsys gfxinfo "$(pid)" reset >/dev/null; }
report() {   # report <part>
  g=$(adb -s "$T" shell dumpsys gfxinfo "$(pid)")
  m=$(adb -s "$T" shell dumpsys meminfo -s $P:home | grep -m1 'TOTAL PSS' | awk '{print $3}')
  echo "== $label $1 ($ip)"
  printf '%s\n' "$g" | grep -m1 'Total frames rendered'
  printf '%s\n' "$g" | grep -m1 'Janky frames:'
  printf '%s\n' "$g" | grep -m4 -E '^(50|90|95|99)th percentile'
  echo "home PSS: $((m / 1024)) MB"
  jank=$(printf '%s\n' "$g" | grep -m1 'Janky frames:' | sed -E 's/.*\(([0-9.]+)%\).*/\1/')
  pct() { printf '%s\n' "$g" | grep -m1 "^$1th percentile" | sed -E 's/.*: *([0-9]+)ms.*/\1/'; }
  frames=$(printf '%s\n' "$g" | grep -m1 'Total frames rendered' | sed -E 's/[^0-9]*([0-9]+).*/\1/')
  pss=""; [ -n "${m:-}" ] && pss=$((m / 1024))
  mkdir -p perf
  printf 'frames=%s\njanky_pct=%s\np90_ms=%s\np99_ms=%s\npss_mb=%s\n' "$frames" "$jank" "$(pct 90)" "$(pct 99)" "$pss" > "perf/$label-$1-$ip.txt"
}
awake; home; sleep 4; home; sleep 3

# The picks' cards, across and back three times, with no key at all.
if [ -z "$only" ] || [ "$only" = cards ]; then
  card() { adb -s "$T" shell am broadcast -a $P.PERF -p $P --es do "'$1 card'" | tr -d '\r' | sed -nE 's/.*data="(.*)".*/\1/p'; }
  case "$(card next)" in card*) ;; *) echo "no cards to move across: cards part skipped"; [ "$only" = cards ] && exit 1 ;; esac
  sleep 2
  begin
  for i in 1 2 3; do
    for d in next next next previous previous previous; do card $d >/dev/null; sleep 0.5; done
  done
  report cards
  home; sleep 2
fi
[ "$only" = cards ] && exit 0

# All Apps: open, move about, close.
if [ -z "$only" ]; then
begin
for i in 1 2 3 4; do
  step all "all open"; sleep 1.5
  k KEYCODE_DPAD_RIGHT; k KEYCODE_DPAD_RIGHT; k KEYCODE_DPAD_DOWN; k KEYCODE_DPAD_UP; k KEYCODE_DPAD_LEFT; k KEYCODE_DPAD_LEFT
  step all "all closed"; sleep 1.5
done
report allapps
fi

# A folder: open and close, eight times, over All Apps.
step all "all open"; sleep 2
r=$(adb -s "$T" shell am broadcast -a $P.PERF -p $P --es do folder | tr -d '\r' | sed -nE 's/.*data="(.*)".*/\1/p')
if [ "$r" = "no folder" ]; then
  echo "no folder on this TV: folder part skipped"
else
  sleep 1.5
  [ "$r" = "folder focused" ] && { step folder "folder open"; sleep 1.5; }
  step folder "folder closed"; sleep 1.5
  begin
  for i in 1 2 3 4 5 6 7 8; do
    step folder "folder open"; sleep 1.2
    step folder "folder closed"; sleep 1.2
  done
  report folder
fi
step all "all closed"; sleep 1.5

[ "$only" = folder ] && exit 0

# The Settings panel and TV Status: open over the home screen, move about, back with Home.
panel() {   # panel <step> <activity>
  begin
  for i in 1 2 3 4; do
    step "$1" "$1 opening"; sleep 2.5
    front "$2"
    k KEYCODE_DPAD_DOWN; k KEYCODE_DPAD_DOWN; k KEYCODE_DPAD_DOWN; k KEYCODE_DPAD_UP; k KEYCODE_DPAD_UP; k KEYCODE_DPAD_UP
    home; sleep 2.5
  done
  report "$1"
}
panel settings SettingsActivity
panel status TvStatusActivity
