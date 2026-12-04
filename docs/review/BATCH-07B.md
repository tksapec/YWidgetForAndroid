# Batch 07B — 共有取得の整合性確立・天気/雨予報/更新間隔の個別化
作成日: 2026-12-04
作業基準 renewal/develop: adca5be5f8c3742e013c87e95f4b89428f528f0f
前回指示: BATCH-07A.md commit 14b564cb393546c0fe1d4a1e42f11d329a2f00fe, blob f59aa3670cab92231f17feca179355de66795ccf
参照: BATCH-07A-REPORT/DESIGN/VALIDATION-PLAN.md, BATCH-07-DESIGN.md, WIDGET-INSTANCE-DESIGN.md, BATCH-06-VALIDATION-PLAN.md
共通方針: BATCH-00〜07Aを継承。本書が今回の範囲・優先順位・合格条件を定める。Batch07A条件付き受理。個別ニュース/表示設定は本番に接続済み。26製品Kotlin source/29 classes/285 tests成功はCodex報告。Gradle/実Android/WorkManager/Glance/外部API/APK/署名未確認。リリース許可ではない。

## 1. 作業方式・制約・今回の完了目標
- 大きめのBatchとしてA〜Fの調査・設計・実装・検証・独立レビュー・指摘修正を一括実施。個々の内部段階でユーザー承認を待たない。GPT-6 Luna軽を原則、不可欠な局所のみ上位モデル、6.1 Terra上限（ユーザー指定を除く）。実モデル/推論強度を確認不能でも停止せず記録する。
- まずAの既存共有ニュース取得と表示の重大な不整合を修正し、実Worker/Trigger/Action/UIから同じ本番plannerとrepositoryを利用する状態を完成させる。その基盤上にB〜Dの地域別天気・雨予報・更新間隔を実装。天気→雨→間隔の順に依存関係を解決し、内部回帰を通してから次に進む。設計のみで停止しない。前回同様、検証済みで独立して完結する機能は登録可。未完成の個別設定を公開しない。ブロック時は実コードで試した経路・失敗の根拠・必要な最小変更を示す。
- 指定基準treeを正規connector/Gitで隔離作業場所に再構成し一致確認。既存dirty checkoutを保護。製品Kotlin、必要な設定UI resource（provider metadataを除く）、関連test、検証tools、新規設計/検証/報告文書のみ変更可。現行4x2、250x110dp、縦横resize、SizeMode.Exact、基本階層、ニュース領域、3〜8件、既存タップ/配置、32dp refresh、120dp以下のspacing、applicationId/署名を維持。Manifest/権限/依存/Gradle/version変更、外部サービス追加、main/既存報告/指示branch/PR変更、Actions起動、PR作成、merge、release、配布禁止。外部API実通信と利用者実端末操作禁止。
- 個別設定はopt-in。既存/新規Widgetは共通mode。07Aで既に個別化したWidgetのニュース/件数/style/launcher設定を維持し、追加する天気/雨/間隔は初期値として従来の共通値を継承する。既存ユーザーの個別recordの追加項目をいきなり異なる既定値にしない。共通へ戻す時も個別値を保持。UIで個別化の意味と対象を明示する。

## 2. A — Batch07A独立レビュー指摘（優先）
### R-037 P2: 定期更新の入口がグローバルdue判定のまま
- RefreshTriggerWorker.kt:16付近、RefreshWorker.kt:678〜709。doWork内でplanSharedNewsCategoriesを使用する一方、trigger/予約前のisRefreshDueはグローバルなnewsUpdatedAt/interval/flagsを見る。共通または他カテゴリの新しい時刻によって、個別カテゴリが古い/未取得/再試行対象でも実行入口でskipされ得る。scheduledTickのlastRefreshStartedAt条件に依存する経路も含めて再現。実配置・effective設定・key別状態から単一のdue plannerを使い、trigger/予約/実行で同じ規則。global timestampをkey別鮮度の代理にしない。未配置時の天気だけ実行する経路も防ぐ。
### R-038 P2: 個別Widgetの更新結果に他カテゴリのglobal状態が残る
- WidgetPreferences.settingsFlowForWidget:99〜135はnews/時刻/errorを差し替えるが、common.copyにrefreshQueued/newsRefreshing/pendingNewsRetryCategories/pendingNewsFailureCategories/lastRefreshResult/Message等が残る。YWidget.statusText/widgetFooterStatus/emptyNewsTextがそれらを優先するため、無関係なWidgetの失敗/中断/更新成功を表示する。選択keyに関連する状態だけで実表示/診断を合成し、共通天気/雨は実際に適用される場合だけ関連づける。選択カテゴリの一つが未取得なのに別カテゴリの成功時刻だけで全体fresh扱いしない。A成功/B失敗、A更新中/B正常、A再試行/B完了、欠落key/全失敗/旧データ/時刻逆行をテスト。
### R-039 P2: 手動更新が他Widgetの要求を取消する
- RefreshWorker.enqueueImmediateForWidget:669〜699は単一unique workをREPLACEし、global世代を進めて旧retryをclearする。異なるWidgetが連続で更新した場合に前の要求/未完了keyが失われる。targetWidgetIdだけでは再配置/同一ID再利用/設定変更後の要求identityが保証されない。明示手動要求を永続的なbounded pending set（request key/対象revision・incarnation/force意図等）として扱い、同じkeyはcoalesce、異なるkeyは保持する。単一coordinatorの実行中/予約中/再試行中の追加要求を消さず処理する。既存WorkManager制約とsingle periodicを維持。enqueueの競合/完了直前に追加された要求/プロセス停止/取消/上限/旧worker inputを実repositoryとfake executorで再現。REPLACEによる全要求消失を避ける。旧世代結果は新しい設定や別keyに反映しない。
### R-040 P2: 旧共通互換cacheのカテゴリ漏れと旧記事残留
- WidgetPreferences.saveNewsCategoryResults:149〜193は全recordsの記事を旧newsJsonに投影し、全recordのmax timestamp/error/retryを旧共通値に保存。currentSettings()・旧版読み出しには個別カテゴリも混入する。projectNewsForCategories:131〜148はuncategorized旧記事を共通へ常時追加。全共通選択カテゴリ正常取得後の置換契約（R-022）と不整合。共有cacheの実データは保持しつつ、旧キーは共通選択カテゴリだけの互換projectionと関連状態で更新する。全選択カテゴリ成功時のカテゴリ不明旧記事の終了、部分失敗時だけ必要な旧cache保持を検証。共通設定変更/個別のみ配置/旧versionからの読出しでも不要カテゴリを漏らさない。
### R-041 P2仮説: 設定scope切替と遅延操作の競合
- MainActivity.kt:selectedWidgetIdとselectedSettingsFlow.collectAsStateWithLifecycle、saveInstanceConfig、onPersonalizationChanged/CategorySelectorを確認。flow切替直後に旧scopeのLoaded値が残る場合、選択IDだけ新しくなり旧画面の操作を別IDに適用し得る。読み出し結果にscope/ID/incarnationを含め、対象一致まで編集不可。操作開始時のscope/所有権を固定し、保存前にlive IDとrevision/incarnationを照合。古いoperation messageやcallbackが新画面を更新しない。未知record/削除/再利用/復帰/回転/例外を再現。onPersonalizationChangedの未捕捉DataStore例外も処理する。初回opt-inと既存record更新の比較条件を分離し、旧incarnation指定で消失recordを再生成しない。
### R-042 P2: cache上限・保存失敗・retryの整合
- NewsCategoryCache.boundNewsCategoryCache:102〜129は件数配分だけ行い、encodeNewsCategoryCacheは5MiB超過時に全保存拒否する。記事のUTF-8/JSONエスケープ後サイズとrecord overhead、複数カテゴリ、全成功/部分成功を含め、件数+byte予算内で適切な記事を残す。無制限parseやbyte上限緩和は禁止。正常な新規結果を全喪失させず、失敗時は旧cache保持と正しいerrorを表示。共有cache保存失敗時にsaveNewsErrorがlegacyのみ更新してscoped表示に出ない経路、category cache retryPendingと旧retry codecの二重状態、unknown schema/read-only fallbackを調査。各keyの状態に単一の権威を設け、永続化不能時に成功時刻/成功状態を進めない。既存保存形式・旧キー互換と安全上限を維持する。
- Aの各指摘は実コードで再現→修正→テスト。R-001〜036の既存回帰を維持。上記のうち仮説と明示した事項は再現結果により判断。追加IDはR-043以降。

## 3. B — 地域別設定・共有天気取得の実装
- 07AのWidgetInstanceConfigEnvelope schema1を読み続け、追加項目の明示的な互換decode/migrationを実装。初回個別weather/interval有効化時に共通値をsnapshot（旧個別recordは新項目未設定=共通継承）。個別設定で天気モードDisabled/Current/Fixed、固定地域入力、雨opt-in、interval 10/15/30/60分を扱う。保存recordは設定のみ。取得結果/解決済み位置の由来・鮮度/error/retry/状態は別bounded repository。未知schema/破損は読取り安全fallback/書込み拒否、無断全消去なし。旧共通キー/types/defaults、v1/v2 retry、07A schema1と既存config値、incarnation/revision、64 record/128KiB等の安全予算を維持し、新項目による上限設計と移行テストを明示する。
- 実取得条件を分離: Fixedの正規化queryはGeocoder解決用key、weather/rainの取得共有は実解決座標・provider/単位/実条件のcanonical keyで判断。文字列地域名の一致だけで別地点を混同しない。異なる精度を根拠なく丸めない。座標の有限性/範囲/±180などの扱いを既存方針と整合させる。keyの衝突を検証し、work名・ログ・診断にquery/座標/Client IDを出さない。不透明IDを使用。位置解決失敗や地域切替時に旧地域の結果を新地域に表示しない。固定地域の解決結果はqueryと設定revisionに結びつける。
- 現在地取得は権限と有効時刻を確認した上で同一取得を共有。位置cacheと通信直前権限確認、権限取消時の旧位置送信/表示・進行中結果の扱いを調査。現在地だけ無効にし固定地域のcache/更新を壊さない。背景位置権限追加なし。共通と個別の同じ実地点なら共有、別地点なら別cache/時刻/エラー/再試行。Open-Meteoの現行HTTP安全性・時刻窓・単位/気温妥当性・timeoutを維持。
- 実WeatherClientとWorker/coordinatorの本番経路へ接続。個別設定だけ追加して従来global weatherへ保存することは禁止。Aのrequest key別状態・pending/retry/coalescingを拡張する。旧共通weather keysは共通実要求の互換projectionのみ更新。未使用時追加通信/追加定期workゼロ。キャッシュ容量、TTL、eviction（使用中key優先・非参照/古いものの扱い）、同時実行数・時間budget・失敗分離を定義。変更/削除後の旧結果が別地域へ反映されない。
- 2Widget同実座標→fake fetch 1回、別地点→各1回/各結果、同名別座標、現在地+固定、片方Disabled、権限取消、途中地域変更/削除/再追加、片方failure/retry、cache異常/上限、共通互換を実repository+production coordinatorでテスト。

## 4. C — Yahoo雨予報の要求別取得・期限
- 明示opt-inした配置Widgetのみを需要とする。共通opt-inを継承している場合と個別明示値を区別し、無効な天気modeや現在地権限取消時に送信しない。既存9地点probe・約15分周期・鮮度/観測/予報判定・threshold/expiry・時刻基準を維持。既存の雨警報を別地点に流用しない。
- 実際のprobe条件が同一の要求は共有。異なる地点はkey別cache/警報/エラー/retry/expiry。現在地変動・地域切替・disabled時の旧結果を防止。共通雨の旧キーには共通要求の互換projectionだけを書き込む。RainAlertWorker/RainAlertExpiryWorker（実際のclass名確認）とsetup/手動更新/描画を本番key別経路へ接続。既存の単一periodic rain workを維持し、期限再計算/最短必要expiry・取消・参照者の残存を扱う。旧雨workerとの二重送信を防止。
- 公式Yahoo仕様/利用条件/既存docsのquota根拠を確認可能な範囲で照合。異なる実地点数に応じた最大リクエスト数と公平な上限/throttleを設計。9地点の意味、1回最大地点数、15分周期と手動更新/リトライを含む予算を記載。契約上の上限が不明なら不明と明記し、無制限の複数地点を許可しない。新規課金/サービス/認証変更は禁止。予算超過時は利用者に明確な状態を示す。1日/時間等の具体数値はAPI根拠か明示的な保守的アプリ制限として記載。
- 同一点2Widget、別地点、opt-in mixed、無効/削除/権限取消、期限切れ、部分probe失敗、手動・定期競合、上限を実repositoryとfake fetchで検証。旧世代の雨警報やexpiryが新しい地点の警報を消さない。

## 5. D — 個別更新間隔・UI・生命周期統合
- 設定間隔10/15/30/60分をWidget単位に保持し、同一request keyに複数参照者がいる場合は最短の必要間隔で取得し共有結果を利用（長い間隔のWidgetの表示に早い新結果が反映される設計を明示）。異なるkeyは個々のdue判定、成功/失敗/retryを持つ。15分以上のWorkManager periodic制約、実行時刻非保証、既存3attempt/backoffを維持。雨は従来15分目安で独立。不要な定期workを増やさず、共通のみの場合は従来設定のscheduleと通信回数を維持。手動更新は対象scopeの要求のみを強制し、重複keyをcoalesceする。全Widgetなしならwork停止。設定変更時に計画を再構成し、古いpending/retryを別設定へ流用しない。
- MainActivityの対象選択で個別weather/rain/intervalを編集できるようにする。共通設定と個別化した項目、継承/個別値、opt-in/復帰を明確に表示。読み込み・保存・予約・描画結果のscopeを一致させ、未保存入力・古いcallbackを保護。グローバル保存への誤書込みを防止。Glance提供時は実IDのeffective設定とkey別projectionを使う。ウィジェット上に新しい常時ボタンやIDを増やさない。サイズ/ニュース領域/既存タップ・文字/雨表示を維持。新機能の編集項目は実保存・取得・描画・復旧まで成立したものだけ公開。
- onDeleted/onDisabled/onUpdate/boot/package replaced/time change/permission revoke/復帰/初回配置を同じreconcileで扱う。live ID/revision/incarnation/参照要求を新しく取得し、削除されたkeyのみ取消、他参照者を巻き込まない。最終削除→再配置競合・旧work・遅延callbackを検証。既存共通modeと個別mode混在で二重通信禁止。

## 6. E — 検証・独立レビュー・完了条件
- tools/compile-batch04-android-sources.shで基準26製品source/29 classes/285 testsを再実行、全変更後は新source/testも含む全suiteを実行。実SDK35 stub/キャッシュ実依存/Kotlin2.0.21/serialization/Compose pluginを使い、source/class検出漏れを確認。既存テスト削除/skip/弱体化禁止。script/依存差異の限界を記録。既知socket制限に変化なければGradle再試行しない。Gradle実task/正式依存graph/Lint/APK/署名/実Android実機/実API未実施を明記。
- 単なるplannerの集合テストだけでは不十分。実DataStore repository + 本番の実行coordinator（fetch/clock/WorkManager予約等の境界のみfake）で、入口→要求選択→fetch呼出→保存→projection→再試行/終了→再起動を通す結合テストを作成する。実Worker/Trigger/UIが同じhelperを利用していることをコードで確認。共通のみ、A/Bカテゴリ部分重複、別地域、同地域、異なる間隔、opt-in混在、手動連打、途中追加要求、全失敗/部分失敗、cache上限・保存失敗、取消/再起動/旧schema/旧worker/削除再追加/権限取消を網羅。fake呼出回数、各keyの状態と各Widgetの表示値の期待/実値を記録。実WorkManager/Glance動作と同一視しない。
- AのR-037〜042を優先し、基盤・ニュースの合格後にB〜Dを拡張する。すべての変更は実ソースcompile/全回帰/関連結合テスト/差分レビューが必要。独立レビューの具体指摘は修正・再検証。合格判定を(1)ニュース共有取得とscope分離 (2)天気地域 (3)雨予報 (4)更新間隔 (5)設定/表示/ライフサイクルの各閉じた機能単位で記録。未完了機能は公開せず、検証済みで独立して成立した実装を登録可。大きい既知設計課題だけを理由とした設計書のみ提出は禁止。重大未検証リスクや実機試験待ちは隠さない。正規隔離emulator/fixture環境が利用可能なら実Android統合を行う。実外部API/ユーザー端末/署名変更は行わない。

## 7. F — 完了・登録
- 新規BATCH-07B-DESIGN.md/VALIDATION-PLAN.md/REPORT.mdにA〜F、R-037〜042及び追加ID、基準/指示commit/blob、実装した本番経路、schema移行、key・状態・所有権、容量/通信予算、各scopeのUI/設定、結合テスト呼出回数/件数/コマンド/exit code、レビュー指摘と修正、未達/制約/モデルを記録。07A設計を繰り返すだけにしない。実測でない値を明示する。
- 基準tree/元blob/最新remote HEAD/全差分/workflow自動起動リスクを確認し、検証済み整合変更と完成文書のみを単一commitに登録。期待SHA付きnon-force更新。旧キー・旧報告・metadata/署名・既存checkout保持。空ファイル/途中状態/force禁止。登録後remote HEAD/親/tree/差分/Actions履歴を照合し正しい40桁SHAを報告。中断時は成果物を保持して安全に再開。登録できなくても差分と検証結果を提出。
- Batch08（時間別/週間予報）には自動着手しない。ChatGPTレビュー待ちで停止。
