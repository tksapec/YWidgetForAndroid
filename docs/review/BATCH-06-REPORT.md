# Batch 06 — 既存機能回帰・残件修正報告

作成日: 2026-12-04 (Asia/Tokyo)
指示書: `review/instructions` commit `381fa3adc662d6d264b1ac552d1a73961330a5fb`、`docs/review/BATCH-06.md` blob `be7cf1237cf735b649264a655ae5e4ff4342f86a`
共通方針: BATCH-00 blob `2ab14826317991f8f878425625386459338b6142`、BATCH-01 §1A、BATCH-02〜05を確認
製品基準: `renewal/develop` `76bcc21c0d99809a95d98beb2a5259c6835ece72`、tree `283e61735ea225d9b20e654880a7ce7e66263e04`
製品原点: `main` `7e6923a989c2543a4afdd0e93bdc6a60714e3b31`

## 1. 範囲と互換性

BATCH-06のA〜Fを対象に、既存コードの調査、状態設計、修正、全製品Kotlinソースとテストの検証、独立レビュー、指摘修正、成果文書を作成しました。Cloud環境のネットワーク制約により、Git CLIのfetchは使えませんでした。GitHub APIから指示書・基準tree・Actions workflow pathを読み、ローカルの隔離treeが指定基準のtree SHAと一致することを確認して作業しました。元の `/workspace/YWidgetForAndroid` はdirtyだったため、読み書きせず保持しています。

現行4x2、minWidth 250dp/minHeight 110dp、両方向resize、`SizeMode.Exact`、header・必要時だけの雨表示・ニュース一覧・footerの階層、設定値、記事/更新/launcher等の操作、applicationId、provider metadata、Manifest、依存関係、version、署名設定は変更していません。新機能、権限、Gradle設定変更はありません。

変更したファイル:

- 製品: `MainActivity.kt`、`Models.kt`、`WidgetPreferences.kt`、`YWidget.kt`、`RefreshWorker.kt`
- 回帰テスト: `RefreshPolicyTest.kt`、`WidgetPreferencesTest.kt`、`WidgetDisplayStateTest.kt`、`RefreshWorkerPolicyTest.kt`
- 新規文書: 本報告、[`BATCH-06-VALIDATION-PLAN.md`](BATCH-06-VALIDATION-PLAN.md)

## 2. A — R-028〜R-032

| ID | 調査・修正 | 検証と残る範囲 |
|---|---|---|
| R-028 P2 | `markRefreshRunning`成功後、cleanup enqueueや開始時redrawより先に所有権を確定するhookを追加。失敗/cancel時もfinallyから自世代のfinishへ進む。世代ガードは維持。 | cleanup予約失敗時に所有権callbackが先行するテストを追加。実WorkManager故障注入・OS killは未実施。 |
| R-029 P2 | WorkManager retryの計画で、保存済み対象があれば対象だけを使い、保存前に中断してservice running flagが残った場合は未完了serviceを復旧。ニュース/天気の結果・refresh flag・残retry対象をDataStore transaction内で更新。キャンセル時はNonCancellable短区間で残りを世代ガード付き保存。新しいユーザー更新では旧retry targetを世代更新と同じtransactionで消去。最大attempt/backoffとretry v1/v2読み込みは維持。 | WorkManager 2.10.0 cache artifactおよび公開 `ListenableWorker.getRunAttemptCount()` 契約を参照。対象なしの中断・完了サービスを分ける純粋計画テスト、サービス結果とretry stateのDataStoreテスト、新規user generationの消去テストを追加。実WorkManagerのkill/restart統合は未実施。 |
| R-030 P2 | 固定地域query・location mode・weather有効化を一度のDataStore editで保存し、query/mode変更時の旧cache/generation invalidationも同一transactionに配置。固定地域入力はsave成功までeditedのまま維持。設定の保存、予約、描画の結果を画面上の共有メッセージに表示し、起動時schedulerと各setting coroutineの例外をCancellationException再throw付きで扱う。カテゴリUIはoptimistic選択を次のtoggleに反映し、カテゴリ保存をMutexで直列化。 | atomic settings、空入力、rapid category changes、保存失敗 rollback callbackの経路を確認。Activity/Composeの実データストア失敗注入・画面回転実機は未実施。独立レビューで主な競合/不可視エラー指摘が修正済みと確認。異なる種類の操作が重なる場合、完了が遅い古い操作のstatus messageが短時間表示され得るが、保存値・選択の順序には影響しない。 |
| R-031 P2/要実機 | `LocalSize`の高さが120dp以下の場合だけ縦padding/gap/rain padding/article row paddingを小さくし、記事font、header 32dp、レイアウト順、選択件数・タップを維持。121dp以上では既存spacingを維持。widget provider寸法は不変。 | 実寸を得るGlance `LocalSize` はキャッシュGlance 1.1.1に存在し、compileで利用を確認。110dpの縮小は静的な余白調整であり、実描画・文字拡大・ランチャーごとの表示は未確認。実機合格とは主張しない。 |
| R-032 P2 | `needsRefreshStateCleanupAfterFinish`は有効なtimestamp付きretry queueをcleanup必要状態としない。timestamp欠落したqueue、running flags、start markerは従来どおりcleanup対象。status/footerでは新しいqueueを古いStale結果より先に判定。中断してrequest planが空のretryは無言のsuccessにせずStale終端とする。 | timestamp付き古いStale + retry queue表示テスト、queue cleanup predicate、no target interruptionの静的経路を確認。offline/backoffのAndroid WorkManager挙動は未実施。 |

独立レビューは明示的にGPT-6 Lunaを指定して依頼。指摘されたカテゴリ連続操作と設定失敗の不可視経路を修正後、該当部分を再レビューし主な指摘の解消を確認しました。別操作が重なった際のメッセージ一時上書きは軽微な表示リスクとして残し、設定値・WorkManager generationへの影響なしと評価しました。

## 3. B — R-001〜R-027の回帰監査

| Findings | Batch 06での確認状況 |
|---|---|
| R-001 | Batch01で修正済み。非2xx RSS本文の読み込み/ログ露出を除去した既存テストを含む全suiteが合格。 |
| R-002 | 製品欠陥ではなくCloudの実行制限として過去に整理済み。今回もGit CLI fetchとlocalhost bind制限を確認。 |
| R-003 | response上限はBatch03/04で実装済み。Content-Lengthに依存しない実byte制限と解析上限を維持。unknown-length gzipのEOFでtransport切断と破損gzipを一般に完全区別できない既知残余あり。 |
| R-004 | `HttpTransport.USER_AGENT` へ共通化済みで、現在3クライアントが同一値を使う。機能影響なし。 |
| R-005 | backup/data extraction方針は未決定。Manifest/transfer policyは変更せず、OS移行動作と最新Lintは未確認。 |
| R-006 | API31未満のpreview/cell metadata挙動は実機未確認。provider metadata変更禁止のため未変更。 |
| R-007 | monochrome launcher iconはブランド/asset決定と実launcher確認が必要。resourceは変更せず未対応。 |
| R-008 | loading layoutのLint overdraw警告は実描画の有無を確認できず、Gradle/Lintを実行できないため未確認。 |
| R-009 | mipmap qualifier警告は機能不具合なし。asset選択確認なしにresourceを整理しないため未変更。 |
| R-010〜R-011 | Batch01でfinite/負数のparse境界を修正。全parser/cache/表示テストを再実行。APIから異常値が来る実通信は未実施。 |
| R-012〜R-013 | Batch03のAndroid Expat互換/DTD拒否とredirect接続処理修正を維持。JVM fixtureは再実行したが、API26/35実Android provider確認は未実施。 |
| R-014〜R-017 | Batch03で部分結果・応答制限・timeout・worker lifecycle修正済み。実Android provider、WorkManager、位置権限、実機通信の統合は未検証。 |
| R-018〜R-021 | Batch04のretry/cache bounds/DataStore・widget lifecycle/queued recoveryを維持。全テスト合格。OS再起動、Doze、実WorkManagerは未検証。 |
| R-022〜R-025 | Batch05の全件置換/部分更新/カテゴリ順、失敗serviceだけのretry、no-op・queued状態、結果文言を維持。全テスト合格。 |
| R-026〜R-027 | Batch05でresume時permission再確認とlauncher設定結果通知を実装済み。今回のsettings callback/例外表示も回帰確認。権限取消実機は未検証。 |

確認済みsource/test回帰では、ニュース200 item/5MiB上限、カテゴリ順、部分成功時の既存cache、HTTP/XML/JSON境界、Yahoo雨量、Open-Meteo温度、設定key/type互換、Widgetなし/queue/世代ガード、ニュース・天気・雨/launcherの既存操作を含む既存suiteを通過しています。R-005〜009や実機待ち項目を解決済みにまとめていません。

## 4. C〜E — build/依存・端末・将来設計

実行した検証:

```text
JAVA_HOME=/workspace/.ywidget-tools/jdk-17 \
GRADLE_USER_HOME=/workspace/.ywidget-tools/gradle-home \
ANDROID_JAR=/workspace/.ywidget-tools/android-sdk/platforms/android-35/android.jar \
tools/compile-batch04-android-sources.sh
```

最終結果: **11 core + 13 Android-dependent = 24製品Kotlin sourceをcompile、27 test class、JUnit 277件成功、0 failure**。baseline 266 testsから本Batchで11 testsを追加。既存テスト削除/skipなし。`git diff --check` は登録直前に実行予定。

Cloudでlocalhost socket bind probeを実行したところ `PermissionError: [Errno 1] Operation not permitted`。Gradle daemon socketの既知sandbox制限が継続しているため、Gradle `testDebugUnitTest`/`lintRelease`/`assembleRelease`/`signingReport`は再試行していません。APK、Lint、正式Gradle依存グラフ、署名fingerprint、Android provider、実画面、TalkBack、Doze、実API、電池/通信実測の結果はありません。

`tools/batch05-artifact-version-differences.txt` のキャッシュ差分も調べました。8件の要求版から利用cache版への差異を確認（collection-ktx 1.2.0→1.4.4、Compose foundation 1.7.0→1.7.5、lifecycle関連1.8.7等）。欠落32 coordinateのうち31はPOM/Gradle module metadataを持ち、そのうち30は`available-at` variantを記述する集約/プラットフォームmetadataで、直接のAndroid binaryがない表現でした。`androidx.datastore:datastore-core-jvm:1.1.1`はbinary/metadataが見当たりません。これはGradleによるvariant selection/resolution済みgraphの証明ではなく、cache manifest上の分類です。製品依存は変更していません。

実機/Gradle検証の具体的な再現手順・合格条件は[`BATCH-06-VALIDATION-PLAN.md`](BATCH-06-VALIDATION-PLAN.md)に記録しました。API26/35、widgetの標準/最小/resize/文字拡大、天気/雨各状態、WorkManager停止/restart、DataStore旧データ/世代、署名fingerprint安全照合を対象にしています。`WIDGET-INSTANCE-DESIGN.md`の将来の個別Widget設計は参照のみで、Batch07相当の新機能は実装していません。

## 5. F — セルフレビュー、登録

登録前の最終確認では、今回許可対象の5製品Kotlin source/4 testのみの既存差分、2件の新規文書、不要な生成物・秘密情報なし、変更対象外のWidget metadata/Manifest/Gradle/署名/既存報告の保持、空tree/途中状態でないことを確認します。登録後は`renewal/develop`の期待SHA付きnon-force更新、親・tree・ファイル・既存報告・workflow pathおよびActions履歴を再確認し、最終commit SHAをChatGPTへ報告します。

基準treeに`.github/workflows/` pathはありません。Actions workflowを手動起動していません。GitHub登録は完成差分を単一commitとして実施し、PR作成・merge・releaseは行いません。ChatGPTのレビュー判断まで新機能Batch07には着手しません。

モデル/利用情報: この実行面ではメインモデルID、推論強度、token/利用量telemetryを確認できず、ユーザー指定GPT-6 Lunaの実使用を断定できません。上位モデルを選んだ/呼び出した事実はありません。独立レビューの依頼先はGPT-6 Lunaに指定しましたが、レビュー実行runtimeのtelemetryも取得できません。トークン消費量は不明です。
