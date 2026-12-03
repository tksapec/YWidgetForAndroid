# Batch 00 基準監査報告

## 1. 基準・環境・範囲

- 基準ブランチ: `main`
- 基準コミット: `7e6923a989c2543a4afdd0e93bdc6a60714e3b31`
- 指示書: `review/instructions` のコミット `2ab14826317991f8f878425625386459338b6142` にある `docs/review/BATCH-00.md`
- 監査対象は指定された v1.2 基準コミット。作業ブランチ `renewal/develop` はこの main から作成した。
- Cloud checkout の初期状態はブランチ `work`、HEAD は基準コミットと一致し、作業前の追跡対象差分はなかった。Cloud checkout のリモート設定は main の fetch refspec のみで、GitHub への git fetch は proxy port 8080 の接続失敗となった。そのため、基準ファイルの読み取りには GitHub コネクタを使った。指示書ブランチは参照のみとし、作業ブランチへ取り込んでいない。
- Cloud OS は Debian 系 Linux。Java は OpenJDK 21.0.13。Gradle Wrapper は 8.10.2、Android Gradle Plugin は 8.7.3、Kotlin は 2.0.21、compileSdk/targetSdk は 35、minSdk は 26。Cloud checkout に Android SDK と apksigner は見つからなかった。
- 環境上の制約で Gradle Wrapper 実行ファイルに実行属性がなく、`bash gradlew --version` も /home/agent/.gradle に lock file を作れず起動しなかった。SDK パスも存在しないため、指定の4 Gradleタスクを再実行できない。
- 作業範囲は基準ソース・既存テスト・既存検証出力の読み取りと本報告の作成に限定。製品コード、設定、依存関係、テスト、既存文書は変更していない。外部API通信、実機・エミュレータ、署名鍵の読み出しは行っていない。
- Cloud checkout の完全な Git ベースラインは確認できたが、GitHub コネクタで取得した個々のファイルについて全追跡対象63ファイルの blob SHA を一括照合することはできていない。したがって詳細な行単位調査の一部、生成時点の完全な基準ソース照合、実機のインストール済み署名との一致は未確認。

## 2. 構成・データフロー

アプリは単一の `:app` モジュール。主な実行経路は、Compose の `MainActivity` が DataStore 設定を更新し WorkManager に手動取得を登録、`RefreshWorker` がニュースRSS・Open-Meteo・必要な位置情報を取得して `WidgetPreferences` に世代所有権付きで保存し、Glance の `YWidget` が DataStore 状態を表示する流れ。別の雨予報経路はオプトイン時に `RainAlertWorker` が Yahoo Weather API を取得し、専用世代と位置スナップショットの guard を通じて保存する。Widget receiver とセットアップ/期限切れ/状態清掃 worker がライフサイクルと再描画を補助する。

| パス | 主な役割 |
|---|---|
| `app/src/main/java/com/tksapec/ywidget/MainActivity.kt` | Compose 設定画面、権限、ユーザー操作 |
| `data/Models.kt` | ニュース・設定・表示状態モデル、カテゴリ、URL検証 |
| `data/WidgetPreferences.kt` | Preferences DataStore の設定・キャッシュ・世代所有権 |
| `data/RefreshPolicy.kt` | 更新ポリシー、鮮度、世代・外部URL判定 |
| `data/RainAlert.kt` | 周辺地点、雨判定、鮮度・期限 |
| `network/RssClient.kt` | RSS HTTP取得と XML 解析 |
| `network/WeatherClient.kt` | Open-Meteo JSON取得と現在天気解析 |
| `network/YahooRainClient.kt` | Yahoo雨データ取得、地点・応答検証 |
| `widget/YWidget.kt` | Glance 描画、タップ、更新結果表示 |
| `work/RefreshWorker.kt` | ニュース/天気更新、位置解決、スケジュール |
| `work/RefreshTriggerWorker.kt` | 周期更新からの期限確認と即時処理起動 |
| `work/RefreshEnqueueCoordinator.kt` | 即時取得登録の直列化 |
| `work/RefreshStateCleanupWorker.kt` | 残存する更新中状態の回復 |
| `work/WidgetRefreshSetupWorker.kt` | Widget配置・端末イベント時の更新設定 |
| `work/RainAlertWorker.kt` | 雨予報即時/周期取得と位置・世代 guard |
| `work/RainAlertScheduleCoordinator.kt` | 雨予報スケジュール操作の調整 |
| `work/RainAlertExpiryWorker.kt` | 雨アラート期限処理 |
| `work/その他の Worker` | `RefreshWorker.kt` の責務範囲と補助処理は全ソース横断確認が一部未完了 |

追跡対象は63ファイル。主要リソースは `app/src/main/res` の Widget provider、ローディング画面、テーマ、文字列、adaptive icon。ビルドは Gradle Kotlin DSL、Wrapper 8.10.2、AGP 8.7.3。

既存の単体テストは20クラス。data: RainAlertOwnershipTest、RainAlertTest、RefreshPolicyTest、WidgetPreferencesTest、WidgetSettingsTest。network: RssClientTest、WeatherClientTest、YahooRainClientTest、YahooRainClientValidationTest。widget: RainAlertDisplayTest、WeatherDisplayTest、WidgetDisplayStateTest、WidgetUpdateResultTest。work: CurrentLocationFallbackTest、RainAlertExpiryWorkerTest、RainAlertOptInTest、RainAlertScheduleCoordinatorTest、RainAlertWorkerTest、RefreshEnqueueCoordinatorTest、RefreshWorkerPolicyTest。

## 3. 現行機能・互換性契約

README / CHANGELOG / RELEASE 文書と基準ソースから確認した現行版は v1.2、versionCode 3、applicationId `com.tksapec.ywidget`、minSdk 26、targetSdk 35。Kotlin/JDK target 17、Compose、Glance、WorkManager、Preferences DataStore。ニュースは Yahoo RSS 7カテゴリ、表示件数/スタイル/間隔を設定でき、天気は現在地・固定地域・非表示。Yahoo雨予報は初期無効で明示的に有効にした場合だけ動作し、現在地か固定地域の中心と周囲8地点を扱う。Widget手動更新と診断状態もある。

`AndroidManifest.xml` はネットワーク、細/概略位置、起動完了権限を宣言。Activity は exported、Glance receiver は not exported。Widget provider は targetCell 4x2、minWidth 250dp、minHeight 110dp、horizontal/vertical resize。これら、配置済みWidget、ニュース表示とタップ、既存設定キー/デフォルト、DataStoreファイル名 `widget_settings`、世代・キャッシュ状態を互換性契約として維持する。

release は R8 無効で Android 標準 debug signing configuration を使う内部配布構成。署名鍵はこの監査で取得していないため、Cloud APKの鍵がユーザー端末の既存インストールと一致するか未確認。ユーザー端末からのアンインストールはしていない。Yahoo Client ID は BuildConfig に埋め込まれ、公開APKからも観測可能な識別子として文書化されている。値はここに転載しない。Client Secret との混同は認められない。

## 4. 指摘一覧

### 確認済みの問題

#### R-001

- 優先度: P2
- 分類: 通信/データ、プライバシー
- 根拠: `app/src/main/java/com/tksapec/ywidget/network/RssClient.kt:78-87`
- 事実: RSS HTTP エラー時、エラーレスポンス本文を最大240文字読み取り、そのまま `Log.w` に出力する。
- 発生条件: RSS endpoint がエラー本文を返す。
- 影響: サーバーが返す動的内容が端末ログへ残り得る。HTML等の応答の場合、ログに不要なレスポンス内容が記録される。
- 修正案: HTTPコードだけをログに残すか、本文を安全に要約して機微・制御文字を除去する。
- 推奨テスト: エラー本文に任意の文字列を含む fake connection を使い、ログ/例外に本文が含まれないことを確認する。
- 依存関係: なし。

#### R-002

- 優先度: P2
- 分類: ビルド/メンテナンス
- 根拠: `gradlew` の Git 実行モードは checkout で実行可能でなく、Cloud では `./gradlew` が Permission denied。`gradle/wrapper/gradle-wrapper.properties` は Wrapper distribution を指定する。
- 事実: 現在の Cloud checkout では標準のREADME記載コマンド `./gradlew ...` を直接実行できない。これは Cloud 展開状態の観測であり、GitHub 上のコミットにおけるファイルモード欠陥かは完全照合できず未確定。
- 発生条件: 同様に実行ビットを保持しない展開環境で README の Unix コマンドを実行する。
- 影響: 指示どおりの直接実行が失敗する。
- 修正案: 基準 Git tree の mode を確認し、コミット自体に実行ビットがないことが確定した場合にのみ mode 修正を別指示で検討する。当面 Cloud は `bash gradlew` で Wrapper を起動可能だが、現環境では Gradle user home への書き込み失敗が別途発生した。
- 推奨テスト: clean Cloud checkout 上で実行属性と `./gradlew --version` を検証する。
- 依存関係: GitHub 側 tree mode の再確認。

### 改善候補（実害・欠陥と断定しない）

#### R-003

- 優先度: P2
- 分類: 通信/堅牢性、資源消費
- 根拠: `network/RssClient.kt:36-70`、`network/WeatherClient.kt:38-46`、`network/YahooRainClient.kt:40-47`
- 事実: RSS XML は parser から直接反復し、天気と雨の JSON は `readText()` で全件読み込む。ここでレスポンスバイト数の上限は確認できない。
- 発生条件: upstream が予想外に大きい内容を返す。
- 影響: 解析時間・メモリ使用量が増える可能性。実際の最大応答サイズや端末影響は未計測。
- 修正案: 適切な応答上限を根拠付きで定め、超過時に明示エラーとする。
- 推奨テスト: 上限直前・超過の大きな RSS/XML・JSON のモック応答。
- 依存関係: APIの合理的な応答規模を確認。

#### R-004

- 優先度: P3
- 分類: 保守性/診断
- 根拠: `network/RssClient.kt:28` と `network/WeatherClient.kt:36` の User-Agent は v1.1、YahooRainClient は v1.2。
- 事実: 同一アプリ内で HTTP User-Agent のバージョン文字列が揃っていない。アプリ表示バージョンは1.2。
- 発生条件: 各サービスへ HTTP リクエストする。
- 影響: 運用ログの識別が不統一になる。機能障害は確認していない。
- 修正案: 一元定義し、リリースバージョンと整合させるか、バージョンを含めない固定識別子にする。
- 推奨テスト: 各クライアントが同じ User-Agent 方針を使うことを検証。
- 依存関係: なし。

#### R-005

- 優先度: P3
- 分類: リリース/互換性、Lint
- 根拠: `app/src/main/AndroidManifest.xml:18-24`、release lint report の `DataExtractionRules` 警告。
- 事実: Manifest は `allowBackup=false` を使う。既存 lint 結果は Android 12+ のデータ抽出規則を別途定義するよう警告する。
- 発生条件: API 31+ のバックアップ/デバイス転送規則を監査する。
- 影響: 既存設定保持を意図するアプリにとって、OS間のデータ転送時の明示性が不足する可能性。実際の復元動作は未検証。
- 修正案: 現在の「設定バックアップなし」の仕様を保つ必要性を確認し、必要なら Android 12+ 規則と旧API規則の整合を検証する。
- 推奨テスト: 生成Manifest確認と該当APIレベルのバックアップルール確認。
- 依存関係: ユーザーのデータ移行方針。

#### R-006

- 優先度: P3
- 分類: Widget UI/互換性
- 根拠: `app/src/main/res/xml/ywidget_info.xml:7,9-10`、release lint の `UnusedAttribute` 警告。
- 事実: previewLayout と targetCellWidth/Height は API 31 以降の属性で、minSdk 26 の lint が API 26-30 では無視されると報告する。minWidth/minHeight は従来指定も存在する。
- 発生条件: API 26-30 のランチャーで preview/cell属性に依存した挙動を期待する。
- 影響: これら属性による表示は旧OSで使われない。旧属性によるWidget配置は残る。実機のランチャー挙動は未確認。
- 修正案: API 26-30 の既定配置・プレビューを基準ランチャー上で確認し、必要性がある場合のみ代替preview/layoutを検討する。
- 推奨テスト: API 26-30 と API 31+ の配置・サイズ変更確認。
- 依存関係: 実機またはエミュレータ。

#### R-007

- 優先度: P3
- 分類: Launcher UI/アクセシビリティ
- 根拠: adaptive icon XML と release lint の `MonochromeLauncherIcon` 警告。
- 事実: adaptive launcher icon に monochrome layer がなく、lint が警告する。
- 発生条件: themed icons を表示する対応ランチャーで利用する。
- 影響: themed icon表示が提供されない可能性。基本アイコン表示は別の既存レイヤーで構成される。
- 修正案: ブランド意図を確認し、単色版アセットと対応OSで確認する。
- 推奨テスト: themed icon対応ランチャーでの表示確認。
- 依存関係: アイコン資産と実機確認。

#### R-008

- 優先度: P3
- 分類: レンダリング/性能
- 根拠: `app/src/main/res/layout/glance_widget_loading.xml:6`、release lint の `Overdraw` 警告。
- 事実: 初期 loading layout が背景色を描画し、lint はテーマ背景との二重描画の可能性を報告する。Lint説明上、この検出は画面紐付けの推定が不正確な場合がある。
- 発生条件: 検出器の推定通りに layout と theme が適用される。
- 影響: 追加の背景描画の可能性。測定された性能影響はない。
- 修正案: 実際にこのlayoutへthemeが適用されるか確認後、不要なら背景所有箇所を整理する。
- 推奨テスト: loading状態の画面確認と描画測定。
- 依存関係: Glance/ランチャーでの検証。

#### R-009

- 優先度: P3
- 分類: リソース構成
- 根拠: `app/src/main/res/mipmap-anydpi-v26`、release lint の `ObsoleteSdkInt` 警告。
- 事実: v26 qualifier は minSdk 26 と同じで、lint は qualifier 不要と警告する。
- 発生条件: リソース選択・保守を行う。
- 影響: 不要な qualifier がリソース構成を複雑にする可能性。実行時不具合は確認されない。
- 修正案: アイコン資産全体と Adaptive Icon 対応を確認し、別指示がある場合に配置整理する。
- 推奨テスト: merge resources と各対応OSの launcher icon 確認。
- 依存関係: R-007 の資産確認。

### 追加確認が必要な項目

RSS の redirect は有効。RSS parser の XXE 挙動、外部 entity、悪意ある巨大 XML に対する実際の制限はこの環境では検証できていない。天気と雨 JSON は必要フィールド検証テストが存在する一方、極端な応答サイズの上限は確認できない。ニュースURLの HTTPS/host 判定テストは存在するが、全 tap path の実機挙動は未検証。HTTPクライアントは10秒の connect/read timeoutを設定している。WorkManagerは一意名と refresh/rain の世代管理・ownership test を持つが、端末再起動、Doze、同時起動、kill後復旧は実機で未確認。位置は現在地権限とキャッシュ鮮度を扱うコード・テストがあるが、OS別の位置提供者挙動は未確認。依存関係ライセンス監査と実機インストール済み署名との照合も未実施。

## 5. ベースライン検証

指定された再実行コマンドはいずれも環境制約で実施できなかった。失敗根拠は JDK/Wrapper の実行属性、Gradle lock作成不可、SDK未検出。既存生成物・レポートを読み取り、過去の実行結果としてのみ記録する。

| 検証 | 今回のコマンド/確認 | 結果 |
|---|---|---|
| Unit tests | `./gradlew testDebugUnitTest` 未実行。既存 `app/build/test-results/testDebugUnitTest` の20 XML集計 | 178 tests、0 failures、0 errors、0 skipped。今回の再実行ではない |
| Release lint | `./gradlew lintRelease` 未実行。既存 `lint-results-release.txt/xml` 確認 | 8 warnings、0 errors。内訳: UnusedAttribute 3、DataExtractionRules 1、ObsoleteSdkInt 1、Overdraw 1、MonochromeLauncherIcon 2 |
| Release APK | `./gradlew assembleRelease` 未実行。既存APKを確認 | 9,397,187 bytes。APK SHA-256 `97e90538d0689430a3e7cace50ad1ded555604f046d9ae8775c39e7294019a8d`。同名の2 APKは同一ハッシュ |
| Signing report | `./gradlew signingReport` 未実行。署名鍵・apksignerなし | 署名構成はソース/README上 debug signing config と確認。証明書 fingerprint、Cloud artifact署名、既存端末との一致は未確認 |
| 外部通信/端末 | 実施なし | API応答、実機、エミュレータ、Doze、Widget配置動作は未確認 |

Lint件数は既存XMLレポートに存在した8 issueを数えた。これらの生成時刻と今回の checkout のビルド対応関係は記録から確定できず、現コミットで再現した結果とは扱わない。

## 6. 推奨ロードマップと残課題

暫定順序を維持し、監査の次は重大度の高い通信ログとデータ保護方針から個別指示で判断する。Batch 01 は確認済みの問題の修正範囲・合格基準を別途定義し、Batch 02 で応答サイズ・RSS parser・通信失敗回復をモックで確認する。Batch 03 でWorker/位置/再起動制約を実機またはエミュレータで確認し、Batch 04 でDataStore・責務分離、Batch 05 でGlance/Compose の状態・サイズ・アクセシビリティ、Batch 06 で再現可能なビルド・署名・リリース文書を評価する。実装は各Batchの個別指示まで開始しない。

残課題は GitHub main と Cloud checkout の全 blob/mode 照合、4 Gradleタスクの再実行、API 26-35 の実機/エミュレータ検証、既存ユーザー署名 fingerprint の安全な照合、API利用条件の最新一次資料確認、依存ライセンス一覧の生成である。性能の定量測定は行っていない。

## 7. 最終差分・セルフレビュー

報告書は監査結果と環境制約を区別し、既存生成物を現在の実行結果と誤認しないよう記した。Client IDの値、秘密情報、個人情報は掲載していない。指摘ごとに根拠・発生条件・影響・修正案・推奨テスト・依存を記載し、確認済み問題と改善候補を分離した。現地の Git checkout では報告書を含む差分確認・コミット・Pushを行えていない。GitHub connector を使って `renewal/develop` に報告書だけをコミットし、Draft PR に記録した。Cloud の network restriction により Actions 設定のワークフローファイル確認と push後の remote SHA 照合は未確認。Actions を手動起動する操作は行っていない。