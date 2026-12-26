#!/usr/bin/env bash
# [custom] The keyboard's keys, arrows and pad (KeyPlan), and Search's typos (Fuzzy).
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p out/keyboard-tests
"${JAVA_HOME:+$JAVA_HOME/bin/}javac" -encoding UTF-8 -d out/keyboard-tests app/src/io/freemytv/KeyPlan.java app/src/io/freemytv/Fuzzy.java \
  tests/KeyPlanTest.java tests/FuzzyTest.java
"${JAVA_HOME:+$JAVA_HOME/bin/}java" -cp out/keyboard-tests io.freemytv.KeyPlanTest
"${JAVA_HOME:+$JAVA_HOME/bin/}java" -cp out/keyboard-tests io.freemytv.FuzzyTest
