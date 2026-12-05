# Batch 03 作業報告

作業基準 `renewal/develop`: `7bb594c257bb02df964d56a5e135babc0073d8b7`  
基準tree: `94a5c682f67e5c27a16f8bd5a63b50eaccde9385`  
製品原点 `main`: `7e6923a989c2543a4afdd0e93bdc6a60714e3b31`  
指示参照 `review/instructions`: commit `6b1583806ee3d1e0919f46cb8a6a249e3185b3fd`  
今回の指示 `BATCH-03.md`: blob `f1cbfa102f03ad559e9b1bcb1fe20b1825a8c26b`  
継承指示 blob: `BATCH-00.md` `2ab14826317991f8f878425625386459338b6142`、`BATCH-00A.md` `68683f15a0c19e4c25386ff662207e8c07f9c120`、`BATCH-01.md` `0744f51453e6125e2d878b5306dfcd31650fa34d`、`BATCH-02.md` `8b12014e41881d1a7f95254acdb0389242e5ed3c`

## 1. 実施範囲と環境

GitHub APIで基準commitの製品・テスト全72ファイルを取得し、元のGitHub tree SHAが基準treeと一致することを確認して、`/tmp`の隔離repoに再構成しました。Cloud checkoutの未コミット・未追跡ファイルには触れていません。登録直前の `renewal/develop` は基準SHAと同一であることをGitHub commit比較で確認しました。

優先R-012/R-013を含むA〜Fの確認済み項目を実装しました。Widget表示、寸法、タップ、既存設定キー、設定形式、更新間隔、署名、依存、Gradle設定、versionは変更していません。外部API通信・実機・エミュレータは実行していません。

要求されたGPT-6 Lunaの設定をこの実行環境から確認できないため、実モデルと思考設定は未確認です。上位モデルへの切替は指示していません。

今回の変更ファイル: `app/src/main/java/com/tksapec/ywidget/data/{Models.kt,RefreshPolicy.kt,WidgetPreferences.kt,PersistedSettingsSafety.kt}`、`app/src/main/java/com/tksapec/ywidget/network/{HttpTransport.kt,RssClient.kt,WeatherClient.kt,YahooRainClient.kt}`、`app/src/main/java/com/tksapec/ywidget/work/{RefreshWorker.kt,WidgetRefreshSetupWorker.kt,RainAlertWorker.kt,NewsFetchBatch.kt,InterruptibleNetworkCall.kt,RefreshEnqueueRecovery.kt}`、Widget receiver lifecycleの`app/src/main/java/com/tksapec/ywidget/widget/YWidget.kt`、対応する9 test source、検証用`tools/test-batch02-jvm.sh`と`tools/compile-batch03-android-sources.sh`、本報告書。既存report・設定・UI表示を変更していません。

## 2. 指摘対応

| ID | 調査・変更 | 検証・残る制約 |
|---|---|---|
| R-012 P1 | Android Expatが認識しないApache固有featureと`FEATURE_SECURE_PROCESSING`を必須設定から除去。外部general/parameter entityを無効化してread-back確認し、拒否EntityResolverとLexicalHandler `startDTD`拒否を必須化。既存のbyte、XML深さ、item数、field長上限を保持。DTD callbackがentity処理に入る前に来るAOSP native callbackを根拠に採用。 | ExpatReaderを模した未対応feature拒否readerで通常RSS、日本語、CDATA、文字参照、namespace、内部/外部DTD・parameter/general entityの拒否を検証。Android API35のAOSPソースも確認。実Android provider・API26実機は未実行。fakeは実機証明ではない。 |
| R-013 P2 | 本番fetchでURLごとに新しい`HttpURLConnection`を作るfactoryを使うよう修正。注入接続も同じ経路へ統一。 | RSS client実コードで同一hostのrelative/absolute 302/307複数hop、接続数・URL・本文、loop、上限、cross-host拒否、各hop disconnectを検証。 |
| R-014 P2 | RSS field captureをitemの直下かつ同一namespaceに限定し、開始/終了深さを照合。文字数をtrim前に厳密に拒否。Gzip読取に実体byte上限を適用し、Content-Length不足による切断をtransport、完了済みbodyの破損gzip・非対応encodingを非retry data errorに分類。Yahoo JSON型異常をparse errorにし、±180度の経度を同地点として照合。InterruptedIOExceptionは固定文言のIOExceptionに変換し、URL/queryを露出しない。キャンセルは再throw。 | nested/foreign title、空白で隠れる上限超過、invalid gzip、declared-length途中切断、Yahoo malformed field、dateline、private token漏えいをテスト。未知長の圧縮bodyがEOFで終わるケースは壊れたgzipとtransport切断を一般には完全識別できないため、read timeoutと固定byte上限に依存する残余制約あり。HTTP statusと雨の非retry HTTP時polling方針は維持。 |
| R-015 P2 | setup workerは古い`widgetsDisabled` payloadではなく実際の配置数を基準に判断。配置が残る場合は通常のrefresh/rain scheduleを設定し直す。配置ゼロならrefresh periodic/immediateとcleanupをcancelし、rain workをcancelしてrefresh世代を無効化。 | `shouldTearDownWidgetWork`を配置数ゼロ/1/複数で検証。実WorkManager統合・端末での削除/再配置broadcast順序は未実行。setupの一意work queueが再配置後のsetupを順に処理する構成。 |
| R-016 P2 | stale stateによるperiodic `REPLACE`予約が失敗した場合、予約した世代だけ`finishRefreshIfGeneration`で失敗へ戻す。KEEP経路ではqueued stateを変更しない。enqueue回復を純粋helperに分けた。 | replace失敗、KEEP失敗、後続generation維持、CancellationException再throwをfakeで検証。DataStore既存テストの古いworker世代guardも含め合格。実WorkManager故障注入は未実行。 |
| R-017 P2 | ニュースカテゴリごとの12秒timeoutと20秒全体timeoutを維持しつつ、全体timeout時にすでに完了したカテゴリ結果を残す。未完了requestだけをcancelしtimeout failureにする。rainのblocking HTTPも`runInterruptible`経由に揃えた。 | 完了済みカテゴリの保持、失敗カテゴリとの共存、cancelでblocking threadをinterruptする動作を検証。WorkManager実行時のOS制約やHttpURLConnection内部のinterrupt応答までは保証しない。 |

## 3. A〜Fの追加対応と監査結果

### A — RSS/通信

- `HttpTransport`はgzipのdecode前後とも単調時計budget、read timeout、decoded byte上限を適用。Content-Lengthより実byteを優先する。短いbody、上限超過、malformed gzip、非対応encodingのエラーはサービス別の固定文言へ分類する。
- `RssClient`のparser security setupは未対応featureを黙認せずfail closed。AOSP ExpatReaderが認識する外部entity featureとLexicalHandlerを使用する。日本語/CDATA/XML文字参照・通常feedとの互換テストを追加。
- `YahooRainClient`の雨量、type/date、座標の既存範囲・有限性guardを確認。日付の厳密parseと観測/地点チェックは維持。±180°差分だけを短い経度差へ正規化し、時刻丸め・タイムゾーン・雨閾値は変更していない。
- `WeatherClient`のOpen-Meteo観測有効時刻受入窓と取得時刻の区別を維持。気温の新しい物理範囲制限は設けていない。

### B — WorkManager/ライフサイクル

| 経路 | 確認した状態・所有権 |
|---|---|
| refresh setup | APPWIDGET/boot/package/time broadcastはunique setup workで直列化。配置があればperiodic workを登録し、明示的な初回更新またはdue refreshを登録。配置ゼロは両refresh work・cleanup・rain workを停止し、refresh generationを無効化。 |
| RefreshWorker | queued→running→finishはDataStore generation guard付き。stale cleanupはgeneration付き。キャンセルはfinallyでgenerationを確認して終了処理。手動更新はREPLACE、due更新はstale stateでREPLACE、それ以外はKEEP。 |
| RainAlertWorker | rain execution mutex、schedule coordinator、rain generation・location guardで古い結果を拒否。rain alertは設定opt-inと有効location modeを確認し、15分周期を維持。expiryは更新時刻一致とfreshnessを再確認してからclear。 |
| 削除・再配置 | 無効イベントの投入後に再配置されても現在の配置数が優先されscheduleを復旧。配置ゼロではrefresh generationの更新で古いWorkerの保存を拒否。実OS broadcast競合は統合試験未実施。 |

`RainAlertWorker`のfetchは従来`withContext(IO)`でしたが、`runInterruptible(IO)`に変更しました。中断時にスレッドinterruptを送る動作は純粋JVMテストで確認。blocking HTTP実装がinterruptをどの時点で反映するかは機器/OS上で未確認です。

### C — DataStore/キャッシュ

- `settingsFlow`のread境界で、JSONが5 MiBを超える場合やdecode不能の場合は既存の空cache fallbackを使う。成功済みnews timestamp、weather code、rain updated timestampなど独立した診断・取得情報は保持する。
- 読取時にニュースのHTTPS URL/title/URL長/item数、fixed/current location座標ペアの有限性・緯度経度範囲、temperatureの有限性、rainfallの有限・非負を検証し、invalid fieldだけを表示・利用対象から外す。保存ファイル全消去・migration・schema/key変更は行わない。
- DataStore実装を通す回帰テストで不正URL、NaN/Infinity、範囲外座標、異常雨量を保存し、妥当データと取得時刻が維持されることを確認。
- timestampの保存値は改変しない。既存due/freshness判定がfuture/missing/old timestampを処理する。DataStore本体ファイルの物理破損復旧は今回の範囲で実証せず、未対応。

### D — 通信量/電池

- periodic due workerには`refresh_due_only`を付け、worker開始時に最新settingsからnews/weatherを個別計画。片方だけdueならそのserviceだけをfetchし、手動更新は引き続き利用者の意図通り両方をfetchする。weather無効時はweather requestを作らない。
- 実際のHTTP回数や消費電力の計測値はない。`RefreshRequestPlan`でdue-only news-only/weather-only/manualのservice呼出対象を検証。周期・雨15分・既存retry上限は変更していない。
- no-widget時は不要なperiodic/immediate workをcancelする。外部APIは実呼出なし。

### E — 検証基盤

- `tools/compile-batch03-android-sources.sh`は既存cacheのKotlin 2.0.21、serialization 1.7.3、coroutines 1.9.0、JUnit 4.13.2、Android API 35 `android.jar`およびcache済み依存AAR/JARを利用し、全23 main Kotlin sourceを2段階compileする（serialization/Compose compiler pluginを別工程で適用）。Android依存AARを解凍してclasspath化する。
- `BuildConfig`はcompile用の空Client IDで生成し、GradleのBuildConfig値を複製・表示せずに全ソースをコンパイル。これは設定値や実行時統合の検証ではない。
- BATCH-03指示記載の既存73 testsを含め、同スクリプトはrepository内全26 test source/classを実際の製品sourceに対してcompile/run。最新結果: **26 test classes / 227 tests / 0 failures / 0 errors / 0 skipped**。指示記載の73件の基準単独runは今回再実施していない。コマンド終了コード0。
- 実行コマンド:

```bash
GRADLE_USER_HOME=/workspace/.ywidget-tools/gradle-home \
JAVA_HOME=/workspace/.ywidget-tools/jdk-17 \
ANDROID_JAR=/workspace/.ywidget-tools/android-sdk/platforms/android-35/android.jar \
tools/compile-batch03-android-sources.sh
```

### F — 完了/互換性

- `git diff --check`成功。変更は許可されたdata/network/work、対応テスト、検証tools、新規報告書内に限定。widget表示コード、MainActivity、Widget metadata、Manifest、build/依存/version/署名、既存報告、main、指示ブランチは変更なし。
- 基準treeに`.github/workflows`ファイルはなく、今回もworkflowを追加していない。Actionsは起動していない。PR #4は操作なし、新規PRなし。
- 登録後はGitHub remote head、親commit、変更path、報告書、既存報告保持、Actions実行履歴を再照合する。

## 4. Android RSS根拠

- Android ExpatReaderは外部general/parameter entity featureを無効設定・read-backでき、未知featureは`SAXNotRecognizedException`になる。Apache固有DOCTYPE機能および`FEATURE_SECURE_PROCESSING`を利用可能と仮定できないため、これらを必須設定しない。
- ExpatReaderはLexicalHandler propertyをサポートし、ExpatParserの`startDtd()`はnative ExpatのDOCTYPE開始callbackから呼び出される。callbackで例外を投げるとparseを中断する。実機を使わないfake providerはこのAOSP根拠を補助するだけである。
- 参照: [AOSP ExpatReader](https://android.googlesource.com/platform/libcore/+/master/luni/src/main/java/org/apache/harmony/xml/ExpatReader.java)、[AOSP ExpatParser](https://android.googlesource.com/platform/libcore/+/master/luni/src/main/java/org/apache/harmony/xml/ExpatParser.java)、[Android 35 ExpatReader source](https://android.googlesource.com/platform/prebuilts/fullsdk/sources/+/refs/heads/androidx-constraintlayout-release/android-35/org/apache/harmony/xml/ExpatReader.java)、[AOSP native Expat callback](https://android.googlesource.com/platform/libcore/+/f602b9dfc17462939b26fe995c355e844e765589/luni/src/main/native/org_apache_harmony_xml_ExpatParser.cpp)、[Android SAXParserFactory](https://android.googlesource.com/platform/libcore/+/abf945fb9ce99d8c2769ac5b2691b2732fa59887/luni/src/main/java/javax/xml/parsers/SAXParserFactory.java)。

## 5. 検証前後・未実施

- R-014 nested/foreign title testとtrim後にのみ上限を守る長title testを実装前に実行し、両方が既存parserで失敗することを確認。修正後は成功。
- AOSP-like XMLReaderを通す安全fixtureは内部/外部DTDおよびentity展開を拒否し、外部resolver呼出しが0回。fixtureはfile/networkを開かない。
- JDK17での全テストとAPI35 Android stub/cached dependenciesでの全製品Kotlin source compilationは合格。
- Gradleの`testDebugUnitTest`、`lintRelease`、`assembleRelease`、`signingReport`は未実行。既知のsandbox localhost socket制限が変化した根拠がないため再試行せず、ネットワーク/権限回避も行っていない。APK、Lint、署名、実機更新互換性の結果はなし。
- Android実provider/API26または35端末・emulator、WorkManager統合、外部API、位置許可取消、実ランチャー/複数Widget、Doze、実測電池/通信量は未確認。Android SDK stub compilationとfake readerを実端末検証として扱わない。

## 6. セルフレビュー・残件

- 既存category順、ニュース部分成功・全失敗時cache保持、雨予報HTTP status/retry/polling、Open-Meteo観測時刻方針、Widget既定動作を変更していないことをsource diffと既存全テストで再確認。
- HTTPの宣言長不足はtransportへ分けるが、Content-Lengthなしの途中EOFと圧縮stream破損を完全に区別できないケースは残る。read timeoutが上限を与えるが、実装固有の切断挙動は統合確認が必要。
- stale disabled event後の実際のWorkManager再登録順序、enqueue failureのWorkManager例外種別、runInterruptibleによるURLConnection停止時間は端末統合試験が必要。
- モデル設定未確認、Gradle/lint/APK/署名/実機/provider/外部API/性能測定未確認を維持する。リリース判定は不可。
- GitHub review待ち。次のBatchへは着手しない。
