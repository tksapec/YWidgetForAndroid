#!/usr/bin/env bash
set -euo pipefail

: "${GRADLE_USER_HOME:?Set GRADLE_USER_HOME to the existing dependency cache}"
: "${JAVA_HOME:?Set JAVA_HOME to the cached JDK 17}"
cache="$GRADLE_USER_HOME/caches/modules-2/files-2.1"
manifest="tools/batch04-cached-artifacts.txt"
[[ -f "$manifest" ]] || { echo "Missing cached artifact lock: $manifest" >&2; exit 2; }
compiler="$(find "$cache/org.jetbrains.kotlin/kotlin-compiler-embeddable/2.0.21" -name '*.jar' -print -quit)"
stdlib="$(find "$cache/org.jetbrains.kotlin/kotlin-stdlib/2.0.21" -name '*.jar' -print -quit)"
script_runtime="$(find "$cache/org.jetbrains.kotlin/kotlin-script-runtime/2.0.21" -name '*.jar' -print -quit)"
reflect="$(find "$cache/org.jetbrains.kotlin/kotlin-reflect/1.9.24" -name '*.jar' -print -quit)"
trove="$(find "$cache/org.jetbrains.intellij.deps/trove4j" -name '*.jar' -print -quit)"
annotations="$(find "$cache/org.jetbrains/annotations/23.0.0" -name '*.jar' -print -quit)"
coroutines="$(find "$cache/org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm/1.9.0" -name '*.jar' -print -quit)"
serialization_plugin="$(find "$cache/org.jetbrains.kotlin/kotlin-serialization-compiler-plugin-embeddable/2.0.21" -name '*.jar' -print -quit)"
compose_plugin="$(find "$cache/org.jetbrains.kotlin/kotlin-compose-compiler-plugin-embeddable/2.0.21" -name '*.jar' -print -quit)"
android_jar="${ANDROID_JAR:-/workspace/.ywidget-tools/android-sdk/platforms/android-35/android.jar}"
temp="$(mktemp -d "${TMPDIR:-/tmp}/ywidget-batch03-compile.XXXXXX")"
trap 'rm -rf "$temp"' EXIT

dependency_cp=""
while IFS= read -r coordinate; do
  [[ -z "$coordinate" || "$coordinate" == \#* ]] && continue
  artifact_dir="$cache/$coordinate"
  [[ -d "$artifact_dir" ]] || { echo "Missing locked dependency: $coordinate" >&2; exit 2; }
  while IFS= read -r -d '' dependency; do
    case "$dependency" in
      *.jar) dependency_cp="${dependency_cp:+$dependency_cp:}$dependency" ;;
      *.aar)
        classes="$temp/aar-${#dependency_cp}-$(basename "${dependency%.aar}").jar"
        unzip -p "$dependency" classes.jar > "$classes" 2>/dev/null || true
        if [[ -s "$classes" ]]; then dependency_cp="${dependency_cp:+$dependency_cp:}$classes"; fi
        ;;
    esac
  done < <(find "$artifact_dir" -type f \( -name '*.jar' -o -name '*.aar' \) -print0 | sort -z)
done < "$manifest"

project_runtime_cp=""
for coordinate in \
  "org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm/1.9.0" \
  "org.jetbrains.kotlinx/kotlinx-coroutines-android/1.9.0" \
  "org.jetbrains.kotlinx/kotlinx-coroutines-play-services/1.9.0" \
  "org.jetbrains.kotlinx/kotlinx-serialization-core-jvm/1.7.3" \
  "org.jetbrains.kotlinx/kotlinx-serialization-json-jvm/1.7.3"; do
  dependency="$(find "$cache/$coordinate" -name '*.jar' -print -quit)"
  project_runtime_cp="${project_runtime_cp:+$project_runtime_cp:}$dependency"
done

generated="$temp/generated/com/tksapec/ywidget"
mkdir -p "$generated" "$temp/generated-classes" "$temp/core-classes" "$temp/app-classes" "$temp/test-classes"
cat > "$generated/BuildConfig.java" <<'EOF'
package com.tksapec.ywidget;
public final class BuildConfig { public static final String YAHOO_CLIENT_ID = ""; }
EOF
"$JAVA_HOME/bin/javac" -source 17 -target 17 -d "$temp/generated-classes" "$generated/BuildConfig.java"
classpath="$android_jar:$temp/generated-classes:$project_runtime_cp:$dependency_cp:$stdlib:$annotations"
compiler_cp="$compiler:$stdlib:$script_runtime:$reflect:$trove:$annotations:$coroutines"
core_sources=(
  app/src/main/java/com/tksapec/ywidget/data/Models.kt
  app/src/main/java/com/tksapec/ywidget/data/NewsManagement.kt
  app/src/main/java/com/tksapec/ywidget/data/WeatherForecast.kt
  app/src/main/java/com/tksapec/ywidget/data/RainAlert.kt
  app/src/main/java/com/tksapec/ywidget/data/RefreshPolicy.kt
  app/src/main/java/com/tksapec/ywidget/data/PersistedSettingsSafety.kt
  app/src/main/java/com/tksapec/ywidget/network/HttpTransport.kt
  app/src/main/java/com/tksapec/ywidget/network/JsonComplexity.kt
  app/src/main/java/com/tksapec/ywidget/network/RssClient.kt
  app/src/main/java/com/tksapec/ywidget/network/WeatherClient.kt
  app/src/main/java/com/tksapec/ywidget/network/YahooRainClient.kt
  app/src/main/java/com/tksapec/ywidget/network/NetworkFailurePolicy.kt
  app/src/main/java/com/tksapec/ywidget/work/NewsFetchBatch.kt
)
"$JAVA_HOME/bin/java" -cp "$compiler_cp" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 17 -Xplugin="$serialization_plugin" \
  -classpath "$classpath" -d "$temp/core-classes" "${core_sources[@]}"

mapfile -d '' app_sources < <(find app/src/main/java -type f -name '*.kt' \
  ! -path '*/data/Models.kt' ! -path '*/data/NewsManagement.kt' ! -path '*/data/WeatherForecast.kt' ! -path '*/data/RainAlert.kt' ! -path '*/data/RefreshPolicy.kt' \
  ! -path '*/data/PersistedSettingsSafety.kt' ! -path '*/network/HttpTransport.kt' \
  ! -path '*/network/JsonComplexity.kt' ! -path '*/network/RssClient.kt' \
  ! -path '*/network/WeatherClient.kt' ! -path '*/network/YahooRainClient.kt' \
  ! -path '*/network/NetworkFailurePolicy.kt' \
  ! -path '*/work/NewsFetchBatch.kt' -print0)
"$JAVA_HOME/bin/java" -cp "$compiler_cp" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 17 -Xfriend-paths="$temp/core-classes" \
  -Xplugin="$compose_plugin" -Xplugin="$serialization_plugin" \
  -classpath "$temp/core-classes:$classpath" -d "$temp/app-classes" "${app_sources[@]}"

junit="$(find "$cache/junit/junit/4.13.2" -name '*.jar' -print -quit)"
hamcrest="$(find "$cache/org.hamcrest/hamcrest-core/1.3" -name '*.jar' -print -quit)"
mapfile -d '' test_sources < <(find app/src/test/java -type f -name '*.kt' -print0)
test_classpath="$temp/app-classes:$temp/core-classes:$classpath:$junit:$hamcrest"
"$JAVA_HOME/bin/java" -cp "$compiler_cp" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 17 -Xfriend-paths="$temp/core-classes,$temp/app-classes" \
  -classpath "$test_classpath" -d "$temp/test-classes" "${test_sources[@]}"

test_classes=()
while IFS= read -r source; do
  relative="${source#app/src/test/java/}"
  class_name="${relative%.kt}"
  test_classes+=("${class_name//\//.}")
done < <(find app/src/test/java -type f -name '*.kt' -print | sort)
"$JAVA_HOME/bin/java" -cp "$temp/test-classes:$test_classpath" org.junit.runner.JUnitCore "${test_classes[@]}"
printf 'Compiled %s core and %s Android-dependent product Kotlin sources; ran %s test classes against Android API 35/cached artifacts.\n' \
  "${#core_sources[@]}" "${#app_sources[@]}" "${#test_classes[@]}"
