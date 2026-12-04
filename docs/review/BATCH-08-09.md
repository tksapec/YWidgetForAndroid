# Batch 08・09 統合 — 個別設定基盤の残件修正・天気予報・降雨情報
作成日: 2026-12-04
作業基準 renewal/develop: 713a4a60512c495d6a072eecb8ff47532df249b8
今回の唯一の入口: review/instructions/docs/review/BATCH-08-09.md
必須参照: 同branchのBATCH-07D.md（commit 4212201251b8ef3e256cab3757d34e50e958e5fa、blob 0d9f604d970f965d9e451e13d56c41ad32e10663）およびBATCH-00〜07Cの共通方針。今回の基準SHA・作業順序・追加機能の許可は本書を優先する。旧指示に戻って別Batchを実行しない。
前回成果: 713a4a6のBATCH-07C-REPORT.md/VALIDATION-PLAN.md。31製品Kotlinソース、33クラス334 tests成功はCodex報告。前回は誤って07C指示を再実行したため07D残件がある。過去報告書が更新された事実を記録し、以後は既存報告を変更せず新規文書へ記録する。実Worker/WorkManager/Gradle/Lint/APK/署名/実機/実API未確認。配布許可ではない。

## 1. 一括実施のルール
- ユーザーの希望により07D残件・08・09を一つの作業単位にまとめる。A→B→C→D→E→Fを内部ゲートとして実装/検証/レビューし、各段階の成功ごとに次へ自律的に進む。ユーザーに段階ごとの指示・承認を求めない。ゲート失敗は原因調査・修正・再検証。独立作業は継続。重大未解決の基盤上に危険な機能を追加しない。設計だけで停止せず実コードを完成させる。実行可能範囲の安全で独立した完成成果を登録する。
- 開始時に本書のpath/commit/blobとremote HEADを照合しログに記録。基準一致の隔離作業場所で作業し、既存dirty checkout・未コミット変更を保護。既存の検証済み成果を保持し無駄な再実装を避ける。
- GPT-6 Luna軽を原則、品質上不可欠な局所だけ上位モデル、6.1 Terra消費レート上限（明示別指定除く）。確認不能なモデル/強度/消費量は断定せず記録。低リソースで高品質を確保するため共通helperの再利用と対象再現テスト→全suiteの順を守る。
- 現行4x2、min250x110dp、縦横resize、SizeMode.Exact、基本階層、ニュース領域、3〜8件、既存タップ/配置/設定/applicationId/署名維持。既存Widgetの常時表示を増やしてニュース領域を圧迫しない。新機能は明示opt-in、初期OFF。OFF時追加通信・周期workなし。関連製品Kotlin/UI resource/test/tools/新規設計検証報告文書を許可。Manifest/provider metadata/権限/Gradle依存/version/署名変更は原則禁止（ユーザーの別途明示承認が必要）。main/指示branch/旧報告/既存PR変更禁止。Actions起動、新規PR、merge、release、配布、利用者実端末操作、本番外部API通信禁止。

## 2. A — 必須品質ゲート（07D残件を完了）
- BATCH-07D.mdのR-049〜054をすべて現在の713a4a6上で再評価し、未対応・部分対応・既対応を区別。既対応は回帰確認、未対応は修正。07Dの旧基準SHAへ戻さない。最新のexecuteWeatherRefresh/executeRainRefreshとDataStore結合fixtureを活用。
- 特にR-049: WidgetPreferences.kt:46〜62のsettings版とcommon+config版fingerprintで、後者が個別固定地域にも共通fixedLatitude/Longitudeを含める問題が残存。実効設定descriptorを単一実装で生成、設定同一性と解決済み座標・物理request keyを分離。共通固定A座標解決済み→個別固定B、共通初回位置解決、A→B→A、継承/override/disabled、手動/定期、設定変更中応答を実設定から本番生成・保存・表示まで再現。テストが手作業でfingerprintを合わせるのは禁止。
- R-050: WidgetPreferences.settingsFlowForWidget:169〜195とRefreshWorker.executeWeatherRefresh:1092〜1110のowner判定不一致（共通継承個別のweather bindingを個別生成）、RainAlertWorkerの実効値一致判定も含め単一resolverへ統合。非個別・個別継承・同じ明示値・別地域・雨のみoverride・表示変更で、設定owner/実要求key/個別更新間隔を混同しない。ownerを共有する場合でも最短要求intervalを落とさない。旧bindingを安全に移行、保存拒否されたownerを成功扱い/ackしない。
- R-051/052: 改善済みのmanualRequestOwnerTokenとlegacy fallbackを回帰検証。共有cache存在時の欠落・不一致・TTL・失敗・未解決を旧値で復活させない。全値を同一snapshotから投影し、旧データ移行時の同一性確認。旧legacy表示を不必要に破壊しない。
- R-053: RefreshWorker:273のterminalCategoriesがraw retryNewsCategoriesを除くため最大attempt時も意図残留。RainAlertWorker:178,420〜435もtransient keyが最大attempt時に終端せずscheduled intentが残る可能性。成功/恒久失敗/上限到達/未実行繰越/取消/保存失敗を区別し、最大3attempt後の手動意図を終端、次の通常周期は従来通り。実fetch回数、queue、retry markerを検証。rain scheduled intentの孤立回復・重複dispatch・ACK中断の永続性も確認。
- R-054: executeRainRefresh:159〜163の取消中DataStore cleanupを短いNonCancellable+所有権guardで検証。実際にcancelされたcoroutineで新旧markerの終端を確認。権限・Fixed同key保護は既存改善を維持。binding拒否/旧revision/同じfingerprint/削除/個別off→on/共通変更に対するpruneと保存・ACKの整合を検証。disabled scopeのrecordを誤使用しない。新規指摘はR-055以降。報告書に各IDの実際の状態と再現前後、実本番呼出元を記録。
- A合格条件: 全R-049〜054に対してコード上の重大不整合を解消し、実DataStore+本番owner生成+executeWeatherRefresh/executeRainRefresh+fake target/fetch/schedulerで組合せ回帰を通す。全既存334件を維持し、追加再現テストで証明。独立レビューで基盤P1/P2を解消したらBへ進む。A未達時はB〜Dの独立した調査/実装試験は可、未解決経路に依存する新機能を公開しない。

## 3. B — 時間別・週間天気予報（Batch08）
- 既存Open-Meteoの公式API仕様、利用条件、データの更新・タイムゾーン・単位、forecast fields、取得期間、利用量を公式資料で確認し根拠URL/確認日を記録。確認できない商用条件/契約quotaを推測しない。新規サービス/課金なし、実通信なし、仕様/fixtureで検証。現在天気の既存API契約・安全性・表示を維持。
- 新しい予報表示を明示opt-in。共通設定/個別地域の実効設定に対応し、現在地/固定地域を正しく共有。既存現在天気表示はOFF時完全互換。予報有効な需要だけhourly/daily取得する。最初は24時間程度の時間別と7日間程度の週間表示を目標（取得期間/表示項目はAPI仕様とUI必要性に基づき決定）。時刻、天気コード、気温、降水確率、週間最高/最低気温など取得可能な項目を単位付きで扱う。未取得/欠落は0や晴れに変換しない。降水確率とYahoo雨量予測を混同しない。
- request keyにprovider/実座標/取得項目/期間/時刻条件を含め、同一要求を一回取得して共有。現在天気と追加予報の同時取得が可能で合理的なら統合（現在天気だけの利用者への追加データ/通信を最小化）。予報取得失敗で正常な現在天気やニュースを消さない。予報の鮮度・モデルvalid時刻とfetch時刻、timeout、retry、上限/期限/容量、再起動、設定変更、時刻/タイムゾーン・DSTを明示的に管理。旧schema/キー/個別設定維持、bounded decode/encode、HTTP/JSON制限、配列長/順序/欠損/NaN/Inf/範囲/異常時刻、エスケープ、error redactionを実装。
- UIは既存天気表示からアプリ内の当該地域の詳細画面へアクセスできる構成を優先。Widgetを大型化/再配置しない。明示opt-in時だけ既存天気領域内に簡潔な情報/詳細導線を追加しニュース領域を維持。時間別は時系列、週間は日付ごとに見やすく表示。更新時刻・予報対象時刻・地域・単位・未取得/失敗/古い値を明示。大きい文字/暗明テーマ/アクセシビリティ/戻る操作/設定scope・削除/権限拒否に対応。実機表示未確認は記録。
- 本番取得/保存/表示/再試行をDataStore-backed fixtureで試験。OFF/共通/個別/同地点共有/異地点/部分成功/外れ値/時刻境界/容量/地域変更/permission/旧版設定/再起動。旧現在天気/RSS/雨処理を回帰。B完成後Cへ進む。

## 4. C — 降雨開始・終了予測・雨量グラフ（Batch09）
- Yahoo雨予報APIの公式仕様/利用条件と既存の9地点・時刻・閾値・半径・観測/予報鮮度/期限を照合。新規API・地点追加・新規課金なし。現行取得結果から有効な時系列を保持し、必要な範囲の雨量グラフ、降雨開始/終了の推定を提供する。開始終了が観測できない/予報範囲外/時系列欠落なら不明と表示し、観測値と予測値を区別。閾値や範囲の定義を明記し、既存雨alertの意味を勝手に変えない。周辺地点の最大値を中心地点の雨量として示さない。既存0.5mm/h・9probe・位置key・雨opt-in・周期約15分・8地域上限を維持（現在実装と照合）。新規取得回数を増やさず既存レスポンスを利用。予報区間・時刻/単位/降雨中/開始のみ/終了のみ/範囲外/欠落/異常値/期限の回帰。
- 地域ごとの本番rain cacheにbounded timelineを追加し、schema互換・容量・取得条件・世代・期限・同じ地域の共有を維持。古いtimelineや別地点を混用しない。既存雨alertに必要な正常値を失わない。保存失敗や不完全timelineでalert全体を壊さない。Workerからの本番処理に接続しDataStore-backed fixtureで検証。
- Widgetの既存雨表示は維持。追加グラフ・開始終了情報はアプリ内の詳細画面（Bと共通導線）で表示する。表示は時刻とmm/h、観測/予測の明示、中心/周辺の区別、色だけに依存しない凡例・読み上げ用数値一覧。最小Widget寸法にグラフを押し込まない。過剰な再描画/時系列保存を避ける。
- 通知は任意のopt-in設計と本番で利用可能な範囲の実装。雨開始/終了の対象条件、同一地域・同一eventの重複防止、連続更新/再起動/設定変更/permission/静音時間（初期OFFまたは明示設定）、通知解除・期限・不確実な予報、WorkManager遅延の扱いを設計し、fake通知境界の結合試験を行う。既存権限とManifestを実際に確認し、Androidの通知permission/channelの公式仕様を確認。新規権限追加が必要なら無断変更・権限要求・動作しない通知ON UI公開を禁止。必要権限/理由/プライバシー/Android版別影響/承認後最小差分を報告し、通知以外の完成作業を続行。明示承認なしの通知送信、背景位置、正確なアラーム/FGS追加なし。通知を出せない環境でも既存Widget雨情報と詳細画面は正常動作。通知機能を未完了なら明示し合格としない。

## 5. D — 統合品質・UI・通信効率
- A〜Cの共通owner/region key/cache/queue/世代/expiry/permission/schedulerを一貫して使用。別の定期Workを機能数/Widget数分増設しない。OFF時追加通信なし。既存の個別設定・共通継承・保存値・Widget ID・ニュース・天気・雨・launcher/today/タップ/更新を保持。全配置なし通信なし。既存キャッシュの安全上限と新機能全体の合計budgetを記録し、実fetch回数をfixtureで比較。無制限即時retry、増加した通信量、失敗key飢餓、過大decode/encode、実行時間超過を防止。API quota確認不能は不明と明記。
- UIは現在の設定画面・詳細画面で既存の視覚階層を維持し、共通/個別の対象、引継ぎ/個別値、opt-in/off、保存結果・予約結果、未取得/更新中/一部失敗/期限切れを一致させる。表示項目が多ければ詳細画面へ分ける。日本語の文言、文字倍率、contrast、タップ領域、色のみの状態表示をレビュー。現行Widgetサイズ/ニュース領域/基本操作を守る。機能ONで正常経路まで実装できたものだけ公開。実表示を確認できない場合は静的レビューとfixtureを区別。

## 6. E — 検証・独立レビュー
- 基準31 source/33 classes/334 testsを既存Cloud検証script tools/compile-batch04-android-sources.shで確認（失敗は基準問題として再現記録）。修正後の全製品source/全既存+新規testを実行し、source/test検出漏れなし。削除/skip/弱体化禁止。実SDK35 stub/実cached依存/コンパイラplugins、コマンド/件数/exit code/依存相違記録。A,B,Cを完了時にそれぞれ関連回帰/結合テスト。最後に全suiteとdiff --check。正式Gradle制約が変化した証拠がある場合のみ正規環境で実task、Lint、APK/署名検証を実行可能。制約迂回、依存の無断変更、利用者端末操作/外部API実通信なし。実WorkManager/Glance/Androidを起動できない場合はJVM本番関数の検証範囲と分ける。
- DataStore-backedの本番関数で要求/位置解決fake/取得fake/保存/投影/再試行/取消/期限/再起動/queue終端を確認。Aの07D組合せ行列、Bの予報契約・OFF/共有/異地域・部分失敗、Cの観測予報timeline・開始終了推定/グラフ・期限/通知重複防止を網羅。既存正常機能を維持。実API/実機でしか判明しない項目を総合検証計画に残す。
- 独立レビューは一括作業内のA品質ゲートと最終B〜D全差分で行い、指摘を自律修正・再検証。特に実呼出元のowner/要求・保存/表示の一致、上限/再試行/permission/旧schema、OFF時通信ゼロ、正常キャッシュ保持、サイズ維持を確認。P1/P2なしという文言のみで合格にしない。具体的証拠を記載。未解決P1/P2は公開機能のブロッカーとし、他の完成機能の検証を継続。

## 7. F — 報告・登録・次回
- 新規docs/review/BATCH-08-09-REPORT.md、BATCH-08-09-DESIGN.md、BATCH-08-09-VALIDATION-PLAN.mdを作成。過去のBATCH-07C/07D/他報告は上書きしない。開始時確認した本書commit/blob、基準SHA/実tree、AのR-049〜054と追加指摘、B/C/D機能ごとの実装/未実装、実コード呼出元、検証/実値/件数、通信量/容量、独立レビュー修正、通知権限など承認事項、実機/Gradle/署名/実API残件、モデル/環境制約を記録。旧07C報告の変更は履歴上の事実として新報告に記載するのみ。
- 期待SHA付きnon-forceで検証済み整合成果のみ単一commit登録。作業基準/元blob/最新remote HEAD/全差分/workflow自動起動リスク確認。途中状態・空ファイル・force・無関係変更禁止。既存報告/metadata/署名保持。登録後HEAD/親/tree/全差分/Actions履歴を照合し正しいSHAを報告。中断時は成果物を保全し安全に再開可能な状況を報告。設計/検証済みの独立完成部分だけ登録する場合は未完了項目を明確に区別。次のBatch10・11（ニュース・表示機能）には自動着手しない。ChatGPTレビュー待ちで停止。
