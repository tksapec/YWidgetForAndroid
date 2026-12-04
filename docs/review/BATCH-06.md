# Batch 06 — 既存機能の総合回帰・残件修正・ビルド/実機検証準備
作成日: 2026-12-04
作業基準 renewal/develop: 76bcc21c0d99809a95d98beb2a5259c6835ece72
実装commit: 648590bdaedb45f89bc2dbd4fc8d87f23dac4001（後続は報告書のみ更新）
製品原点 main: 7e6923a989c2543a4afdd0e93bdc6a60714e3b31
前回報告: docs/review/BATCH-05-REPORT.md / BATCH-05-UI-DESIGN.md
共通方針: BATCH-00.md、BATCH-01.md第1A節、BATCH-02〜05.mdを継承。本書が今回の範囲と合格条件を定める。Batch05は条件付き受理。全24製品Kotlinソース・27テストクラス266件合格はCodex報告。Gradle全体、Lint、APK、署名、実Android provider/実機、外部API、実画面は未確認。今回の実装基準は正しい40桁HEADを使用する（前回チャット末尾のSHA誤記を使わない）。

## 1. 作業方式と制約
- 大きめのBatchとしてA〜Fをまとめて調査、設計、実装、検証、セルフレビュー、指摘修正。独立項目は一部がブロックされても継続。軽微な問題で途中停止しない。GPT-6 Luna、通常は軽を優先、不可欠な範囲のみ上位モデル可、6.1 Terra上限維持。実際のモデル/推論強度が確認不能なら明記し、それだけで停止しない。
- 現行4x2、minWidth250dp/minHeight110dp、両方向resize、既存配置/基本レイアウト/ニュース領域/3〜8件設定/タップ/ユーザー設定・データ/applicationId/署名を維持。個別Widget設定、時間別/週間天気、降雨通知、既読等の新機能は未許可。
- 既存の問題の修正・総合検証に必要なproduct Kotlin、関連test、必要なresource、検証tools、新規設計/検証/手順書およびBATCH-06-REPORT.mdのみ変更可。Manifest/Widget provider metadata、依存/version/Gradle構成/署名の変更は原則禁止。必要性が判明したら根拠と変更案を報告して別承認。main、指示branch、既存報告、PR #4を変更しない。GitHub Actions、PR作成、merge、release、公開/配布は禁止。
- 既存dirty checkoutを保護し、Batch03以降と同じ正規手段で基準tree一致の隔離作業場所を構成。旧SHAとの差分を網羅して一致確認。ローカル作業とremote登録条件は分離。秘密値や署名鍵を取り出す/転送/出力しない。外部API実通信・利用者の実機操作は明示許可がない限り行わない。実機に既存アプリがある場合はアンインストール・データ消去・署名変更をしない。

## 2. A — Batch05独立レビューの残件と修正
### R-028 P2仮説: 更新開始の途中失敗でrunning状態の所有権を失う
- RefreshWorker.kt:115-131,325以降、prepareRefreshWork(:716付近)でmarkRefreshRunning成功の後にenqueueCleanup/初回redrawが失敗・取消すると、prepareRefreshWorkがreturnする前に例外が出てownsRefreshState=falseのままfinallyを通過する可能性。実製品helperとDataStoreを用いて再現。runningを書いた時点で所有権を確定し、cleanup予約失敗・初回redraw失敗・cancelを含め自身の世代だけ確実に終端/復旧させる。後続世代を消さない。UI描画失敗とデータ取得失敗の区別を維持。例外隠蔽・NonCancellableの不必要な長時間処理は禁止。
### R-029 P2仮説: 中断・プロセス再起動後にretry対象がなく更新が省略される
- RefreshWorker.kt:83-94,280-287,catch/finally、Models.kt:planRefreshRequests、WidgetPreferences.kt:saveRefreshRetryTargets/updateRefreshQueued/finishRefreshの境界を追跡。runAttemptCount>0だけでretryAttemptとしpending対象のみを使用するため、初回が失敗対象の保存前にOS停止/プロセス終了した場合・旧inputDataの再実行・retry情報の消失時に何も取得せずsuccessになる可能性。runAttemptCountのWorkManager 2.10.0における実契約を一次資料/実依存で確認。既存最大3attempt/backoffを守りつつ「明示的に完了した取得」「未完了/中断した取得」「再試行対象がない」を区別し、再実行時に必要サービスを復旧する。retry targetsの保存と世代/完了状態の原子性も確認。新しいユーザー要求に前世代のretryを引き継がない。検証済み成功データを不要再取得しない。旧v1/v2保存と旧worker入力の互換を維持。
### R-030 P2仮説: 設定保存と予約結果の不整合、起動時例外
- MainActivity.kt:84-89の初期schedule、:111-167のカテゴリ/表示/天気/雨設定callback、固定地域queryとmodeの2回のDataStore edit、:278-280/:452付近で保存前にedited flagをfalseにする経路を確認。設定ロード失敗時に起動時の別coroutineの未捕捉例外が発生しないか、保存失敗・enqueue失敗・連続操作で最新選択や未保存入力を失わないか再現。必要に応じ純粋operation helper、同一transactionの設定更新、世代/操作tokenで最新操作を保護。保存結果と予約・描画結果を分離し、失敗時に成功を表示しない。取消を握り潰さない。設定を強制初期化しない。
### R-031 要実機確認: 最小110dpでのニュース領域不足
- YWidget.kt:158-210の外周縦padding（8+style padding）×2、32dp header、divider、rain bar（12sp+8dp）、間隔、footer、news weighted LazyColumnの高さを静的算定する。雨あり/3 launcher/長文/文字拡大/Large styleで、110dpにおけるニュース1行の表示すら困難な可能性。実描画結果とは区別。既存32dp refreshの増加分も比較（旧28dp）。現行サイズ・基本配置・既存操作・ニュース表示領域を守り、必要なら余白や行の配置・短い文言など非破壊的なサイズ適応で改善する。固定寸法の増加、文字の過度な縮小、既存機能を消すことは禁止。実機未確認なら残存リスクとして明記する。
### R-032 追加調査: retry終了時の状態確認と旧エラー
- Models.kt:needsRefreshStateCleanupAfterFinishがrefreshQueued=trueを異常と扱う一方、finishRefreshIfGeneration(queuedForRetry=true)は正常にqueuedを設定する。finishRefreshAndRedrawの再clear/完了時刻再書込/診断を調査し、意図した再試行待ちを異常扱いしない。R-024の残件として扱う。statusTextのStale判定が新規queued/runningより先に評価される場合、古い状態が新しい更新を覆わないか検証。正常なoffline/backoff待機、no-op、generation変更を保護。
- R-022〜027およびR-012〜021の既存回帰を再確認し、新たな修正によって旧不具合を再発させない。特に全カテゴリ成功時の置換、部分成功/失敗カテゴリのキャッシュ保持、200件/5MiB、旧sourceなし、カテゴリ順、手動/定期retry、両サービス結果の文言、位置権限・操作結果を横断。確認済み不具合のみ修正し、仮説は再現結果と区別。必要性のない全面リファクタは行わない。

## 3. B — 総合回帰・監査
- main→指定基準→今回の変更を全追跡ソース・テスト・resource・Manifest・Gradle・設定仕様・文書で差分監査し、R-001以降の全指摘について対応済み/部分対応/未対応/実機待ち/再現なしの一覧と根拠を作成する。元監査のIDを保持し新規IDはR-033以降。全件を無根拠に解決済みとしない。
- RSS XML安全性/Android Expat互換、gzip/size/redirect/timeout/JSON、記事URL、Open-Meteo時刻/座標、Yahoo雨の9地点・時刻・有効期限、通信失敗/部分成功/全失敗/再試行、DataStore旧データ/上限/世代、手動・定期更新、Widgetなし/追加/削除/再配置、起動/時刻変更/権限取消、launcher/外部URL、設定読み出し/連続操作・失敗を横断する。UI表示・アクセシビリティは実環境で可能な範囲と静的評価を区別。
- 既存R-005〜009（backup規則、Lint/resource等）は元BATCH-00/00A報告の実内容を照合して対応判定。機能互換性を損なう変更は別承認。Android minSDK26/target35の公開API利用、permission/privacy/backup、ログ、build/config、依存ライセンスを確認する。外部サービス利用規約の変更・有料利用・秘密情報の扱いを無断で決めない。最新情報を確認できない場合は資料確認未達とする。

## 4. C — 再現可能なビルド・依存関係・自動検証
- まず既存tools/compile-batch04-android-sources.shで基準全24ソース/27クラス/266件を再検証。全変更後も全製品source・全テスト＋新規回帰を実行。基準と修正後の件数・実行コマンド・exit code・依存/SDK・失敗/skipを記録。実際の製品コードで失敗再現→修正→合格を優先。既存testを削除/弱体化/skipしない。新規source/testの検出漏れを防ぐ。
- tools/batch05-artifact-version-differences.txtの8件の要求版差異・32 missing binary coordinatesを、Gradle metadataのvariant/available-at/platform artifact/依存解決規則/キャッシュと照合。単なる集約moduleと真の不足artifactを区別、実際に使用したjar/aarの座標・版・hash、要求版との違いを明確化。無断で製品依存を変えない。cacheだけで厳密なGradle resolved graphを再現できない場合はその限界を明記。BuildConfig placeholderは実設定/署名/パッケージ検証とは異なる。
- Cloudに正規のGradle実行可能環境が新たに利用可能になった証拠がある場合のみ、JDK17/SDK35/Wrapper/必要キャッシュを確認して testDebugUnitTest lintRelease assembleRelease signingReport を実施。既知localhost socket制限が同じなら無意味な再試行をしない。環境の制約回避や認証情報転送を禁止。許可されたCloud手段で実行可能な代替環境があれば利用、なければ未達とする。Local Codexへの自動移行、Actions起動禁止。
- APK生成可能なら manifest/package/version/minSdk/targetSdk/ABI/サイズ/SHA256/署名証明書fingerprint/ライセンス/実ソースの収録を確認。debug署名の既存端末との一致は別検証。生成物をGitに登録しない。署名不明・変更・不一致のAPKを既存端末にインストールしない。配布/リリースは今回禁止。Gradle実行不能時はAPK未生成を明示（stub compileや偽APKで代用しない）。
- docs/review/BATCH-06-VALIDATION-PLAN.md に将来使用するWindows/Cloudの再現可能な全Gradle検証、Lint指摘分類、APK検証、既存署名fingerprint照合の具体手順と合格条件を記載。既存docs/RELEASE.mdのmain pullやuninstall例を今回実行しない。指定SHAの隔離checkoutで手順を示し、秘密鍵の取り扱い・署名一致確認・再配置不要・旧データ保持を明示する。

## 5. D — Android実機/画面/統合試験計画と可能な検証
- API26/35の実Android XML provider（DTD/entity安全拒否と正常RSS）、WorkManager実環境のretry/停止/再起動/Doze/オフライン、DataStore実データの旧版からの更新、実Widget配列・Glance/RemoteViews・画面表示、TalkBackを確認する試験表を作成。利用可能な正規の隔離emulator/rendererがあれば外部API通信なしのfixtureで実行。利用不可なら未実施と記録し、UIロジックテスト・実SDK stub compile・模擬providerの範囲に限定。実端末・アカウント・外部API利用はユーザー許可なしに行わない。
- 現行4x2/最小250x110dp/横縦resize、Compact/Standard/Large、3〜8記事、1〜3 shortcuts、長文/複数カテゴリ、天気の各状態、雨予報有無、暗明/文字倍率、設定画面の回転・復帰・権限拒否/取消、全タップ、未配置、エラー時を網羅。実測なしで見た目確認/性能改善/アクセシビリティ適合を主張しない。試験項目ごとに期待結果・実施方法・判定・未実施理由を明記。位置情報や個人情報を記録に残さない。
- 性能・電池: リクエスト数/重複・キャッシュ使用・worker数・再描画・解析上限をfixture/ログの安全な集計で前後比較できる場合のみ計測。実電池消費、実通信量は未測定なら明記。ユーザーの明示更新は保つ。

## 6. E — 新機能着手前の設計・残件管理
- docs/review/WIDGET-INSTANCE-DESIGN.mdを基に、将来のBatch07以降の順序、個別設定の移行/rollback、共通request key/キャッシュ/世代/スケジュール/複数widgetの削除再配置、雨opt-inと個別地域、権限/個人情報/通信量、現行サイズ維持を評価し、新規設計補足のみ許可。必要な前提/決定事項・追加試験を整理する。既存機能の修正に集中し、新機能そのものの実装・新規権限/サービス契約変更は行わない。
- 既存機能の静的/部分検証合格、正式Gradle合格、実機合格、配布可否を別々に判定する。未検証の重大リスク（RSS実provider、APK署名/更新互換等）を後続へ引き継ぐ。実機/Gradleが不能でも独立して検証可能な既存品質改善を終え、次のBatchを許可するかはChatGPT判断とする。正式リリース可能と断定しない。

## 7. F — 完了・Git登録
- BATCH-06-REPORT.mdに基準/指示commit+blob、モデル、A〜Fの結果、R全件の対応表/証拠、追加指摘の再現前後、全テスト/compileコマンド/件数/exit code、Gradle・依存・Lint・APK・署名・UI/実機の確認範囲、性能、残件と優先順位、セルフレビューを記録。BATCH-06-VALIDATION-PLAN.mdへのリンクを含める。重大未検証リスクは明示。検証できないコード変更は登録しない。
- 変更範囲/既存報告/Widget metadata/署名/依存を確認。元blob、基準tree、最新remote HEAD、workflow自動起動リスクを確認後、通常gitまたは前回成功の正規コネクタで完成変更・報告を単一の整合commitに登録（期待SHA付き非force）。登録確認のためだけの追加commitは原則不要、確認結果をチャットで報告。空ファイル仮登録/force/途中状態/既存資料上書き禁止。登録後HEADと親、全差分、既存報告、Actions履歴を再照合し、正しい40桁SHAを報告。
- 次回新機能Batch07へは自動着手せず、ChatGPTレビュー待ちで停止する。
