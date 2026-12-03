# Batch 05 — UI・UX・ウィジェットの総合改善と更新回帰修正
作成日: 2026-12-04
作業基準 renewal/develop: 6e775ede077d3f38b0b3f92d60209cb83db6e523
製品原点 main: 7e6923a989c2543a4afdd0e93bdc6a60714e3b31
前回報告: docs/review/BATCH-04-REPORT.md
共通方針: BATCH-00.md、BATCH-01.md第1A節、BATCH-02〜04.mdの開始・検証・登録方針を継承。本書が今回の範囲と条件を定める。Batch04条件付き受理。24製品Kotlin source/27 test classes/250 tests成功はCodex報告。Android実SAX provider、Gradle一式、APK、実機、外部APIは未確認。

## 1. 共通方針
- A〜Fを大きめの単位で一括調査・設計・実装・検証・セルフレビュー・指摘修正。軽微な問題で途中停止せず、独立した検証可能項目を進める。GPT-6 Luna、軽を原則使用。不可欠な場合のみ上位モデル、6.1 Terra上限を維持。実モデル/思考設定確認不能のみでは停止しない。
- ユーザー承認済みの現行Widget標準4x2、minWidth=250dp/minHeight=110dp、縦横resize、既存配置、基本レイアウト（header、ニュースリスト、footer、必要時のみ雨予報）、ニュース表示領域、既存タップ機能、設定、applicationId、署名を維持。widget metadataを変更しない。追加機能を理由に過度に縮小・密集させない。既存利用者に再配置を要求しない。サイズごとの挙動はランチャー依存。
- 今回は既存機能の改善。個別Widget設定、天気詳細予報、通知、既読/ブックマーク、バックアップ等の新機能は未許可。権限追加、Gradle/依存/version/署名変更、外部サービス追加、main/既存報告/指示branch/PR #4の変更、Actions起動、PR作成、merge、releaseは禁止。
- Batch03/04で成功した隔離repo手順で指定基準treeを照合。旧checkoutの未コミット/未追跡に触れない。実装とremote登録条件を分離。変更対象: MainActivity.kt、widget/、必要なdata/work/networkの回帰・表示連携、既存UI resourceと必要な新規strings等（Manifest/provider metadata変更禁止）、関連テスト、検証tools、新規docs/review/BATCH-05-REPORT.mdおよびUI設計・確認記録。既存動作を守り、無関係な全面書換えを避ける。

## 2. A — Batch04独立レビューの回帰修正（優先）
### R-022 P2: キャッシュ合成順と上限による新規記事の消失
- WidgetPreferences.kt:198-233、PersistedSettingsSafety.ktのpreparePersistedNewsCache/sanitizeNewsItems、RefreshWorker.ktのsummarizeNewsFetchResultsを参照。retained + cache.itemsを保存前に200件/5MiBへ切り詰めるため、古い記事で上限に達していると取得成功した新記事が消える。sourceCategoryName=nullの旧cacheを全カテゴリ更新後も保持する経路もあり、旧記事で上限に達した場合に新記事が表示されない。sourceCategory付きでも部分更新で他カテゴリ記事が前に残り、newsForDisplayの先頭3〜8件に最新結果が出ない可能性。報告書の「category order維持」と実際のmerge順の整合も確認。
- 旧cache200件→全カテゴリ正常更新、複数カテゴリの部分更新/再試行、選択カテゴリ順、URL重複と複数カテゴリに属する同一URL、5MiB境界、更新成功なのに新記事0件になるケースを実DataStoreテストで再現する。全選択カテゴリ正常取得時は置換（旧cacheは新規結果で更新）、部分成功時は成功カテゴリを置換し失敗カテゴリの正常cacheを必要範囲で保持。新規成功記事が上限で全消失しない、意図したカテゴリ順/表示件数を維持する。旧sourceなし記事の取扱いを全成功/部分成功で区別する。既存key/型、旧JSON互換、取得時刻の意味、重複URL表示防止、全失敗時の正常cache保持を維持。既存の上限を無断で解除しない。
### R-023 P2: 手動更新後のretryで成功サービスも再取得
- Models.kt:190-215のplanRefreshRequestsは!dueOnlyをpendingCategoriesより先に判定し、weatherも!dueOnlyで常に要求。RefreshWorker.kt:81-84,242-251ではrunAttemptCountを計画へ渡していない。手動初回の全取得は維持するが、2回目以降は実際の失敗対象に限定できるようにする。初回manualとWorkManager retryを区別、retry state欠損/旧inputData/世代変更/プロセス復帰/非retry失敗混在を検証。再試行の成功だけで別の未解決エラーを全成功と表示しない。既存最大3attempt/10分backoff、雨別workの契約を維持。
### R-024 P2: no-op workとretry queuedの状態整合
- RefreshWorker.kt:83-84のno-request早期returnが世代付きqueued markerを残す場合、Models.ktのcleanup predicateが意図したqueuedForRetryも異常残存と判定する場合、isOrphanedQueuedRefreshで未来のqueued timestampが長期間残る場合を調査。実際のWorkManager待機中を誤って解除しない。対象なし時は自身のqueuedのみ解除し最後の取得結果を維持、後続世代を触らない。retry markerは正当な状態として区別。旧世代/孤立queued/時計逆行/実workの有無をテスト。
### R-025 P3: 更新結果の文言条件
- RefreshWorker.kt:234-240の「天気取得失敗」条件がnews/weather両方失敗の分岐より先に成立する。両方失敗、newsのみ失敗、weatherのみ失敗、部分成功、retry待ち、no-op、cancel、旧結果保持について表示と内部結果を一貫させる。テストで各状態を網羅。必要な範囲で純粋な表示状態判定を共通化。

## 3. B — ウィジェットUI/UXの改善
- 現行YWidget.ktのSizeMode.Exact、HeaderTitle、WeatherText、RainAlertBar、NewsList、BottomActions、LauncherAppButton、TodayButton、statusText/emptyNewsTextを確認。現在の構成/動作と各部のdp/sp・優先順位を記録してから改善。現行標準サイズと最小寸法ではニュース一覧の領域を確保し、既存のスクロール可能なニュース表示と3〜8件選択を維持。表示件数を強制的に減らさない。常時情報追加でニュース領域を圧迫しない。
- header: カテゴリ名長文、複数カテゴリ、固定地域名長文、気温、エラー表示が競合する場合の優先順位を定義。refresh/Yahoo起動は維持。weather有効/無効、正常/取得中/未取得/権限不足/古いcache/取得失敗を短い明確な文言と状態で区別。取得済み時刻と現在の天気データを誤認させない。
- footer: 0〜3個のlauncher shortcut、長いアプリ名、今日は何の日、最終成功時刻と更新状態の競合を確認。省略しても機能・認識が損なわれない配慮。Unicode surrogate/結合文字/絵文字を途中切断しない。更新中・予約/再試行待ち・部分成功・失敗・停止を、色だけに依存せず簡潔に伝える。既存ニュースがある場合の状態表示も確認。エラー時もニュースを利用できるよう維持。
- 雨予報: barは有効かつfreshな警報がある場合のみ。現在/まもなく/何分以内/周辺/可能性の意味、mm/hと表示桁数を維持。長文や異常値で画面を圧迫しない。単に色だけで区別しない。赤/橙/黄背景と文字のコントラストを数値確認し、可読性改善。現行の雨警報判定/閾値/期限を勝手に変更しない。
- Glance/RemoteViewsで現行依存が対応する公開APIのみ利用（実キャッシュのartifact/APIと照合）。LocalSize等で必要な場合だけサイズ適応。標準4x2、250x110dp、横長・縦長・狭いサイズ、文字拡大、長文、全launcher slot、雨あり/なし、明暗テーマで設計とテスト。実端末での表示が確認できなければ見た目を完成確認済みと主張しない。無理な固定寸法、最小fontのさらなる縮小、機能を隠す手法は禁止。アクセシビリティ上のクリック領域、semantics/読み上げ文言/フォーカス順を対応可能範囲で改善（Glance制約を明記）。

## 4. C — 設定画面の情報構造と操作性
- MainActivity.ktの設定項目を実際の機能別に整理（ニュース表示、天気・雨予報、ランチャー、更新間隔・更新操作、診断）。既存選択肢、既定値、保存動作、既存日本語ラベルの意味を維持。1画面でのスクロールを基本として必要な見出し/説明/余白/セクションを整える。新しい設定項目を追加しない。見やすさ・操作性を重視し、過度な装飾を避ける。ダーク/ライト、狭幅、文字拡大、日本語長文対応。
- 初期FlowでWidgetSettings()を仮表示しているため読み込み中にユーザーが既存設定を上書きできないか調査。必要なら読込中/読込失敗/表示可能状態を明示し、実値読込前の変更を防ぐ。固定地域入力を未保存編集中に他の設定更新・画面回転で消さない（必要に応じrememberSaveable）、明示保存でのみ変更。連打/連続設定変更で古い選択が最新値を上書きしないよう検証。checkbox/radio/labelを一貫した操作にし、適切なtouch targetと読み上げラベルを付ける。
- 位置情報権限状態がrememberで初期化されたまま、アプリ復帰時のOS設定変更が反映されない点 (R-026 P2仮説) を調査。lifecycle復帰時の再確認、許可/拒否/概略のみ/取消/固定地域での挙動を正しく表示。許可済みでも現在地取得成功を保証しない。許可されていない場合は固定地域を選べる。新権限・背景位置追加なし。
- 固定地域の保存結果、launcher slot保存拒否、更新予約失敗、ネットワークなし、Widget未配置時の操作結果を利用者へ明確に示す。既存コードはupdateLauncherAppSlotsのBooleanを無視する経路あり (R-027 P3)。失敗時に成功表示しない、既存値を壊さない。アプリ未配置時の手動更新は現行仕様を調査し、利用者の明示操作以外の不要バックグラウンド処理を発生させない。固定地域queryを勝手に外部へ送らない。
- 位置/雨予報の説明を実装と一致させる。Yahoo opt-in、座標送信、約15分間隔、WorkManagerの実行時刻非保証、10分設定と実定期15分以上の違いを正確に伝える。更新状態リセットは設定やcacheを消去する機能と誤解させない。必要なら確認/説明を改善し、新たな破壊操作は作らない。

## 5. D — 表示状態・アクセシビリティ・性能
- UI表示モデルを純粋関数として整理し、実Compose/Glanceから同じ判断を利用（プレビュー用の偽ロジック禁止）。既存表示動作を壊さず、UI用と診断用の情報を分離。メインスレッド上のloadLauncherAppOptions/PackageManager処理と再composeの繰り返しを確認し、必要な場合は既存coroutinesで非同期化。アプリ一覧・shortcutの再読込、エラー、ライフサイクルを考慮。外部アクセスを増加させない。
- テーマの色/文字サイズ/余白・階層、コントラスト（通常文字4.5:1を目安、大きな文字3:1、操作要素等も確認）、タップ領域（設定画面は48dp目安）を確認。Widgetの限られた寸法とGlanceの実制約を明示し、ニュース領域と操作性を両立できる最小修正。色だけに頼らない状態文言。読み上げ・文字拡大・フォーカスの実機未確認は残す。
- API26〜35で利用可能な公開APIか確認。res変更する場合は日本語文字・エスケープ・参照・既存resource互換を確認。新規permissionや依存の導入禁止。外部URL起動、Yahooアプリfallback、今日は何の日、launcher action、manual refreshの既存動作を回帰確認。
- 次回の個別Widget設定への分離設計はWIDGET-INSTANCE-DESIGN.mdの方針を参照。今回個別設定を実装せず、必要なら新規設計補足文書に記録する。

## 6. E — 検証とUI品質確認
- Batch04のtools/compile-batch04-android-sources.shを利用。全製品Kotlinソースと全既存250 tests＋新規回帰を実行。基準再実行、各指摘の失敗再現→修正後成功、変更箇所とテスト対応を記録。実API35 android.jarと実cached AAR/JAR、Kotlin/Compose/serialization compilerを使用。既存テスト削除・弱体化・skip禁止。実機でなくても表示状態/計画/保存/文字切り詰め/色計算などの純粋ロジックを実製品でテスト。
- artifact manifestは欠落した要求版を最高キャッシュ版に置き換えた残件あり。実Gradle要求版との差分一覧を記録し、既存キャッシュで一致できる範囲を改善。勝手に製品依存を変更しない。Gradle resolved graphの検証とは区別。既知socket制限が変化した根拠がなければ再試行しない。BuildConfig placeholderは実値/署名検証ではない。
- Android実機/emulator、利用可能な正規のCompose preview/レンダリング環境があれば現行と変更後を同一条件で比較し、標準/最小/リサイズ/文字拡大/雨/長文/複数配置/エラー/明暗テーマを代表状態で実際に確認する。環境利用不可なら静的レイアウト計算、表示状態テスト、設計図/画面構成表を記録し、実表示確認と区別する。偽スクリーンショットやHTML mockを実画面の証拠としない。画像を登録する場合は実取得の証拠のみ、秘密/位置/個人情報を含めない。
- 全Gradle test、Lint、APK、signing、Android provider、実機更新、TalkBack、ランチャー固有挙動、実通信・消費電力は未実施なら明記し、Batch06の総合検証項目へ引き継ぐ。検証不能な変更は登録せず、依存する変更も除外。全ソースcompile/対象回帰合格を登録条件とする。

## 7. F — 完了・登録
- BATCH-05-REPORT.mdにA〜F、R-022〜027（新規追加はR-028以降）、事実/仮説、再現前後、変更内容、UI変更前後の構成・サイズ・主要状態・アクセシビリティ確認、テスト件数/コマンド/対象、残余リスク、モデル設定、基準/指示commitとblob、セルフレビューを記録。未対応の理由を明確にする。
- 元blob/基準tree、最新remote HEAD、workflowの有無を確認。検証済みコードと完成報告を単一の整合commitにして通常gitまたは正規connectorの期待SHA付き非force ref更新で登録。既存報告/設定/Widget metadata/署名維持。空ファイル仮登録/force/途中状態禁止。登録後remote HEAD/親/全差分/既存報告保持/Actions履歴を照合。登録不能でもローカル実装・検証結果と差分を提出。
- 次回Batch06は既存機能の総合回帰・実機/ビルド検証の準備と残件修正。新機能は別指示。完了後ChatGPTレビュー待ちで停止。
