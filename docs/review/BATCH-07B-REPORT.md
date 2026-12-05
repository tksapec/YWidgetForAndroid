# Batch 07B report

## 基準と登録状態

作業基準 renewal/develop: adca5be5f8c3742e013c87e95f4b89428f528f0f。作業時に再取得した指示branch headは review/instructions 430bb858190da97088af3950a12332f9e7084d1a、BATCH-07B blobは ad0070872ade89a8d4149432c91cc93b76fab605。実装は既存dirty checkoutから分離した隔離worktree上で行った。

成果はCloud内のsource compileと独立レビュー修正を終えた。次に検証済み差分のみをrenewal/developへ期待SHA付きnon-force updateで登録し、remote tree/diff/Actionsを照合する。PR/Actionsは作成・起動しない。

## 実装した内容

- R-037〜R-042のニュース状態/カテゴリdue/cache bounds/legacy projection/個別scope修正を保持。
- 更新中markerに所有generationを記録し、generation置換時に旧カテゴリ・天気・雨markerをtransactionで掃除。旧Worker終端の世代guardが新Workerのmarkerを解除しない。
- 手動要求をbounded persistent queueとして保存。scope/incarnation/config revision/カテゴリ/天気/雨の要求を検査し、同一要求はcoalesce、別要求は保持。APPEND_OR_REPLACEによりREPLACEで要求を消さない。enqueue失敗時にqueueを消さず、periodic triggerが再投入する。雨要求を対象scopeのrain workへ引き渡した後にrain部分をackする。
- SharedWeatherCacheとWorker取得経路を追加。実座標+実provider条件で地域を共有し、同地点を一回fetch、個別bindingへproject。Current permission guard、fixed geocode、scope revision、retry/refresh状態、2h表示TTL、bounded cacheと1回16地域上限を実装。
- SharedRainCache、Rain acquisition coordinator、既存RainAlertWorkerとexpiry workerを地域別に接続。同地点の9 probe requestは共用し、別地域のalert/error/retry/期限を分離。1回8地域上限と最古取得優先、期限切れrecord個別消去、既存15分単一periodic workを維持。
- 新しいWidget個別設定recordはweather mode/query/rain opt-in/intervalを現在の共通値から初期snapshot。schema1由来の既存recordはnull overrideを共通継承として保持。設定UIにweather/rain/interval個別編集と項目別「共通へ戻す」を追加。保存時にincarnation/revisionを再照合し、古いscope callbackを拒否。
- profileごとの間隔10/15/30/60分を保存し、既存single refresh periodicを最短profile intervalで構成。WorkManagerの15分minimumと実行時刻非保証を維持。削除時にwidget固有cache binding/requestをpruneする。
- Widget寸法、基本レイアウト、既存設定と機能、権限、Manifest、依存、Gradle/version/署名は変更していない。

主な実装ファイルは `app/src/main/java/com/tksapec/ywidget/data/WidgetPreferences.kt`、`app/src/main/java/com/tksapec/ywidget/work/RefreshWorker.kt`、`app/src/main/java/com/tksapec/ywidget/work/RainAlertWorker.kt`、`app/src/main/java/com/tksapec/ywidget/MainActivity.kt`。新規cache/coordinator/queue sourceは同じdata packageにある。

## 検証とレビュー

- Cloud validation script: exit 0; 11 core + 20 Android-dependent product Kotlin sources compiled; 33 test classes / 309 tests passed.
- DataStore + production coordinator + fake fetchを直接組み合わせたunit-level fixtureで、manual queue claimから取得/保存/widget projection/再起動後のreclaim/ackまで検証。RefreshWorker/RainAlertWorker/WorkManager自体のinvocationではなく、この結合範囲は部分的。実Yahoo/Open-Meteo APIは呼び出していない。
- 独立レビューは、widget manual refreshが別scopeの雨を強制取得し同地点を重複fetchする点と、更新間隔menuが空の固定地域入力で無効化される点を指摘。両方修正後に再レビューし、残存P1/P2なしとの報告。
- diff whitespace checksはコード検証時点で成功。報告書だけの更新後、登録前に再実行する。
- BATCH-07Bが要求する独立レビューは実施したが、レビューagentからモデル名は確認できないとの報告。メイン実行環境もモデル/推論強度を確認できず、GPT-6 Luna使用を断定しない。

## 実測外・残存リスク

Gradle実task、Lint、APK/署名、実WorkManager、Glance実機描画、実Android端末/emulator、Geocoderの実挙動、Yahoo/Open-Meteo実通信とYahoo契約quotaは未検証。Yahooの契約上限は資料から確認できず、アプリ側で8地域/Worker runに制限した。10分設定は保存されるがWorkManager periodicは15分以上で非保証。Cloudのsource compilation/testはこれら実機/外部境界を代替しない。

GitHubへ登録後、remote HEAD/tree/親/diffを再読してこの節へcommit SHAと確認結果を追記する。Actions起動とPR作成は行わず、登録後はChatGPTレビュー待ちで停止する。
