# Batch 07C 実装・検証報告

## 基準と状態

指示書`review/instructions`の`docs/review/BATCH-07C.md`はblob `7bf82fb6803829052dc33c3a55e9ed7e9388111b`を取得して確認。作業基準`renewal/develop`は`ace865428dbb30a5e5236e72b265b5bbe224ceb3`（tree `ec8bfdfd2281058a44ebf404c64f6fcd5fae0aee`）。作業対象は既存の隔離worktreeで、先行Batch 07A/07Bの検証済み差分を維持して継続した。検証と独立レビューを完了後、差分を基準treeと照合して期待SHA付きnon-force更新で登録する。PRおよびGitHub Actionsは作成・起動しない。

## 対応内容

- R-043: 雨地域の取得計画をdue/fresh/deferredに分類し、上限超過や取得間隔内の地域をエラー扱いせず既存recordを保持。Worker本番経路と共通のDataStore保存関数を使用し、実取得keyだけを所有世代付きでmark/finalizeする。雨専用世代によりニュース/天気世代変更で雨結果を破棄しない。
- R-044: 天気/雨bindingを実効設定fingerprintへ結び付け、共通地域変更後に旧bindingや旧表示値を投影しない。共有結果recordは他owner向けに保持。binding投影と保存で現在のfingerprint/incarnationを照合し、古いrevisionを整理する。表示style等が同じfingerprintならbindingを維持し、共通/個別ownerを65枠で保持する。
- R-045: 共通値と実効値が一致するWidgetの手動雨要求を共通scopeへ正規化し、enqueue成功時のみrain部分を永続要求から取り除く。Workerのscope生成・照合で同一revision helperを使用し、helperを通した一致/不一致をテスト。
- R-046: 手動要求のclaim/release/reclaim/部分進捗をDataStoreに永続化。通常完了時も全requestをblind ACKせず、完了済み項目のみ消して残件はunclaimする。実進捗があり残件が続く場合はAPPEND_OR_REPLACEで後続Workerを予約。成功したニュースカテゴリ/天気ownerを記録し、WorkManager retryでは未完了分を残す。雨は保存済み`retryPending` keyのみforceし、成功済み/恒久失敗keyは現在の手動retry chainで抑止する。次の定期更新は通常due判定を行う。
- R-047: 共通ニュース表示が空でもカテゴリ別取得結果をキャッシュに保存し、空の共通projectionをlegacy JSONへ無理にserializeしない。
- R-048: refresh generationはニュース/天気markerを所有し、rainAlertGenerationは雨marker/cache commit/expiryを所有する。各世代変更時に対応する古いmarkerを掃除し、旧Workerの終端処理が新世代markerを解除できないようにする。
- 統合回帰: 個別設定を有効にしていても実効雨設定が共通値と一致するWidgetは共通ownerを共有し、全Widgetが個別設定ONでも定期更新が止まらないことを検証した。
- Cache容量は最大64個の個別Widgetと共通ownerを同時に保持できるよう、天気/雨のbindingと地域record上限を65へ整合させた。
- Widgetサイズ、基本レイアウト、既存機能・設定、Manifest、権限、依存、Gradle/version/署名は変更していない。

## 検証と独立レビュー

- 最終Cloud検証はexit 0。`JAVA_HOME=/workspace/.ywidget-tools/jdk-17 GRADLE_USER_HOME=/workspace/.ywidget-tools/gradle-home ./tools/compile-batch04-android-sources.sh`がcore 11ソース、Android依存製品20ソース、33 test classes / 322 testsをコンパイル・実行し、全件成功。Android API 35 stubとキャッシュ済み依存/compiler pluginsを使用。Gradle task/APK buildではない。
- DataStore-backedテストは`RainAlertWorker`が呼ぶ`executeRainRefresh`を実行し、fake fetchでdue/fresh/deferred、region cap、persist/render、transient失敗→retry→成功、成功済みkeyを再取得しない動作を確認。Workerの要求scope matcherと同じhelperに対するcommon scope一致/旧revision拒否も確認。
- 手動要求のclaim/release/reclaim/完了項目の除外、雨enqueue後のdurable部分完了、ニュース/天気成功ownerの永続進捗、設定fingerprint投影、古いbinding掃除、雨と他サービス世代の独立を回帰テスト。
- RainAlertWorkerが呼ぶ本番`executeRainRefresh`をDataStore-backed testから直接実行し、9要求で8 fetch + 1 fresh、10要求で8 fetch + 2 deferred、正常結果保存とmarker終了、transient失敗からretry・成功後のWidget投影回復を確認。部分失敗は一時失敗、成功、恒久失敗の3keyを使い、retryで一時失敗keyだけを取得することを確認。
- 共通rain requestの生成revisionがWorker scope matcherで一致し、古いrevisionは不一致になることを同じproduction helper経由でテスト。設定変更後の古いbinding拒否・掃除、64個別owner+共通owner用65件cache容量、partial manual request progress、雨専用世代の独立も回帰テスト。
- `git diff --check`と`git diff --cached --check`成功。Widget寸法/基本レイアウト定義とManifest/権限/依存/build設定への今回差分なしを確認。既存07A/07B報告は変更しない。
- 独立レビュー（実装者とは別担当）は初回に共通雨scope revision不一致、deferredテストデータ誤り、65-owner容量境界を指摘。共通helper統一、テスト入力修正、cache record/binding上限65で解消。さらに旧revision binding蓄積とscope matcher未検証を指摘、書込み時binding pruneと生成/照合回帰テストを追加。最後に恒久失敗keyの再取得を指摘し、retryPendingのみをforce条件に変更した。最終レビューでは個別設定全件ON時に共通雨consumerを認識できない問題と、手動天気のdurable progressを指摘。共通実効設定のconsumer判定、保存済みowner進捗と未完了要求の再予約を追加し、再レビューで未解決P1/P2なし。
- 作業基準tree `ec8bfdfd2281058a44ebf404c64f6fcd5fae0aee`と各候補blobを照合し、登録差分は07Cの製品/テストファイルと新規07C文書に限定する。

## 未実施範囲・リスク

Gradle実task、Lint、APK/署名、実WorkManager scheduler/Worker invocation、Glance実機表示、Android端末/emulator、Geocoder実挙動、実Yahoo/Open-Meteo通信と契約quotaは対象外。主要雨実行関数はWorkerと共有する本番関数だが、テストからWorkManager自体は起動していない。Fake取得器は外部サービス・実端末の挙動を保証しない。`renewal/develop`に`.github/workflows` directoryがないことを確認。Actionsは起動しない。

## モデルと環境

実行環境からメインモデル名・推論強度を確認できないため、GPT-6 Lunaの実使用は断定しない。独立レビュー担当のモデル名も確認できない場合は同様に記録する。GitHub Actionsを起動しない。
