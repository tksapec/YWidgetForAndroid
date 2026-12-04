# Batch 13 — Cloud最終総合レビュー・修正・引継ぎ判定
作成日: 2026-12-05
唯一の作業入口: review/instructions:docs/review/BATCH-13.md
作業基準: renewal/develop 020244658368ff210b40bde2741c24bca1e1d302
基準tree: d1b2e0411490dcb2374be6981e1e98eb7f7f6105、追跡blob 139件（取得した完全treeで再確認）
main維持基準: 7e6923a989c2543a4afdd0e93bdc6a60714e3b31
必須参照: BATCH-12.md (commit 4dbc134d932f6febbaf25b0425d730dbe71b4183 / blob a61b8909738f64c13c2559ab531984e6e1137081)、BATCH-00〜12、各REPORT/DESIGN/VALIDATION-PLAN、LOCAL-HANDOFF-PREP.md。本書が今回の作業範囲・優先順位を定める。過去Batchを再実行しない。
前回成果: 38製品Kotlin source、38 test classes、376 tests成功（Codex報告）。正式Gradle/Lint/APK/署名/実Android/SAF/WorkManager/外部API未検証。Batch12条件付き受理。これは完成版配布やローカル移行の許可ではない。

## 1. 作業原則と禁止事項
- 本BatchでCloudで実行可能な全作業を終える。新機能の追加は凍結。既存機能と追加済み機能の仕様適合・信頼性・安全性・保守性・互換性の総合監査、具体的な修正、全検証、独立再レビュー、引継ぎ判定を一括実施する。内部工程でユーザー承認を求めず、軽微な問題で停止しない。検証不能な項目は正直に残し、実行可能な別作業を進める。
- 原則GPT-6 Luna・低（軽）。品質上不可欠な局所だけ上位モデル、6.1 Terra消費レート上限（ユーザー明示例外を除く）。使用したモデル・推論強度・変更理由を確認可能な範囲で記録。環境から確認できない場合は推測しない。独立レビューは実際に利用可能なレビュー手段で実施、別担当が利用不能なら自分の別観点レビューと区別する。利用可能な専門手順/レビューpluginを用いる場合は実際に利用した手順を記録。
- 開始時に指示書path/commit/blob、最新remote HEAD、基準commitの実tree、全追跡ファイルのpath/mode/blob SHA/sizeを照合。隔離作業treeを用い既存dirty checkout・未コミット変更を保護。GitHub connectorの取得/登録サイズ制限を考慮し、特にWidgetPreferences.kt（基準blob ee3c67ee981b489634f1f26e73819ea15cfcb79f、123168 bytes）とWidgetPreferencesTest.kt（331be8cfb08f6d3a3028126f968006c8ab0060dc、131230 bytes）をbyte完全性確認。省略/切断されたファイルでレビューや修正を行わない。全ファイルのGit blob hashを計算して照合。転送不一致時は原因を確認して正規のblob取得/登録手段で修復し再検証。
- 4x2/min250x110dp/縦横resize/SizeMode.Exact、ニュース領域/3〜8件、既存style/タップ/launcher/今日は何の日、Widget配置・設定・applicationId・署名を維持。追加済みopt-in機能は初期OFF・OFF時追加通信/定期workなしを維持。既存ユーザー設定/履歴/ブックマークを無断消去しない。不要な全面書換え、過剰抽象化、依存更新は禁止。
- main・指示branch・既存報告書・既存PRを変更しない。Manifest/provider metadata/権限/Gradle設定・依存/version/署名の変更は別途ユーザー明示承認が必要。GitHub Actions、PR作成、merge/release、APK配布、利用者端末操作、実API通信、ローカルCodex移行禁止。POST_NOTIFICATIONSは未承認、通知実装なし。気象警報自動取得も未実装、公式リンク維持。制約回避・鍵取得/生成/変更/転送・秘密値の報告書転載禁止。

## 2. A — 追加指摘 R-067〜071を先に修正
- R-067 P2: WidgetPreferences.kt:995〜1023は個別recordのnullable overrideを共通値で補完してSettingsBackupProfileへ保存、:1077〜1106は復元時すべて具体値をoverrideへ設定。従来共通設定を継承していた項目まで固定化される。Disabled/Currentの固定地域検索語や無効化中の個別recordの保持方針も確認。versioned backup形式で継承/明示値を識別し、既存v1バックアップの読込互換を確保（v1の消失済み継承情報を推測して復元しない、実際の仕様を案内）。新形式で明示的に継承を維持し、復元後の共通変更に追従することを実DataStoreで確認。共通/個別/継承混在、無効化中の設定、別ID割当、未割当profile、再起動を検証。バックアップへ座標/履歴/ID/incarnation/revision/認証情報を追加しない。
- R-068 P2: WidgetPreferences.saveNewsCategoryResults:846〜855 activeWidgetIds非空かつcommon.newsManagementEnabledでtrueとなり、全live個別Widgetのoverrideがfalseでも履歴更新する。実配置IDごとにeffective opt-inを評価し、少なくとも一つ有効な需要がある場合だけ履歴を更新する。共通のみ、全個別OFF、混在、継承null、無効record、旧ID、全削除、再有効化、壊れた履歴storeの本番保存/表示を検証。記事履歴がOFFでも通常RSS/cache/取得/記事起動を維持する。可能なら管理を有効にしていないカテゴリの記事まで記録する必要性も評価し、過剰な履歴収集を防止。
- R-069 P2: MainActivity.kt:810〜828 String(bytes, UTF_8)は不正UTF-8を置換して受理し得る。SettingsBackup.kt:97〜107はbyte上限とkotlinx serializationのstrict設定のみで深さ/重複key等の拒否を保証していない。既存bounded JSON処理を活用し、入力stream上限、厳密UTF-8 decode、最大depth/要素数、重複JSON key/未知key/型/必須field/欠落/過大/途中IOを検証。未知schemaの無断上書きなし、異常データ時に既存設定一切変更なし。encode/decodeの対称性、正常v1、新版、Unicode境界、深いJSON/重複key、不正byte、巨大入力をテスト。SAFのreadが0を返す場合の無限loop、部分書込/取消、例外のUI表示もレビュー。実SAF未確認は明記。
- R-070 P2要調査: currentWidgetBackupSnapshot:1033〜1043がrecordとsettingsを別々のDataStore snapshotから取得、MainActivity:831〜836で複数scopeを別snapshotから取得、:955〜969で一部baseline/assignmentをcoroutine開始後に取得。previewの値とexpected identityが一致しない可能性、二重import/confirm、対象削除・再配置/設定変更の競合を再現。単一snapshotから共通/個別profile+expected identityを取得、操作開始時にpayload/割当/baselineを固定、apply前のlive IDとrevision確認、共通設定A→B→Aを含む更新世代、原子transaction、旧操作結果のscope guardを必要な範囲で改善。全項目のrestoreに既存の設定更新と同じ無効化・再予約・履歴初期化（news opt-in初回baseline）・設定投影を適用。共通地域変更や同地域の座標再解決、雨enable変更、非割当個別継承、既存キャッシュ/queue/保存履歴を確認。意図しないキャッシュ・履歴消去は禁止。restore後の予約と描画成否を分離し、実行結果のBooleanを無視しない。
- R-071 P2要調査: 節約モードのeffective intervalをperiodic scheduler、Trigger/Worker入口、news planner、current/forecast due、retry判定、UI鮮度に一貫して使うか検証。変更後の予約失敗/復帰/更新間隔10→20分（WorkManager最短15分）、同一keyの複数Widget、手動更新、最大retry、長時間retryで成功済みkeyが通常dueになった場合、未実行地域繰越、未取得/期限切れ、雨の周期維持をテスト。shouldForceWeatherDemand/shouldForceForecastDemandのforce抑止だけで成功済み部分の再取得防止が成立するか調査（必要な修正のみ）。OFF時従来の取得回数/設定を維持。fake clockで24h比較、実電池測定ではない。
- R-001〜066の全指摘を過去報告と現在実装で再評価し、追加IDはR-072以降。上記の仮説は再現結果で確定。既知の未達/実機依存を修正済みと混同しない。

## 3. B — 全追跡ファイルの総合監査（省略禁止）
- 基準treeの139 blobを全件列挙し、path/mode/blob SHA/byte size/種別/確認範囲/根拠/判定/指摘ID/未確認理由を監査台帳にする。全テキスト実内容を省略なく確認。binary/resourceは形式・size・hash・参照先・用途・可能な視覚確認を行い、ソースレビューとは区別。過去報告/README/CHANGELOG/RELEASE/各手順・設定・スクリプト・テスト・資産も対象。秘密値を転載しない。単なるファイル名確認で確認済みにしない。未取得・内容切断がある場合は未確認扱いにする。
- 監査を複数観点で行う。①仕様/互換性・既存機能と追加機能・設定schema/移行・release契約 ②全データフロー・実Worker/Trigger/Action/SAF/Activity/Glanceからの接続 ③非同期/世代/所有権/排他/再試行/取消/終了/プロセス停止/再起動/上限繰越/ライフサイクル ④外部入力・HTTP/XML/JSON/URL/Intent/permission/ログ/プライバシー・cache安全性・credential/ライセンス ⑤UI/UX/表示/最小サイズ/アクセシビリティ・長文/明暗/空/エラー/既読・詳細遷移 ⑥性能/通信量/メモリ/ディスク/多配置 ⑦テスト品質/検証スクリプト/依存/SDK/正式ビルド/署名/引継ぎ文書。各観点で具体的なファイル・関数・行・再現条件・影響・修正案・確認結果を記録。
- 独立レビュー担当は基準全体と修正後の全体を対象にする。変更差分だけの再レビューで最終合格としない。実際に閲覧したファイルと根拠を記録し、各指摘について修正→関連試験→再確認を行う。未解決P0/P1/P2を残したままCloud完了/ローカル引継ぎ可能と判定しない。誤検出は根拠で棄却し、再現不能は未確認とする。P3は必要性・回帰リスクで判断。大規模リファクタは行わず、必要最小限の修正をまとめる。単なる周回数・件数稼ぎを目的にしない。

## 4. C — Cloud検証の完遂
- 基準の38製品source/38 test classes/376 testsを固定treeから実行する。tools/compile-batch04-android-sources.shが実ソース/全testを漏れなく検出するか、前回の13 core+25 Android依存、依存代替/SDK35 stub/BuildConfig/コンパイラpluginを照合。今回変更後は全対象を再compile/全回帰。既存テスト削除/skip/弱体化禁止。追加した再現/境界/失敗テストを含める。正確なコマンド、exit code、件数、失敗原因、実行環境・依存相違を記録。基準/最終のgit diff --check、git status、tree/blob SHAを照合。
- 本番DataStoreと実製品関数を通す結合fixtureを重視。fakeはHTTP/clock/location/scheduler/外部起動/通知等の境界に限定。重要組合せ: 共通のみ/個別/継承/全無効、複数地域/同地点共有、初回/移行/restore、ニュース/天気/forecast/雨、手動/定期/節約/連続操作、部分成功/失敗/最大retry/延期、取消/再起動/削除再追加/permission、未知schema/異常入力/保存失敗/容量。OFF時通信・追跡なし、scope間の誤表示なし、保存結果とACK整合、既存Widgetの正常動作をテスト。実AndroidのWorkManager/Glance/SAF/Intentライフサイクルと同一視しない。
- 正式Gradle task（testDebugUnitTest/lintRelease/assembleRelease/signingReport）は、既知socket制約が変化した根拠があり正規に実行可能な場合のみ、既存署名/依存設定を変更せず実行できる範囲で行う。無駄な再試行・制約回避禁止。現行署名の不一致/秘密鍵取得・生成・変更が必要ならその試験を行わない。APK配布/実端末操作なし。利用可能な正規隔離emulator/fixtureがあれば実Android確認可、なければ実行不能根拠を記録。実API通信なし。Actionsでの代替禁止。
- 配布条件を整理する。Open-Meteo利用条件/CC BY 4.0帰属表示、Yahoo RSS/YOLP利用条件、気象庁リンク・第三者ライセンス、Android権限/位置情報/履歴/SAF、依存・署名・更新互換性を現行実装・公式根拠と照合。確認不能な条件を許諾済みとしない。必要な表示/文書の最小修正は行うが、公開配布・契約・追加権限は承認待ち。

## 5. D — ローカル移行前の最終ゲートと成果物
- 新規 docs/review/BATCH-13-REPORT.md、FINAL-AUDIT-INVENTORY.md（またはCSV、全path/blob/確認状態/根拠）、FINAL-REVIEW-FINDINGS.md、FINAL-CLOUD-VALIDATION.md、FINAL-LOCAL-HANDOFF.mdを作成。過去報告を上書きしない。全件台帳のpath/blob照合結果、各R-IDの修正前後根拠・試験・未達、全体監査/独立レビュー範囲、基準/最終tree、差分、環境、検証コマンド/結果・モデルを記録。修正後treeの新規/変更blobも台帳に反映、最終対象が正確に特定できるようにする（自己参照する報告文書はその生成時点の区別を明記、最終commit SHAは登録後報告で確定）。実機のみの課題とCloudで解消可能な課題を区別する。
- FINAL-LOCAL-HANDOFFには承認後だけ実行するWindows手順・対象固定SHAの確認方法・既存checkout保護・JDK/SDK/Wrapper・正しいPowerShell .\gradlew.bat コマンド・正式Gradle task/Lint/assembleRelease/signingReport・APK実path/sha256/apksigner・既存インストール署名との互換・既存データ保持・SAF/Glance/WorkManager/実API/アクセシビリティ/性能のチェックリストを整理。旧RELEASE.mdのmain取得/アンインストール例を採用しない。端末更新/外部APIは別途承認後、署名不一致なら更新しない。既存鍵を共有・変更・新規生成せず、未確認APKを配布しない。通知・自動気象警報は未実装、利用条件未確定は残件として明示。
- 判定を明確に: A=Cloudで追加修正/検証が必要、B=Cloud実施可能範囲を完了しユーザーのローカル移行承認待ち（正式ビルド・実機未検証の留保つき）、C=重大な前提/権限/仕様の承認待ち。Bは全ファイル監査完了、重大ロジック不具合なし、全compile/全test合格、独立レビュー指摘解消、登録された製品blobと検証済みblobの全件一致を条件とする。残件がある場合にBを強制しない。完成版・リリース可という表現は使わない。
- 最新remote HEAD/基準tree/元blob/全差分/workflow自動起動要因を確認。検証済みの整合変更と完成新規文書のみを期待SHA付きnon-forceでrenewal/developへ登録。変更不要なファイルは触らない。大容量含む全製品/テスト/設定のremote blobを検証済みtreeと一致確認（不一致なら完成報告禁止、正規手順で修復・再検証）。登録後HEAD/親/tree/差分/Actions履歴、mainと指示branch不変、PRなしを確認。SHAは40桁で報告。報告登録確認だけの追加commit不要。中断時成果を保全。
- 全結果をChatGPTに報告し停止。ユーザーの明示承認前にローカルCodexへの引継ぎ・実端末操作・APK配布・main統合を行わない。
