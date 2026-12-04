# Batch 07C — 個別設定・共有更新の統合回帰と状態整合性の完成
作成日: 2026-12-04
作業基準 renewal/develop: ace865428dbb30a5e5236e72b265b5bbe224ceb3
前回指示 BATCH-07B.md: commit 430bb858190da97088af3950a12332f9e7084d1a / blob ad0070872ade89a8d4149432c91cc93b76fab605
参照: BATCH-07B-REPORT/DESIGN/VALIDATION-PLAN.md, BATCH-06-VALIDATION-PLAN.md
共通方針: BATCH-00〜07Bを継承。本書が今回の範囲・優先度・完了条件を定める。07Bは機能実装確認・条件付き受理。31 source/33 classes/309 tests成功はCodex報告。実Worker/WorkManager/Android/Gradle/APK/署名/実APIは未検証。重大な回帰があるためBatch08の予報機能追加にはまだ進まない。

## 1. 作業方針・制約
- A〜Eを大きめの一括作業として調査・再現・設計・実装・全回帰・独立レビュー・指摘修正まで行う。GPT-6 Luna軽を原則、不可欠な局所のみ上位モデル、6.1 Terra上限（ユーザー別指定除く）。実モデル確認不能は記録のみ。個々の小段階で承認待ちにしない。
- 基準treeを隔離作業場所で照合。既存dirty checkoutを保護。製品Kotlin/関連テスト/必要なUI resource/検証tools/新規報告文書のみ変更可。既存4x2/min250x110dp/縦横resize/SizeMode.Exact/階層・ニュース領域・3〜8件/32dp refresh/120dp以下spacing/既存タップ/配置・設定/applicationId/署名維持。Manifest/provider metadata/権限/Gradle依存/version変更禁止。main/指示branch/既存報告/PRを変更せずActions起動・PR作成・merge・release・配布禁止。利用者実端末・本番外部API通信禁止。
- 機能追加は行わず、現在の個別設定・取得・表示・旧共通互換を成立させる。既存設定/個別record/旧キー/キャッシュを勝手に削除・初期化しない。既知の個別featureを単に無効化して問題解決としない。安全に修正不能な場合は明示的に未達扱い、検証済み独立部分のみ登録可。設計書だけで終わらず本番経路の修正を行う。

## 2. A — 独立レビューで確認した重大な不整合
### R-043 P1: 地域別雨予報の最終保存が拒否される
- RainAlertWorker.kt:153〜225。全demandsをrefreshingにしてからSharedRainAcquisitionCoordinator.fetchDueでdue分だけ取得する。outcomeKeysに存在しない非due（正常fresh）および上限超過keyを一律に上限到達とし、binding.unresolvedErrorに「今回の地域取得上限に達しました。次回の更新で再試行します。」を設定する。一方、SharedRainCache.kt:81〜99ではsafeStoredRainAlertError(value)==valueが必須、PersistedSettingsSafety.kt:7〜19は当該文言を許容しない。最終encode/saveがfalse、WorkerはResult.successで終了し正常取得結果まで未保存、refreshingが残る。この具体的な本番処理を再現する。
- due/非due/上限繰越/実行中/成功/失敗を型付きで分離。coordinatorの選択結果を明示し、実際に取得するkeyだけmarkerを設定。fresh非dueにエラーを付けない。上限繰越を通信失敗/retryとは別状態にし、許容された固定コード/文言と安全なencodeを使用。正常取得分は必ず保存可能。保存失敗は成功と扱わず、自己所有markerを確実に復旧し再試行可否を判断。取消/例外/途中世代変更/上限超過/unknown schema/8超地域を検証。R-043最優先。
### R-044 P1: 共通地域変更後に旧地点の天気・雨予報が表示される
- WidgetPreferences.kt:99〜199のprojectSharedWeather/projectSharedRainはcommon owner(null,null,0)固定、個別の継承値も同revision。:800〜860,980〜1003,1418〜1449の共通mode/query/雨設定変更は旧legacy cacheだけをclearし、共有bindingを無効化しない。共通A→Bに変更後、取得前にAの共有resultを投影する。継承個別ownerにも同問題。別地点resultの誤表示を最優先で防ぐ。
- binding identityには実効要求のrevision/設定fingerprint（共通変更も含む）と取得条件を使用し、共有cache結果自体は他の利用者のため保持。設定更新transactionで影響ownerのbinding/pending状態を無効化し、変更前の応答を新ownerへcommitしない。legacy fallbackは共有bindingの未取得/expired/error/nullを旧値で埋めて復活させない。R-043と同じく最優先。共通A→B、Current↔Fixed↔Disabled、雨off/on、継承/独立混在、設定変更中fetch、TTL 2h、旧データmigration、同地点再利用を実DataStore/本番projectionでテスト。部分的にnullのrain/weather結果を異なる時刻・地点の共通値と合成しない。表示と通信の権限guardを維持。
### R-045 P2: 共通mode Widgetの手動雨予報が対象外になる
- RefreshWorker.kt:913〜933ではWidget IDを含むmanual intent。RainAlertWorker.enqueueManualRequests:459〜470はID|incarnation|revisionをscopeへ変換、:91〜108の共通ownerはCOMMON_SCOPE指定のみ受け付け、非個別Widgetは個別ownerから除外される。共通modeのWidgetタップで雨要求が消える。pruneWidgetInstanceConfigs:602〜650もrecordなし共通WidgetのID付きintentを削除する。共通/個別off/個別onのeffective scopeとlive IDの検証を一元化。雨のenqueue戻り値falseを無視してackしない。要求が不要になった場合と予約失敗を区別。予約失敗/プロセス中断の引継ぎを試験する。
### R-046 P2: 手動再試行が取得成功済みkeyも再取得し、上限超過の要求もackする
- RefreshWorker.kt:109〜159/335〜409。manualRequestsの全categoryNamesを各retryでforceする。finallyで要求全体releaseまたはack、成功したservice/keyの完了が個別に永続化されない。refreshWeatherForLiveWidgets:457〜657もforce対象全地点、16地域超の未実行分を明確に繰り越さない。RainAlertWorkerのforce入力も全scopeを毎retryで取得。既存3attempt/10分backoffを維持し、要求key別にterminal success/非retry failure/一時失敗/未実行上限繰越/取消を区別し、成功済みkeyを再fetchしない。ackは対応意図が実際に終端した場合のみ。雨引継ぎは永続性とidempotenceを確保し、enqueue成功後のack失敗で二重forceしない。WorkManager Dataの10KiB制限も最大64scopeで確認。fake fetch呼出回数と実DataStore状態で証明。
### R-047 P2: 個別ニュース結果の保存が旧共通cache空に依存する
- WidgetPreferences.saveNewsCategoryResults:529〜579のpreparePersistedNewsCache(projection) ?: return@edit。共通Top未取得/失敗、個別Business成功等で共通projection空なら共有cache全体の保存を拒否する。個別のみ配置の場合を含む。空の共通投影は妥当な状態として旧共通キーを適切に保持/未取得とし、別keyの成功を独立commit。全失敗時正常cache保持、R-022/R-040/R-042容量/旧記事/失敗表示維持。未取得カテゴリを成功扱いしない。
### R-048 P2: 世代所有権と雨予報の取消・設定変更の不整合
- invalidateRefreshGeneration:1418〜1428は旧marker掃除を呼ばず、updateRefreshQueued/enqueueManualRefreshRequestだけで掃除。設定変更による世代置換で古いrefreshingが残る。RainAlertWorkerのshared保存はglobal refreshGenerationを使用し、旧rainAlertGeneration/位置guardとは別。ニュース更新で正常な雨取得が破棄され、雨off/位置取消と旧雨応答の競合が残る可能性。owner/key/実行tokenを必要範囲で分離し、全世代遷移に共通の原子的marker処理。雨専用の所有権とexpiry、設定変更とpermission guardを維持。旧Workerのfinallyが新Workerを消さない。R-028〜039の再発防止。実際のコード経路を調査し、再現した問題を修正。
- Aの各指摘について、実製品コードから発生条件・期待結果・修正前失敗→修正後成功を記録する。追加IDはR-049以降。

## 3. B — 状態・スケジュール・互換性の横断統合
- 取得計画、due/force/retry、上限繰越、marker/commit/ack、error/expiry/描画を同一の本番状態遷移ロジックとして接続する。Worker内部の重要な組立/保存/終端をテスト可能なsuspend実行関数/クラスに抽出可（偽製品コード禁止）。実Worker/Trigger/Actionが同じ関数を呼ぶ。単なるcoordinatorのfetchDue単体試験ではなく、Workerから渡る条件、結果分類、DataStore commitとfinishのまでを実行する。WorkManagerのAPPEND_OR_REPLACE/KEEP/REPLACE/失敗伝播/重複chain、pending queue、last-request race、孤立queued、再起動、既存旧inputをレビュー。無限予約/無制限chain/同じ世代の所有権混同を防止。旧global互換キーは共通ownerの状態のみ。
- 共通設定の有無、個別のみ配置、共通/個別継承、共通復帰、設定変更時再計画。共通雨opt-in有効だが共通利用者なしの不要pollingを防ぐ。異なる要求keyを区別し、同一keyの実fetchは重複しない。Current+Fixedが同じkeyの場合、権限取消でCurrentだけ除外、Fixedまで禁止しない。未配置は通信なし。共通refresh操作の意味（共通対象のみ/全対象）を設定画面で明示し、配置追加時のdue処理が個別のみの需要を落とさないようにする。
- weather/rainの個別設定変更（表示styleだけの変更で気象bindingが失効する等）、revisionと取得条件の責務を分け、旧設定結果誤表示と無用再取得の双方を防ぐ。pruneで現行binding・他参照者・共通mode要求を失わない。64 record/128KiBと共通owner枠を含む容量、200記事/5MiB、JSON byte境界、未知schema/read-only fallback、異常値、空/不正時刻、weather/rain TTL/expiry、雨量や気温上限の根拠を確認し、必要な防御を維持。根拠なしの狭い物理上限で全結果を拒否しない。
- 取得時刻とモデルvalid時刻、取得完了時刻、retry待ち、部分成功、cache staleを混同しない。全選択カテゴリfreshの判定にnow/intervalとデータ有効性を使用。Widget status/footer/diagnosticsが共通lastRefreshResult/started/finishedに依存しないよう実効ownerの状態を統合。Weather-only失敗、rain非due、待機/取消/中断、欠落key、未取得、新鮮な他keyを正しく表示。変更は現行基本構成・寸法を守る。

## 4. C — 性能・通信量・UI
- 天気16地域/雨8地域/1runの予算は契約上限ではない。最大64Widget、1地点ずつ異なる場合の処理時間・通信・待ち時間を評価。1run総時間、個別IO timeout、WorkManager実行制約、Geocoder重複、DataStoreの反復decode/巨大JSON encodeを確認。正当な需要が永久に上限から外れない公平な繰越、失敗keyによる飢餓防止、既存backoff/periodic15分の維持。無制限即時再予約・手動連打での過大通信を防ぐ。実際のAPI契約quotaは確認不能なら明記、課金/新サービス不可。fakeで呼出回数/処理量を比較。実測なしに電池削減率を主張しない。
- 個別天気/雨/間隔の継承設定、固定地域入力、scope切替、保存結果/予約結果、permission復帰、削除ID/再利用/復元/rotationを実画面ロジックで確認。新しいボタン/常時表示をWidgetへ追加しない。既存4x2/min250x110dp、現行表示style/記事/launcher/refresh/todayを維持。R-033〜036/R-041の回帰を保つ。

## 5. D — 必須の検証（実Worker未実行という限界を改善）
- tools/compile-batch04-android-sources.shで基準31 source/33 classes/309 testsを再実行し、全修正後に全製品source/全既存+新規testsを実行。キャッシュ実依存/SDK35 stub/Compose+serialization plugin、依存版差異・実行コマンド・exit code・件数を記録。既存テスト削除/skip/弱体化禁止。利用可能な正規emulator/WorkManager testing artifactを確認。実Android/WorkManager環境が利用不能なら、Workerの主要実行ロジックを実製品関数へ分離してテスト。実Worker起動を証明したとは扱わない。追加依存やsandbox回避禁止。
- 最低限、実DataStore＋本番実行ロジック＋fake fetch/clock/scheduler境界で次を再現する: (1) R-043: fresh非due+別key due、8超地域、保存拒否、途中取消、正常結果のcommit/marker解除 (2) R-044: 共通A→B/個別継承/別地点、取得前/失敗/TTL、旧結果非表示 (3) R-045: 共通Widget手動雨、共通のみ/個別のみ、prune前後、enqueue false/例外 (4) R-046: 2key部分成功→失敗keyのみretry、16超地点→繰越/全終端までackしない、雨引継ぎとack境界中断 (5) R-047: 共通空+個別成功、共通失敗+個別成功 (6) R-048: 設定invalidateとmarker、旧終端/新世代、雨offと旧結果、ニュース更新中の雨、Current+Fixed権限取消 (7) 全配置削除/再配置、旧schema/旧work、上限と異常入力、既存機能回帰。各ケースのfetch回数、保存状態、表示値、予約/終端を記録。テストhelperだけの成功で本番経路の問題を閉じない。
- 旧BATCH-06-VALIDATION-PLANと07B検証計画の未達を維持し、今回の統合試験結果・対象commitに対応した新規検証記録を作成。Gradle socket制約が変わった証拠なしなら再試行不要。Gradle全task/Lint/APK/署名/実機/実API未実施を明記。独立レビューは今回の修正差分だけでなくAの本番Worker全経路・エラー/非due/取消/上限/設定変更を重点に行う。指摘を修正し再検証。

## 6. E — 完了・登録
- R-043/044はリリースブロッカー。全P1/P2指摘を本番経路で検証し、未解決があれば明示して次の新機能へ進まない。全製品compile/全回帰/必須結合試験合格、独立レビュー指摘修正が完了条件。実機のみで確認できる残件とJVMで確認できるロジック不具合を区別する。
- docs/review/BATCH-07C-REPORT.mdおよびBATCH-07C-VALIDATION-PLAN.mdを新規作成。基準/指示commit/blob、A〜E、各IDの実コード根拠/再現前後/修正/関連テスト、全compile/test/実行コマンド/件数/exit code、fetch回数、状態所有権、互換性/容量、レビュー、残件、モデル/環境を記録。設計だけで完了としない。
- 基準tree/元blob/最新HEAD/差分/workflow有無確認後、検証済みの整合した差分と完成文書を単一commitでrenewal/developへ期待SHA付きnon-force登録。既存報告/設定/metadata/署名保持、空ファイル/途中状態/force禁止。登録後remote HEAD/親/tree/差分/Actions履歴を確認し正しい40桁SHAを報告。中断時は成果物を保持。未検証変更は登録しない。Batch08へ自動着手せずChatGPTレビュー待ちで停止。
