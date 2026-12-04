# Batch 06 — 再現可能な検証・端末確認計画

作成日: 2026-12-04
対象ソース基準: `renewal/develop` `76bcc21c0d99809a95d98beb2a5259c6835ece72`
アプリ: minSdk 26 / targetSdk 35 / applicationId と既存署名設定を維持
この文書は今後の検証手順です。未実施の項目を実施済みとは扱いません。

## 1. 正規Gradle環境での検証

ネットワーク制限のない正規Cloud/Windows環境で、以下を実行します。Actionsや未承認の外部ビルド環境には移しません。

1. `git fetch origin renewal/develop` 後、`git worktree add --detach <隔離パス> <検証対象の40桁SHA>` を実行し、`git rev-parse HEAD` が指定SHA、`git status --short` が空であることを確認します。既存のユーザーチェックアウトや設定を上書きしません。
2. JDK 17、Android SDK 35、Wrapperが使うGradleの版を記録します。`gradlew.bat --version` を実行してから、順に次を実行します。

```powershell
.\gradlew.bat --no-daemon testDebugUnitTest
.\gradlew.bat --no-daemon lintRelease
.\gradlew.bat --no-daemon assembleRelease
.\gradlew.bat --no-daemon signingReport
```

3. 各コマンドの終了コード、テスト数/失敗/skip、Lint issue IDと重大度、Gradle resolved dependency graphを記録します。既存テストの削除・skip・期待値弱体化で通さないでください。Lintは既知のR-005〜009を含め新規・既存を分け、既存のままの指摘と本変更由来の指摘を記録します。
4. APKが生成された場合に限り `apkanalyzer` / `aapt dump badging` / `apksigner verify --print-certs` を使い、package、versionCode/name、min/target SDK、ABI、サイズ、SHA-256、証明書SHA-256 fingerprintを記録します。APK内の変更ソースと許可済みManifest/resourceを確認します。APKや秘密値はコミットしません。
5. 既存利用者の端末または安全に取得された既知のfingerprintと、インストール済みAPKの証明書fingerprintを比較します。鍵・keystore・パスワード・Client Secretは出力、転送、Git登録しません。照合できないAPKは既存アプリへの更新に使いません。アンインストール、データ消去、署名変更は行いません。
6. 更新試験は隔離端末で、署名一致とバックアップ状態を確認してから実施します。既存アプリの上書き更新のみとし、配置済みWidget、DataStore設定、ニュース/天気キャッシュ、WorkManager予約の保持を確認します。失敗時はアプリデータを消さずに記録し、元APKへ戻す手順が成立することを事前確認します。

## 2. API 26 / API 35 実機・emulator試験

外部APIを使わず、固定fixture/mockで実施します。試験端末、API、ランチャー、画面倍率、文字倍率、配置セル寸法を記録し、実測値と静的推定を分けます。

| 領域 | 条件 | 合格条件 |
|---|---|---|
| Provider/manifest | API 26、API 35で導入・起動・追加 | 4x2、min 250x110dp、横/縦resizeと現行provider、既存配置のまま動作。metadata差分なし |
| 配置・サイズ | 標準、最小、横長、縦長、Compact/Standard/Large | Header→divider→必要時のみfresh雨表示→ニュース一覧→footerを維持。ニュース領域が残り、操作が消えない |
| 内容密度 | 3/8件、1〜3 launcher、複数カテゴリ、長い日本語/絵文字 | 件数選択、記事tap、各shortcut、今日の項目、更新tapが動く。文字切断や重なりは実画面で記録 |
| 高さ/文字 | 110dp、120dp、121dp境界、文字倍率標準/大 | 120dp以下だけ縦spacing適応。32dp refresh操作/本文fontは維持。重要な本文と状態が読める |
| 天気/雨 | disabled、未設定、正常、権限拒否、古い値、error、fresh警報/警報なし | 既存表示・キャッシュ・期限・opt-inを維持。fresh警報だけ表示し、文字状態でも識別できる |
| 状態競合 | refresh中/queued/retry/offline/backoff/stale/cancel/new generation | 新generationを古いStale表示が隠さず、retry queueが維持され、旧workerが新stateを消さない |
| 設定画面 | 回転/復帰、連続カテゴリ変更、予約失敗、DataStore失敗、権限拒否/取消 | 未保存固定地域入力が保持される。保存/予約/描画失敗が区別され、古い操作が最新設定を上書きしない |
| 読み上げ/操作 | TalkBack、focus順序、touch bounds | 設定画面の48dp目安、Widget各操作のラベル・フォーカス可能性・実操作を確認。Glance制約は指摘として残す |

## 3. WorkManager / DataStore 統合試験

- WorkManager 2.10.0で通常完了、timeout、HTTP transient、非retry、3 attempt上限、10分backoff、offline/Doze、worker置換/cancel、プロセスkill/再起動を再現します。
- 取得後のサービス保存前、保存直後、最終finish前にworkerを停止し、同じgenerationでは未完了サービスだけが再試行され、完了済みサービスが不要に再取得されないことを確認します。retry v1/v2と旧worker inputもfixtureで読み込みます。
- DataStoreで固定地域query/modeのtransaction、refresh generation、retry対象、サービス結果/refresh flagのcommit順序を観測します。旧世代保存拒否、user refreshによる旧retry消去、連続カテゴリ選択、設定保存の失敗/取消を含めます。
- Android `XmlPullParser`/Expat実providerで通常RSS、DOCTYPE/external entity拒否、応答byte/item/field上限、gzip/redirect、transport truncationをfixture検証します。JVM mockの成功を実Android provider成功の代わりにしません。
- 本番API、実座標、アカウント、実ユーザーデータは使いません。許可されたfixtureで用意できない条件は未実施に分類します。

## 4. 現在のCloudでの制約と記録

現在のCloud sandboxではlocalhost socket bindが `PermissionError: Operation not permitted` で拒否されました。過去に確認済みのGradle daemon socket制限から環境が変化した証拠はなく、full Gradle taskは再試行しません。制限を回避する設定変更やホスト移行は行いません。APK、Lint、正式依存解決、署名、Android provider、UI実画面、実機更新互換性の結果は取得できないため、別環境の上記手順で確認します。
