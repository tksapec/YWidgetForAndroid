# Batch 07A — 個別設定の実装基盤とニュース共有取得の完成
作成日: 2026-12-04
作業基準 renewal/develop: 054dbd66313bed8e707945b449b7170450b16340
前回指示: BATCH-07.md（844442fee64c24b75be91636da2411b5d860c6cc）
参照: docs/review/BATCH-07-DESIGN.md, BATCH-07-VALIDATION-PLAN.md, BATCH-07-REPORT.md, WIDGET-INSTANCE-DESIGN.md, BATCH-06-VALIDATION-PLAN.md。
共通方針: BATCH-00〜07を継承。今回の範囲・実装順序・合格条件について本書を優先する。前回のR-033〜035共通mode修正を受理。個別設定/共有cache/複数地域は未実装であり、設計文書の作成だけで完了としない。

## 1. 今回の具体的な成果・制約
- 前回は全体の設計規模が大きく実装に至らなかった。今回は既存の単一WidgetSettingsを一度に全面改造せず、ニュース取得と表示設定の縦方向の実装を完成させる。次回07Bで地域・天気/雨・間隔を要求key単位に分離する。07Aのユーザー向け完成目標は個別のニュースカテゴリ、表示件数、表示スタイル、launcher shortcut、同一カテゴリの共有取得。天気/雨/更新間隔は07Aでは全Widget共通であることを設定画面に明示する。地域別の天気を提供したと主張しない。
- 07A内のA〜Fは内部の作業段階であり、段階ごとのユーザー確認不要。実装→検証→独立レビュー→指摘修正を一括で進める。既知のグローバル状態を理由に実装せず設計を再提出するだけでは不可。具体的にB〜Dの実コードを作成し、可能な実ソースのcompile/回帰を行う。重大なブロッカーがあれば、失敗した実装/テスト、原因、試した解決策、次に必要な最小変更を示す。未検証変更や不整合機能の公開はしない。全機能が成立しなくても、既存本番経路が実際に利用する検証済みの基盤や完結した表示個別化は独立して登録可。未使用の試作/死んだコードだけを登録しない。
- GPT-6 Luna・軽を原則、不可欠な局所のみ上位モデル、6.1 Terra上限（ユーザー別指定除く）。実設定確認不能だけでは停止しない。
- 指定SHAの全treeを隔離作業場所に再構成し一致確認。既存dirty checkoutを保護。現行4x2、min250x110dp、縦横resize、SizeMode.Exact、基本階層/ニュース領域、3〜8件、32dp refresh、120dp以下spacing、既存タップ/配置、applicationId、署名、既存設定を維持。Widget metadata/Manifest/権限/Gradle依存/version変更は禁止。変更許可は関連product Kotlin、必要な設定UI resource、test、検証tools、新規文書。main、指示branch、既存報告、PRを変更しない。Actions、PR作成、merge、release、APK配布禁止。外部API/実端末通信なし。

## 2. A — 既存の設定・更新結果の残件
- R-036 (P3): MainActivity.kt のenqueueImmediateRefreshDetailedでRefreshWorker予約成功後にRainAlertWorker予約失敗するとscheduled=falseになり、予約済みニュース/天気まで失敗扱いされる。safeUpdateAll失敗と保存/予約も区別する。各実予約の結果を型で表現し、部分成功・不要/未配置・失敗・取消を正確に表示。既存共通modeの動作は維持。
- R-034/035残件: pending操作の中間DataStore emission、最新操作の失敗と旧操作成功、scope切替、入力A→B→A、削除後cancel await→再配置→clear直前の競合を実製品helper/DataStoreのテストで確認。型付き結果のまま古いcallbackを排除し、配置復旧と世代ガードを保つ。Android実イベントは未確認なら明示。

## 3. B — 本番で利用する個別表示設定・設定repository
- 先に既存設定/取得データ/状態の境界を実コードで分離する。例としてUserWidgetConfig（selectedCategories, displayCount, displayStyle, launcherSlots）、WidgetScope（Common / Instance(appWidgetId)）、InstanceConfigRecord（schema, enabled, revision, config）を新設。名称は任意。現行WidgetSettingsは互換projectionとして残してよい。天気mode/location/雨opt-in/intervalは今回はCommonに属し、個別recordに見かけだけ保存しない。将来の拡張点は設計に記録する。
- 既存widget_settings DataStoreの単一インスタンスを使用する。旧キーの名前/型/既定値/旧JSON/既存cacheを削除・改名・全初期化しない。新規キーはversioned bounded envelope等の最小限に限定。事前byte/item/record上限、未知schema/破損の読取りと書込み、原子的更新、revision compareを実装。未知・破損内容を自動的に空で上書きしない。保存失敗で旧値を維持。正当な配置数に対して妥当な上限を決め、上限超過時は明示拒否。削除/復元/ID再利用/遅延callbackが別instanceへ反映されないようincarnation/revisionとlive IDで所有権を確認。
- 既存/新規Widgetはrecordなし=共通設定。共通modeの変更は全共通Widgetへ従来通り反映。明示opt-in時に共通表示設定を一度snapshotし個別化。共通へ戻してもrecordは保持、再有効化時の再利用を説明。旧コードへのrollbackでは共通値は引き続き読み出せる。旧APKへのdowngrade可否は保証しない。
- 実DataStoreを使った旧値保持、snapshot、ID間の独立、revision競合、共通復帰、削除と再追加、異常record/上限/未知schema試験を追加。純粋codecだけでなくWidgetPreferencesの実保存経路をテストする。

## 4. C — カテゴリ別ニュースrepositoryを実取得へ接続
- 既存RefreshWorkerのfetchNewsBatchPreservingPartial、RSS transportとparser、エラー分類、timeout/最大attempt、generation、旧cache保存を再利用する。各NewsCategoryを安定したrequest keyとして、記事・取得成功時刻・失敗/未解決状態・retry・更新中/世代を区別するデータモデルと永続化/原子的commitを実装。表示設定と取得結果を別recordにする。天気/雨の現在のグローバルcacheを今回は変更しない。
- ニュース取得は実際のWorkerが新repositoryへカテゴリ別結果を書き、Widget表示は必要なカテゴリのprojectionを使う。旧共通cache/キーはrollback互換のため保持。新旧の同期/権威ある状態を明確にし、同じ要求を二重取得しない。共通modeで実際に新repository/取得計画を利用する経路を作成する（独立helperを作って呼び出さないだけでは完了不可）。可能なら一つのDataStore editでカテゴリ別結果と共通の互換projectionを更新。世代不一致の旧応答は破棄。個別のカテゴリ変更で他Widgetのcacheや共通選択を消さない。個別request keyに対して共通状態を誤更新しない。
- 旧キャッシュのsourceCategoryNameあり記事は判明したカテゴリへ安全に利用可。カテゴリ別の真の成功時刻がわからない場合に旧global時刻を全カテゴリへ複製してfresh扱いしない。sourceなし旧記事は共通の旧表示保持に限り、個別の別カテゴリへ流用しない。初回の正常取得後に対応カテゴリの新結果を使う。空/失敗カテゴリはそのカテゴリの正常cacheを保持。全カテゴリ成功時の共通cache置換、R-022新着優先、URL dedup、NewsCategory順、表示件数、全失敗時のcache保持を維持する。
- 200記事/5MiBの現行表示・保存防御とHTTP/解析制限を緩めない。カテゴリ別の件数/byte制限と全cacheの安全予算を設計し、実エンコード後の上限を確認。新規記事優先、選択カテゴリ公平性、過大cache拒否と正常cache保持をテスト。旧共通cacheと新cacheの合計メモリ・保存コストを評価。
- 全live Widgetのeffectiveカテゴリの和集合を対象にする純粋plannerを実装し、実Workerで利用。同じカテゴリを同一batchで一回だけfetch。設定によるdue/retry判定はカテゴリ別。共通modeだけなら従来と同等の取得回数/既存retry挙動。A={Top,Domestic}, B={Top,Economy}なら最大3カテゴリ取得（条件が同一で全てdueの場合）、Topを2回取得しない。Aのみ失敗をBの無関係カテゴリのエラーにしない。失敗keyだけ再試行し、成功済みkeyの再取得を防ぐ。旧retry v1/v2、process restart、取消、設定変更、最大3attempt/既存backoffを維持。重複要求中に別Widgetから同じkeyが要求された場合のcoalescing/世代と結果共有も検討し、少なくとも同一実行内のdedupeを実証する。テストでは実planner/実repositoryとfake fetch呼出回数を使用。
- スケジュールは既存unique periodic/refresh workを基本に、Widget数分の定期workを増やさない。手動更新では対象scopeのカテゴリだけ取得対象にする。共通天気/雨の手動更新は従来の意味を保つ範囲で共有、同じ要求を重複送信しない。共通設定のカテゴリ変更/共通Widgetの有無、個別Widgetだけ存在する状態、全削除/再配置、boot、旧workerの整合を設計し、実Worker/trigger/setup/RefreshActionから一貫した計画を使う。今回の間隔は共通のまま。旧workと新workが並行して二重通信しない。
- 変更の難易度が高い場合は、先に共通modeのカテゴリ別repository+planner+Worker統合を完成させ、同じテストsuiteで回帰合格。その後、個別カテゴリの和集合を実要求に反映してDへ進む。この順番を採用し、最初から全weather/rain/interval状態を書き換えない。

## 5. D — 実際に利用できる個別表示・ニュース設定
- Glance 1.1.1の確認済み公開APIでprovideGlance(context,id)の実AppWidget IDを取得。repositoryから対象のeffective設定＋category cache projectionを読み、既存YWidgetContentを再利用。表示件数/style/launcherの個別化は取得条件に影響しないので、Cに先行して独立した完成機能にできる。個別カテゴリはCの実取得・cache・状態隔離まで完成してからUIで有効化。未実装の天気/雨/intervalの個別編集欄は出さない。
- MainActivityに共通/配置済みWidgetの対象選択と明示opt-in/復帰を実装。実IDの短い識別表示、現在のカテゴリ等のラベル。既存共通mode UIを維持。天気・雨・更新間隔は「共通設定」領域に置き、個別表示の設定と混同させない。誤って他IDを更新しない。設定対象を切り替えた際の古いcallback/未保存入力/回転/復帰/削除済み対象を保護。個別カテゴリが未完成の場合は共通カテゴリであると明示し、個別UIにカテゴリ変更を出さない。Widgetそのものには追加ボタン/ID表示を増やさない。
- onDeleted/onDisabled/onUpdate/setupでlive IDとrecordを照合し、削除済み個別設定だけを安全に整理。最後の参照者が消えた要求だけ停止。cancel後の再配置を確認し旧generationが新状態を消さない。manual refresh、launcher/article/Yahoo/today、雨opt-inと共通天気の表示、ウィジェットサイズを維持。
- UI公開条件: 各編集項目が実際の保存→描画→更新→復旧まで閉じていること。設定だけ追加して取得をグローバルに誤共有する実装は不可。表示専用3項目だけ先に完成する場合も、明示的な範囲の完成機能としてテストし、カテゴリ/地域/間隔の未実装を報告。

## 6. E — 検証と独立レビュー
- 前回の実依存を用いた全Kotlin source compile/JUnit手順（tools/compile-batch04-android-sources.sh）で基準24 source/28 class/280 testsを再実行、全変更後に新source/testを含む全suiteを実行。scriptのsource/test検出を確認し必要なら最小修正。テスト削除・skip・弱体化禁止。実DataStore/実製品planner/実Widget projection/workerに接続された本番helperを使用。偽製品クラス禁止。
- 最低限のE2E相当JVM結合: 共通だけ/個別opt-in・復帰/2IDの別表示、カテゴリ和集合/同カテゴリ一回/異なるカテゴリのcache・エラー隔離、旧cache migration・失敗保持、200/5MiB境界、旧世代、個別設定変更中の旧応答、取消・復帰・retry・旧worker input、最終削除、未知schema/容量/保存失敗、scope別UI操作。実OSのWorker/Glance/Activity統合ではないことを明記。実画面は静的/fixture確認と区別。可能な正規隔離emulatorがあれば使用可、外部API/利用者端末操作は不可。
- テスト用fake fetchの実呼出回数を共通only、2Widget同カテゴリ、部分重複、異なるカテゴリ、1Widget削除で比較し、取得条件・キャッシュ状態・期待値・実値を記録。個別化未使用なら追加定期workや通信を発生させない。実測していない電池削減率を主張しない。
- 基準/修正後の全compile/test/diff、依存版/variant差異を明示。既知のGradle socket制約に変化の証拠なしなら再試行不要。Gradle全体、Lint、APK、署名、Android provider、TalkBack、実機、実API未確認を維持。独立レビューを行い具体的な指摘は修正・再検証する。
- 本Batchの合格判定を「基盤の本番接続」「表示個別化」「カテゴリ個別化/共有取得」の3項目で個別に記録。設計文書だけではいずれも実装合格としない。表示個別化が合格しカテゴリがブロックされても、安全に独立した完結機能であれば登録可。Cの未完了部分については次の最小修正を特定。全実装の未検証リスクを隠さない。

## 7. F — 登録と次の07B
- 新規BATCH-07A-REPORT.mdと必要な設計/検証記録に基準/指示commit+blob、実装された機能と本番呼出元、schema/上限/rollback、状態と世代、取得回数比較、回帰実行結果、独立レビュー、残件と具体的ブロッカー、モデルを記録。前回の設計をそのまま繰り返すだけでは不可。実コードの各段階の完了を示す。
- 基準tree/元blob/最新HEAD/対象差分/Actions自動起動リスクを照合し、検証済みの整合変更・完成文書のみを単一commitへ。期待SHA付きnon-force更新。既存報告・metadata・署名・旧設定保持。空ファイルや途中状態登録禁止。登録後remote HEAD/親/tree/差分/Actions履歴を照合し正しい40桁SHAを報告。再登録中断時は検証済み成果物を保持。
- 次回07Bは天気/雨のrequest key cache、複数地域、各Widgetの更新間隔、共通取得coordinatorの完成を予定。今回そのための拡張設計を記録するが、実装対象を際限なく広げない。Batch08（時間別/週間予報）にはまだ進まない。完了後ChatGPTレビュー待ちで停止。
