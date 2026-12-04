# Batch 07C 検証計画

## 目的と制約

R-043〜R-048を修正し、個別設定・共有キャッシュ・更新要求・地域別取得を本番Workerから保存・Widget表示・再試行・終了まで結合して確認する。既存のWidget寸法、基本レイアウト、設定形式との互換性を維持する。Gradleタスク、APK生成、実API通信、GitHub Actions、PR作成、Batch 08には着手しない。

## 実行する検証

1. `tools/compile-batch04-android-sources.sh`で全Kotlin製品ソースと全テストソースをコンパイルし、全JUnitテストを実行する。
2. DataStore-backed統合テストから、RainAlertWorkerが呼び出す`executeRainRefresh`を直接実行する。偽取得器と固定時刻を使って、期限到来・fresh・上限超過地域、成功保存、Widget設定投影、通信失敗、永続再試行、次回成功、エラー/refresh/retry状態の消去を検証する。
3. 世代置換時の古い更新中マーカー清掃、古いWorkerによる新所有者マーカー消去拒否、共通/個別スコープ、手動雨要求のclaim/release/dispatch、空の共通ニュース投影下の個別ニュース保存、64個の個別Widgetと共通ownerのcache上限を回帰確認する。
4. `git diff --check`と最終差分の範囲確認を行う。既存の寸法/基本レイアウト定義、Manifest、権限、依存関係、ビルド設定に変更がないことを確認する。
5. 実装者と別のレビュー担当にR-043〜048、要求から表示/再試行/終了までの状態遷移、世代・設定所有権、回帰範囲をレビューしてもらい、P1/P2指摘を修正後に検証を再実行する。

## 結果

実行結果と未実施境界は、検証終了後に`BATCH-07C-REPORT.md`へ記録する。
