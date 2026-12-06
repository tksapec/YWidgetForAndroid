# LOCAL-FINAL 公開用統合報告

作成日: 2026-12-06 (JST)

## 統合内容

- 公開用候補の親は既存の `renewal/develop` commit `6a386c78807536853145068bb2435a84dfe20564` です。ローカル原本 `local/verification-01` は変更せず保持しています。
- 原本の最終treeから製品差分を適用し、端末識別情報や作業端末のパスを含むローカル検証記録は公開用候補から除外しました。原本側の記録・履歴は保持しています。
- 製品差分は設定画面のナビゲーション表示、ウィジェットのショートカット幅、およびウィジェット表示状態テストです。公開用記録とショートカット変更の設計資料を含みます。署名鍵、APK、端末データは含みません。
- 公開用候補は固定基点 `renewal/develop` を親にし、原本履歴を親系へ取り込まず、最終差分だけを一つのコミットにまとめる方式で準備しています。製品ソース、テスト、ビルド構成は原本最終treeとblob単位で一致しています。

## 検証証跡

- 修正後の正式Gradle実行結果: `testDebugUnitTest` 392 tests、失敗0・error 0・skip 0。`lintRelease` はerror 0、warning 20。`assembleRelease` と `signingReport` は成功。
- 既存最終APK (公開対象外): `app/build/outputs/versioned-apk/release/YWidget-v1.2.apk`、9,757,693 bytes、SHA-256 `C8351114CE0BB265B98652AF167F5108CBB924DBCEF40219F00A5EBE63F8D466`。
- APK署名検証は成功し、証明書SHA-256は `C05BE01FB2AD7BC92FD844154E2A00460462B469FDA098A436EEF844F827E917`。package `com.tksapec.ywidget`、versionCode `3`、versionName `1.2`。
- APKと証跡は既存ローカル成果物を使用し、再ビルドしていません。ソース修正後の設定画面ナビゲーション表示、画面境界、最小幅、実データ復元の実機確認は未実施で、ユーザー確認待ちです。

## 公開前の安全確認

- 公開候補は固定基点からの単一コミットとして準備しています。ローカルcommit identity設定は既存公開mainのidentityと一致します。作成後のcommit metadataもPush前に照合します。
- `origin/main..origin/renewal/develop`の到達可能オブジェクト670件 (commit 24、tree 365、blob 281) を調べ、281個のテキストblobに対する端末識別子、Windows profile path、秘密鍵、token/secret形式の検査で該当なしでした。公開用の変更ファイルは7件で、`git diff --check`は成功しました。
- 独立レビューではCritical/High指摘はありませんでした。指摘された公開資料の記述を修正し、端末機種名を一般化しました。
- ローカル原本の個人情報を含む記録はこの公開用差分に含めません。既存の公開履歴は変更しません。
- GitHub Actionsは起動せず、端末操作・ADB・PR操作・release作成も行いません。

## 清掃状況

- 既存worktreeとAPK・テスト/Lint証跡を保持しました。過去に削除を拒否された再生成可能なGradle/build生成物は再試行せず残しています。容量確保の削除量は今回0 bytesです。
