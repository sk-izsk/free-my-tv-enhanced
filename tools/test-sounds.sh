#!/usr/bin/env bash
# [custom] The remote's sounds: the list, their files and the APK that ./build.sh just made.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p out/sounds-tests
"${JAVA_HOME:+$JAVA_HOME/bin/}javac" -encoding UTF-8 -d out/sounds-tests app/src/io/freemytv/Sounds.java tests/SoundsTest.java
"${JAVA_HOME:+$JAVA_HOME/bin/}java" -cp out/sounds-tests io.freemytv.SoundsTest FreeMyTV.apk
