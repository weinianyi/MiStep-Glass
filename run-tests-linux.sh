#!/bin/bash
# Linux 等价 policy tests：编译全部源码 + tests/*.java 并逐个运行
set -uo pipefail
cd "$(dirname "$0")"
JDK="$HOME/workspace/android-tools/jdk-17.0.21.1+2/bin"
ANDROID="$HOME/workspace/android-tools/sdk/platforms/android-34/android.jar"
OUT=/tmp/mistep-test
mkdir -p "$OUT/classes" "$OUT/tests"
find module/src/main/java -name '*.java' > "$OUT/sources.txt"
"$JDK/javac" -encoding UTF-8 -nowarn --release 17 -classpath "$ANDROID:libs/xposed-api-82.jar" \
  -d "$OUT/classes" @"$OUT/sources.txt" || { echo "MAIN COMPILE FAILED"; exit 1; }
"$JDK/javac" -encoding UTF-8 --release 17 -d "$OUT/tests" tools/test-stubs/android/graphics/Rect.java || exit 1
"$JDK/javac" -encoding UTF-8 -nowarn --release 17 \
  -cp "$OUT/classes:$ANDROID:libs/xposed-api-82.jar" -d "$OUT/tests" tests/*.java \
  || { echo "TEST COMPILE FAILED"; exit 1; }
pass=0; fail=0; failed=""
for t in tests/*.java; do
  name=$(basename "$t" .java)
  if "$JDK/java" -cp "$OUT/tests:$OUT/classes:$ANDROID:libs/xposed-api-82.jar" "com.jiusis.mistep.$name" > "$OUT/$name.log" 2>&1; then
    pass=$((pass+1))
  else
    fail=$((fail+1)); failed="$failed $name"
  fi
done
echo "tests pass=$pass fail=$fail failed:$failed"
[ "$fail" -eq 0 ]
