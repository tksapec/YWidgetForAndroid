# Batch 07A validation plan

基準: `renewal/develop` `054dbd66313bed8e707945b449b7170450b16340`。

## 必須確認

1. キャッシュ済み依存を使う `tools/compile-batch04-android-sources.sh` で全Kotlin sourceをAndroid API 35に対してコンパイルし、全unit test classを実行する。scriptのAndroid依存ソースcompileにはComposeとserialization compiler pluginの両方を適用する。
2. DataStoreを使い、共通設定snapshot、Widget IDごとのcategory/count/style/launcher保存、共通値の不変、カテゴリ別cache共有projection、カテゴリ不明legacy記事の分離、未知・破損recordのnon-destructive fallbackを確認する。
3. Plannerで2つのWidgetが重複カテゴリを要求したとき、unionに各カテゴリが一度だけ含まれること、retry時はfailed categoryだけ含まれること、freshness期限に沿って期限切れだけを選ぶことを確認する。
4. `git diff --check` と変更pathを確認し、寸法/基本layout、Manifest/provider metadata、権限、Gradle/dependency/version、旧reportsへ差分がないことを確認する。
5. 独立レビューの全指摘を判定し、妥当な指摘は修正後に全検証を再実行する。

## 実環境制約

Gradle/端末実機/AppWidgetManager lifecycle/Glance render/WorkManager execution/外部RSS通信/APK/AAB/署名はこのCloudの検証対象外。GitHub Actionsも起動しない。unit testとKotlin compilerが通ってもAndroid実機動作を検証済みとは扱わない。
