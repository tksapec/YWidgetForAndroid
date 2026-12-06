# LOCAL-06 最終統合・公開記録

## 修正と受入

- Glanceの既存描画セッションにWidget ID別のDataStore設定Flowを接続し、更新された天気データと更新状態を表示に反映します。
- 天気の鮮度判定を節電モードの実効更新間隔に合わせました。既存設定、位置情報の秘匿、記事履歴、Widget配置、署名、package、version、SDKは維持しています。
- ユーザーから、対象の天気表示・「更新中」残留が実機で解消したとの確認を受けました。これは対象不具合についての手動受入結果です。他の未実施実機項目を合格扱いしません。

## 自動検証とAPK

- `:app:testDebugUnitTest`: 395件成功、失敗0、スキップ0。
- `:app:lintRelease`: エラー0、警告9、情報4。以前のLint記録にあった20警告のうち11件は依存ライブラリの新バージョン案内 (`GradleDependency`) で、今回のoffline実行では表示されませんでした。残る9警告のIDは以前の記録と一致し、Lint設定・依存関係の変更や警告抑制はありません。
- `:app:assembleRelease`、`:app:signingReport`、APK署名検証: 成功。公開コミットでは製品ソース、テスト、ビルド構成を変更していないため、再ビルド・再テストは行っていません。
- 保全済みAPK: `app/build/outputs/versioned-apk/release/YWidget-v1.2.apk`。9,757,693 bytes、SHA-256 `93CCA245D8E0ECDCD37F7801C1F112A7A753F5C293997059DD3B51F974DF458B`、証明書SHA-256 `C05BE01FB2AD7BC92FD844154E2A00460462B469FDA098A436EEF844F827E917`、`com.tksapec.ywidget`、versionName `1.2` / versionCode `3`、minSdk `26` / targetSdk `35`。
- APK、署名鍵、端末データはリポジトリに含めていません。

## 公開範囲

- 公開用コミットは既存main `f56d0e6a5a6d48983ec37cce22ef19aef39bbdb5` を親とする新規コミットです。個人用ローカル履歴を親にせず、製品コード・テストは検証済み内容と同一です。
- `local/verification-01` を含む既存ローカルブランチとその履歴は保持しています。Push対象はmainの既存公開履歴と今回の匿名化した最終差分のみです。
- ユーザーの手動受入は対象不具合に限ります。権限取消だけで設定Flow通知がない場合の再描画や、その他の実機境界確認は未確認です。
