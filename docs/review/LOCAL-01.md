# LOCAL-01 — Windows正式ビルド・修正・検証・APK生成の一括作業
作成日: 2026-12-05
ユーザーの今回の指示によりローカルCodexへの移行を許可する。実端末インストール・外部API実通信・公開配布・GitHub製品branch更新の許可ではない。
唯一の入口: review/instructions:docs/review/LOCAL-01.md
対象 repository: tksapec/YWidgetForAndroid
固定基準 commit: 6a386c78807536853145068bb2435a84dfe20564
基準tree: 1554d755cf4bea6426f7227163e494e2edd3fec6
基準 main: 7e6923a989c2543a4afdd0e93bdc6a60714e3b31
参照: BATCH-13-FINAL.md (commit 7f82ea0d5253b139f473f1c3ab0db69632b4204b / blob 2f8b23c1d0c0380741f7c6c9a619fef9eb5a07bb)、製品基準のdocs/review/BATCH-13-FINAL-REPORT.md、FINAL-AUDIT-SUPPLEMENT.csv、FINAL-CLOUD-VALIDATION-SUPPLEMENT.md、FINAL-LOCAL-HANDOFF.md、BATCH-00〜13の共通方針。本書の今回範囲・基準・停止条件を優先。Cloudの過去Batchを再実行しない。
Cloud到達状況: 149 tracked blobs、38 unique製品Kotlin、39 test classes/391 JUnit tests成功（Cloud報告）、XML9件解析、shell構文・diff check成功。正式Gradleはwildcard IP環境制約で未達。独立レビューと台帳を活用し、ローカルでは正式Android build・実依存との差・lint・実行可能なローカル検証へ集中する。

## 1. 一括実施方針・作業境界
- GPT-6 Luna・低（軽）原則。必要不可欠な局所のみ上位モデル、6.1 Terra消費レート上限（ユーザー明示例外除く）。実モデル/推論強度を確認できなければ記録し推測しない。利用可能ならSuperpowersのsystematic-debugging、test-driven-development、requesting-code-review、receiving-code-review、verification-before-completion等、実際に適用できる手順を使い、実施内容を記録する。独立レビューは利用できる場合に実施し、自己レビューと区別。
- A〜Eを一回の指示で連続実施。軽微な問題で停止せず、調査→最小修正→関連テスト→再レビュー→全回帰→APK確認まで自律的に完了。重大な権限・署名・仕様・既存データ保全上の問題だけ承認待ちとし、独立した許可済み作業を継続。未実施を合格扱いしない。
- 現行4x2/min250x110dp/縦横resize/SizeMode.Exact、ニュース領域/3〜8件、既存操作/設定/履歴/ブックマーク/Widget配置、applicationId、version、署名、権限、依存、SDKを維持。新機能追加凍結。製品・テストの不具合修正は許可するが必要最小限。Manifest/provider metadata/権限/依存/Gradle設定/Wrapper/version/署名変更は別途ユーザー承認。POST_NOTIFICATIONS追加・警報自動取得は未承認。allowBackup方針を変更しない。
- 実端末接続操作（adb install/uninstall/clear、権限変更、実データ読出し等）、利用者の既存アプリ・データ操作、実API通信、外部共有・配布・release、Actions起動、PR作成/編集/Close/merge、GitHubへのpush/ref更新は禁止。既存PR #4はopen draft、head=renewal/develop、base=mainである。ブランチ更新が既存PRの差分を変えるため今回はローカルcommitまでとする。既存PRを勝手に閉じない。公開/商用のAPI利用条件は未確認。依存取得など正式ビルドに必要な既定の正規配布元への通信は許可。秘密鍵・パスワード・個人情報を報告/ログ/commitに含めない。

## 2. A — 作業場所・環境・固定基準
- 作業開始前に現在のrepo root、remote、branch、HEAD、git status --short、未コミット/未追跡/既存build output、適用AGENTS.md等を確認する。既存作業場所を上書き・clean/reset/stash/deleteしない。originが正しいrepoか確認。指示branchは読み取り専用（製品へmerge/cherry-pickしない）。
- git fetch origin renewal/develop review/instructions を許可。基準commit/tree、現在remote HEAD、main、指示branch、既存PR #4のhead/base/draft/open/merged状態を確認。基準とremote HEADが異なる場合も勝手に新HEADを採用せず、固定SHAが取得できるなら固定SHAで許可済み検証を継続し差異を報告。GitHub上の新規更新はしない。
- 別ディレクトリの新規worktreeで固定SHAからローカル専用branch（例 local/verification-01、同名があれば別の未使用名）を作成。PowerShell例: git worktree add -b local/verification-01 ..\YWidgetForAndroid-local01 6a386c78807536853145068bb2435a84dfe20564 。既存ディレクトリ/branchを流用・削除しない。実行前にパスが未使用と確認。作業場所とHEAD/treeを記録。
- JDK 17、既存Gradle Wrapper 8.10.2、compile/target SDK 35、minSDK26、Kotlin/AGP/Compose/Glance/WorkManager実依存は現行設定を読み取って確認。既存のJAVA_HOME/ANDROID_HOME/ANDROID_SDK_ROOT、Android Studio SDK、local.properties、利用可能なbuild-tools、空き容量を確認。ローカル専用設定/SDKパスは必要なら未追跡・無害な範囲で設定する。既存PC環境のグローバル設定/他projectのSDKやキャッシュを変更しない。必要な依存は既存versionの正規リポジトリから取得し、無断upgrade/代替artifact使用/セキュリティ制約回避をしない。不足ツールの導入が管理者権限や広範な環境変更を要する場合は承認待ち。Wrapper jar/配布元の整合性を確認し既存設定を維持。
- 固定基準の全149追跡path/blobと監査台帳を照合。大容量MainActivity/WidgetPreferences/Test等の破損・省略がないことを確認。履歴報告書は変更しない。

## 3. B — 正式Gradle検証・不具合修正・レビュー
- 実JDK/SDK/AGP環境で .\gradlew.bat --version を実行。実際のproject taskとvariantを確認し、まず .\gradlew.bat :app:testDebugUnitTest :app:lintRelease を実行。必要な正式compile task（debug/release）と .\gradlew.bat :app:assembleDebug 等は署名鍵の新規生成を伴わないことを確認できる場合に限り実行可能。Cloudのstub/代替依存ではなく正式依存グラフを確認。テスト実行結果XMLからクラス数/テスト数/失敗/skipを集計し、基準39クラス391件との差を説明。検出漏れ/削除/skip/弱体化禁止。既存警告と新規警告を区別し、安全・正確性に関係するLint指摘は原因調査。警告数ゼロを強制して無関係な変更を増やさない。
- 失敗時はログを読んで環境問題/依存/ソース/テスト/Android toolchainを切り分け、一度に複数原因を推測修正しない。正式Gradleでのみ判明する問題を優先。対象最小修正、再現テスト追加、該当task→全suite/Lintを再実行。Cloudで確認済みの全ソース監査を無目的に繰り返さず、修正差分と正式依存との不整合を重点レビュー。実際のコード経路・旧設定・世代/取消/再試行/保存/表示/permission/SAF/Worker scheduleを確認。R-078の実WorkManager Operation型/await・失敗時結果表示は正式依存で確認。利用可能な正規fixtureによる実行可能な結合テストを追加可（依存変更や実端末操作なし）。正式Gradle/Lint実行不能なら理由と証拠を残す。
- Superpowers独立レビューが利用可能なら修正差分・周辺呼出元、正式ビルド/テスト、署名安全性、既存互換性を確認してもらい、発見指摘を修正し再レビュー。P0/P1/P2未解決を隠さない。変更が不要なら無理に製品コードを修正しない。

## 4. C — 署名事前確認と正式Release APK
- 現行app/build.gradle.ktsはreleaseがsigningConfigs.getByName("debug")、versionName 1.2/versionCode 3、applicationId com.tksapec.ywidget。build設定は変更しない。署名鍵を新規生成/置換/コピー/インポート/アップロードしない。既存の正規debug keystoreや設定ファイルの存在を読取りで確認し、Gradleが鍵を自動生成する可能性を確認する。必要な鍵が存在しない/読めない場合は署名を伴うtaskは停止し、他検証は継続。既存の鍵を使用するtaskについてのみ .\gradlew.bat :app:signingReport を実行し、certificate SHA-256、variant、署名方式を記録（秘密情報は出さない）。
- 署名条件を確認して .\gradlew.bat :app:assembleRelease を実行。現行copyVersionedReleaseApkがpackageRelease後に生成するファイルも確認する。通常app/build/outputs/apk/release/app-release.apk、app/build/outputs/versioned-apk/release/YWidget-v1.2.apk。実際の出力パス・byte数・更新日時・SHA-256、両APKが同一内容かを記録。PowerShell Get-FileHash -Algorithm SHA256、既存SDK build-toolsのapksigner verify --print-certs、利用可能なapkanalyzer/aaptで実APKのpackage/version/SDK/manifest/署名を確認。出力が以前のbuildの残り物ではないことを確認（既存の利用者ファイルを削除せず隔離worktreeを使用）。署名鍵はGitに追加しない。
- 現行インストール済みアプリまたは旧APKと同一certificateか、旧APKがユーザー指定/既に安全にアクセス可能なローカル成果物として存在する場合のみ読取り比較。旧APKが不明/ない場合は「更新互換未確認」とする。現行Release APKがdebug署名である事実と、同じdebug署名方式でも鍵が異なれば上書き更新できないことを明示。versionCodeも既存実アプリと比較が必要。勝手にversionを上げない。署名不一致をアンインストールで回避しない。今回のAPKはローカル検証候補、公開・完成版・既存端末に更新可能とは断定しない。
- 署名比較やビルドに利用者端末操作が必要な場合は次の承認ゲートへ残す。adbによる端末操作、エミュレータへのインストール、実API通信、外部転送を実行しない。

## 5. D — 実機検証の準備（次回の一括実行用）
- 実機検証を繰り返す負担を減らすため、1回のAPK更新で順番に実施できるチェックリストを作る。更新前に署名/既存version/設定・Widget配置保全、許可された実端末での更新方法（上書き、データ消去禁止）、テスト用データ/既存データの区別、ロールバックの現実的制約を整理。旧APKとデータの互換性・復元可否を保証しない。
- 実機チェック: 起動・設定画面・標準4x2/最小250x110dp/縦横resize/長文/フォント倍率/明暗/アクセシビリティ、既存記事/日付/ランチャー操作、共通/個別/複数Widget/共通継承/同地点共有/別地域、ニュース新着既読/フィルタ/保存/ページ送り、現在天気/時間別/週間/雨グラフ/開始終了、権限拒否・失効、手動/定期更新/節約/再試行/WorkManager実予約・再起動/全削除再配置、SAF export/import/不正ファイル/取消/複数profile/履歴保全。取得失敗・期限切れ・OFF時通信なし。気象庁リンクと未実装通知/警報自動取得を区別。API実通信は別途承認、利用条件/出典の確認を公開配布のゲートに残す。必要なlogcat/診断は承認後に最小限収集し、座標・個人情報を晒さない。実機未実施を明記。

## 6. E — 成果の保全・報告・停止
- docs/review/LOCAL-01-REPORT.md と LOCAL-02-DEVICE-TEST-PLAN.md を新規作成。基準・指示書commit/blob・作業場所・環境、JDK/Gradle/SDK/実依存、実行コマンド/exit code、正式testのクラス/件数/失敗/skip、Lint issueの分類/結果、修正差分/レビュー証拠、署名fingerprint（秘密なし）、APKパス/byte/SHA256/package/version/署名・旧APK照合の可否、未検証/承認事項、モデルを記録。旧報告は変更しない。全suite・Lint・APKを同一最終製品treeに対応させ、途中の古いAPKを最終扱いしない。
- git diff --check、全差分、既存設定/Manifest/metadata/署名/version/依存不変、対象の実blobを確認。検証済み修正・新規報告のみローカル専用branchへcommitして保全（製品変更なしなら報告のみ可）。ビルド生成物、APK、秘密鍵、local.properties、個人ログをcommitしない。ローカルcommit SHA/tree、製品ビルド元SHA/tree、APKの正確なパスとSHA256を報告。元checkoutと既存変更を保護したことを確認。main/renewal/develop/review/instructionsは更新せず、PR #4状態とActionsを読取りで再確認し、ネットワーク未利用ならその旨を報告。GitHub push/PR close/merge/Actions禁止。
- 判定: A=追加ローカル修正または環境整備が必要、B=正式build/test/lint/署名検証済みAPKがあり実機検証承認待ち（既存署名一致未確認ならその旨を明記）、C=重大な署名/権限/仕様の承認待ち。未実施の試験を成功扱いせず、署名不一致/ビルド失敗を隠さない。
- 完了後はChatGPTレビュー待ちで停止。今回のユーザー承認はローカル正式ビルド・修正・検証・署名条件を満たすAPK生成に限定。次の実機インストール/実API/外部配布/remote更新は別途明示承認が必要。PR #4は変更しない。
