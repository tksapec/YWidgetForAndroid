# Batch 07A report — per-widget news settings and shared category cache

作成日: 2026-12-04
対象基準: `renewal/develop` `054dbd66313bed8e707945b449b7170450b16340` / tree `1d28fce8057b51226683ee1b19a2648affc9d825`
指示書: `review/instructions` `14b564cb393546c0fe1d4a1e42f11d329a2f00fe`; Batch07A blob `f59aa3670cab92231f17feca179355de66795ccf`

## 実施内容

Batch07Aの個別設定・カテゴリ共有ニュースcache・個別Widget表示を製品コードへ実装した。追加した設定recordは既存 `widget_settings` Preferences DataStore内のschema付きenvelopeに保存し、最大64 record/128 KiB、ID・incarnation・revisionによる比較更新を行う。初回opt-inで共通設定を一度snapshotし、opt-out後も個別値を保持する。未知schema/破損データは読み取りfallbackに留める。

カテゴリ別ニュースcacheはカテゴリ単位の成功時刻・エラー・retry状態を保持し、200記事/5 MiB上限の範囲内で公平に記事を保持する。旧共通ニュースcacheのキーと共通表示を維持し、記事カテゴリの不明な旧データは共通表示だけに残す。Workerは配置済みIDのカテゴリをunionして同一カテゴリを一度だけ取得し、個別Widgetは自身のカテゴリcache投影だけを表示する。カテゴリ別cacheが有効なときは、他カテゴリの記事・更新時刻・失敗状態が共通/個別Widget間へ漏れない。

設定UIに共通/配置済みWidget IDの対象選択、個別化toggle、off時の操作案内を追加した。カテゴリ・件数・表示style・launcher shortcutsが個別設定可能。天気・雨予報・更新間隔は共通のままであると表示する。個別手動更新は対象Widget IDをWorkerへ渡す。現在の `YWidgetContent` とGlance ID取得APIを利用し、widget metadataや寸法は変えていない。

併せて、更新予約と雨予報予約の成否を分け、個別保存後の予約失敗が保存失敗扱いにならないよう修正した。Widget ID一覧はActivity復帰時に再取得し、配置なし時のrecord pruneも追加した。Android依存ソース向け検証scriptにserialization compiler pluginが適用されていなかったため、Compose pluginと併せて適用するよう修正した。

## 変更ファイル

- `app/src/main/java/com/tksapec/ywidget/data/WidgetInstanceConfig.kt`
- `app/src/main/java/com/tksapec/ywidget/data/NewsCategoryCache.kt`
- `app/src/main/java/com/tksapec/ywidget/data/WidgetPreferences.kt`
- `app/src/main/java/com/tksapec/ywidget/data/Models.kt`
- `app/src/main/java/com/tksapec/ywidget/widget/YWidget.kt`
- `app/src/main/java/com/tksapec/ywidget/work/RefreshWorker.kt`
- `app/src/main/java/com/tksapec/ywidget/work/WidgetRefreshSetupWorker.kt`
- `app/src/main/java/com/tksapec/ywidget/MainActivity.kt`
- `app/src/test/java/com/tksapec/ywidget/data/WidgetPreferencesTest.kt`
- `app/src/test/java/com/tksapec/ywidget/data/NewsCategoryCacheTest.kt`
- `tools/compile-batch04-android-sources.sh`
- `docs/review/BATCH-07A-DESIGN.md`, `docs/review/BATCH-07A-VALIDATION-PLAN.md`, this report

既存の4x2 size、250x110 dp最小寸法、Exact mode、resize、基本レイアウト、Manifest/provider metadata、permissions、Gradle/dependency/version/signing、旧reportsに差分はない。

## 検証

Cloudで次を実行し、exit code 0を確認した。

```text
JAVA_HOME=/workspace/.ywidget-tools/jdk-17 GRADLE_USER_HOME=/workspace/.ywidget-tools/gradle-home tools/compile-batch04-android-sources.sh
git diff --check
```

結果: core 11 sourceとAndroid依存15 product sourceをAndroid API 35/キャッシュ済み依存でコンパイル。29 test classes、285 testsが `OK (285 tests)`。DataStore統合テストは個別化snapshot、設定分離、カテゴリcache共有、個別/共通カテゴリ漏れ防止を確認。Cache planner testは重複カテゴリを除いたunion、失敗カテゴリだけのretry、旧記事のカテゴリ付き移行と個別projectionを確認した。

Gradle test/lint/full build/APK、Android launcher実機、Glance描画、Widget IDの削除/再利用イベント順、WorkManager実行、実ネットワーク/RSS API、署名/AABは未実施。Cloudの既存Gradle socket制限があるためGradle taskを再試行せず、キャッシュ済み依存を使うcompile/test scriptで検証した。fetch回数はWorkerの単一カテゴリ集合生成とplannerのunique unionをテストしたが、実RSS呼出回数や通信量の計測値は主張しない。

## 独立レビュー

独立レビューで、(1)個別Widgetへの他カテゴリtimestamp/error漏れ、(2)最後のWidget削除時の個別record prune漏れ、(3)保存後予約失敗の二重失敗通知とWidget ID切替、(4)個別設定同時変更のrevision競合、(5)復帰時のWidget ID一覧未更新、(6)手動更新時のcancel握りつぶし、(7)共通Widgetへの個別カテゴリ記事漏れ、(8)共通Widgetにおける他カテゴリ状態混入、(9)個別化off時に編集操作が可能、を指摘された。全て修正し、DataStoreカテゴリ分離の回帰テストを追加した。最終再レビューで全指摘の解消を確認し、レビュー範囲に新たなブロッカーなし。レビュー担当の実モデルは取得できない。

## 登録と停止状態

登録先は `renewal/develop` のみ。基準HEADが上記SHAと一致する場合に限り、期待SHA付きnon-force更新を行う。`review/instructions` は指示書取得専用の参照で変更しない。PRは作成しない。`.github` workflowsはリポジトリtreeに存在しないことを確認し、Actionsを起動しない。登録後はremote HEAD/tree/diffとActions実行有無を再確認し、ChatGPTレビュー待ちで停止する。

実行環境のモデル選択・実使用名・推論強度は確認不能。ユーザー希望のGPT-6 Lunaを実使用したとは断定しない。Independent reviewは既存review agentに限定して依頼し、別の新規agentは起動していない。利用量も取得不能。
