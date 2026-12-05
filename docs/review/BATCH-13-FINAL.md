# Batch 13-FINAL — 最終Cloud残件修正・全製品コード監査完遂・引継ぎ再判定
作成日: 2026-12-05
基準 renewal/develop: e328459343468456e8ff13bba1cea7554441b663
基準tree: 59a0791f2c7170bcf85a7b91e581d48f0c8e8481
唯一の入口: review/instructions:docs/review/BATCH-13-FINAL.md
必須参照: BATCH-13.md (commit 82c3aedd56431da6f81434cfd6f7f0b031f1e72b / blob 1088cd01302d954e1b77ecf9a9cfdbe26737251b)、BATCH-00〜12の共通方針・報告、最新BATCH-13-REPORT/FINAL-AUDIT-INVENTORY.csv/FINAL-REVIEW-FINDINGS/FINAL-CLOUD-VALIDATION/FINAL-LOCAL-HANDOFF。基準は今回のSHAを優先。以前のBatchを再実行しない。
現状: 144追跡blob、37 unique製品Kotlin、38 test classes/385 tests成功、XML9解析はCodex報告。GitHub台帳照合は自己ハッシュを除く143件一致。main=7e6923a989c2543a4afdd0e93bdc6a60714e3b31。Cloud正式Gradleはwildcard IP制約で停止。前回の機能修正は維持するが、判定A（追加Cloud確認必要）。

## 1. 一括実施ルール
- ユーザー希望により以下の全作業を一回の指示で連続して完了させる。既存検証成果を再利用。A〜DをCodex内で自律実行し、重大な権限/仕様/安全上の判断以外で途中確認を求めない。問題発見→最小修正→関連回帰→独立再レビューを繰り返し、最後に全suite。Cloudで可能な修正/検証を残さない。既知環境制約だけを理由に他作業を停止しない。無理な合格判定はしない。
- GPT-6 Luna・低（軽）原則、不可欠な局所だけ上位モデル、6.1 Terra消費レート上限（ユーザー明示例外除く）。実モデル/推論強度/消費量確認不能は記録。実際に使える専門レビュー手順・独立レビューを使用し、使用の証拠を残す。独立レビュー担当が使えない場合は別観点の自己レビューと区別。
- 指定HEAD/tree/指示書commit/blob/全blobサイズとハッシュを照合し隔離作業treeを使用。既存dirty checkout保護。前回の転送不一致再発を防ぐ。4x2/min250x110dp/縦横resize/SizeMode.Exact、ニュース領域・既存機能/設定/配置/tap/署名/applicationIdを維持。新機能追加凍結。既存履歴/ブックマーク/設定を無断消去しない。不要な全面書換え・依存更新禁止。
- main/指示branch/過去報告・既存PR変更、Actions起動、PR作成、merge/release、APK配布、実端末操作、実API通信、ローカルCodex移行禁止。Manifest/provider/権限/Gradle依存/version/署名変更は別途承認。通知/自動警報取得は未実装のまま。鍵取得・生成・変更・転送、制約回避、秘密値転載禁止。

## 2. A — 具体的な追加指摘
- R-076 P2: SettingsBackup.kt:99〜117/163〜176/227〜258/263〜273/311〜314。MAX_SETTINGS_BACKUP_PROFILES=64、MAX_SETTINGS_BACKUP_JSON_ELEMENTS=4096。StrictBackupJsonStructureはvalueとobject key双方をcountする。v2の個別profileはencodeDefaults=trueでnullable override全項目とlauncher slotを含むため、正当な64 profile（空launcherでも）で4096要素超過し得る。encodeは構造complexityを検査せず256KiBのみ、decodeは拒否する。実際の本番encoderで最大64 profileの正常fixtureを生成してencode成功→decode失敗を再現。v1/v2の最大合法構造からdepth/要素数の安全な上限を導出し、encode/decodeの受入条件を一致させる。最大件数・最大launcher/全カテゴリ・nullable override・長い文字列・UTF-8/byte上限・64/65境界・深いJSON/重複key/過大構造を検証。出力可能な正常ファイルは必ず同版で読めること。正当な最大profile数を根拠なく減らさず、攻撃入力の上限を維持。既存SettingsBackupTestは1 profile中心のため最大境界を追加。本番DataStore export/importも通す。
- R-077 品質ゲート: FINAL-AUDIT-INVENTORY.csvは全144 pathを記録したが、37製品Kotlinのうち28件に「path/type/size/blob inventoried; relevant references checked; semantic/device behavior not inferred from inventory」という一般的根拠しかない。全ファイル存在照合と詳細コードレビューを区別。実内容を全て読み、特に未詳細確認の28製品ソースを漏れなく個別レビュー。過去レビューの根拠を再利用する場合は実際の対象blob/現在との差分/関連指摘/確認した関数と証拠を示す。コンパイル・ファイル名・一般的な文言のみで完了にしない。全製品37ソース・全38 test classes・build/config/Manifest/XML/スクリプト・重要ドキュメントの実内容を確認し、基準/最終blobと対応する具体的根拠を新規台帳へ記録。binaryは種類・hash・用途・参照先を確認し意味的レビューと区別。過去文書は履歴として保全。
- R-078 P2: MainActivity.kt:984〜1006の復元後schedule成功表示はRefreshWorker.schedulePeriodicFromSettingsが例外なくreturnすれば成功扱いだが、RefreshWorker.kt:907〜932のschedulePeriodicはenqueueUniquePeriodicWorkのOperationをawaitしない。非同期予約失敗時も成功表示し得る。RainAlertWorker.kt:628〜642は未配置/無効/Client ID欠落によるcancelを通常returnとする。必要な予約の成功・不要・不可・失敗を区別、WorkManager Operationの完了を確認する本番経路に統一し、復元/節約mode/固定地域/起動時の状態と結果表示を一致させる。既存API呼出元の互換性と取消例外維持、不要な追加予約なし。fake scheduler boundaryで非同期失敗/部分成功/不要/Client IDなし/取消を再現し、保存成功を予約成功と混同しない。safeUpdateAllのBooleanを正しく扱う。実WorkManager未確認は留保。
- 関連回帰: forecast初回要求/最大retry/地域上限、成功済みcurrent/forecastの再取得、手動要求ACK、共通/個別scope・位置権限/取消、backup v1/v2・無効個別設定復元方針、履歴opt-in/TTL/保存、節約modeを本番経路で確認。追加指摘はR-079以降。既知の外部条件/実機制約をロジック不具合と区別。報告は再現・修正・証拠・残件を明示。

## 3. B — 最終全体レビュー
- BATCH-13の7観点を適用し、単なる周回数ではなく具体的な証拠を残す。37製品ソースの全関数・実呼出元・テスト/未検証境界、既存仕様/互換性、データフロー、非同期/所有権/再試行、入力/セキュリティ/権限、UI/UX、性能/通信/メモリ、テスト品質・releaseを総合確認。前回R-001〜075の再発確認を活用し、重大な欠陥を見つけたら今回の作業内で修正。基準/変更後の全体を独立レビューし、P0/P1/P2は根拠で解消/棄却するまでB判定にしない。P3は実害・回帰リスクで判断。意味的な確認が実施できなければ範囲を明記し未確認扱い。新たに大規模な機能追加はしない。
- 監査範囲の網羅性は、ファイル一覧に加え各fileの具体的なclass/function/依存・呼出元・対応test/観察した異常条件を記録すること。単なる全件同一の定型文や「P1/P2なし」を合格根拠にしない。既存台帳は上書きせず、追加台帳で今回の確認を補足。最終登録内容と関連証拠を対応させる。

## 4. C — 検証と登録の完全性
- 基準37 unique source/38 classes/385 testsを確認。重複コンパイル解消を維持。既存検証scriptで全製品・全既存+追加testをコンパイル・実行。テスト削除/skip/弱体化禁止。必要な結合fixture（実DataStore+本番関数、fakeは外部境界のみ）、XML全件解析、diff --check、source/testの検出漏れ確認。コマンド/exit code/件数/環境/実依存との相違を記録。正式Gradle wildcard IP制約が変わった根拠なしなら再試行不要。正規に可能な検証だけ実施。実Android/WorkManager/Glance/SAF/署名/APK/実API/電池未実施を明記。ライセンス/帰属表示・公開商用利用条件は未確認を許諾済みとしない。
- 新規BATCH-13-FINAL-REPORT.md、FINAL-AUDIT-SUPPLEMENT.csv（全製品/テストの具体的根拠、他の既存台帳の確認範囲も更新情報として補足）、FINAL-CLOUD-VALIDATION-SUPPLEMENT.md、必要な引継ぎ補足を作成。既存報告を上書きしない。指示commit/blob、基準/最終tree、R-ID再現/修正/テスト/再レビュー、未達、モデル、正式build/実機/外部条件を記録。引継ぎ文書の固定SHA、Windowsの .\gradlew.bat、署名一致の事前確認、既存アンインストール/データ消去禁止、個別承認後のみ実端末/実API、配布禁止を再確認。
- 期待SHA付きnon-forceで検証済み整合成果のみ登録。最新HEAD/全差分/workflow自動起動要因を確認。GitHub登録後、全追跡ファイルのpath/mode/blob SHA/byte数を検証済みローカルtreeと照合（大容量2件含む）。自己参照台帳のハッシュは外部の最終報告で示す。不一致は完了報告せず原因調査/修復/必要な再検証。親/最終40桁SHA/tree/変更数、main・指示branch不変、Actions runs/PRなしを確認。報告登録確認だけの追加commit不要。

## 5. D — 最終判定・停止
- A=Cloudで解消可能な残件あり、B=Cloud可能範囲完了・ユーザー承認待ち、C=重大な前提/権限/仕様承認待ち。BはR-076〜078および追加P0/P1/P2解消、全製品詳細レビューの具体的証拠、全compile/全test成功、独立レビュー指摘再確認、remote blob全一致が条件。実機/正式Gradle等だけの残件は明示した上でB可。未確認を確認済み扱いしない。
- 全作業をまとめて完了・報告し、ChatGPTレビュー待ちで停止する。ユーザー明示承認前のローカルCodex移行・端末操作・APK配布・main統合は禁止。完成品/配布可の保証はしない。
