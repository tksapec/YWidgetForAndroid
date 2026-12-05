# Batch 07 report — safe common-mode baseline

作成日: 2026-12-04
対象基準: `renewal/develop` `cbb64f9c9f59e5534ec7c47ba03eb7fc3349b45a` / tree `03c33020a0409ea04fa19323a336935406bacc31`
指示書: `review/instructions` `844442fee64c24b75be91636da2411b5d860c6cc`; Batch07 blob `5ab8ec5479f45074002a6c6caf9611bbea6e1e8e`

## 結果

Batch07の個別ウィジェット設定、共有キャッシュ、複数地域対応は未実装・未公開である。調査の結果、現行の `WidgetSettings` / `WidgetPreferences` が設定と取得状態を共有し、各workerが一つのニュース・天気・雨予報状態へ保存しているため、設定UIだけ追加すると地域をまたいだ誤表示や世代/再試行の汚染が起き得ると判断した。Batch07 §7は整合しない部分実装を登録しない選択を認めているため、検証できた共通モード回帰修正のみを提出候補とした。

現行の4x2、250x110dp最小寸法、両方向resize、Exact、基本レイアウト、ニュース領域と既存設定UI/キー、applicationId、署名、権限、Gradle/依存関係/versionを変更していない。個別UI、個別設定record、request-key cache、複数地域Coordinator、追加通信/Workは実装していない。

## A — 回帰修正

- **R-033:** 固定地域保存callbackは型付き `FixedLocationSaveResult(saved, scheduled, rendered, message)` を返す。文言prefixによる成否判定を削除。最新operation IDと要求queryが現在入力に一致し、かつ `saved=true` のときだけ編集状態を解除する。保存後の予約/配置数確認の例外は保存失敗にしない。
- **R-034:** CategorySelectorにoperation ID、直近保存値、pending操作数を追加し、古い失敗callbackによる新しい選択のrollbackを防ぐ。保存は既存Mutexで直列化し、Activityのoperation messageも最新IDだけ更新する。個別Widget scope切替は未実装のため対象外。
- **R-035:** `onDeleted`から配置変更reconcileを予約する。最終配置削除後のWorkManager cancelをawaitした後、現在のAppWidget IDを再取得し、再配置済みならstate cleanupせずscheduleと表示を復旧する。最新IDが0の場合のみ共通refresh stateをclearする。
- R-028〜032の既存retry/世代処理は変更していない。R-005〜009等は今回の対応完了と扱わない。

## B〜E — 個別設定・cache・Worker・UI

未実装。Glance 1.1.1 AARの公開APIを確認し、`GlanceAppWidgetManager.getAppWidgetId(GlanceId)` が利用可能なことを確認したが、このbaselineではID単位の保存やWidget表示は追加していない。設計案、共通cacheを流用したと誤認させない境界、今後必要な統合試験は `BATCH-07-DESIGN.md` に記録した。

要求同一/別地域の取得回数比較は実装されていないため測定なし。API/実端末通信を行っていない。負荷削減率や複数地域のquota利用量は主張しない。

## F — 検証

最終コード変更後にCloud上で実行:

```text
GRADLE_USER_HOME=/workspace/.ywidget-tools/gradle-home JAVA_HOME=/workspace/.ywidget-tools/jdk-17 ANDROID_JAR=/workspace/.ywidget-tools/android-sdk/platforms/android-35/android.jar tools/compile-batch04-android-sources.sh
```

- 終了コード: `0`
- 製品Kotlin: core 11 source + Android依存13 sourceをキャッシュ済み実依存でコンパイル。
- テスト: 28 test classes、280 tests、`OK (280 tests)`。
- 新規テスト: 固定地域の失敗文言/古い結果/入力変更、古いカテゴリ失敗、cancel後の最新配置数判定。
- このscriptはGradle taskではない。Gradle test/lint/build/APK/署名は未実施。前回Cloudで確認したGradle socket bind制約に変化がないため再試行しなかった。端末上のAppWidget lifecycle、Glance render、WorkManager実機、アクセシビリティ/文字倍率、外部API/実ネットワーク、署名/AAB/APKは未確認。
- サイズ・基本レイアウト・manifest/metadata/permissions/dependency/versionのdiffがないことを確認する。

## 独立レビューと修正

既存のBatch06レビューagentに、今回の差分を対象に独立レビューを依頼。R-034/R-035にブロッカーなし。R-033について「設定保存後、配置数照会の例外で外側のcatchへ抜けると保存済みなのにsaved=falseになる」という指摘を受け、照会を予約helperの失敗境界内へ移動して修正した。修正後に全280テストを再実行し成功。

モデルの実使用名・推論強度と利用量は、この実行環境の表示から確認できないため記録できない。独立レビューagentのモデルも取得できず、GPT-6 Lunaの使用実績とは断定しない。サブエージェントは本turnで新規spawnしていない。

## G — 登録状態

作業対象は `/tmp` の隔離worktree。ユーザーの `/workspace/YWidgetForAndroid` dirty checkoutは変更していない。今回の対象変更はR-033〜035の共通モード修正、関連テスト、新規設計・検証・報告文書だけ。Actions、PR、merge、releaseは実施していない。登録前に `renewal/develop` HEAD、tree、workflow有無を再照合し、期待SHA付きnon-force更新を使用する。

登録後はSHA、親commit、tree、変更パス、Actions runを確認する。ChatGPTレビュー待ちで停止する。
