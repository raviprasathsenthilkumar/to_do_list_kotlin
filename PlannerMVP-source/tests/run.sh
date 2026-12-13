#!/usr/bin/env bash
# JVM tests for the model and API client. Needs KOTLIN_HOME and an org.json jar (apt: libandroid-json-org-java).
set -euo pipefail
cd "$(dirname "$0")/.."
JSON_JAR=${JSON_JAR:-/usr/share/java/json-android.jar}
OUT=build-tests; rm -rf $OUT
D=app/src/main/java/com/ravi/planner/data
bash "$KOTLIN_HOME/bin/kotlinc" -classpath "$JSON_JAR" -include-runtime -d $OUT/test.jar $D/Models.kt $D/Api.kt tests/CoreTest.kt
NO_PROXY=127.0.0.1 java -Dhttp.proxyHost= -cp "$OUT/test.jar:$JSON_JAR" CoreTestKt supabase/seed.sql
