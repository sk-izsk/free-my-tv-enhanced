#!/usr/bin/env bash
# [custom] TV Status' parsers (DiskStats) on a computer.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p out/diskstats-tests
"${JAVA_HOME:+$JAVA_HOME/bin/}javac" -encoding UTF-8 -d out/diskstats-tests app/src/io/freemytv/DiskStats.java tests/DiskStatsTest.java
"${JAVA_HOME:+$JAVA_HOME/bin/}java" -cp out/diskstats-tests io.freemytv.DiskStatsTest
