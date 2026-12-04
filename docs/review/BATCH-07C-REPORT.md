# Batch 07C 実装・検証報告

## 基準と登録状態

- `review/instructions`の最新版`docs/review/BATCH-07C.md`を再取得し、blob SHA `7bf82fb6803829052dc33c3a55e9ed7e9388111b`を確認した。
- 指示書記載の作業基準`renewal/develop`は`ace865428dbb30a5e5236e72b265b5bbe224ceb3`（tree `ec8bfdfd2281058a44ebf404c64f6fcd5fae0aee`）。この作業開始時のremote HEADは先行候補`49c237ed687a0f1c3cbbcb9922e1bd7ca7f8f290`で、GitHub compareとread-only `ls-remote`の両方で一致を確認した。
- 先行候補に対する追加修正のみを隔離worktreeへまとめ、全検証と独立再レビュー完了後に、`renewal/develop`へ期待SHA付きnon-force更新で登録する。PR、Actions、Batch 08には着手しない。

## A — R-043〜048の修正と再現

- **R-043 P1:** 雨取得計画を`due`・`fresh`・`deferred`に分類し、取得しないfresh/上限繰越地域を失敗扱いにしない。Workerとテストが共有する`executeRainRefresh`が選択地域のみmarkerを持ち、世代所有権を検証して結果・bindingを保存する。保存拒否、途中取消、未知schema、fresh/上限超過、取得成功、retry成功後のmarker/error終了をDataStore-backedで検証。
- **R-044 P1:** 天気・雨のbindingを実効設定fingerprintへ結び、共通地域変更・個別設定変更後に旧結果を投影しない。取得結果recordは共有のまま保持し、binding投影・保存時にowner/incarnationとfingerprintを検証。未取得・失敗・null・期限切れをlegacy共通値で復活・合成しない。個別overrideの実効値がcommonと一致する雨ownerについて、Workerと表示projectionが同じcommon bindingを使うよう修正した。
- **R-045 P2:** 手動雨要求のscopeを実効rain設定に正規化。共通設定と同じ個別設定や共通modeのWidget ID付き要求をcommon ownerへ解決する。rain要求はWorkManager予約の成功だけではACKせず、Rain Workerの終端保存後に完了する。style-only revision変更中も実効scopeが同じなら要求を保持する。
- **R-046 P2:** DataStoreの手動要求を要求ID単位でclaim/release/再claim/部分完了させ、weather/rain/category別に終端した意図だけを除く。天気Worker本番処理を`executeWeatherRefresh`へ抽出し、Worker自身も同関数を呼ぶ。成功・非retry失敗・retry・region cap未実行を区別し、最終cache保存成功後にowner要求を完了。雨は成功/恒久失敗keyを再forceせず、一時失敗keyだけをretry。雨Workerの入力要求IDとscopeにより重複実行後のACKも冪等にした。
- **R-047 P2:** 共通ニュースprojectionが空でも個別カテゴリ結果を独立保存する。未取得/失敗カテゴリを成功扱いにせず、既存記事・容量・失敗状態を保持。
- **R-048 P2:** refresh/news/weather世代とrainAlert世代を分離し、marker書込み・保存・終了を所有世代でguard。世代置換時に旧markerを掃除し、旧Workerが新所有者のmarkerを解除しない。

## B〜C — 状態遷移・公平性・互換性

- Workerに接続された実天気処理`executeWeatherRefresh`と実雨処理`executeRainRefresh`をDataStore-backed testから実行。manual queue、scope、fake target/fetch、cache save、Widget投影、retry状態、終端を同じ本番関数で検証した。
- 天気17地域は1回目に16地域を取得し、残り1件を手動queueに保持。次のclaimで残り1地域を取得・保存・表示してqueueを終端。雨は上限8地域の処理後にdeferred ownerを次のWorkManager要求へ渡す。
- 64個別ownerとcommon ownerのcache枠、WorkManager Dataサイズ、同一request keyのfetch共有、Current+Fixed同一keyでpermissionがCurrent需要だけを止めるケースを回帰確認。
- 現行Widget寸法、基本レイアウト、既存機能・設定、Manifest、権限、依存、version、署名は変更しない。

## D — 検証結果

- Cloud環境の既存JDK 17、SDK 35 stub、ロック済み・キャッシュ済み依存/compiler pluginsを利用し、以下を実行。Gradle task/APK buildではない。

  ```sh
  JAVA_HOME=/workspace/.ywidget-tools/jdk-17 \
  GRADLE_USER_HOME=/workspace/.ywidget-tools/gradle-home \
  ./tools/compile-batch04-android-sources.sh
  ```

- **結果:** exit code 0、core 11ソース・Android依存製品20ソースをコンパイル。33 test classes / 334 testsが全件成功。最終実行前に新しい結合テストが表示期限を過去固定値で評価していた前提を修正し、再実行で成功を確認した。
- 主な統合テスト: `rainWorkerProductionPipelineClassifiesFreshDueDeferredAndPersistsSuccessfulResults`, `rainWorkerProductionPipelineDefersOverCapWithoutMarkingFailures`, `rainWorkerCancellationClearsOnlyItsOwnedRefreshMarkers`, `rainWorkerProductionPipelinePersistsDisplaysRetriesAndClearsRetryAfterSuccess`, `manualRainRetryRefetchesOnlyKeysWithPersistedTransientFailure`, `explicitPersonalRainOverridesEqualToCommonProjectCommonBinding`, `productionWeatherPipelinePersistsManualRetryProjectsResultAndTerminatesRequest`, `productionWeatherPipelineDefersSeventeenthManualRegionUntilContinuation`。
- 天気結合テストは一時エラー表示・refresh marker終了・retry解放後に、実Worker関数を再度呼び、成功結果をcacheへ保存、個別Widget投影、error/retry解消、手動要求完了、`finishRefreshIfGeneration`の成功まで確認する。17地域テストではfetch回数16→17、未処理要求数1→0を確認。
- `git diff --check`と`git diff --cached --check`成功。最終差分はBatch 07Cの実装・回帰試験・本報告書/検証計画に限定し、Widget layout・Manifest・build/dependency設定の差分なし。

## 独立レビュー

- 実装者と別担当の独立レビューで、共通と同じ明示rain overrideのprojection不整合をP2として発見。`commonRainOwner`/`individualRainOverride`を実効fingerprint比較に統一し、該当DataStoreテストを追加。
- 修正差分の限定再レビューで、未解決P1/P2なし。レビュー担当はテストを実行していないため、実際の検証根拠は上記JVM suite。
- 初回に引き継いだ候補報告は322 testsとしていたが、今回の再実行では6件の失敗も見つかった。手動requestのstyle revision再同期、weather fingerprintの終端クリア、common rain projectionを修正し、テスト前提を合わせて最終334件を再実行した。古い報告値を今回の結果として流用していない。

## 未実施範囲・残存リスク

- 実WorkManager scheduler / Android Worker起動、実端末・emulator・Glance表示、Gradle全task、Lint、APK・署名、Geocoder実挙動、実Yahoo/Open-Meteo通信・API quotaは未実施。WorkManager `APPEND_OR_REPLACE`自体を実端末で実行したとは扱わない。Worker共有本番実行関数と永続DataStore、queue境界をJVMで確認した。
- Fake fetch/targetは外部サービス、位置permission、端末schedulerの実挙動を保証しない。`.github/workflows`の対象branch上の有無とActions履歴は登録後に再確認する。Actionsは起動しない。

## モデル・環境

- 実行環境からメインモデル名・推論強度を確認できないため、GPT-6 Luna使用実績は断定しない。独立レビュー担当のモデル名も確認できていない。モデルのトークン消費量は取得できない。
