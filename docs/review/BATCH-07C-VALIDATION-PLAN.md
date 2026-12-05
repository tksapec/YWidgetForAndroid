# Batch 07C 検証計画と結果

## 対象・制約

R-043〜048、個別設定・共有cache・手動要求管理・地域別取得のWorker共有本番経路を検証する。既存Widget寸法と基本レイアウト、既存機能・設定を維持する。GitHub Actions、PR、Batch 08、実端末での外部API通信は行わない。

## 検証手順

1. `tools/compile-batch04-android-sources.sh`で全Kotlin製品/テストソースをコンパイルし、全JUnitを実行する。
2. DataStore-backed testsからWorkerが直接呼ぶ`executeWeatherRefresh`・`executeRainRefresh`を実行する。fake fetch/target、固定owner settings、実DataStoreを使い、request claim→fetch→marker/result save→Widget projection→retryまたはsuccess→request/state finishを確認する。
3. 雨due/fresh/deferred、8地域超、保存拒否、取消、未知schema、Current/Fixed同一keyのpermission境界を確認する。天気17地域で16 fetch後の1件保持・次回継続を確認する。
4. 手動要求のenqueue/claim/release/reclaim/partial progress/ACKと共通rain scope、style-only revision、scope変更、個別overrideがcommonと同じ場合を確認する。
5. 旧binding/legacy fallback、共通A→B・個別継承、空の共通ニュースprojectionと個別ニュース保存、世代置換と旧Workerのmarker所有権、cache上限、WorkManager Dataサイズを回帰確認する。
6. 差分・Widget寸法/基本レイアウト・Manifest/build設定を確認し、実装者と別担当の限定再レビュー後にP1/P2を修正してsuiteを再実行する。

## 実行結果

- Cloudコマンド: `JAVA_HOME=/workspace/.ywidget-tools/jdk-17 GRADLE_USER_HOME=/workspace/.ywidget-tools/gradle-home ./tools/compile-batch04-android-sources.sh`
- 結果: exit 0。core 11、Android依存製品20ソース、33 test classes / 334 tests、全件成功。API 35 stubと既存cache済み依存を使用。
- Worker共有本番関数を使うDataStore統合で、天気manual retryはfetch回数2、transient失敗後のエラー/retry表示、成功後のcache/Widget表示、手動要求完了とrefresh終端を確認。天気17地域は最初16 fetch・16要求完了・1件残存、継続runは1 fetch・残1件終端。雨はWorker共有実行関数でdue/fresh/deferred、上限8、保存/描画/retry/成功後の状態解除を確認。
- 独立再レビューではcommonと等価な明示rain overrideのP2を修正後、未解決P1/P2なし（レビュー担当のsuite実行なし）。
- `git diff --check`、`git diff --cached --check`成功。Widget layout、Manifest、Gradle/dependency/version/署名設定への変更なし。

## 未実施

実WorkManager scheduler/Worker起動、Android実機/emulator、Gradle全task/Lint/APK/署名、実GeocoderとYahoo/Open-Meteo通信・quotaは未実施。テストsuiteはWorkerから呼ばれる本番suspend関数、実DataStore、fake境界を実行するが、端末schedulerを起動した証拠ではない。
