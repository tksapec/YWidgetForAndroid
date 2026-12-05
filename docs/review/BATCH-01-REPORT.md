# Batch 01 修正・検証報告

## 1. 基準と作業条件

- 製品基準: `main` / `7e6923a989c2543a4afdd0e93bdc6a60714e3b31`
- renewal基準: `renewal/develop` / `f1fced1da350a4b557e226813a5a3701924028e6`。登録前にGitHub APIで再確認。
- 指示: `review/instructions` commit `57daa7101e42951582d6386fd304970fe8c4da7f` の `docs/review/BATCH-01.md` blob `0744f51453e6125e2d878b5306dfcd31650fa34d`
- 共通方針: `BATCH-00.md` blob `2ab14826317991f8f878425625386459338b6142`。BATCH-00A報告で4x2、250x110dp、水平/垂直リサイズ、既存UI/設定/配置/署名維持を再確認。
- 実行環境の作業開始時HEADは製品基準SHA、branchは`work`。追跡対象の既存差分・staged差分はなし。未追跡の`docs/review/BATCH-00A-REPORT.md`のみ存在し、変更・削除・退避・stageしていない。開始時と終了時のGit blob SHAはremote既存blob `380b70667233802d76167226eb7b87a6abd6fa20`と一致。
- 指示更新の第1A節の条件に従い、work checkoutとrenewal基準を分離。変更対象7ファイルの開始時Git blob SHAは製品基準の各remote blobとすべて一致。remote renewal基準treeにも同じ製品/テストblobがあり、両既存報告書を保持している。
- モデル指定はGPT-6 Luna。実際のモデル名と思考設定は環境から確認できない。上位モデルへ変更した事実はない。
- 制限: 製品コード、テスト、`docs/review/BATCH-01-REPORT.md`以外は変更しない。main、既存報告、PR #4、build/署名/依存/version、Widget寸法は変更しない。Actions起動、新規PR、merge、release、実機/API通信は行わない。

## 2. 変更内容

| ID | 対象 | 変更 | 対応テスト |
|---|---|---|---|
| R-001 | `app/src/main/java/com/tksapec/ywidget/network/RssClient.kt` | 非2xx時に`errorStream`を取得せず、本文ログを削除。`responseCode`を1回だけ読み、既存`RssHttpException(status)`で失敗。`finally`のdisconnectと2xx parse経路は維持。 | `RssClientTest.nonSuccessResponseDoesNotReadErrorBodyAndDisconnects`、`inputFailureStillDisconnects`、既存成功/parseテスト。HTTP例外型・code・本文非露出・error stream getter非呼出・status一回取得・成功/失敗時disconnectを確認。 |
| R-010 | `app/src/main/java/com/tksapec/ywidget/network/YahooRainClient.kt` | `doubleOrNull`の値をfiniteかつ0以上の場合のみ受理。それ以外は固定メッセージの既存`YahooRainParseException`。応答値をメッセージへ含めず、0置換もしない。 | `YahooRainClientValidationTest.rejectsNonFiniteOverflowNegativeAndInvalidRainfallValues`、`rejectsInvalidRainfallInForecastItems`、`rejectsMissingRainfall`、`YahooRainClientTest.acceptsZeroDecimalAndNumericStringRainfallValues`。数値/文字列NaN、±Infinity、1e999、負数、不正型、欠損と正常0/小数/数値文字列を実parserで確認。既存probe照合・日付テストを維持。 |
| R-011 | `app/src/main/java/com/tksapec/ywidget/network/WeatherClient.kt` | 気温を既存の欠損/形式確認後に`isFinite()`で検証し、非有限値は既存`WEATHER_TEMPERATURE_ERROR_MESSAGE`。物理範囲・時刻・未知コードの仕様は変更なし。 | `WeatherClientTest.parseCurrentWeatherRejectsNonFiniteAndOverflowTemperatures`、`parseCurrentWeatherPreservesNegativeZeroAndStringTemperatures`と既存4件。数値/文字列NaN、±Infinity、1e999、負温度、0、通常温度、数値文字列を確認。 |

RssClientのログ自体を除去したため、Android `Log`用JVMスタブは不要。HTTP statusは例外にだけ残り、外部レスポンス本文は例外・ログへ出ない。

## 3. 検証結果

### 通常JVMコンパイルと対象テスト

Gradleを起動しない通常JVM経路で、実際の変更対象ソース・既存テストと関連製品ソースをコンパイルしてJUnitを実行した。

- Compiler: Kotlin JVM compiler embeddable 2.0.21、JDK 17.0.18、target 17、serialization compiler plugin 2.0.21
- 実際の追加/既存依存: kotlinx.serialization core/json 1.7.3、JUnit 4.13.2、KXML2 2.3.0、既存Android SDK platform 35 API jar
- コンパイルした製品ソース: `data/Models.kt`, `data/RefreshPolicy.kt`, `data/RainAlert.kt`と変更対象3 network client
- コンパイル/実行したテスト: `RssClientTest`, `YahooRainClientTest`, `YahooRainClientValidationTest`, `WeatherClientTest`
- compiler終了コード0。JUnit: **25 tests, 0 failures**、終了コード0。
- JUnit: `/workspace/.ywidget-tools/jdk-17/bin/java -cp <cached compiler jars> org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 17 -Xplugin=<serialization plugin> -classpath <cached test/runtime jars> -d /tmp/ywidget-batch01/classes <上記製品・テストファイル>`
- 実行: `/workspace/.ywidget-tools/jdk-17/bin/java -cp /tmp/ywidget-batch01/classes:<cached test/runtime jars> org.junit.runner.JUnitCore com.tksapec.ywidget.network.RssClientTest com.tksapec.ywidget.network.YahooRainClientTest com.tksapec.ywidget.network.YahooRainClientValidationTest com.tksapec.ywidget.network.WeatherClientTest`
- TDD確認: `HEAD`の実基準ソースを別の`/tmp`場所に展開し、同じ25テストを実行。25件中4件がR-001/010/011の期待動作で失敗し、修正後は25件すべて成功。

### その他の確認と未実施

- `git diff --check`: 成功。変更は許可された3 network source、4対応testと本報告だけ。
- 静的確認: RefreshWorkerのWeather例外処理は`saveWeatherError`側に入り、異常値を`saveWeather`しない。RainAlertWorkerはYahoo parse errorを既存parse-failure経路で保存し、`evaluateRainAlert`/`saveRainAlert`を呼ばず、既存の非retryable分類を維持。
- Git remote fetchは既知のproxy制約があり、前回と同じ通信失敗を再試行していない。前回と同じCloudにJDK17、SDK35、Gradle8.10.2、依存cacheがある。過去の実行ではGradle daemonのlocalhost socket bindが`Operation not permitted`で失敗済みのため、指示に従い同じ失敗を再試行していない。
- `testDebugUnitTest`全suite、`lintRelease`、`assembleRelease`、`signingReport`は未実施。今回成功したのは上記対象ソース/関連ソースと対象JUnitだけであり、全体ビルド/リリース可否を示さない。署名/build設定は変更していない。
- 実機/エミュレータ、外部API、Worker統合挙動は未実施。Weather/Rain保存不達は既存Worker経路の静的確認。

## 4. Remote登録条件とセルフレビュー

- 登録前GitHub API確認: `renewal/develop` HEAD `f1fced1da350a4b557e226813a5a3701924028e6`、tree `1ef379f223d4d041b0d28f367e0c2b4b52810c59`。BATCH-01の指定SHAと一致。
- treeは全件表示で`.github`/workflow entriesなし。`.github/workflows` contentsは基準commitとrenewalとも404。Pushにより起動するActions workflowはこの基準tree内に見当たらない。Actionsの手動起動は行っていない。
- GitHub API経由の非force・期待SHA付き登録のみを使用する。基準treeを保持し、7変更ファイルと本報告の完成内容を単一commitにまとめる。PRは作成しない。
- R-001はレスポンス本文/ログ露出と過剰readを除去。R-010/011はparse境界で拒否し、入力値をエラーへ露出しない。互換性値、Widget寸法、設定、更新/時刻ロジック、秘密情報は変更していない。
- 残課題: Gradle全体検証とlint/APK/signing、実機/外部API、全Worker統合は後続検証が必要。今回の対象テスト合格をリリース承認とは扱わない。
