# Batch 10・11 統合 — 天気・降雨の残件、ニュース管理、表示・プレビュー改善
作成日: 2026-12-04
作業基準 renewal/develop: c12b12a76ee57bd104e85cc99a2b5db56b8a3e0a
唯一の入口: review/instructions/docs/review/BATCH-10-11.md
必須参照: BATCH-08-09.md (commit 6388844eb1dd32cf76d128abc43b5532a462d27f, blob 056adbd62fcd5b10f2c52c8f0c8eadb548af05b1), BATCH-07D.mdおよびBATCH-00〜09の共通方針。今回の基準SHA・範囲・順序は本書優先。旧Batchを再実行しない。
前回成果: BATCH-08-09-REPORT/DESIGN/VALIDATION-PLAN.md。基準713a4a6から実装a6b161f55dec8e0cc08983255e258123c4b83ca0と報告修正c12b12a6の2commit、21path、34製品source/34 test classes/347 tests成功（Codex報告）。通知は権限承認待ちで未実装。正式Gradle/Lint/APK/署名/実Android/WorkManager/実API未確認。条件付き受理、配布許可ではない。

## 1. 一括実施・制約
- ユーザー希望によりA〜Eを一つの作業単位にする。基盤残件の再現・修正→ニュース機能→設定/表示/preview→統合検証→独立レビュー修正→登録。各内部段階でユーザー承認待ちにせず自律継続。依存する重大欠陥は先に解消し、独立項目は継続。未検証機能公開禁止。設計だけで終了せず本番実装を完成させる。
- 開始時本書path/commit/blobと最新remote HEADを照合・記録。指定基準treeを隔離作業場所に再構成、既存dirty checkout保護。GPT-6 Luna軽を原則、必要な局所のみ上位モデル、6.1 Terra上限（ユーザー別指定除く）。実モデル/強度/消費量確認不能は断定しない。
- 現行4x2/min250x110dp/両方向resize/SizeMode.Exact、基本階層、ニュース領域、3〜8件、現行style/タップ/launcher/今日は何の日/配置、applicationId/署名/旧設定維持。既存の操作を既定状態で変更しない。追加機能は明示opt-in初期OFF、OFF時追加通信・周期workゼロ。関連Kotlin/UI resource/tests/tools/新規文書のみ変更可。Manifest/provider metadata/権限/Gradle依存/version/署名変更は別途ユーザー明示承認が必要。main/指示branch/旧報告/既存PR変更、Actions起動、PR作成、merge/release/配布、利用者端末操作、本番外部API通信禁止。
- 通知機能は現状POST_NOTIFICATIONSなし、未承認のため引き続き実装・公開しない。別途明示承認が得られた場合のみ、許可範囲の最小Manifest差分・runtime permission/channel・opt-in・event dedup/静音/期限・拒否時正常動作・既存権限維持を実装検証する。未承認でも他の作業を完了する。Open-Meteo非商用条件/CC-BY表示、Yahooの利用条件・RSS再利用/保存/出典を公式資料で確認可能な範囲で確認。配布や商用適合を保証しない。著作権・保存条件不明なら本文/画像の取得保存を追加せず見出しとリンクの既存範囲で設計、必要なら機能制限を明記。

## 2. A — 前回追加指摘の修正
- R-055 P2: WidgetPreferences.kt:869〜889 pruneWidgetInstanceConfigsはweather bindingsのrequestKeyだけをkeysに入れ、forecastRequestKeyで参照されるresultを削除する。既存配置reconcile/復帰/削除で正常forecastを失う。current/forecast両参照を一貫して保持、非参照のみ整理。保存上限・eviction・全削除と再配置・旧schema・shared key・OFF→ONを実DataStoreで検証。boundedWeatherCacheがbyte上限で必要resultを落としたのに成功扱い/ACKする経路も再現・修正。
- R-056 P1/P2: RefreshWorker.executeWeatherRefresh:1180〜1235ではcurrent取得直前に位置permissionを確認するが、1310〜1355のforecast fetch前には同guardがない。Current位置解決後の権限取消で座標が追加予報APIへ送信され得る。forecast ownerの有効性/opt-in/permissionを実送信直前に確認、Currentのみの無権限要求を止め、同地点Fixedの正当な需要は維持。forecast loopの取消cleanup、設定変更と旧結果commit、manual retry/region cap/永続progress・cache保存/ACKの整合を実本番関数で検証。位置情報のログ露出禁止。UIは権限取消後のCurrent詳細表示を適切に無効化。R-049/050の設定fingerprintに解決座標が含まれ、初回共通GeocoderでsaveFixedLocationが座標を書いた直後に旧fingerprintでmark/saveを拒否し得る経路(RefreshWorker:636〜673,1107〜1121)も調査・修正。実設定の変更と正当な座標解決を区別。fake targetだけで共通位置解決保存の副作用を省略しない。
- R-057 P2: WidgetPreferences.settingsFlow:34〜35はdecodeCommonSettingsを直接使用、予報/timelineはsettingsFlowForWidget:198〜231にだけ投影。MainActivity:154〜165は共通設定のときsettingsFlowを使用するため共通詳細画面に予報/雨時系列が出ない。共通scopeとWidget scopeの同一snapshot projection、保存前のraw common設定読出しとUI表示を分離。YWidget.WeatherText:257〜268はMainActivityを起動するだけで実Widget IDも詳細画面指定もない。対象Widgetの天気/雨詳細へ直接遷移（valid live ID+scopeを確認、不正/削除済みintentは安全に設定画面へ戻す）、onCreate/onNewIntent/再起動/回転/対象切替で誤地域を表示しない。新規常時Widgetボタンなし。
- R-058 P2: executeWeatherRefresh:1107〜1134 common owner集約でfirst.settingsのintervalを残すため、同ownerの30/60分の順序で短い必要間隔を失う。currentの最短interval、forecast ON consumerのみの最短intervalを区別、Widget順に依存しない。forecast-only失敗/再試行がcurrent成功に埋もれないか、due入口にforecast未取得/期限/再試行が含まれるか、成功currentを失敗forecast retryで再取得しないかを確認。予報OFF consumerだけの要求では追加forecast送信ゼロ。実本番planner/queueとfixtureで2地点・共通/個別・ON/OFF・異間隔・部分失敗・最大attemptを検証。
- R-059 P2: RainAlert.kt:130〜165およびSharedRainCache.kt:151〜175の全地点時系列を時刻順にtakeLast(32)、さらに容量trimする処理により中心の観測/早い予報点を落とし、MainActivity:1070〜1113が「周辺に雨なし」と欠落データから断定し得る。中心時系列を優先保存し、周辺有雨の判定は全妥当データから別のbounded summary（unknown/あり/なし）で保持。欠落/間引き/未取得を0としない。古い予測時刻・時系列はalert level Noneのケースを含め期限/未来時刻を検証。stale時に通常のgraphや確定「雨なし」を表示しない。観測/予測、時刻/日付、mm/h、中心/周辺、降雨閾値、欠測を区別。
- R-060 P2要調査: WeatherForecastClient.parse:40〜84では時刻が正の過去データでも上限未来9日だけで受理し、配列長不一致/全項目欠測をfresh扱いし得る。API公式のforecast_hours/timeformat/timezone/daily date仕様（UTC/local offset、DSTを含む）と照合し、時刻の有効範囲・現在からの時間別表示・地域の日付・欠測/長さ・部分成功/異常type/最大データ・単位を明示。現在天気を壊さず、壊れた予報を正常fresh扱いしない。日付と天気コードの日本語表示/アイコン、適切な出典・更新時刻をUIへ追加。実API通信は不要。
- R-049〜054の回帰を維持。上記はコードで確認した不整合と仮説を区別し、実際の発生条件・修正前後のテストを記録。Aの重要なprivacy/地域誤表示/保存失敗/queue不整合を解消後、依存する機能へ進む。追加指摘はR-061以降。

## 3. B — Batch10 ニュースの新着・既読・キーワード管理
- 既存RSSのcategory cache、NewsItem(title,url,sourceCategoryName)、取得時刻と表示投影を維持し、記事identityは正規化の根拠を明示。URLを勝手に別記事と同一視しない（tracking parameter削除・redirect follow・本文取得の追加は禁止または根拠ある最小範囲）。同一記事が複数カテゴリ/Widgetに存在する場合は既読/保存状態を共有する設計を基本とし、カテゴリ/Widget固有の表示設定は分離。新着は既知articleとの比較に基づく表示上の新規で、RSS publication timestampがない場合に配信時刻を捏造しない。初回・upgradeで全記事を突然新着にしない。旧記事を再取得しただけで新着扱いに戻さない。
- 明示opt-inの新着表示（短い印・件数等、色だけに依存しない）、既読管理（記事リンクを開く操作により既読扱い、ユーザーが実際に記事を読んだことを保証しない。任意の既読/未読操作をアプリ側で提供）、未読のみ表示、キーワードフィルタ（含む/除外・複数・大文字小文字・全半角/Unicode normalizationの挙動明示、単純部分一致を基本として危険な任意regex禁止）、必要なら保存記事/ブックマーク（見出し・URL等の最小情報、規約許可範囲、明示保存/解除、本文/画像スクレイピングなし）。既存リンクを開く操作は維持。Widget内の読了操作追加でタップの意味やニュース領域を損なわない。
- キーワード・表示filter・新着表示の共通/個別設定と継承、旧record/default/schema互換を実装。既読/保存状態は共有、設定はscope別を原則。既存200件/5MiB、URL制限と重複排除・カテゴリ順・部分成功・失敗/古い記事保持を維持。表示filterはfetch後に適用し同一RSS要求を共有（キーワード別追加通信/周期処理なし）。0件時は「条件に一致する記事なし」と通信失敗/未取得を区別。フィルタを変更しても元cacheを消さない。新着/既読/保存を混同しない。表示上の新着は既読と独立した意味・保持期限を設計。
- 永続状態はbounded versioned envelope等で件数/bytes/TTL/削除・evictionを決め、ユーザーの保存記事は無断消去せず上限拒否を明示。記事identity衝突、UTF-8/JSON escaping/不正URL/長文/未知schema/壊れた値/同時更新/連続タップ/保存失敗、初回migration・再起動・履歴消去の明示操作をテスト。既存cache/旧keyを全消去しない。OFFなら履歴更新の必要性とプライバシーを検討し、不要な追跡をしない。外部へ閲覧履歴を送らない。
- 設定画面内にニュース管理/一覧（未読・保存・filter、状態変更、適用scopeの確認）を用意。Widgetの標準配置を保ち、設定OFFの通常表示は従来と同等。Glanceの実article click経路と本番repositoryを接続し、設定だけ/未使用helperだけで完了としない。実DataStore+本番planner/projection+fake fetch/launch境界で共通/個別/同記事重複・新着・既読・フィルタ・保存・失敗/回復/容量・旧版を回帰。

## 4. C — Batch11 表示・プレビュー・UI/UX
- 現行Compact/Standard/Large、表示件数、標準4x2/min250x110dp、縦横resize、ニュース領域・既存tap・launcher等を保つ。既存Widgetのlayout変更は必要最小限。新着/未読の表示はopt-in時のみ、短いlabel/indicatorと読み上げ可能な意味を設け、長タイトル/日本語・英語/emoji/結合文字/改行・文字倍率/狭い高さ/大画面/雨・天気ありなし/エラー/空状態の表示を確認。文字縮小で解決せず情報優先順位・省略・詳細画面を利用。最小サイズで不必要なheader/ボタン増加を禁止。
- 設定画面のプレビュー（共通/個別選択、現行表示件数/style、天気/雨/ニュース/フィルタ等を同じ本番projection/layout policyで反映）を追加。設定編集中のpreviewと保存済み実Widgetを区別し、preview操作が無断保存/通信/予約/実リンク起動をしない。fixtureは架空と明示、実cacheを使う場合もscopeと鮮度を表示。実Glanceの完全再現と主張しない。サイズ例は250x110dpと標準/大きめを用意、既存サイズ変更不可の方針を保つ。
- MainActivityの長い設定項目を読みやすく整理。共通/個別の対象、継承/個別設定、有効/無効、編集中/保存/予約/描画、エラー・ローディングを区別。対象切替時の古いcallback/未保存入力/回転/復帰/削除/同ID再利用/permissionを検証。天気/降雨の詳細画面の遷移と日本語の表示もR-057/059/060に従い修正。Material/Compose/Glance既存依存のみ、追加依存は無断導入しない。contrast、48dp設定操作領域、読み上げ順/description、色のみ表示をレビュー。実機なしは静的/fixture/実表示の違いを明記。
- 一覧/previewが巨大JSON再decode・全Widget再描画・不要schedule/追加ネットワークを発生させない。保存/re-renderを関連scopeに限定可能な範囲で改善し、現行更新の正確性優先。既存操作を壊さない。UI追加の各項目は保存・表示・再起動・失敗まで接続できるもののみ公開。

## 5. D — 統合品質・検証・独立レビュー
- 基準34製品Kotlin source/34 test classes/347 testsをtools/compile-batch04-android-sources.shで再確認。A→B→Cの関連テスト後に全source/全既存+新規suiteを実行、検出漏れなし、既存削除/skip/弱体化禁止。実SDK35 stub/キャッシュ依存/コンパイラpluginの限界・コマンド/件数/exit code記録。Gradle実行制約が変わった根拠なしなら無駄な再試行不要。正規環境で可能なら実Android/WorkManager/Glance fixture検証、未実施明示。外部API実通信/利用者端末操作/制約回避禁止。
- 必須結合: Aの指摘ごとの再現→修正、共通/個別ownerと予報/雨の表示、権限/世代/TTL/prune/queue/上限、Bの取得→保存→既読/新着/フィルタ/保存→投影→再起動/リンク、Cのscope切替/preview/表示policy/既存tap。OFF時追加通信/履歴/周期work、既存設定、サイズ、ニュース取得・天気・雨・launcher・更新状態を確認。実装から呼ばれる本番関数を使いfakeは境界限定。画像/スクショがない場合は未確認とする。
- 独立レビューでAのP1/P2・新機能の実接続/永続/プライバシー/条件・cache/URL/設定競合/サイズを検証し指摘修正後に全回帰。具体的再現とテスト値を記録。既存347件成功やP1/P2なし報告だけで合格にしない。通知権限・API利用条件・実機/正式ビルド/署名の残課題を残す。

## 6. E — 報告と登録
- 新規BATCH-10-11-REPORT.md、DESIGN.md、VALIDATION-PLAN.mdを作成。基準SHA/tree、開始時確認した本書commit/blob、AのR-055〜060/追加IDと前後再現、B/Cの実装/未実装・設計理由/本番呼出元/設定・schema/上限/著作権・出典・通信量、全テスト/コマンド/件数/exit code、独立レビュー修正、通知承認事項、実機/正式Gradle/署名/実API制約、モデルを記録。旧報告書を変更しない。実機の画面を見たと断定しない。
- 最新HEAD/元blob/基準tree/全差分/workflow有無を照合し、完成した検証済み整合差分と新規報告を期待SHA付きnon-forceでrenewal/developへ登録。登録前に報告書内容を確定し、登録結果は最終メッセージに記載（報告更新だけの追加commit不要）。登録後HEAD/親/tree/差分/Actions履歴を確認し40桁SHAを報告。中断時保全。独立した完成部分だけ登録なら未達を明記。Batch12（気象警報・バックアップ・節約モード）には自動着手せずChatGPTレビュー待ちで停止。
