# LOCAL-03 — 最終残件・実機総合受入・完成候補の保全
作成日: 2026-12-06
唯一の入口: review/instructions:docs/review/LOCAL-03.md
対象: tksapec/YWidgetForAndroid
固定ローカル基準: local/verification-01 07f41850849af329d01eaa2f9dbe7c3662f993c9 / tree b6f9a628f83958786793e4ceed02cddfa574e894
remote renewal/develop維持基準: 6a386c78807536853145068bb2435a84dfe20564; main: 7e6923a989c2543a4afdd0e93bdc6a60714e3b31
前回指示 LOCAL-02.md: commit de73c10898df62d2f3366b4fb25b5b842961cbb1 / blob 0ee503e2c81f07efe422c38974281491ace310df
必須参照: 上記指示、LOCAL-01.md、ローカルのLOCAL-01-REPORT.md、LOCAL-02-DEVICE-TEST-PLAN.md、LOCAL-02-REPORT.md、LOCAL-02-DEVICE-RESULTS.md、Cloud最終報告・台帳。今回の固定基準/承認境界を優先。
報告値: 正式Gradle成功、39 suites/392 tests失敗/error/skip各0、Lint 0 errors/20 warnings。Edge 40 Android15/API35、署名一致、上書き更新・既存設定/Widget ID136/配置・Nova Launcher・safe-insets合格、約371dpでショートカット名改善・日付/更新状態維持。最終APK SHA256 C54AEAF049F5A81C30179C120DD6994EDD935CBA188DFA70F47CCDC06210A6A9、証明書SHA256 C05BE01FB2AD7BC92FD844154E2A00460462B469FDA098A436EEF844F827E917、versionCode3/name1.2。ローカル実体はChatGPT未照合。端末オフライン。実API、実設定復元、長時間WorkManager、250dp実画面は未確認。

## 1. 一括実施・承認範囲
- GPT-6 Luna・低原則、必要不可欠な局所のみ上位モデル、6.1 Terra消費レート上限（明示例外を除く）。Superpowersのsystematic-debugging、test-driven-development、requesting-code-review、receiving-code-review、verification-before-completion等、利用可能な手順を適用。モデル実効情報が不明ならその旨記録。
- 以下を一回の作業として進め、既存合格項目の無目的な繰返しや再buildを避ける。修正が必要なら原因調査、最小修正、関連回帰、独立レビュー、全suite/Lint/正式APK生成、許可範囲の実機再検証までまとめる。新機能追加凍結。4x2/250x110dp最小/縦横resize/SizeMode.Exact、既存UI/設定/Widget/履歴/保存記事/署名/applicationId/version/権限/依存維持。
- この指示書自体は端末操作、ネットワーク状態変更、実API通信、設定復元、ファイル削除、GitHub pushの新規承認ではない。既に許可された端末操作の範囲を確認し、追加承認事項は一度にまとめる。ユーザーが明示した端末と操作のみ。端末のオフライン維持が必要な場合も、ユーザーの通常利用を不必要に妨げないよう状況と復帰条件を説明。通信再開で既存設定に基づくYahoo RSS/天気等のWorker通信が発生する可能性を明示。ユーザーの承認なしに機内モードやWi-Fiを変更しない。Open-Meteoのみ通信許可済みとの前回記録を確認し、他providerは許可されたと推定しない。未許可providerへの通信を確実に避けられない場合はオンライン試験を行わない。
- 既存データのアンインストール/clear/削除/復元上書き、強制downgrade、署名鍵の生成/変更/転送、既存Widget削除、既存作業tree上書き禁止。破壊的試験は専用試験環境と明示許可がある場合のみ。GitHub push/ref更新、PR作成/編集/Close/merge、Actions、release、外部配布禁止。PR #4はopen draft、head renewal/develop→mainである。勝手に更新しない。

## 2. A — ローカル基準・成果物・差分確認
- origin/適用AGENTS.md/worktree/branch/HEAD/tree/status、ローカル固定SHAを照合。既存clean専用worktree継続可。dirtyを保護。Cloud基準とLOCAL-01/02の最終差分（Compose状態、safe-insets、ショートカット幅配分、回帰テスト）を実際に読み、変更範囲、テスト証跡、39 suites/392件、Lint20警告の前回評価を確認。371dpだけを根拠に250dpの実画面合格としない。狭幅で日付/更新状態/タップ領域/ニュース件数が欠落しないことをテストと実装で点検。必要な追加修正は今回内にまとめる。
- APK実体のSHA256/bytes/package/version/SDK/署名と、端末に導入した版の証拠を確認。既存署名一致と更新互換性の証拠を再利用。無変更で前回の正式build/test/Lint/APKが同一製品treeに対応する場合は再実行不要。報告書だけのcommitと製品build元を区別。GitHub remote/main/instructions/PR #4/Actionsを読取り確認。
- 合成backup2ファイルの残存/削除状況を確認。ユーザーの明示許可の下で今回作成物とパス/名前が確実に一致する場合のみ削除し、他ファイルには触れない。すでに削除済みなら繰り返さない。

## 3. B — オフラインで残る実機確認
- 前回許可済みの検証端末を指定serialで識別し、通信停止状態を確認。既存合格証拠を利用し、未実施項目を中心にまとめて検証。ユーザーの手動操作が必要なら一つのチェックリストに集約。実際の画面/値/試験IDとPASS/FAIL/BLOCKED/NOT RUNを記録。
- 250dp付近の実画面、縦横resize、3〜8記事、文字切れ/ショートカット幅/日付/更新状態/タップ/テーマ/文字倍率を確認。Nova Launcherで250dpちょうどにできない場合は実測最小幅を記録し、端末上で実現可能な幅とJVMの250dp境界を区別。既存配置の変更はユーザー承認の範囲内で、可能なら追加試験Widgetを使い、既存配置を勝手に変更しない。
- SAF実書出し、preview/取消/不正JSON、試験設定の復元適用と再起動後の保持。実利用設定の書出しにはユーザー許可と隔離保存先が必要。復元は共通設定も更新するため、既存利用端末で試験用backupを無断適用しない。専用環境がない場合は既存合成backup/実DataStore試験を根拠として残し、実適用未確認と明記。実データを外部転送/commitしない。
- オフライン状態の手動更新、WorkManager予約/制約待ち、更新中/失敗/期限切れ/再起動復旧（許可された操作のみ）、共通個別/継承/複数Widget、OFF時不要な予約なし等を確認できる範囲で行う。通常利用設定を無断変更せず、前回既に合格した項目を再確認するのは変更の影響がある場合のみ。

## 4. C — オンライン検証と通常利用への復帰条件
- LOCAL-02の公式利用条件確認記録を読む。Open-Meteo、Yahoo天気API、YahooニュースRSSの各利用条件・帰属表示・個人検証用途の適合、現行許可を区別。必要な一次情報を確認する場合は公式URLと確認日を記録。YahooニュースRSSの再配信条件不明を許諾済みとしない。個人端末での動作検証と公開/商用配布を別判定。利用条件が不明な通信は保留。
- ユーザーが明示許可したproviderだけに通信できることを実装/設定/Worker予約から確認。単にOpen-Meteoを選択してもRSS/雨Workerが動作するなら通信を再開しない。既存設定の無断変更、無許可の通信遮断ツール導入、APIを大量に呼ぶ試験をしない。必要なら隔離端末/承認済み試験構成を提案。ユーザーが許可した正常利用範囲のみで、ニュース取得/現在天気/時間別週間予報/雨予報/位置権限/手動更新/定期予約の結果・エラー表示・鮮度・出典・地域整合を確認。各providerの実通信成功とfixture成功を別記。
- 長時間WorkManager/電池の実測は観察できた期間、実予約、実行、制約、未観察範囲を区別。OSの正確な時刻を保証しない。実機確認を何日も引き延ばさず、通常の短時間実機受入と長期運用評価を分ける。明示的な追加承認を得られない項目は未実施のまま記録。端末のネットワークを勝手に復帰させない。通常利用への復帰の際はユーザーに未許可providerの通信可能性を知らせ、承認を得る。

## 5. D — 最終修正・品質判定・保全
- 新規不具合をまとめて最小修正。Superpowers独立レビュー、必要な回帰を追加し、変更後の正式 :app:testDebugUnitTest :app:lintRelease :app:assembleRelease :app:signingReport を既存署名条件で実施。前回4GB heap/単一worker/in-processは必要時のみ実行限定で再利用。回帰テスト削除/skip/警告抑制禁止。変更がなければ前回検証済み成果を再利用。変更後APKの実機再確認は明示許可された範囲のみ。最終APKの実体、SHA256、署名、package/version、出力パス/byte数を確認。
- 新規docs/review/LOCAL-03-REPORT.md、LOCAL-03-FINAL-ACCEPTANCE.mdに、前回までの実機結果と今回残件の結果、試験ID・証拠・未実施理由、実API許可/条件、最小幅、SAF、WorkManager、通常利用復帰状態、最終build/test/Lint/署名、レビュー指摘、モデルを記録。ローカルcommit/treeと製品build元を対応させる。既存報告を履歴として維持。修正・報告のみ専用ローカルbranchへcommit、diff/statusを確認。APK/鍵/実データ/バックアップ/個人情報/logをcommitしない。
- 最終判定A=修正可能な重大不具合/必要検証未達、B=許可された実機受入範囲で合格し最終レビュー待ち、C=承認/端末/条件不足。未確認機能を合格扱いしない。実APIやSAF適用など必要試験が未実施なら全機能受入完了とはしない。長時間観察・他機種・公開商用配布・通知/警報自動取得は別管理。完成/配布可の保証はしない。
- 最終GitHub登録は次のユーザー承認後。既存PR #4への影響を避ける方法として、新規専用候補branchへの登録を提案し、今回実行しない。main/renewal/develop/review/instructions/PR/Actions不変確認。全作業終了時はChatGPTレビュー待ちで停止。
