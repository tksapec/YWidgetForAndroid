#!/usr/bin/env bash
set -euo pipefail

if [[ -z "${GRADLE_USER_HOME:-}" ]]; then
  echo "Set GRADLE_USER_HOME to a cache containing Kotlin 2.0.21 and project test dependencies." >&2
  exit 2
fi

JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/java}"
if [[ -z "$JAVA_BIN" ]]; then
  JAVA_BIN="$(command -v java)"
fi
if [[ ! -x "$JAVA_BIN" ]]; then
  echo "Java executable not found: $JAVA_BIN" >&2
  exit 2
fi

cache="$GRADLE_USER_HOME/caches/modules-2/files-2.1"
jar_in() {
  local location="$1"
  find "$cache/$location" -type f -name '*.jar' -print -quit 2>/dev/null
}

compiler="$(jar_in org.jetbrains.kotlin/kotlin-compiler-embeddable/2.0.21)"
stdlib="$(jar_in org.jetbrains.kotlin/kotlin-stdlib/2.0.21)"
script_runtime="$(jar_in org.jetbrains.kotlin/kotlin-script-runtime/2.0.21)"
reflect="$(jar_in org.jetbrains.kotlin/kotlin-reflect/1.9.24)"
trove="$(jar_in org.jetbrains.intellij.deps/trove4j)"
coroutines="$(jar_in org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm/1.9.0)"
annotations="$(jar_in org.jetbrains/annotations/23.0.0)"
serialization_plugin="$(jar_in org.jetbrains.kotlin/kotlin-serialization-compiler-plugin-embeddable/2.0.21)"
serialization_json="$(jar_in org.jetbrains.kotlinx/kotlinx-serialization-json-jvm/1.7.3)"
serialization_core="$(jar_in org.jetbrains.kotlinx/kotlinx-serialization-core-jvm/1.7.3)"
junit="$(jar_in junit/junit/4.13.2)"
hamcrest="$(jar_in org.hamcrest/hamcrest-core/1.3)"

for dependency in "$compiler" "$stdlib" "$script_runtime" "$reflect" "$trove" \
  "$coroutines" "$annotations" "$serialization_plugin" "$serialization_json" \
  "$serialization_core" "$junit" "$hamcrest"; do
  if [[ -z "$dependency" ]]; then
    echo "A required cached compiler or test dependency is missing." >&2
    exit 2
  fi
done

compiler_cp="$compiler:$stdlib:$script_runtime:$reflect:$trove:$coroutines:$annotations"
runtime_cp="$stdlib:$coroutines:$serialization_json:$serialization_core:$junit:$hamcrest:$annotations"
classes="$(mktemp -d "${TMPDIR:-/tmp}/ywidget-batch02.XXXXXX")"
trap 'rm -rf "$classes"' EXIT

"$JAVA_BIN" -cp "$compiler_cp" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 17 -Xplugin="$serialization_plugin" \
  -classpath "$runtime_cp" -d "$classes" \
  app/src/main/java/com/tksapec/ywidget/data/Models.kt \
  app/src/main/java/com/tksapec/ywidget/data/RainAlert.kt \
  app/src/main/java/com/tksapec/ywidget/data/RefreshPolicy.kt \
  app/src/main/java/com/tksapec/ywidget/data/PersistedSettingsSafety.kt \
  app/src/main/java/com/tksapec/ywidget/work/NewsFetchBatch.kt \
  app/src/main/java/com/tksapec/ywidget/network/HttpTransport.kt \
  app/src/main/java/com/tksapec/ywidget/network/JsonComplexity.kt \
  app/src/main/java/com/tksapec/ywidget/network/RssClient.kt \
  app/src/main/java/com/tksapec/ywidget/network/WeatherClient.kt \
  app/src/main/java/com/tksapec/ywidget/network/YahooRainClient.kt \
  app/src/test/java/com/tksapec/ywidget/data/RainAlertTest.kt \
  app/src/test/java/com/tksapec/ywidget/data/RefreshPolicyTest.kt \
  app/src/test/java/com/tksapec/ywidget/data/PersistedSettingsSafetyTest.kt \
  app/src/test/java/com/tksapec/ywidget/work/NewsFetchBatchTest.kt \
  app/src/test/java/com/tksapec/ywidget/network/ClientTransportTest.kt \
  app/src/test/java/com/tksapec/ywidget/network/HttpTransportTest.kt \
  app/src/test/java/com/tksapec/ywidget/network/RssClientTest.kt \
  app/src/test/java/com/tksapec/ywidget/network/WeatherClientTest.kt \
  app/src/test/java/com/tksapec/ywidget/network/YahooRainClientTest.kt \
  app/src/test/java/com/tksapec/ywidget/network/YahooRainClientValidationTest.kt

"$JAVA_BIN" -cp "$classes:$runtime_cp" org.junit.runner.JUnitCore \
  com.tksapec.ywidget.data.RainAlertTest \
  com.tksapec.ywidget.data.RefreshPolicyTest \
  com.tksapec.ywidget.data.PersistedSettingsSafetyTest \
  com.tksapec.ywidget.work.NewsFetchBatchTest \
  com.tksapec.ywidget.network.ClientTransportTest \
  com.tksapec.ywidget.network.HttpTransportTest \
  com.tksapec.ywidget.network.RssClientTest \
  com.tksapec.ywidget.network.WeatherClientTest \
  com.tksapec.ywidget.network.YahooRainClientTest \
  com.tksapec.ywidget.network.YahooRainClientValidationTest
