# Batch 12 — 追加機能最終段階・総合検証報告

作業日: 2026-12-04

## 基準・適用指示

- remote `renewal/develop` 開始HEAD: `c5382c24cfce9e44bfa339b14a7568a8b4c3aad4`
- tree SHA: `285053e91bb4b767c31c7cea50e7cbfd7eccd5b6`
- 指示専用branchの読取のみ: `review/instructions` HEAD `4dbc134d932f6febbaf25b0425d730dbe71b4183`、`docs/review/BATCH-12.md` blob `a61b8909738f64c13c2559ab531984e6e1137081`
- 共通指示 `docs/review/BATCH-00.md` blob `2ab14826317991f8f878425625386459338b6142`
- 必須参照: BATCH-10-11 commit `6b6ef79c9f974703ee13630a8da7a07762361586` / blob `fbc0fb77563e679979209106ed325770a614594e`; BATCH-08-09 blob `056adbd62fcd5b10f2c52c8f0c8eadb548af05b1`.
- `/workspace/YWidgetForAndroid` は別HEADで未コミットのユーザー差分があるため変更せず、指定remote treeを再構成した隔離場所 `/tmp/YWidgetForAndroid-batch12` だけで作業。
- 既存Widget寸法/基本レイアウト/設定/互換性を維持し、Manifest、権限、provider metadata、Gradle依存/設定、version、署名設定を変更していない。過去報告書と指示専用branchも変更していない。

## 実装概要とR-ID結果

- **R-061 解決:** 管理履歴を全件/未読/保存済みで切替え、タイトル/URL検索と20件ページ送りを追加。最大300保存記事の全ページへ到達できる。記事を開く、既読/未読、保存/解除の操作結果を画面表示。履歴上限で保存済みを削除しない。
- **R-062 解決:** ニュース設定操作時点のWidget ID/incarnation/revisionを固定し、UI操作を直列化。DataStoreでlive recordと世代を確認してから変更。未保存keyword入力を遅延emissionで失わず、別scopeへ切り替わった古い結果は現在画面メッセージを書き換えない。
- **R-063 解決:** external article open helperを追加。許可URLかつIntent起動成功時のみ既読を保存し、保存失敗で起動を阻止しない。既読保存成功時だけ全Widgetを再描画し、再描画用ネットワーク取得なし。既読の意味は「OSがopen要求を受理した」で、読了を意味しない。
- **R-064 解決:** カンマ区切り・NFKC後重複排除・最大20語・512文字/2048byte・各語128文字/512byte・制御文字不可に統一。無言truncateなし。共通/個別/backup validatorとUI案内を一致。
- **R-065 修正:** `RefreshWorker.executeWeatherRefresh` の再試行で保存済み成功currentを再fetchせず、retryPendingのcurrentだけ再試行。成功forecastも再取得を避け、forecast failureだけを再試行。成功forecastでmanual request ownerを終端扱いしACKへ進める。
- **R-066 修正:** Worker本番経路から実配置Widget ID集合を履歴保存へ渡す。共通opt-in+配置Widget、またはlive個別opt-inだけを需要とし、opt-inなし/旧recordだけでは履歴を増やさない。時刻逆行時のlastSeen後退とTTL誤消去を防ぐ。破損履歴は書き換えず、通常ニュースcacheと切り離す。
- **R-049〜060 / R-055〜060回帰:** 既存全回帰suiteを変更なしで実行。位置/天気/雨/共有cache/Widget instance、手動更新、既読、WorkManager policy等の既存テストを含む。
- **気象警報:** 自動取得/判定/通知は未実装。気象庁公開XMLの利用/配信条件と技術上の注意は公式資料で確認したが、固定地域座標・検索語から警報の二次細分区域を安全に決める対応表、訂正/取消/遅延全状態のproduction parser fixtureがない。誤地域や「情報なし=警報なし」を出さないため、設定画面にユーザー操作で開く公式警報ページだけを追加。根拠URL/制約は設計書に記録。
- **設定バックアップ/復元:** SAFのCreateDocument/OpenDocumentでversioned strict JSON (256KiB、64 profile) を手動保存/読込。共通設定/Widget個別profileのallowlistだけ含め、座標/cache/history/Widget ID/incarnation/revision/世代/queue/credential等は除外。個人情報になり得る地域語/ニュース語句/launcherを事前表示。全件検証→差分preview→明示確定→scope revision/common profile検査→DataStore原子更新の順。別端末profileは現在のlive Widgetへ手動対応付け。成功後のscheduler/renderは別結果として表示。
- **Independent review:** 別agentのread-only確認で、(1)共通opt-in履歴owner漏れ、(2)Fixed mode+空queryのbackup受理を指摘。前者はcommon-only配置を本番DataStore経路で検証するfixtureと共に修正、後者はFixed modeでtrim後query必須としてcommon/personal双方の異常fixtureを追加。限定再レビューで両件解消、新規指摘なし。reviewerのモデル/推論強度は取得不能。
- **節約モード:** 既定OFF、新規boolean以外に既存希望intervalを変更しない。ON時は既存shared due planner・PeriodicWorkRequest・weather/forecast dueに希望値の2倍（最大24h）を使う。手動更新と失敗retryを維持し、雨予報15分周期と8地域上限を変更しない。希望/実効値をUIに表示する。実測電池削減やWorkManager時刻保証は主張しない。
- **handoff:** Windows向け安全な検証準備手順を新規文書へ記載。まだlocal Codex移行/端末操作/APK生成はしていない。次Batchに渡す正確な登録後SHAはChatGPTレビュー後の最終応答で確定する（レビュー中は未確定）。

## 変更ファイル

- Product: `MainActivity.kt`, `Models.kt`, `NewsManagement.kt`, `NewsArticleOpen.kt` (new), `SettingsBackup.kt` (new), `WidgetInstanceConfig.kt`, `WidgetPreferences.kt`, `NewsCategoryCache.kt`, `RefreshWorker.kt`, `widget/YWidget.kt`.
- Tests: `NewsManagementTest.kt`, `NewsArticleOpenTest.kt` (new), `SettingsBackupTest.kt` (new), `EconomyModePolicyTest.kt` (new), `WidgetPreferencesTest.kt`.
- New docs only: `BATCH-12-REPORT.md`, `BATCH-12-DESIGN.md`, `BATCH-12-VALIDATION-PLAN.md`, `LOCAL-HANDOFF-PREP.md`.
- No old report, manifest, XML widget sizing/layout, build/version/signing/dependency, permission, generated APK, credential file modified.

## 検証

- Cloud OpenJDK 17, Android API 35 stub/dependency cache:
`JAVA_HOME=/workspace/.ywidget-tools/jdk-17 GRADLE_USER_HOME=/workspace/.ywidget-tools/gradle-home bash tools/compile-batch04-android-sources.sh`
- 最新実行: exit 0、13 core + 25 Android-dependent product Kotlin sources compiled、38 test classes / 376 JUnit tests passed。
- 追加したpage/filter, keyword, time reversal, open/read result, backup codec/DataStore mapping/conflict, economy clock, Worker forecast partial-retry testを含む。
- `git diff --check`: exit 0。差分は指定製品コード/テスト/今回新規4文書のみ。Widget sizing、AndroidManifest、Gradle/build/version/signing、workflow/Actions定義に差分なし。
- Gradle `testDebugUnitTest` / `lintRelease` / `assembleRelease` / `signingReport`、実端末/SAF DocumentsProvider/Glance/WorkManager/network APIs/署名/APK updateは未実施。理由と手順はvalidation-plan/handoffに記載。

## 登録・停止条件

登録直前に `renewal/develop` HEAD/treeが基準と同じか再照合した。基準treeには `.github/workflows/` がなく、今回もworkflow差分なし。GitHub workflow list endpointはconnectorで取得できなかったが、基準treeと変更treeにworkflowファイルがないためpush起因のActions起動要因なし。検証済み差分を期待SHA付きnon-force登録した。登録後の差分照合で大容量ファイル2件の初回転送内容不一致を検出したため、元の検証済みtreeから正確なblobを再作成し、登録commitを親とするnon-force修正commitで修復した。修正後はWidgetPreferences.ktとWidgetPreferencesTest.ktのGit blob SHAがローカル検証済み内容と一致し、remote HEAD/親/treeおよび基準からの19ファイルcompareを確認した。push eventのworkflow runsは0件。PR作成/Actions/merge/releaseはしない。Batch 13・ローカル移行は行わない。

## モデル/環境制約

- ユーザー指定: GPT-6 Lunaを原則とする。Cloud実行画面にモデル別実行実績/推論強度を照会する機能がなく、実際のLuna使用と推論強度を独立確認できないため断定しない。Cloud Codexのメインモデルは本会話上GPT-6系と示されるが、Luna variantかは確認不能。
- 独立reviewは既存review agentを再利用依頼した。実reviewモデル/思考強度は識別できないため、結果とともに未確認と記録する。
- GitHub API connectorは利用可能、shell networkは制限されている。GitHub Actionsや本番APIへの通信は実行しない。
