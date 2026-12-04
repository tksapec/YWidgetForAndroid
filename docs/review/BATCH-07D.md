# Batch 07D — 実効地域の関連付け・更新要求の残存回帰を解消する
作成日: 2026-12-04
作業基準 renewal/develop: 49c237ed687a0f1c3cbbcb9922e1bd7ca7f8f290
前回指示 BATCH-07C.md: commit 07c89238efa30f07fd4ec9a30c1faccb19ed0a43 / blob 7bf82fb6803829052dc33c3a55e9ed7e9388111b
参照: BATCH-07C-REPORT.md / VALIDATION-PLAN.md、BATCH-07Bの設計・検証記録。
BATCH-00〜07Cの共通方針を継承。本書を今回の優先順位・完了条件に適用。07Cは条件付き受理。31製品ソース/33クラス/322 testsはCodex報告。実Android/WorkManager/Glance/Gradle/APK/署名/実API未確認。

## 1. 方針
- 今回は既存の個別化基盤を完成させる集中修正。R-049〜054と関連回帰をまとめて実装・検証・独立レビュー・指摘修正。個別段階で承認待ちにしない。実コードの再現→修正を優先し、同じ処理を別のhelperに複製しない。
- GPT-6 Luna・軽を原則、不可欠な局所のみ上位モデル、6.1 Terra上限（ユーザー別指定を除く）。実モデル確認不能は記録する。指定基準treeを隔離作業場所で照合し既存dirty checkout保護。
- 現行4x2/min250x110dp/縦横resize/SizeMode.Exact/基本階層・ニュース領域/3〜8件/既存タップ・配置・設定/applicationId/署名を維持。製品Kotlin、関連テスト、検証tools、新規報告文書のみ変更可。Manifest/provider metadata/権限/Gradle依存/version/署名変更、新機能追加、main/指示branch/既存報告/PR変更禁止。Actions起動、PR作成、merge、release、実端末操作、外部API実通信禁止。
- Batch08にはまだ着手しない。前回の本番雨実行関数とDataStore-backed fixtureを活かし、天気も同じ範囲の本番実行経路を検証できるようにする。

## 2. 優先指摘と再現条件
### R-049 P1: 個別地点のfingerprint生成が保存側とWorker側で異なる
- WidgetPreferences.kt:38〜55、:130〜185、:264〜296、:344〜376。settings版fingerprintはsettings.fixedLatitude/Longitudeを使用するがcommon+config版は個別の地域override有無にかかわらずcommon.fixedLatitude/Longitudeを含める。settingsFlowForWidgetは個別mode/query overrideがあると共通座標をnullにする。共通固定地域の座標が解決済みで別の個別固定地域を設定すると、Workerが生成したfingerprintを保存側がcurrentBindingで拒否する。resultだけ保存、binding拒否でもsaved=trueとなり、個別Widgetは正常fetch結果を表示できない。雨も同じfingerprint関数を使用。これはR-044修正の新たな不整合。
- 共通固定地点Aの座標保存済み→個別固定地点Bの設定→実効設定取得→位置解決→本番Workerと同じbinding生成→save→個別Widget projection、を実DataStoreで通す。基準コードで再現してから修正。保存テストでfingerprintを手で作って期待値を合わせない。全生成元が単一のeffective request descriptor/owner resolverを使用し、settingsの実効座標と設定fingerprintの責務を分離する。共通座標を別地点のidentityへ混入させない。共通固定queryの初回Geocoder解決でsaveFixedLocationが共通座標を更新すると、解決前fingerprintが古くなる経路（RefreshWorker.resolveFixedLocation :768付近の現行位置を確認）も再現。設定変更を検出するrevisionは維持しつつ、同じ設定の正当な解決結果保存で自分自身のbindingを拒否しない。天気・雨・Current/Fixed/Disabled、継承とoverride混在、A→B→A、変更中の旧応答を網羅。
### R-050 P1/P2: 保存・取得・表示のowner判定が統一されていない
- WidgetPreferences.settingsFlowForWidget:164〜185はoverrideの有無で共通ownerを判定、RefreshWorker:510〜529はpersonalizationEnabledだけで個別ownerとし、RainAlertWorker:70〜77,210〜233は実効値一致を共通ownerとする。天気を共通継承する個別Widgetに共通ownerしか投影されないのにWorkerが個別bindingを作る場合、共通側のデータが未取得/古いまま。雨は明示overrideの値が共通値と一致する場合に逆方向の不整合が起こり得る。独立した同地点要求は物理取得keyで共有し、設定ownerの違いを混同しない。
- 共通だけ/全個別/共通+個別/個別ニュースのみで天気共通継承/明示的に同じ地域を選択/別地点/雨だけoverride/設定切替について、単一のowner resolverから取得・binding/保存・projection・手動/定期・pruneを派生させる。コード上の実呼出元を確認。owner tokenとrequest identityを統一。weather fingerprintに雨enableを含める必要性も検証（関係ない設定変更でweather cacheが失効しない設計）。表示専用設定変更で有効な気象bindingが消えない。旧schemaを読み、同一性を確認できない旧bindingは表示せず安全に再取得し、他ownerの有効resultを保持する。
### R-051 P2: 共通Widgetの手動天気要求の完了token不一致
- RefreshWorker.manualRequestOwnerToken:1262〜1264はappWidgetId!=nullならwidget:ID:incarnation:revision。refreshWeatherForLiveWidgets:510〜529は共通Widgetをcommon tokenとする。enqueueImmediateForWidgetは共通modeでもIDを渡す。完了ownerと要求tokenが一致せず、成功してもweather intentが残り得る。R-050の統一resolverで修正。共通Widgetタップ、共通画面タップ、個別継承・独立、共通復帰、削除/再配置、scope変更中の要求、成功時のackと失敗のみretry、次回periodicでの不要forceなしを実DataStore＋本番処理で検証。
### R-052 P2: 共通legacy fallbackでTTLを無効化し、エラー/値が異なる結果から合成される
- WidgetPreferences.settingsFlowForWidget:199〜230はscopedWeather?.weatherCode ?: common.weatherCode等を使用。projectSharedWeatherの2h TTLでnull/0になっても共通legacy値/取得時刻を復活させる。雨もbindingが存在して未取得/期限切れ/エラーの場合にnull/0を旧値で埋める。旧結果と新結果の混合、正常な「エラーなし」のnullを古いエラーで補う経路も調査。
- 有効な共有bindingあり/なし、旧形式migration、期限切れ、異なる設定、未解決、成功/失敗の状態を明示し、field単位のElvisによるfallbackをやめる。共有取得の有効な結果は同一snapshotから投影。旧cache fallbackは共有形式移行前で同一設定と確認できる場合に限定。R-044の地域変更/TTL/表示値/失敗表示を実DataStore+固定時計で確認。時刻境界2h前後、未来時刻、失敗後旧正常値の保持条件も明確化。
### R-053 P2: 最大再試行到達時のmanual news要求残留
- RefreshWorker:260〜279のterminalCategories=requestPlan.newsCategories - retryNewsCategoriesは、最大attempt到達時でもtransient分類されたカテゴリを除外する。保存するretryPendingはshouldRetryTransientFailureでfalseになるが、manual intentは残る。periodicで再予約され最大3attemptの意味を失う可能性。実際に一時失敗3回→終端→次回periodicを再現。成功/恒久失敗/上限到達/真の未実行/取消を区別して完了処理を一元化し、上限到達時は手動要求を終端させる（次の通常定期更新は従来どおり）。weather/rainも同条件を確認。永続queue、同一key coalescing、16/8地域上限での繰越、保存失敗/ack失敗、旧世代を保護し、無限即時再予約を防止。単なるhelperのterminal setテストで済ませずfetch回数と保存状態を検証。
### R-054 P2要調査: 雨の取消・権限失効・binding prune
- executeRainRefresh:100〜172のCancellationException時clearSharedRainRefreshingはcancelled contextでDataStore editするため失敗する可能性。適切な短いNonCancellable cleanupと所有権guardを検討。RainAlertWorker:267〜302のcurrentRequestedKeysだけのpermission guardは同keyにFixed ownerがいる場合も取得を拒否する。Current ownerだけ除外し、独立した正当なFixed要求を維持、送信直前と結果反映時に対象設定/権限を再確認。R-048の残件として再現。current permissionの再許可時に旧地点を新地点扱いしない。
- WidgetPreferences.saveSharedWeatherCache/saveSharedRainCacheがcurrentBindingで拒否した要求を成功として返す点、fingerprintが一致する旧revision bindingの重複蓄積、pruneの共通owner/継承owner/表示専用設定変更による消失、雨Worker最後のretainedBindings保存が削除済みbindingを除去できるかを検証。最新ownerと実要求を条件に原子的commit。保存結果を単なるBooleanではなく必要に応じて受理/拒否したowner/keyを区別し、成功扱いとackが実保存に一致するようにする。

## 3. 実装と結合検証の必須条件
- 既存雨executeRainRefreshを活かし、天気Workerも実製品のowner/位置解決（境界fake可）/binding生成/取得/保存/表示/進捗/終了を通す関数を抽出してテスト可能にする。Worker内で別の条件を作る二重実装は禁止。テストで任意の一致fingerprintを手作業で設定して本番の不整合を隠さない。実DataStore-backed fixtureに本番のowner resolverと設定値を入力し、各境界の実値、fetch回数、binding受理、Widget projection、queue ackをassertする。
- 最低限の組合せ行列: (1) 共通Fixed座標解決済み/未解決、個別別地点/同地点/継承 (2) 共通Current・個別Fixedおよび逆 (3) 個別雨のみoverride・全Widget個別化・共通値同一/異なる (4) 共通/個別の手動更新成功→ACK、部分失敗→失敗keyだけretry、最大3attempt、16/8上限繰越 (5) 途中設定変更・削除・取消・再起動・権限取消 (6) 旧schema/有効cache/TTL/失敗・空・legacy fallback。各テストで実際の本番呼出経路に接続されていることを示す。R-043〜048、R-033〜042以前の回帰も維持。
- 基準31 source/33 classes/322 testsを既存tools/compile-batch04-android-sources.shで再検証、変更後は全source/testを実行。既存テスト削除/skip/弱体化禁止。実SDK35 stub/キャッシュ済み依存/コンパイラpluginsの制約を明示。環境に正規の実Android/WorkManager試験手段が利用可能なら実行可、既知socket制限に変化なければGradle再試行不要。依存追加・制約回避・外部API実通信禁止。実Worker起動/Glance実表示/Gradle task/Lint/APK/署名/実端末は未実施なら明記。
- 独立レビューの担当には今回の6指摘だけでなく、特に「Workerが実効設定から作るbindingをDataStoreが受理しWidgetが参照できるか」「実際の要求終端でqueueが消えるか」を実呼出元から追跡するよう指示。P1/P2なしという報告だけで合格とせず、対応する再現テスト・期待値・実値を確認し、指摘修正後に全回帰を実行。

## 4. 登録と完了
- BATCH-07D-REPORT.mdおよび検証記録を新規作成。基準/指示commit/blob、R-049〜054の各修正前の再現・原因・修正・本番呼出元・テスト、組合せ行列と実値、全compile/JUnit件数/コマンド/exit code、独立レビュー・残存リスク・モデル/制約を記載。仮説は再現結果で判定。R-049/050を最優先。未解決のP1/P2は明示し、無理な未検証機能公開をしない。次のBatch08の開始はChatGPTレビュー後とする。
- 基準tree/元blob/最新remote HEAD/全差分/workflow有無を確認し、検証済み整合差分と完成報告を単一commitとして期待SHA付きnon-force登録。既存報告/metadata/署名/設定保持。空ファイル/途中状態/force禁止。登録後HEAD/親/tree/差分/Actions履歴を再照合して40桁SHA報告。中断時成果物を保持。ChatGPTレビュー待ちで停止。
