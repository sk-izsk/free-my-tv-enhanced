#!/usr/bin/env bash
# [custom] Bedtime's time math on a computer (android.jar only to load the class; nothing Android runs).
set -euo pipefail
cd "$(dirname "$0")/.."
jar="${ANDROID_HOME:?}/platforms/android-34/android.jar"
mkdir -p out/bedtime-tests
"${JAVA_HOME:+$JAVA_HOME/bin/}javac" -encoding UTF-8 -proc:none -cp "$jar" -d out/bedtime-tests \
  -implicit:none -sourcepath app/src:out/gen app/src/io/freemytv/Bedtime.java tests/BedtimeTest.java
"${JAVA_HOME:+$JAVA_HOME/bin/}java" -cp "out/bedtime-tests:$jar" io.freemytv.BedtimeTest
