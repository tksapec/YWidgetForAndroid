# LOCAL-02 — 実機総合検証・指摘修正・最終APK候補作成
作成日: 2026-12-05
唯一の入口: review/instructions:docs/review/LOCAL-02.md
対象repository: tksapec/YWidgetForAndroid
ローカル固定基準: local/verification-01 commit 7fdce77199b149cd5513952d2067565c978cf663 / tree 023febc2fd66de8143feb64451815ed44c11c0fb
前回Cloud基準/remote renewal/develop: 6a386c78807536853145068bb2435a84dfe20564
main維持基準: 7e6923a989c2543a4afdd0e93bdc6a60714e3b31
前回指示: LOCAL-01.md commit 2198ddff9032aa19f1e9bfe7946a7e8ea0300967 / blob c8dbd56e5402910c5e26e1f9ec1845725deda68b
前回ローカルworktree報告: C:/Users/e1399/source/repos/tksapec/YWidgetForAndroid-local01
必須参照: 当該ローカルcommitのdocs/review/LOCAL-01-REPORT.md、LOCAL-02-DEVICE-TEST-PLAN.md、Cloud最終報告/台帳、LOCAL-01.md。今回の範囲・基準・承認条件は本書優先。過去作業を無目的に再実行しない。
LOCAL-01報告値: 正式Gradle 39 classes/391 tests失敗/skipなし、Lint 0 errors/20 warnings（修正前4 errors）、MainActivity.ktのCompose状態処理・未使用import修正、既存debug keyによる署名成功。APK SHA256 AD90EECFA72DFFB56A7DDE5169EF3D33AE5E85DDD593A8CD376F4552EDF6DCFA、cert SHA256略記 C05BE01F...F827E917。完全な証明書ハッシュは実ファイルから取得。ユーザー側ローカル実体はChatGPTでは未照合。

## 1. 一括実施・明示承認境界
- GPT-6 Luna・低原則、必要不可欠な局所のみ上位モデル、6.1 Terra消費レート上限（ユーザー明示例外を除く）。Superpowersの利用可能なsystematic-debugging、test-driven-development、requesting-code-review、receiving-code-review、verification-before-completionを適用し実施証拠を記録。モデル実績確認不能は明示。
- A〜Fを一つの作業単位として進める。ユーザー操作は必要な実機確認をまとめて提示する。各試験ごとに停止せず、安全な独立作業を続行。実機で見つかった問題は原因を特定し、関連テスト→最小修正→独立レビュー→全回帰→APK再生成→必要な再実機確認。軽微な未達のため全作業を停止しない。実行できない試験は理由を記録し合格扱いしない。
- 本指示書の登録それ自体は、端末操作や実APIの承認ではない。ユーザーが明示的に許可した検証端末に限り、読取り専用の端末情報・package・version・証明書の照合を行う。インストール/上書き更新は明示承認があり署名等の条件を満たした場合のみ。既存アプリの起動でバックグラウンド通信が発生し得るため、実API通信許可および利用条件の確認前にネットワーク接続状態でインストール/起動しない。対象端末不明、複数接続、既存データ保護不能、署名/版不一致、API利用条件不明は該当操作のみ止める。ユーザーの実利用端末で破壊的試験は行わない。隔離された検証用端末/emulatorを優先。端末が利用できないなら実機確認表と検証済みAPKを保全し、ユーザーによるまとめての確認に引き継ぐ。
- 新機能追加凍結。標準4x2/min250x110dp/縦横resize/SizeMode.Exact、ニュース領域、既存機能/設定/履歴/保存記事/配置、applicationId/version/署名/権限/SDK/依存を維持。Manifest/provider/権限/Gradle設定/依存/Wrapper/version/署名変更は別途承認。通知/警報自動取得未承認、公式警報リンク維持。秘密鍵生成/変更/コピー/送信禁止。
- GitHub push/ref更新、Actions、PR作成/編集/close/merge、main統合、release、公開/配布、外部共有は禁止。既存PR #4はopen draftでrenewal/develop→main。ユーザーの既存作業ファイル/データを削除・reset・stashしない。アンインストール、pm clear、強制downgrade、既存Widget全削除、実利用データの復元上書きは禁止。必要な別承認事項はまとめて報告。

## 2. A — ローカル実体再照合・Lint残件
- 指示書commit/blob、repo root、origin、worktree、branch、git status --short、HEAD/tree、適用AGENTS.md等を確認。固定ローカル基準を照合し、Cloud基準との差分を読む。LOCAL-01報告、実際のMainActivity.kt差分、正式テストXML/Gradleログ/Lint HTML/XML、署名報告、生成APKを実際に読む。ローカルcommitが取得できない/異なる場合は無断resetや上書きをせず、原因と保全方法を記録。既存のcleanな専用worktreeを継続利用可。dirtyの場合は保護し別worktreeを検討。
- GitHub remote renewal/develop、main、指示branch、PR #4のhead/base/draft/open/merged、Actionsを読取りで確認し、製品remoteは更新しない。既存PR head branchへのpushをしない。
- 391件の正式test結果に失敗/skipなし、4 Lint errorsの根拠と修正内容、残20 warningsのID/箇所/実害/対応判断を記録。既存警告か新規か確認し、実害のある修正可能な不具合をまとめて修正。警告数ゼロを目的とした無関係な変更、抑制設定・依存アップグレード禁止。Compose state/remember/LaunchedEffectの修正についてscope切替、再composition、回転、設定保存/preview、旧callbackの回帰を重点確認。必要な回帰テストを追加。前回全suiteの証拠が基準treeと対応するなら無変更時の無用な再ビルドを避ける。
- APKの両ファイル（app/build/outputs/apk/release/app-release.apk、app/build/outputs/versioned-apk/release/YWidget-v1.2.apk）のSHA256/byte/package/version/min/target/certを実物で確認。前回の報告値と一致しなければ原因調査し、古いAPKを利用しない。署名の完全SHA256を記録し秘密情報は出さない。

## 3. B — 実機更新前の必須安全ゲート
- ユーザーが明示許可した対象端末1台を識別。ADBが利用可能なら許可範囲で端末一覧/対象serial・Android版・package情報を確認。未指定の複数端末へ一括コマンドを送らない。端末識別情報は必要最小限、報告は伏字可。既存package com.tksapec.ywidget のversionCode/署名certificateを読取り照合。許可された場合のみ pm path 等からAPKの読み取りコピーを隔離一時場所に取得し apksigner verify --print-certs 等で署名確認（アプリデータは取得しない、外部転送/commit禁止）。既存旧APKが安全に入手できるなら同様に比較。完全な証明書SHA256の一致と versionCode が既存以上であることを確認。複数署名・split・署名lineageなど不明なら推測で更新しない。
- 不一致、既存署名不明、version downgrade、他package、インストール失敗時は停止し理由を報告。鍵変更/新規鍵/アンインストール/データ消去で回避しない。既存端末の配置・設定・履歴の保全方法をユーザーと確認。手動SAF backupは設定のみで履歴/配置そのものは完全に復元できないこと、旧アプリへのrollbackを保証できないことを明示。既存データを含む端末では破壊的操作を行わない。
- 外部通信: Open-Meteo/Yahoo各providerの現行公式条件を対象用途（個人検証か公開/商用か）に照らして確認。実API通信の明示許可があっても条件不明のサービスへの実通信は保留し、可能なオフライン試験のみ実施。現行の出典表示、データ利用/保存条件を確認し根拠URL/日付を記録。ユーザー許可なしに端末全体のネットワーク設定を変更しない。オフライン試験に必要な状態は指定検証端末でユーザーに用意してもらう。既存アプリのバックグラウンド通信も考慮し、不意の実API通信を避ける。
- すべての条件を満たし、ユーザーが更新を明示承認した場合のみ、指定端末で通常の上書き更新（adb -s <指定serial> install -r <検証済みAPK> またはユーザーの手動更新）を行う。権限一括付与(-g)、downgrade(-d)、uninstall、データ消去なし。実行結果/package/version/署名/配置保全を確認。不成功なら原因調査し無断再試行を重ねない。既存アプリ未導入の検証専用端末への新規インストールも明示許可が必要。

## 4. C — 実機総合検証（LOCAL-02-DEVICE-TEST-PLANを活用）
- 1回のインストールで可能な確認をまとめ、試験ID、前提、操作、期待値、実値、PASS/FAIL/BLOCKED/NOT RUN、証拠を記録。自動操作が利用不能なら手動でユーザーが実施できる短い一覧をまとめて提示。見ていない画面や試験は成功としない。スクリーンショット/logcat等は明示許可された端末で必要最小限、個人情報/座標/URL履歴/端末ID等を伏せる。外部共有・commitはしない。
- 更新互換/起動: 旧版の共通設定・個別設定・既読/保存・ランチャー・配置を可能な範囲で前後確認、初回/復帰/回転/プロセス再起動、起動時例外/ANR、許可された範囲で再起動。既存実利用データを消去しない。旧版移行/再配置/全削除/設定復元の破壊的試験は専用の試験環境で合意した試験データのみ。
- UI/Glance: 標準4x2、最小250x110dp、縦横resize、Compact/Standard/Large、3〜8記事、長い日本語/英語、フォント倍率、明暗テーマ、色/文字切れ/タップ領域/読み上げ、天気雨ありなし・更新中/空/失敗/期限切れ。プレビューと実表示の違い、既存記事/今日は何の日/ランチャー/更新ボタン、対象Widgetの詳細画面。既存配置を勝手に変更しない。追加の試験Widgetを使う。
- 設定/ニュース: 共通・個別・継承、同一/異地域、設定対象切替、連続操作・保存失敗・復帰、カテゴリ/新着/既読/未読のみ/keyword/保存解除/全件ページアクセス/記事起動、管理OFF時履歴が増えないこと。試験用ニュース操作を用い既存履歴・保存記事を無断変更しない。リンク起動・実データ取得は通信許可範囲に限定。
- 天気/雨: Disabled/Current/Fixed、位置権限の許可/拒否/失効は検証端末で許可された操作のみ。地域と予報の対応、同地点共有、時間別/週間、観測/予報区別、雨量グラフ/開始終了/不明、期限/エラー/出典、気象庁公式リンク。位置送信/実APIは承認・利用条件を満たす範囲で最少回数。OFF時不要通信、古い別地域データの誤表示なし。外部API失敗や雨なしを実測できない場合は既存fixture検証と区別。
- WorkManager: 実予約の成功/不要/失敗/Unavailable、手動更新、定期・節約モード、最大retry/部分成功/上限繰越、配置変更/再起動時の再予約・取消。OSの実行間隔は保証せず、実際に観察できた範囲と予約確認のみを区別。長時間の定期・電池実測を未実施なら記録。不要な通信/連打/過大ログを避ける。
- SAF: Android実pickerでテスト用バックアップを隔離保存先に作成、v1/v2/個別継承/64profile境界（大規模境界は既存JVM試験も活用）、preview/割当/取消/不正ファイル拒否/原子的適用/再起動。実利用データを対象とした復元上書きは別承認。試験用ファイルだけで行い、ユーザーの既存ファイルを削除/上書きしない。履歴/座標/IDをexportしないことを確認。

## 5. D — 不具合修正・最終検証
- 実際のエラー/再現条件/影響を整理し、最小修正。無関係なコードやビルド設定を変更しない。Superpowers独立レビューで実呼出元・差分・既存互換・権限・データ保護を確認し、P0/P1/P2指摘は修正・再検証。前回のメモリ不足対処（今回実行限定の単一worker/in-process/4GB heap）は実環境・空きメモリ確認の上必要時再利用し、グローバル設定変更なし。
- 修正後、正式Gradle :app:testDebugUnitTest :app:lintRelease :app:assembleRelease、:app:signingReport を署名事前条件の範囲で実行。391件を基準にテスト追加・失敗/skip/警告を記録し既存弱体化禁止。実APK path/byte/SHA256/署名/package/versionを再照合。両出力の同一性、旧署名との互換を確認。修正がない場合はLOCAL-01検証済みAPKの照合と実機証拠を再利用可。変更後のAPKに対する関連実機再確認なしで最終合格にしない。明示許可が同一検証端末での修正APK再更新を含む場合に限り必要な再インストール/再検証可。ユーザーの操作を最小化するため修正をまとめてから再ビルド/再確認。

## 6. E — 報告・成果保全・判定
- 新規docs/review/LOCAL-02-REPORT.md、LOCAL-02-DEVICE-RESULTS.md（試験一覧/証拠/未達）、必要ならLOCAL-02-REVIEW-FINDINGS.mdを作成。過去報告を変更しない。基準/指示commit/blob、実作業場所、環境、LOCAL-01差分のレビュー、Lint20件の判定、署名完全値・旧アプリ比較、試験端末のAndroid版（識別情報最小化）、APKの正確なパス/ハッシュ/ビルド元、試験結果/未実施、修正/レビュー、API条件/承認範囲、正式テスト/Lint/コマンド/exit、モデルを記録。
- git diff --check、対象差分、旧設定/署名/version/依存不変、製品treeと検証済みAPKの対応を確認。検証済みコードと報告のみ専用ローカルbranchにcommit。APK/鍵/local.properties/個人情報/logcat/実データ/試験バックアップをcommitしない。元checkout保護、remote/main/instructions/PR #4不変、Actionsなしを確認。最終commit/treeと実機に導入したAPKのSHAを明示。GitHub pushなし。
- 判定A=追加修正/検証必要、B=対象範囲の正式ビルド・実機検証を完了し最終レビュー待ち、C=署名/端末/利用条件/権限承認等の前提不足。実機未検証はBにしない。実行不能な定期長時間/全OS/電池などの範囲を明示し、未確認の公開/商用条件、通知・警報自動取得未実装を別管理。完成・配布許可はChatGPT/ユーザー最終判定まで保留。
- 完了後ChatGPTレビュー待ちで停止。GitHub最終登録、PR close/merge、公開/配布は別途明示承認が必要。
