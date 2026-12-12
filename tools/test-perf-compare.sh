#!/usr/bin/env bash
# [custom] perf-check.sh compare must fail on a worse p99 and on missing or blank numbers, never pass them as 0.
set -uo pipefail
cd "$(dirname "$0")/.."
d=$(mktemp -d); trap 'rm -rf "$d"' EXIT
base='frames=1000
janky_pct=1
p90_ms=12
p99_ms=16
pss_mb=80
home_return_ms=100
idle_cpu_pct=0.5'
printf '%s\n' "$base" > "$d/before"
fails=0
expect() {   # expect <0|1> <name> <after file contents>
  printf '%s\n' "$3" > "$d/after"
  bash perf-check.sh compare "$d/before" "$d/after" >/dev/null; got=$?
  [ "$got" -ne 0 ] && got=1
  if [ "$got" = "$1" ]; then echo "ok   $2"; else echo "FAIL $2 (exit $got, wanted $1)"; fails=$((fails + 1)); fi
}
expect 0 "same numbers pass" "$base"
expect 1 "p99 16 -> 200 fails" "${base/p99_ms=16/p99_ms=200}"
expect 1 "blank values fail" 'frames=
janky_pct=
p90_ms=
p99_ms=
pss_mb=
home_return_ms=
idle_cpu_pct='
expect 1 "missing p99 fails" "$(printf '%s\n' "$base" | grep -v p99)"
expect 1 "zero frames fails" "${base/frames=1000/frames=0}"
expect 1 "janky +4 fails" "${base/janky_pct=1/janky_pct=5}"
expect 0 "janky +2 passes" "${base/janky_pct=1/janky_pct=3}"
expect 0 "extra after field is ignored" "$base
p50_ms=9"
[ "$fails" -eq 0 ] || exit 1
