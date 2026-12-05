# Batch 07 validation plan

対象基準: `renewal/develop` commit `cbb64f9c9f59e5534ec7c47ba03eb7fc3349b45a`、tree `03c33020a0409ea04fa19323a336935406bacc31`。

この計画は実装前の基準SHAを記録する。提出候補の検証結果は `BATCH-07-REPORT.md` に記録する。

## 今回の登録候補: 共通モード回帰修正

必須検証:

1. `GRADLE_USER_HOME=/workspace/.ywidget-tools/gradle-home JAVA_HOME=/workspace/.ywidget-tools/jdk-17 ANDROID_JAR=/workspace/.ywidget-tools/android-sdk/platforms/android-35/android.jar tools/compile-batch04-android-sources.sh`
2. R-033失敗文言が未保存入力を消さないこと、成功/古いoperation/変更済み入力を区別する製品helper test。
3. R-034古いカテゴリ失敗が新しい操作をrollbackしないことを製品helper testで確認。
4. R-035 cancel後に実配置数0ならstate cleanup、1以上ならcleanup回避する条件を製品policy testで確認。
5. 最終差分と変更ファイルを確認し、Widget dimensions/layout、Manifest/metadata、Gradle、dependencies、version、signing、既存reportsが変わっていないことを確認。

成功条件: 変更された全Kotlin sourceが実依存でコンパイルされ、全製品unit testsがpass。独立レビューでブロッカーなし。Gradle実task、APK、署名、Glance provider実機、AppWidgetManagerイベント、WorkManager実実行、実APIはこのCloud環境で代替できないため未確認として残す。

## 個別設定・共有取得・複数地域

これらは整合する製品実装を今回登録候補に含めない。将来実装時の必須検証はBatch07.md §7を参照し、少なくともDataStore旧値保持、個別化/復帰、ID復元/再利用、request-key cache分離、同一要求dedupe/別地域分離、部分失敗、権限取消、雨opt-in、削除と再配置、retry/世代、設定画面scope変更の全ケースを実DataStore/本番helperで行う。実証できるまで個別UIを有効化しない。
