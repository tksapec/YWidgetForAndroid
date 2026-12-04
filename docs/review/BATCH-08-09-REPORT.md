# Batch 07D残件・08・09 実装報告

## 基準・範囲

- 基準: `renewal/develop` 713a4a60512c495d6a072eecb8ff47532df249b8、tree `822607ae3426b28bd57e080256304088176a6c64`。作業開始時GitHub branch HEADおよび隔離worktree HEAD/treeと一致を確認。指示書branchは参照のみ。
- 指示: 作業中にGitHubから取得した`review/instructions`の最新`docs/review/BATCH-08-09.md` blob `056adbd62fcd5b10f2c52c8f0c8eadb548af05b1`。指示branch HEADは開始時6388844eb1dd32cf76d128abc43b5532a462d27f。必須BATCH-07D参照 commit `4212201251b8ef3e256cab3757d34e50e958e5fa` / blob `0d9f604d970f965d9e451e13d56c41ad32e10663`。BATCH-00共通方針も確認した。
- 対象: R-049〜054の再確認・修正、opt-in時間別/週間予報、中心地点雨開始/終了推定とグラフ、設定UI、DataStore/Worker結合試験、独立レビュー修正。本報告書と設計/検証計画は新規作成し、過去報告書は変更していない。

## 実装

- `WidgetSettingsIdentity.kt`で実効天気/雨設定fingerprintと共通owner判定を統一。Widget投影、取得要求owner、手動更新ownerの不一致を解消し、resolved coordinatesの物理request keyとは分離。保存時の古いbinding拒否を成功/ACK扱いしない。
- 最大retry後の手動ニュースカテゴリ要求を終端処理。手動queueを実Workerのfetch batching/cache保存/progress APIと結合してattempt 0/1/2を実行し、3回目に成功/恒久失敗カテゴリを完了させ、要求の再claimがないことを確認。取消cleanupはNonCancellableの短い範囲でowner世代guardを使う。既存rain manual intentの永続scheduled/recovery/duplicate-safe testsを維持。
- `WeatherForecastClient`とbounded serializable snapshotを追加。時間別24件と7日分、気温℃・weather code・降水確率%、地域timezoneを取得するHTTP要求組立/fixture解析を実装。Widget forecast opt-in初期OFF、個別override、既存周期Worker内の共有cache、失敗時の現在天気保持、詳細画面を追加。ON共有ownerは一つでもopt-in consumerがいれば取得、OFFは予報通信なし。最大16 forecast地域制限を超えた要求はterminal ACKから除外。
- RainAlertの既存Yahoo時系列を共有recordに保存し、中心地点のみ0.5 mm/h閾値・最大60分から開始/終了を表示。周辺地点値は中心雨量へ混ぜない。グラフに観測/予測ラベルとmm/h、stale/unknownを表示。雨timelineは各地域32点、rain envelope 128KiB、forecast/current weather envelope 512KiB上限に収める。期限切れは関連予測時刻・timelineも無効化。
- 設定画面へ個別更新間隔、予報opt-in、地域詳細、雨の開始/終了・雨量グラフを追加。既存Widget内では天気表示を詳細画面へのタップ導線として使い、新規常時表示は増やさない。現行4x2 / min250x110dp / resize / `SizeMode.Exact` / 基本階層・ニュース領域を維持。
- 通知機能は未実装。現在Manifestに`POST_NOTIFICATIONS`がなく、Batch指示でpermission/Manifest変更は別途許可なしに禁止されている。権限を要求するON設定や実装不能な通知UIを作らなかった。

## 変更ファイル

製品: `MainActivity.kt`, `Models.kt`, `RainAlert.kt`, `SharedRainCache.kt`, `SharedWeatherCache.kt`, `WidgetInstanceConfig.kt`, `WidgetPreferences.kt`, `WidgetSettingsIdentity.kt`（新規）, `WeatherForecast.kt`（新規）, `WeatherForecastClient.kt`（新規）, `YWidget.kt`, `RainAlertWorker.kt`, `RefreshWorker.kt`。

テスト/ツール: `RainAlertTest.kt`, `SharedRainCacheTest.kt`, `WidgetPreferencesTest.kt`, `WeatherForecastClientTest.kt`（新規）, `tools/compile-batch04-android-sources.sh`。

文書: `BATCH-08-09-DESIGN.md`, `BATCH-08-09-VALIDATION-PLAN.md`, `BATCH-08-09-REPORT.md`（すべて新規）。Manifest/XML/Gradle依存・version・署名設定に差分なし。

## 独立レビュー

実装担当と異なる既存レビュー担当にread-onlyレビューを依頼。指摘: (1)共通ownerが同じ地域を使う複数Widgetで先頭Widgetのforecast OFFが別WidgetのON需要を隠す、(2)forecast 16地域capで延期した地域をmanual要求完了扱いにする、(3)最大rain cache envelopeが128KiBを越え全件保存拒否され得る、(4)雨alert期限切れ後も開始/終了推定と時系列が残る、(5)周辺観測を予報と誤表示する。修正は需要集約、deferred tokenのACK除外、保存byte-aware trimmingと最大容量fixture、expiry cleanup、表示filter。修正後、同じ全テストsuiteが成功。レビュー担当のモデル名は確認不能。

## 検証・未解決範囲

最終検証は [BATCH-08-09-VALIDATION-PLAN.md](BATCH-08-09-VALIDATION-PLAN.md) に記載。JVM回帰347 tests/34 classes成功、12 core+22 Android依存製品source compile、`git diff --check`成功。実端末、実Worker scheduler、外部API、本番quota、Gradle全task/Lint/APK/署名は未確認。Open-Meteo Free利用条件は非商用限定で、アプリが条件に合うか確認できていない。GitHub Actionsは起動しない。

## 登録・モデル

作業開始時のGitHub `renewal/develop` HEADは作業基準と一致（compare結果 identical / ahead 0）。検証済み21ファイルをcommit `a6b161f55dec8e0cc08983255e258123c4b83ca0`（parent `713a4a60512c495d6a072eecb8ff47532df249b8`）として作成し、expected SHA付き・force=falseで更新した。直後のremote HEADは同commit、compareはahead 1/behind 0、差分一覧は21対象ファイル。push/workflow_dispatch run履歴は空。`.github/workflows`は基準treeに存在せず、今回も追加していない。PRは作成していない。ChatGPTレビュー待ち。

実行環境からメインモデル名・推論強度・token消費は取得できず、GPT-6 Lunaの実使用を断定できない。上限超過モデル呼出しは行っていない。サブエージェントを新規生成せず、既存レビュー担当を独立レビューに再利用したが、そのモデル名・推論強度は確認できない。
