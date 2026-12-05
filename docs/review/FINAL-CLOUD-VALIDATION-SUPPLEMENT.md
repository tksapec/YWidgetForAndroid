# Batch 13-FINAL Cloud検証補足

作成日: 2026-12-05

## 比較点と範囲

- 指定remote基準 `renewal/develop` = `e328459343468456e8ff13bba1cea7554441b663`、tree `59a0791f2c7170bcf85a7b91e581d48f0c8e8481`。
- 指示branch `review/instructions` = `7f82ea0d5253b139f473f1c3ab0db69632b4204b`。指示ファイルblob `2f8b23c1d0c0380741f7c6c9a619fef9eb5a07bb`。
- 基準は144 blob。Batch 13-FINAL変更後は既存差分を含め146コード/テスト・リソースを構成し、本補足を含む3新規文書の追加後に149 blobとなる見込み。最終実数はremote tree確認時に報告。
- 既存のBATCH-13文書内の `020244…` と37/38は直前のBatch 13作業当時の記録。今回のe328基準と38/39は混同せず、この補足を最新状態の証拠とする。

## 完了したCloud検証

| 検証 | 結果 |
|---|---|
| Kotlin製品ソース・回帰テスト | `tools/compile-batch04-android-sources.sh` 成功。13 core + 25 Android-dependent製品ソース、39 test classes、391 tests成功。対象はAndroid API 35とCloudにキャッシュ済み依存/代替 compile artifacts。 |
| Settings backup境界 | 64個人profile、最大256-char fixed query、512-char keyword list、3 launcher slots、全カテゴリ/全9 overrideのencode/decode一致、256KiB内、65件拒否。日本語文字列のUTF-8境界と256KiB超過拒否。実DataStore export/preview/apply/re-exportの64件結合ケース。 |
| Work scheduling結果 | pending Futureは完了前に成功扱いされない。成功/失敗/Unavailable/NotRequired合成、例外のFailed変換、CancellationException伝播を回帰。 |
| XML | `app/src/main` のXML 9件すべてPython ElementTree parse成功。 |
| Shell syntax | `bash -n tools/compile-batch04-android-sources.sh` 成功。 |
| Diff hygiene | `git diff --check` 成功。レポート追加後は全新規文書のtrailing whitespaceとCSV row/column整合も登録前検査。 |

## 独立レビュー

Superpowers `requesting-code-review` の読取り専用独立レビューで、38 Kotlinソースと39テストファイル全体を確認し、R-076/R-078修正に重大指摘なし。追加の全体文書レビューでREADME、CHANGELOG、Yahoo setup、build設定、9 XML、Gradle wrapper scripts、helper scripts、履歴reports/plans/specsも読了（Batch 05/06 reportは個別に再確認）。R-077の台帳根拠・古い件数は今回の `FINAL-AUDIT-SUPPLEMENT.csv` と本補足で補完。独立レビュー担当はテスト実行をしておらず、391件の実行確認は本Cloudセッションの結果。

## Cloudで未実施・制約

- 正式Gradle buildは前回の試行でwildcard IPを判定できない環境エラーによりGradle project task開始前に失敗。条件不変のため再試行なし。
- Android端末、SAF picker、実WorkManager Operation、実Glance widget描画/サイズ、位置権限の実失効、外部API通信、ネットワーク/電池実測、署名とAPK install/distributionは未確認。
- API 35/cache artifactによるcompile/testを正式Gradle Android buildや実機検証と同一視しない。
- Yahoo利用条件・attribution・商用公開・配布可否は調査していない。

## 登録前の証拠化

登録前に、現行ファイルのSHA/byte/modeをGit blobとして算出し、基準treeと比較して変更パスを限定する。`renewal/develop` HEADが指定基準と一致すること、`.github/workflows` が変更対象treeにないこと、PRを作成しないことを確認後、検証済みtree/commitをnon-force expected-SHA更新で登録する。登録後は全149 pathをremote treeと照合し、追加/変更blobはSHA/byte/modeを比較する。Actions push runsを当該commit SHAで照会し、PRを作らず、main/指示branchが不変であることを確認する。
