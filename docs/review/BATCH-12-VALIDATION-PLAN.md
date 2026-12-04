# Batch 12 検証計画・結果

## 変更前に固定した確認点

- 基準: remote `renewal/develop` HEAD `c5382c24cfce9e44bfa339b14a7568a8b4c3aad4`、tree `285053e91bb4b767c31c7cea50e7cbfd7eccd5b6`
- 指示: `review/instructions` HEAD `4dbc134d932f6febbaf25b0425d730dbe71b4183`、BATCH-12 blob `a61b8909738f64c13c2559ab531984e6e1137081`、BATCH-00 blob `2ab14826317991f8f878425625386459338b6142`
- 共有 `/workspace/YWidgetForAndroid` は別HEADかつ未コミット差分あり。読み書きせず、c538のtree SHAと一致する `/tmp/YWidgetForAndroid-batch12` のみを変更した。
- 基準の35テストclass/363 testsから、追加実装を検証するテストを追加。既存テストの削除/skip/期待値弱体化なし。

## 実行コマンドと結果

環境: Cloud Linux、OpenJDK 17 (`/workspace/.ywidget-tools/jdk-17`)、Android SDK API 35 android.jar stub、既存Gradle dependency cacheを利用するrepository script。環境が既存実行scriptをexecutableとしていないため `bash` で起動。

```bash
JAVA_HOME=/workspace/.ywidget-tools/jdk-17 \
GRADLE_USER_HOME=/workspace/.ywidget-tools/gradle-home \
bash tools/compile-batch04-android-sources.sh
```

- 最終結果: exit 0。13 core + 25 Android-dependent product Kotlin sources compiled; 38 test classes / 376 JUnit tests passed.
- 1回目は既知型不一致1件、次は履歴時刻/部分再試行の新規回帰4件が検出された。原因修正後、追加の全suiteで376件成功。
- `git diff --check`: final review stageで実行予定。
- 独立review: 別agentによるread-only確認で、(1)共通opt-in ownerのlive-ID gating漏れ、(2)Fixed mode + 空region queryのbackup拒否漏れを指摘。共通のみ配置のhistory ingestionをlive Widget ID付き本番DataStore経路でテストし、Fixed region queryのtrim後空値をcommon/personal両方で拒否。限定再レビューで両方解消、新規指摘なし。レビューagentは指示branchのファイルを直接参照できず、こちらが取得した最新BATCH-12全文と要求を伝達して確認。review model/推論強度は取得できず。

## Aの具体的な再現・確認

- R-061: 300記事fixtureで20件ごとの15ページ目、保存済み/unread filterと検索を確認するunit test。Compose一覧は同じhelperを使う。Intent起動/既読保存/Widget再描画順序はfake callbackで成功・失敗を検査。
- R-062: 更新開始時revisionを持った本番DataStore更新、Widget ID再利用/古いrevision拒否の既存scope tests、UI mutex/callback scope確認。関連既存回帰を全suiteで実行。
- R-063: `NewsArticleOpenTest` で無効URLは起動しない、起動失敗時は既読保存しない、既読保存失敗でも起動済み状態を戻さない、成功後のみredraw callbackを呼ぶことを確認。
- R-064: 20件/21件、NFKC同一語、改行、512文字上限、保存値の共通validatorをunit testsで確認。
- R-065: `WidgetPreferencesTest.manualForecastRetryDoesNotFetchAlreadySuccessfulCurrentWeatherAgain` は `executeWeatherRefresh` 本番関数/DataStoreを実行。forecast初回失敗・再試行成功でcurrent fetch 1回、forecast fetch 2回、終端retryなし、保存forecastありを確認。Weather due/coalescing/permission/owner testsも実行。
- R-066: live IDが空/古い個別recordだけでは履歴を増やさず、個別recordのない通常Widgetで共通opt-inなら履歴を取り込むintegration test。壁時計逆行後のlastSeen単調性・TTL保持・JSON再decodeを確認。

## C/D統合テスト

- backup codec: schema v1 roundtrip、未知schema/key、過大byte、不正表示数/keyword、Fixed modeの空query（common/profile両方）を拒否。
- Preferences/DataStore integration: 座標/ID/incarnationがfileに含まれない、個別profileを異なるlive Widget IDに対応、内部incarnation維持/内部revision increment、希望更新間隔・節約設定・固定地域文字列を復元。scope revision conflictで共通設定も未変更。
- Android SAF chooser/DocumentProvider実機操作・取消/部分I/O故障は未実施。UI contractは実コードに接続し、fixtureのJSON parse/transactionを検証。
- Economy: 希望15/30/60分から実効30/60/120分、fake clock due境界、手動refresh plan維持をテスト。WorkManager実時刻・端末電池は測定していない。

## 未実施と理由

- `./gradlew testDebugUnitTest`, `lintRelease`, `assembleRelease`, `signingReport`: Gradle daemon/socket制約が残るCloud runtimeで、Batch12指示が指定するキャッシュscriptを使った。正式AGP/Glance/WorkManager compileとの差は未確認。
- 実機/Emulator、SAF provider、実Widget/Launcher、実WorkManager、外部ニュース/天気/雨API、気象庁XML、Release APK/署名/更新互換性は実施していない。外部API通信、APK生成/配布、追加権限は本Batchで禁止。
- 気象庁警報自動取得は未実装。公式XMLの配信/利用資料は確認したが、地域コード対応表と全訂正・取消・遅延状態を検証するproduction fixtureがなく誤表示リスクを閉じられないため公式リンクだけとした。
- Windowsローカル環境におけるGradle/署名/APK/実機検証項目はhandoff prepに記載。今回、ローカルCodex移行やdevice operationは実行していない。
