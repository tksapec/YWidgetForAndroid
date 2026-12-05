# Batch 07D残件・08・09 検証計画と結果

## 実行コマンドと結果

```sh
JAVA_HOME=/workspace/.ywidget-tools/jdk-17 \
GRADLE_USER_HOME=/workspace/.ywidget-tools/gradle-home \
./tools/compile-batch04-android-sources.sh
```

最終実行は終了コード0。12 core Kotlinソース、22 Android依存製品Kotlinソースをコンパイルし、34 test classes / 347 testsが成功した。キャッシュ済みAndroid API 35依存とコンパイラpluginによるJVMソース検証で、Gradle task/APK作成ではない。

|領域|検証|
|---|---|
|R-049〜054|common fixed Aに対する個別fixed Bの指紋分離、個別継承共通owner、手動weather要求ACK、既存legacy projection/fallback、maximum retry news queue終端、rain cancellationの所有世代cleanup、古いowner保存拒否を既存・追加DataStoreテストで確認。|
|時間別/週間予報|HTTP clientのfixture parse、欠落・異常・範囲・配列・timezone検証。Workerと同じ`executeWeatherRefresh`でOFF時0回追加fetch、ON時地域共有cache/Widget projection、transient失敗後のretry/queue ACKを検証。16地域上限の遅延処理を含め継続要求を保持。|
|雨時系列|Workerと同じ`executeRainRefresh`でDataStore保存・表示projection・開始/終了推定、現在降雨中の終了予測、unknown、時系列上限、期限切れ時刻破棄を検証。9 probe外部clientはfixtureを渡し、HTTPは実行しない。|
|共有cache上限|雨cache 128KiB・32timeline点/record、予報cache 512KiB・最大record制約を保持。最大雨cachefixtureのencode上限を回帰。旧serializable fieldのdefault/null compatibilityを全suiteで確認。|
|外形|`git diff --check`を実行。Widget provider XML、Manifest、Gradle dependency/version/signing、layout寸法は差分なし。Actionsは起動していない。|

## 未実施

実端末/Emulator/Glance UI、実WorkManager scheduler、Android権限prompt、Android通知、本番Open-Meteo/Yahoo通信、quota・ライセンス条件の法務判定、Gradle full task/Lint/APK/署名検証は行っていない。Open-Meteo無料枠の非商用要件にアプリが該当するか確認できていない。UIとOSスケジューラ、実HTTP応答、電池/通信消費をこの検証から保証しない。GitHub Actionsは起動せず、PRも作成しない。
