# Batch 07 — 個別ウィジェット設定・共有キャッシュ・複数地域の総合実装
作成日: 2026-12-04
製品基準 renewal/develop: cbb64f9c9f59e5534ec7c47ba03eb7fc3349b45a
製品原点 main: 7e6923a989c2543a4afdd0e93bdc6a60714e3b31
前回報告: docs/review/BATCH-06-REPORT.md / BATCH-06-VALIDATION-PLAN.md
設計参考: docs/review/WIDGET-INSTANCE-DESIGN.md
共通方針: BATCH-00.md、BATCH-01.md第1A節、BATCH-02〜06.mdを継承。本書が今回の許可範囲と条件を優先的に定める。Batch06は条件付き受理。全24製品Kotlin source/27 test classes/277 tests成功はCodex報告。Gradle/実Android provider/実機/APK/署名未確認。今回は新機能開発を許可するがリリース許可ではない。

## 1. 作業方式・制約
- A〜Gを大きめの単位で調査・設計・実装・検証・セルフレビュー・指摘修正まで一括実施。GPT-6 Luna、通常軽を優先。品質確保に不可欠な範囲のみ上位モデル可、6.1 Terra上限維持（ユーザー別指定を除く）。実モデル/推論強度確認不能のみでは停止しない。独立項目は一部ブロックでも継続。内部の小段階ごとに利用者の承認を求めない。
- 指定基準treeを隔離作業場所に再構成し全差分/元blobを照合。元dirty checkoutを変更・退避・削除しない。前回の正規connector手順を利用可。実装/検証とremote登録条件を分離する。
- 現行標準4x2、minWidth250dp/minHeight110dp、両方向resize、SizeMode.Exact、既存基本階層とニュース領域、3〜8件選択、タップ、既存配置、applicationId/署名を維持。メタデータ、Manifest、権限、Gradle/依存/version、既存報告、main、指示branch、PR #4は変更禁止。既存MainActivity内の設定対象選択を利用し、providerのconfigure変更や再配置を要求しない。Actions起動、PR新規作成、merge、release、公開/配布禁止。
- 変更許可範囲: product Kotlin（data/network/work/widget/MainActivity等）、必要なUI resource（provider metadata等は除外）、新規/既存関連テスト、検証tools、新規設計/検証文書とBATCH-07-REPORT.md。今回の目的は個別設定、共有取得、複数地域まで。時間別/週間天気、雨通知・グラフ、既読/ブックマーク、新規情報源、バックアップ/新レイアウトは後続。
- 個別設定は明示的なopt-in（Widgetごと）。全既存・新規Widgetの初期状態は従来の共通設定に従う。未使用時は追加通信、追加定期work、不要な大規模保存を発生させない。既存の共通設定を変更すれば共通モードの全Widgetに反映される挙動を維持。個別モードへの初回切替時のみ現在の共通設定を複製し、以降は独立。新しい共通設定をカスタマイズ済みWidgetへ勝手に上書きしない。共通モードへ戻す際の意味（個別設定の保持/再有効時の扱い）を明示し、ユーザー値を無断で消さない。これは設計文書の一律snapshot案に対する後方互換優先の変更。新しい設計文書に差異と理由を記録する。

## 2. A — 既存回帰の残件（先に対応）
- R-033 (P2): MainActivity.kt:540-552付近の固定地域保存callbackはmessage.startsWith("固定地域を保存")で成功判定するため、失敗文言「固定地域を保存できませんでした」もtrueとなる。保存失敗時に未保存入力のedited flagが解除される。保存の成否と予約/描画結果を型付き結果で区別。保存中に別の入力へ変更/別Widgetへ切替した場合、古いcallbackで新しい入力や状態を上書きしない。実際の製品helperによる回帰テスト。
- R-034 (P2仮説): CategorySelectorのremember(selected)とoptimistic state、非同期保存callback、複数操作の完了順が競合する可能性。中間のDataStore emissionや古い失敗callbackで新しい選択を戻さない。操作ID/対象scopeを明示、変更操作を適切な単位で直列化、最後の1カテゴリ維持、選択対象切替時の古い結果の排除をテスト。その他設定（雨enable/disable、地域、interval、launcher）も同様に確認。
- R-035 (P2仮説): WidgetRefreshSetupWorkerの配置数取得→cancelAll→clearRefreshStateの間に再配置された場合の競合、および削除が一部Widgetのみのときのイベント経路を確認。新設の配置reconcileに統合し、最新の配置を再確認して必要workを復旧。旧世代の結果を新Widget/新設定に書き込まない。
- R-028〜032の回帰維持。特にWorkManager retryとプロセス中断、markRunning前後、保存済みretry対象と未完了service flag、上限、no-op、世代ガードを新スコープでも維持。実OS試験は未実施なら残す。検証計画の旧基準SHAは今回の新規計画で正しい対象commitに更新（既存報告を変更しない）。R-005〜009等の未対応を解決済みとしない。

## 3. B — 設定スコープ・永続化・互換性
- 現行WidgetSettingsとWidgetPreferencesの全設定/キャッシュ/状態キーを棚卸しし、設定と取得結果を分離する。Widget IDはAppWidgetManagerの実IDを使用し、GlanceIdの公開APIによる変換を確認。配置順/表示位置/文字列hashをIDとして使わない。復元ID/re-add/ID再利用、削除イベント遅延、プロセス再起動を考慮する。
- 個別設定項目: ニュースカテゴリ、表示件数、表示スタイル、更新間隔、天気モード（無効/現在地/固定地域）、固定地域入力/解決結果、雨opt-in、launcher shortcut。設定recordと取得結果/時刻/diagnosticsを分離し、schema version、上限、型/入力検証、原子的保存、個別のgeneration/revisionを設計。現行設定キー名/型/既定値/旧JSON/v1-v2 retryと旧worker入力は保持し、破壊的migration/全初期化禁止。新規キーは限定し、DataStoreインスタンスを同一ファイルに重複生成しない。旧値はrollback源として保存。
- migrationはlazy/idempotent/一度のみ複製。共通モードのWidgetは従来値を直接利用できること。個別modeを有効にした場合も、過去のcacheは条件が一致するもののみ利用し、他地域の天気を表示しない。保存失敗、壊れた個別record、未知schema、上限超過、空/不正ID時は安全に共通値または明示エラーへ（未知データを無断上書きしない）。有効化/無効化/設定変更をatomicにし、個別設定とwork generationが不整合にならないようにする。
- record数/データ量は実際の配置数と妥当な安全上限に基づく。上限を超えても既存の正常設定を削除しない。削除済みIDのrecord cleanupは最新の実配置確認と直列化を行い、re-add/restoreに耐える。OS/launcherから復元されるIDの扱いはAndroid API資料・実依存と照合。バックアップ/復元のOS動作を未確認で保証しない。
- rollback: 個別設定を使用しない従来コードで既存共通設定が読み出せることを確認。旧版APKへのdowngrade自体は署名/version制約があり保証しない。個別データを利用者に無断で旧版へ移行しない。

## 4. C — 共有キャッシュ・複数地域・通信効率
- 共通modeのみでは従来の正常動作を維持する。個別modeと混在時、同一カテゴリ/同一実取得条件を共有する。ニュースはカテゴリ単位のcache/成功時刻/エラー/retryと表示projectionを分離。現行200件/5MiBの防御を緩めず、カテゴリごと上限と全体予算を設定し理由を示す。複数カテゴリ同一URL、全成功置換、部分成功保持、旧sourceなし、カテゴリ順・表示件数、既存キャッシュ安全性を保持。旧グローバルcacheからの再利用は帰属・取得条件が判明する範囲に限定。
- 天気の共有request keyは実際の取得条件（現在地/固定地域の解決済み座標、必要に応じprovider/単位等）。文字列地域名だけや曖昧な丸めで別地点を同一扱いしない。固定地域名のGeocoder結果が未解決/失敗なら旧地域データを新地域として表示しない。現在地取得は権限と鮮度を確認して共有し、権限取消時には現在地要求だけを停止し固定地域への影響を避ける。座標/地域名/credentialをwork名・ログ・診断へ露出しない。不透明なrequest identifierと衝突検証を使用。
- Yahoo雨は既存opt-in条件・9地点・15分目安・観測/予報の鮮度/期限/level・送信制限を維持。同じ実probe条件は共有、異なる地域は分離。雨opt-inなしのWidgetのために新規雨要求を発生させない。共通cacheがある場合も個別のopt-inなしでは表示しない。現行API仕様/利用条件/上限について公式資料を確認可能な範囲で調査し、複数地域の呼出量とquota予算を設計。確認不能な契約・無制限pollingを前提にしない。増加を抑える上限・throttling・明示的な状態/説明を用意し、課金/新規アカウント/新APIは利用しない。実API通信禁止。
- 共有結果の有効期限はrequest key単位で管理し、Widgetごとに更新間隔/表示状態を判定。最短必要周期を共有する場合の意味と制約を説明。ある地点/カテゴリの失敗が別地点のcache/時刻/diagnosticsを汚染しない。成功データは同じrequest keyの利用者へ再利用可。単一のbounded fetch coordinator/同時実行上限、memory/disk上限、取消と世代/キーの整合、再起動・旧キャッシュ破損を検証。API負荷増加の理論値とfake呼出回数を比較し、実測していない消費電力削減率は断定しない。

## 5. D — WorkManager・ライフサイクル・更新経路の統合
- BATCH-04の設計文書をもとに、共通/個別混在で全live Widgetの要求を算出・重複排除。WorkManagerの既存unique work/periodic trigger/cleanup/rain/expiryの経路を棚卸しし、旧workが新状態を壊さない移行・reconcileを設計。新しいWidgetごとに全サービスの同じ定期workを増やさない。10分設定は実定期15分以上の現行制約維持、正確な実行時刻は保証しない。最大3attempt/既存backoff、offline、部分成功、旧generation/retry、プロセス停止、取消・再登録を守る。
- 手動更新のタップは対象Widgetの設定スコープを反映し、同一要求を共有する他Widgetにも正常結果を反映可。共通モードの手動更新は従来同等。異なる固定地域や無関係なカテゴリを無条件に再取得しない。設定画面からの手動更新は現在選択している対象を明示。Widgetなしの不要通信禁止。既存の無効機能を起動しない。
- widget追加/一部削除/最終削除/再配置/boot/package replaced/time change/permission取消/設定切替を全実経路からreconcile。最新実配置、要求key、generation/revisionを再確認。共有要求の参照者が残る限り取消しない。最終削除時は不要workをawait取消、必要なら再配置を検知し復旧。古いcallbackが削除済み/新規IDを誤更新しない。既存の正常キャッシュを無断で全消去しない。
- 旧実装を残す場合の分岐と責務を明確化し、旧workerと新workerが二重に同じAPIへ送信しないことを確認。切替・migrationの完全性を保証できない場合は個別機能を利用者に公開しない。既存の共通modeだけを有効にして検証済み基盤を登録する選択は可だが、死んだコード/未完成UI/未検証workerを登録しない。

## 6. E — 設定画面とWidget表示
- 現行MainActivityの設定画面に「共通設定」「配置済みWidgetの個別設定」の明示的な対象選択を追加する。対象の識別は実IDと分かりやすい短いラベル、現在のカテゴリ/地域などの必要最小限の情報。配置されていないIDは選択不可。IDだけで位置を断定しない。個別modeのenable/共通に戻す操作の意味を説明する。新規Widgetは共通modeを初期値とし、既存の全共通設定UI/操作を維持。
- Glance provideGlance(context,id)から当該IDの設定と共有cache projectionを取得し、header/rain/news/footerの同じ階層を使う。ニュース領域を圧迫する常時ID表示や追加ボタンを作らない。32dp refreshと110〜120dpの余白調整、現行3〜8件、launcher、記事/Yahoo/今日は何の日、文字・色・エラー状態を維持する。必要な選択/設定はアプリ設定側で完結させる。
- 対象切替、未保存固定地域input、loading/error、保存成否、権限状態、連続操作、古いcallback、回転/復帰、削除済み選択、共通/個別modeの違いを明確にする。未保存値を勝手に別Widgetへ適用しない。表示/診断は選択scopeと一致。実機アクセシビリティ・文字倍率・サイズは未確認なら記載。実画面でないmockを検証済みとしない。

## 7. F — 検証と合格条件
- 既存tools/compile-batch04-android-sources.shを正規キャッシュで利用し、基準24 source/27 class/277 testsを再検証、変更後は全製品source・全既存test＋新規を実行。新規source/testが漏れないようscriptを必要最小限更新可。実依存、JDK17、SDK35、Kotlin/Compose/serialization plugin、classpath差異を記録。既存テスト削除/skip/弱体化禁止。Gradle cacheの依存差異とstub/BuildConfig placeholderの限界を維持。環境変化が確認された場合のみ通常Gradle test/lint/build/signingReportを実行。socket制約を迂回しない。外部API/実端末/署名変更/インストールは禁止。正規の隔離emulator/fixtureが利用可能なら実provider/WorkManager/Glanceの統合を実施。
- 必須回帰: (1) 既存DataStoreを保持するupgrade/共通モード/未使用時の追加work・通信ゼロ (2) 新Widget初期共通・個別化/共通復帰、ID間の設定独立/削除・再追加・復元・再起動 (3) A/B同カテゴリ・同地域→一回取得、別地域→別cache、部分重複カテゴリ、取得失敗隔離 (4) 現在地権限取消と固定地域への非影響、雨opt-inの混在、quota/上限/異常座標/時刻 (5) 設定変更途中の旧結果、手動・定期・retryの競合、最終削除と再配置、旧worker (6) 壊れたrecord/未知schema/保存失敗/容量境界、旧キー互換 (7) UI対象選択・callback整合、現行サイズ/ニュース・既存操作。実際の本番実装/helper/DataStoreをテストし、偽製品コードで代用しない。
- 個別化は設定保存・描画・取得・スケジュール・cleanup・失敗時復旧が一体で整合する場合のみ利用者に提供する。変更するすべての製品ソースを実コンパイルし対象テスト合格、全回帰合格、セルフレビューと独立レビューの指摘修正を条件にする。部分実装で混在状態を壊す場合は登録しない。検証済みで独立した共通mode回帰修正や基盤のみの登録は可、未実装/未公開項目を正確に報告する。実機でしか確認できない事項は残存リスク/総合試験計画に記載。

## 8. G — 登録・報告
- 新規 docs/review/BATCH-07-DESIGN.md に設定スコープ、schema/容量、migration/rollback、request key、cache共有、work ownership、API予算、状態遷移、UI対象選択、旧実装との共存/移行を整理。BATCH-07-REPORT.md にA〜G、R-033以降、実装/未実装、全テストの実行コマンド/対象/件数/exit code、取得回数比較、既存モード互換、実機計画、依存/環境、モデル/利用情報、セルフレビュー/独立レビューの指摘と修正を記録。Gradle、Lint、APK、署名、実機、実APIの未確認を明記。
- 基準tree・変更元blob・最新remote HEAD・workflow有無を照合し、完成した検証済み変更と報告書を単一commitとして正規Git/connectorで登録。期待SHA付き非force更新。既存報告/設定/metadata/署名保持。空ファイル/途中状態/force/無関係な変更禁止。登録後remote HEAD/親/tree/全差分/Actions履歴を照合し正しい40桁SHAを報告。登録処理中断時は成果物を保持し安全に再開可能な状態を記録。登録不能でも差分と検証結果を提出。
- Batch08以降へ自動着手しない。ChatGPTレビュー待ちで停止。
