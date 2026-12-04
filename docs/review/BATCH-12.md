# Batch 12 — 追加機能の最終段階・残件修正・総合検証準備
作成日: 2026-12-04
作業基準 renewal/develop: c5382c24cfce9e44bfa339b14a7568a8b4c3aad4
唯一の入口: review/instructions/docs/review/BATCH-12.md
必須参照: BATCH-10-11.md (commit 6b6ef79c9f974703ee13630a8da7a07762361586、blob fbc0fb77563e679979209106ed325770a614594e)、BATCH-08-09.md、BATCH-00以降の共通方針。本書の基準・範囲・順序を優先。旧Batchを再実行しない。
前回成果: BATCH-10-11-REPORT/DESIGN/VALIDATION-PLAN.md。36製品source/35 test classes/363 tests成功はCodex報告。条件付き受理。正式Gradle/Lint/APK/署名/実機/実WorkManager/実API未確認。配布許可ではない。

## 1. 作業方針・制約
- A〜Fを一括実行し、内部の段階ごとにユーザー確認を求めない。既存残件修正、気象警報、設定バックアップ/復元、節約モードの調査・実装可能性判断・安全な実装・検証・独立レビュー・指摘修正、最終総合検証の準備まで行う。根拠や権限の不足で一機能がブロックされても独立項目を継続する。設計だけで完了としないが、未検証・契約未確認・権限未承認の機能を公開しない。
- 開始時に本書path/commit/blob、基準HEAD/tree、作業場所・既存差分を照合。隔離作業treeを使用、既存dirty checkoutと未コミット変更を保護。GPT-6 Luna軽原則、品質上不可欠な局所のみ上位モデル、6.1 Terra上限（別途ユーザー明示指定を除く）。モデル/推論強度確認不能は断定せず記録。
- 現行4x2/min250x110dp/resize両方向/SizeMode.Exact、基本階層、ニュース領域、3〜8件、従来style/タップ/launcher/今日は何の日/配置、applicationId、署名、既存設定を維持。追加機能は明示opt-in初期OFF。OFF時追加通信・周期workゼロ。関連Kotlin/UI resource/test/tools/新規設計・検証・報告文書のみ変更可。Manifest/provider metadata/権限/Gradle依存/version/署名変更は別途明示承認が必要。main/指示branch/過去報告/既存PR変更、Actions起動、PR作成、merge/release/配布、利用者端末操作、本番API通信禁止。
- POST_NOTIFICATIONSは未承認。通知機能を無断実装・公開しない。別途明示許可が得られた場合だけ、追加権限の最小差分、Android版別permission/channel、初期OFF、拒否時正常動作、event重複抑止/静穏時間/期限/遅延を検証する。通知がブロックされても表示・設定・他機能の作業は進める。

## 2. A — R-061〜066と既存回帰の修正
- R-061 P2: MainActivity.kt:870〜907の管理履歴一覧がtake(20)に固定。300件保存可能なのに21件目以降は参照/解除/記事を開く導線なし。保存済み/未読/全記事の表示切替、検索またはpaging等のboundedな全件アクセス、既存の安全なURL起動経路、明示した保存/解除/既読変更結果を追加。保存済み全件にアクセスでき、容量超過を理由に無断削除しない。実際に開ける操作と履歴状態を接続。履歴空、破損、保存上限、リンク起動失敗を検証。
- R-062 P2: MainActivity.kt:697〜720では入力時のscope/expected identityではなく、coroutine開始後にcurrentSettingsForWidgetを読み直してexpectedIncarnation/Revisionとするため古い操作を新しい個別recordへ適用し得る。LaunchedEffectで別の保存emissionが未保存keywordを上書きする経路、連続操作で古いpayloadが新しい値を上書きする経路、未捕捉例外、古いメッセージも調査。対象scopeと画面が読み込んだincarnation/revisionを操作開始時に固定、live ID・世代を検証、必要な直列化/typed result/dirty入力保護。共通と個別、削除/再利用、対象切替、連続操作、保存失敗、回転・復帰を本番経路とテストで確認。
- R-063 P2: YWidget.kt:748〜767のOpenUrlActionは履歴へ既読を記録するが更新結果を確認せずsafeUpdateAll等で即時表示更新していない。記事openの失敗時、履歴保存失敗、取消、無効設定でも従来のURL起動を妨げないこと。既読の意味（開く操作の成功/試行）を仕様として明示し、リンク起動とローカル保存結果を区別。成功した履歴変更は関連Widgetへ再描画し、未読のみ表示/NEWが即反映。再描画のためネットワーク通信を増やさない。管理画面の既読変更もBoolean/例外を無視しない。
- R-064 P2: NewsManagement.kt:64〜66、WidgetPreferences.kt:899〜906、WidgetInstanceConfig.kt:110〜115,148〜155。parserはカンマ/改行を区切り、20件にtruncateするが保存はISO controlで改行拒否、共通では件数上限が不統一、個別ではraw split件数。カンマ/改行を許容するかカンマのみに統一するか実UIの案内と設計を一致させる。正規化済み重複除去後の上限20件・文字数/byte・不正controlを単一validatorで共通/個別/restoreに適用、無言truncateしない。境界/全角/空白/重複/Unicode/未知値を検証。既存正常値を保全。
- R-065 要調査: RefreshWorker.executeWeatherRefreshのmanualInvocation/force、weather+forecastのowner単位完了判定、forecastRetryPendingの組合せで部分成功後に成功済みcurrent/forecastまで再取得する可能性。手動要求のサービス別・物理key別永続進捗、due、retry/最大attempt/上限繰越を同じ本番ロジックで検証。必要な場合のみ最小修正。manual forceの意味を維持、成功済み部分はretryでは不要再取得せず、失敗した予報だけ正しく終端。OFF時通信ゼロ、ON/OFF混在・同地域・異地域・権限失効・中断・保存/ACK失敗・最大3attemptを確認。
- R-066 要調査: NewsManagement.kt:35〜61,95〜141のhistory decode/encode/ingest/bound、WidgetPreferences.kt:161〜168,844〜867,899〜978。TTLと新着状態が再取得/時刻逆行/長期不使用/再有効化で不自然に復活・失われないか、全実配置のeffective opt-in需要がなくてもcommon値/旧recordで履歴更新を継続しないか、TTL/容量整理のタイミング、title/control/URL異常で次回decode拒否、savedの保持・上限拒否を調査。OFFで履歴を増やさない・既存保存済みを無断消さない。壊れた管理storeでRSS保存や通常表示を止めない。必要なら明示的な履歴削除（保存記事は別確認）、修復・再有効化の案内を提供。未知schemaは自動上書きしない。
- R-055〜060およびR-049〜054を回帰。特に同じ地域名でも実座標変更、位置権限、期限/予報時刻、雨のunknown、共有cache、detailのscope、最小間隔、全配置削除と再配置、既存tapを確認。追加IDはR-067以降。各指摘について確認済み/仮説を区別、再現前後の実証、実本番呼出元とテストを報告。

## 3. B — 気象警報（利用条件と安全性を確認できる範囲）
- 日本の気象庁など公的・公式な提供元の仕様/配信条件/著作権・帰属表示/更新頻度/利用制限/地域コード対応/取消・訂正を確認しURL・確認日・根拠を記録。一般公開Webページの内部JSON等を正式な利用保証のあるAPIと見なさない。継続的な自動取得、キャッシュ、アプリ表示に適合する公開仕様・条件が確認できない場合、新規API通信/スクレイピング/不確かな警報判定は実装公開しない。根拠ある公式警報ページへの明示リンクを代替として検討。ユーザーが押して公式情報を確認する導線と自動取得/警報表示を区別。実API通信、課金、APIキー取得、サービス契約、追加権限禁止。
- 安全に実装可能な場合のみ初期OFFの警報表示。対象地域の行政区域/警報発表単位への対応が確定した場合だけ表示、位置座標や地域名から曖昧な警報を断定しない。発表元/発表時刻/対象地域/有効・解除/訂正/取得時刻/未取得・期限切れ・取得失敗を区別。特別警報/警報/注意報の正式名称を改変しない。降雨予報から公的警報を独自生成しない。「情報なし」と「警報なし」は区別。既存Widgetの最小領域に詰め込まず、詳細画面・公式情報確認を優先。災害時の唯一の情報源・確実な速報性・通知到達を保証しない。
- 既存の共有取得・設定scope・位置permission・世代・bounded HTTP/parser/cache/due/retry/取消に接続し、同じ地域の重複通信防止、OFF時通信なし、固定地域と現在地混在、地域変更、警報解除、欠測/異常type/未知コード/古い・未来時刻、データ量/配信遅延/全削除をfixture検証。新規取得の必要性と通信予算が確認できない場合はOFFのまま未実装として記録する（利用不能な設定UIは作らない）。

## 4. C — 手動設定バックアップ・復元
- Android既存Storage Access Frameworkのユーザー明示操作（ACTION_CREATE_DOCUMENT/OPEN_DOCUMENTまたはActivity Result契約）によるローカル設定export/importを基本とする。クラウド自動同期/端末内全データ取得/追加ストレージ権限/allowBackup変更なし。ユーザーが選択した出力先にのみ書く。共有やアップロードを無断実行しない。
- 対象は必要な共通設定（カテゴリ/件数/style/間隔/天気mode/地域検索語/雨・予報・ニュース管理の設定/keyword/launcher/節約設定等）および個別設定profile。位置座標・現在地・キャッシュ・診断・世代・pending queue・ID・incarnation・署名鍵・credential・履歴・閲覧URL/保存記事は既定export対象外。地域検索語/keyword/launcherに個人情報が含まれ得ることを操作前に明示。アプリの設定値を壊さない。保存記事のexportが必要なら別途承認事項とする。
- versioned JSONの明示schema、strict allowlist、件数/byte/depth/文字/URL等上限、入力ストリームbounded、完全検証してから適用。未知schema/壊れた値/過大/重複/未来version/欠落/不正type/制御文字/途中IOエラーは変更せず拒否。既存旧schemaは根拠ある互換migrationのみ許可。入力の実体からアプリの内部generation/ID/実座標/worker/credentialを上書きしない。
- import前に変更対象の概要/差分と影響を表示し明示確認。共通設定のみの復元を安全な既定選択とし、個別profileは現時点のlive Widgetにユーザーが対応付ける。別端末のIDをそのまま復元しない。適用時は実scope/incarnation/revision再確認、原子的なDataStore transaction、失敗時現状維持、成功後のみ適切なcache invalidation/scheduler reconcile/描画。保存と予約・描画の成否を分離する。既存個別record/保存済み記事の勝手な全削除や移行を行わない。
- 1ファイルのexport→parse→preview→confirm→applyの本番処理をテストし、通常/古い形式/異常/容量/取消/入力途中/同時設定変更/複数Widget/復元後の再起動/個別マッピング、失敗時一切変更なしを確認。実端末ファイルpicker/DocumentProvider未検証なら明記。利用者ファイルへ実書き出ししない（隔離fixtureのみ）。

## 5. D — 節約モード
- 初期OFF、既存の更新間隔と設定値を保持する。利用者が有効化した場合だけ、非緊急の定期取得について既存共有due plannerを使って実効間隔を延長、同一key取得のcoalescing、不要な位置解決/Geocoder/再描画/ネットワークを削減。例として15/30/60分をより長い周期へ変更する設計を比較し、採用値/根拠/利用者への表示を明記。ユーザーが既定設定で使用している手動更新を抑止しない。通常の更新をOFFへ戻した際は設定値を復元し必要な再予約。設定の希望値と実効間隔を区別。WorkManagerの実行精度は保証しない。
- 雨・気象警報等、鮮度が重要なopt-in機能を黙って弱めない。節約により遅延する場合は明示選択・鮮度表示を用い、警報・雨の正確性/速報性を断定しない。既存雨の約15分周期と期限・8地域capを原則保持。手動/定期/retry/上限/queue/再起動/省電力OS制約、同keyの複数Widget（短い通常需要を損なわない）、OFF/ON切替、未配置、旧設定と互換性をテスト。追加の常時workerや監視/permission/foreground serviceなし。
- 実APIや電池を測定していないので削減率を保証しない。fake clock・production plannerで24hの定期取得予定回数/実fixture fetch数を条件付きで比較し、既存更新・手動要求・失敗復旧・表示が維持されることを確認。

## 6. E — 全体統合・検証・独立レビューと引継ぎ準備
- 基準36 source/35 classes/363 testsの全suiteを既存tools/compile-batch04-android-sources.shで再確認。各段階で関連回帰/結合fixture、最後に全製品source/全既存+新規testをコンパイル・実行。既存テスト削除/skip/弱体化禁止。実SDK35 stub/キャッシュ依存/compiler pluginと正式Gradleとの差、コマンド/件数/exit code、diff --checkを記録。既知Gradle socket制約が変化した証拠がない場合は無駄な再試行/回避をしない。実WorkManager/Glance/Android/Gradle/Lint/APK/署名/実API未実施を明示。正規隔離環境で可能な検証だけ実施する。
- 実コードと実DataStoreを通すA〜Dの回帰/結合テスト。既存機能OFF時同等、全scope/旧設定/上限/期限/失敗/取消/位置permission/ネットワーク/URL/インテント/保存復元/表示/最小Widget/ユーザーデータ保護を確認。独立レビューは新機能の品質と実際の本番呼出元、権限・API条件、backupの原子的適用、既読/履歴/節約設定の競合を重点に、発見した問題を自律修正して再検証する。未解決重大指摘は明示し完了扱いにしない。新機能を無理に公開しない。
- Batch13でローカルへ渡せるよう、正確な対象commit、Windows手順、既存Gradle Wrapper/JDK/SDK/依存/署名条件、testDebugUnitTest/lintRelease/assembleRelease/signingReport、APKのSHA256/署名確認、既存インストールとの更新互換性、旧データ保持・複数Widget・サイズ・権限・実WorkManager・実API・アクセシビリティ・性能の実機確認項目を整理。既存docs/RELEASE.mdのmain取得/アンインストール例をそのまま使わない。新規handoff文書に安全な代替を記載する。実機確認・APK生成・インストール・配布・releaseはこのBatchでは実行しない。署名キー取得/生成/変更/アップロード禁止。

## 7. F — 完了報告・登録
- 新規BATCH-12-REPORT.md/DESIGN.md/VALIDATION-PLAN.md、必要ならLOCAL-HANDOFF-PREP.mdを作成。基準SHA/tree、本書commit/blob、Aの各R-IDの再現/原因/修正/実経路/検証、B〜Dの実装可否・根拠URL・条件・制約・未実装理由/承認事項、設定schema/移行・容量/通信回数、全test/独立レビュー、正式build/実機/実API・ライセンス残件、モデル/環境制約を明記。過去報告書を変更しない。通知・気象警報が実装できない場合は未実装とし、他成果の完成を妨げない。
- 最新remote HEAD/基準tree/元blob/全差分/workflow自動起動リスクを照合。検証済みの整合した完成差分と新規文書のみを期待SHA付きnon-forceでrenewal/developへ登録。途中状態・force・無関係変更・旧報告上書き禁止。登録後HEAD/親/tree/差分/Actions履歴を照合し正確な40桁SHAを報告。報告書の登録確認だけの追加commit不要。中断時成果保全。Batch13への自動着手、ローカルCodexへの移行、APK配布は行わずChatGPTレビュー待ちで停止。
