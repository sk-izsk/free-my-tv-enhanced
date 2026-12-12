#!/usr/bin/env bash
# [custom] PhotoPage and Guest Wi-Fi checks on a computer (android.jar only to load the classes; nothing Android runs).
set -euo pipefail
cd "$(dirname "$0")/.."
jar="${ANDROID_HOME:?}/platforms/android-34/android.jar"
mkdir -p out/qr-page-tests
"${JAVA_HOME:+$JAVA_HOME/bin/}javac" -encoding UTF-8 -proc:none -nowarn -cp "$jar" -d out/qr-page-tests \
  -implicit:none -sourcepath app/src:out/gen app/src/io/freemytv/PhotoPage.java app/src/io/freemytv/GuestWifiActivity.java tests/PhotoPageTest.java
"${JAVA_HOME:+$JAVA_HOME/bin/}java" -cp "out/qr-page-tests:$jar" io.freemytv.PhotoPageTest
