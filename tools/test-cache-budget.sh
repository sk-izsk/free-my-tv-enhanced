#!/usr/bin/env bash
# [custom] CacheBudget (the app's own cache limit) on a computer.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p out/cache-tests
"${JAVA_HOME:+$JAVA_HOME/bin/}javac" -encoding UTF-8 -d out/cache-tests app/src/io/freemytv/CacheBudget.java tests/CacheBudgetTest.java
"${JAVA_HOME:+$JAVA_HOME/bin/}java" -cp out/cache-tests io.freemytv.CacheBudgetTest
