#!/usr/bin/env bash
# [custom] Usual app first and App lock on a computer (android.jar only to load the classes; nothing Android runs).
set -euo pipefail
cd "$(dirname "$0")/.."
jar="${ANDROID_HOME:?}/platforms/android-34/android.jar"
mkdir -p out/home-extras-tests
"${JAVA_HOME:+$JAVA_HOME/bin/}javac" -encoding UTF-8 -proc:none -nowarn -cp "$jar" -d out/home-extras-tests \
  -implicit:none -sourcepath app/src:out/gen app/src/io/freemytv/UsualApp.java app/src/io/freemytv/AppLock.java \
  app/src/io/freemytv/Folders.java app/src/io/freemytv/OpenWith.java app/src/io/freemytv/Accent.java app/src/io/freemytv/Gradients.java app/src/io/freemytv/Look.java app/src/io/freemytv/CastRules.java tests/HomeExtrasTest.java
"${JAVA_HOME:+$JAVA_HOME/bin/}java" -cp "out/home-extras-tests:$jar" io.freemytv.HomeExtrasTest
