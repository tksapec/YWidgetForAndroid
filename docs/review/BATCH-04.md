# Batch 04 — 更新状態の整合性・設定管理・内部構造・保守性の総合改善
作成日: 2026-12-04
作業基準 renewal/develop: e1beb3504ebca732282bf5da6f62b669d9d76237
製品原点 main: 7e6923a989c2543a4afdd0e93bdc6a60714e3b31
前回報告: docs/review/BATCH-03-REPORT.md
共通方針: BATCH-00.md、BATCH-01.md第1A節、BATCH-02/03.mdの開始・検証・登録方針を継承。本書を今回の範囲と条件に優先適用。Batch03条件付き受理。全ソースcompile/227 testsはCodex報告。実Android SAX provider、Gradle一式、実機、外部APIは未確認。

## 1. 共通制約・作業方式
- 大きめのBatchとしてA〜Fを調査・設計・実装・検証・セルフレビュー・指摘修正まで一括実施。軽微な指摘は自律修正、独立項目は一部ブロックでも継続。GPT-6 Lunaを原則使用、軽を優先、不可欠な場合のみ上位モデル。6.1 Terra上限維持。実設定確認不能のみでは停止しない。
- 現行4x2、minWidth250dp/minHeight110dp、縦横resize、基本レイアウト・ニュース領域・タップ・既存設定/配置・applicationId/署名を維持。新機能、権限追加、version・依存・Gradle設定変更、公開/配布は禁止。main、指示branch、既存報告、PR #4を変更せず、Actions起動、PR作成、merge、release禁止。
- Batch03で成功した隔離repo再構成手順を利用。旧checkoutとの差分を漏れなく取得し、指定SHAのtreeと一致する基準を構成。既存未コミット/未追跡を保護。remote HEADと作業基準の同一性を分けて扱い、ローカル作業を無用に中断しない。
- 変更範囲: data/、work/、network/の必要な整理、MainActivity.kt・widget/YWidget.ktの状態管理/依存連携部分、必要な新規Kotlinソース、関連テスト、検証tools、新規docs/review/BATCH-04-REPORT.mdおよび必要な設計文書。UIの見た目変更はBatch05、機能拡張は後続。既存動作を保つ最小限の変更とし、検証できない大規模な書き換えは禁止。

## 2. A — 独立レビュー指摘の優先対応
### R-018 P2: 部分成功後のretryが省略され、更新完了と誤判定され得る
- RefreshWorker.kt:101-150、195-209 と Models.kt:142-185、WidgetPreferences.kt:195-211。periodic due-onlyで一部カテゴリ取得成功時、saveNewsがnewsUpdatedAtMillisを現在時刻へ更新、retryNeeded=trueでResult.retry()。再試行時には時刻だけでnewsがdueでないと判定され、失敗カテゴリを再取得せず、両サービスskipなら初期値Success/更新完了を保存する可能性。実コードを用い、部分成功→retry→復旧/再失敗/上限到達を再現。
- 明確なservice別の更新対象、retry対象、成功・部分成功・失敗・対象なしの結果を区別する。成功した他サービスを不要再取得せず、失敗した対象を既存最大3 attempt/10分backoffの範囲で再試行できること。選択カテゴリ別に再試行する設計が安全に実現できなければニュース全カテゴリの再試行で可（既存仕様との整合を説明）。永続的な非retryエラーで無限再試行を発生させない。WorkManager再起動時・既存inputData（due_onlyなし）・旧generationの互換を確認。実際に何も取得しない場合を新規取得成功と扱わず、直近の成功/失敗情報を破壊しない。
- markRefreshRunningが常にnewsRefreshing=trueにする点も調査。weather-only/対象なし/再試行のUI状態と完了時刻/診断を正しく扱う。generation ownershipとcleanupの競合を維持・改善。計画時刻と実行時刻のズレ、部分成功・全失敗・取消、retry中の設定変更をテスト。
### R-019 P2: キャッシュ読み取り制限と書き込み制限の不整合
- PersistedSettingsSafety.kt:3-29、WidgetPreferences.kt:34-40,195-211。各RSSは最大200 item/2 MiBだが、複数カテゴリ結合結果には書込上限なし。read側のみ200件/5Mi文字制限。正当な複数カテゴリ取得で読取側の切捨てまたは空一覧fallbackが起き得る。JSONが壊れた/全件無効で空になってもfresh timestampが残るため、due-onlyで復旧取得が省略され得る。temperatureも無効でnullになってもweather timestampがfreshなら同様。雨警報の数値だけnullにしてlevelがactiveのままの整合性も検討。
- 取得・結合・キャッシュ保存・読み出し・表示で一貫した容量/件数方針を定義。JSONエスケープ後の実サイズも考慮。保存前に安全な上限と記事の妥当性を検証し、正常キャッシュを過大/全無効データで上書きしない。適切な上限で正常記事を保持する必要があれば、既存順序・カテゴリ選択・表示件数に影響しないことをテスト。安全な制限を取り払わない。既存有効な保存値を勝手に削除せず、無効値は実効キャッシュの利用可否に反映し、due/診断を整合させる。raw取得時刻とキャッシュ有効性を分離。設定/位置/ニュースの移行・全消去はしない。
- 既存legacy JSON、未知enum、欠損、不正値、異常に大きいnews/launcher JSON、最大7カテゴリ、上限前後、正常キャッシュ＋失敗、空キャッシュ＋新しい時刻、気温無効＋fresh timestamp、雨警報の一貫性を実DataStore/実製品モデルで確認。異常入力を無制限にparseしない。DataStore本体破損時に無断で全設定初期化する方針は禁止。
### R-020 P2仮説: stale disabled eventでreceiverが直接cancel
- YWidget.kt:638付近ではonDisabledが無条件にRefreshWorker.cancelAllした後にsetupをenqueueする。setupは配置数確認に改善されたが、再配置後の旧イベントが先に現行workをcancelする経路は残る。setupの取消非同期処理と再登録も調査。実際の配置数を基準に単一の直列化されたteardown/reconcile経路へ集約し、キャンセル完了/新しい配置との競合を扱う。no-widgetで通信停止、再配置で即時/定期workを復旧、古いgenerationが新結果を消さないこと。OS broadcast統合未実施は明記。
### R-021 追加調査: queued状態の回復
- Models.kt:196-216はqueuedを時刻非依存でactiveとし、stale判定はrunning flagのみ、scheduledTickはqueuedで早期return。enqueue成功/失敗/プロセス停止・WorkManager永続queue復元の境界で永久queuedにならないか調査。正常なオフライン待機を短時間で強制取消しない。WorkManager実状態との整合性を根拠に修正。旧世代/新世代・再起動・ネットワーク復旧・失敗・時刻変更のテスト。

## 3. B — 内部モデル・責務分離
- WidgetSettingsの現在の44キー等（実数を再確認）とユーザー設定、取得結果、状態機械、診断、表示モデルを整理。巨大な単一モデルやMainActivity/RefreshWorker/YWidget/WidgetPreferencesの責務・依存方向・テスト可能性をレビュー。
- R-018〜021の修正と共に、設定/キャッシュ/refresh状態の純粋な判断ロジックを適切なファイル/型に分離。既存WidgetSettingsの互換ファサードや読み取りprojectionを必要に応じ維持し、機械的な全面書換え・不要な抽象化を避ける。実際の本番呼出し元が新ロジックを利用すること、旧実装と二重化しないこと。
- networkの共通transport、エラー型、isTransientFailure、isTransientRainFailure、記事URL検証の重複を見直す。必要な範囲で一元化し、HTTP 408/429/5xxのretryと雨の非retry HTTPでpolling停止の契約を維持。例外message文字列解析は型付き例外が利用できる場合に置換、旧互換経路は回帰検証。RSS provider修正、安全制限、データ鮮度、世代guardを保持。
- Clock、fetch、保存、WorkManager enqueue/cancel、再描画などをテスト可能な境界に整理（依存注入は既存ライブラリのみ、追加DI frameworkなし）。Android依存処理に純粋JVMテストを通しただけで統合動作を証明したとしない。

## 4. C — 設定管理・互換性の確立
- 現行DataStore key名・型・デフォルト・読み書き元・legacy fallback・変更時の副作用を一覧化。ユーザー選択、更新間隔、天気位置モード、雨opt-in、launcher slotsなど全設定の契約を実装と照合。新しいkeyが必要な場合は今回の確認済み不具合解消に必要な最小限の内部状態のみ、既存keyを改名/削除/型変更せず、旧保存・旧Worker入力の互換を実DataStoreテストで証明。ユーザー設定migrationは別指示。
- 設定値変更による不要なinvalidate/キャッシュclear/restartを調査、同一値更新のidempotenceと複数keyの原子性を改善。設定の値域は現行UIと一致し、異常値に安全なfallback。固定地域選択・権限取消・雨disableで旧結果の反映/不要通信を防止。利用者の意図しない設定変更禁止。
- 既存インストールの更新、アプリ再起動、旧設定からの読取り、設定初期値、複数Widgetが現行共通設定を使用することをテスト。旧設定ファイルの保持と既存Widget配置/サイズ契約を確認。物理破損の復旧方針は設計案のみ（無断全消去なし）。
- 将来の個別Widget設定と共通取得データを分ける設計を docs/review/WIDGET-INSTANCE-DESIGN.md に整理することは可。設定スコープとWidget ID、既存defaultからの安全な初期化、取得条件key、共通キャッシュ/通信/WorkManager dedup、削除時孤立設定、旧バージョン互換、migration/rollback、個人情報・電池、テスト計画を示す。今回は個別設定や新機能を実装しない。

## 5. D — 保守性・性能・診断
- 実際に問題のある重複ロジック、長い関数、矛盾した状態管理を優先整理。関連のないrename、format全体変更、挙動変更を避ける。適切なKDoc/コメントは契約・理由・単位・境界条件に限定。
- 読み取りのたびに全JSON再decode/sanitizeするDataStore Flow、同一設定による再描画、ログ量を調査。不要計算/更新を削減する場合は同時更新・キャッシュ無効化・最新値の反映を損なわないことを検証。実測なしに性能改善率を断定しない。
- RainAlertWorkerの例外message保存、RefreshWorker/YWidget/Geocoderのログの生文字列/causeを確認し、URL、座標、Client ID、外部本文の露出を防ぐ固定分類へ必要範囲を改善。秘密値を取得・表示・報告しない。正常時のログを過剰に増やさない。
- R-005 backup規則、R-006〜009 Lint/リソースは現行方針の設計・課題整理まで。見た目やManifest/リソース変更を今回登録しない。

## 6. E — 検証環境・回帰テスト
- tools/compile-batch03-android-sources.shの実API35 SDK stub＋実依存AAR/JAR＋Kotlin2.0.21/serialization/Compose plugin経路を利用。全製品ソースと全既存227テスト、新規回帰を実行。新しいsource/testが漏れないこと、クラス名検出・JUnit実行件数/exit codeを確認。既存テスト削除・弱体化・skip禁止。再現前後を示し、基準の再実行可能なら実行する。
- 現行scriptはGradle cacheの全jar/aarを無差別にclasspathへ追加し、複数versionやテスト/ビルド用ライブラリが混在し得る。実Gradle定義、キャッシュ済みの解決情報、依存バージョンを照合して可能な範囲で決定的なclasspath選択・重複検出・不足時診断へ改善。BuildConfig空値はコンパイル用と明記し、実値/設定/署名を検証したと主張しない。Gradle resolved graphを完全再現できない場合は限界を明示。ネットワーク/権限制約回避なし。
- 環境が変わった根拠があれば通常Gradle全タスクを実施。変わらなければ既知socket制限を再試行しない。Android provider実機、WorkManager実OS統合、Lint、APK、signing、外部API、性能実測は未実施なら明記。API26互換を静的確認。ユーザー端末での署名一致は未確認として維持。
- 実ソース全compileと対象回帰合格を登録条件とする。変更不能な項目は案と理由を報告し、未検証変更・その依存を登録しない。実機でしか確認できない事項は統合検証計画に残す。

## 7. F — セルフレビュー・登録・報告
- R-018〜021の再現/対策/残余リスク、A〜Fの対応表、変更範囲と設計根拠、互換性契約、全テスト結果、前後比較、性能評価、モデル/思考設定/制約、基準/指示commit/blob、実行コマンドを新規BATCH-04-REPORT.mdに記載。
- 既存報告書は保持。GitHub基準treeと元blob・最新HEAD・workflowの有無を確認し、通常gitまたは正規コネクタで検証済み変更と完成報告を単一整合commitとして登録。期待SHA付き非force ref更新、空ファイル仮登録/途中状態/force禁止。remote HEAD・親・全差分・報告書保持・Actions履歴を照合。登録不能ならローカル差分と検証結果を提出。
- 次のBatchはUI/UXの総合改善を予定するが自動着手せず、ChatGPTレビュー待ちで停止。ユーザーによる操作回数を減らすため、細かな小区分ごとの報告待ちは行わない。
