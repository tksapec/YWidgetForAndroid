# Local Windows引継ぎ準備 (実行はBatch 13以降)

この文書はWindows上での確認手順の準備です。今回のCloud作業ではローカルCodexへ移行せず、PC/端末の変更、APK生成、インストール、配布を実施しません。ChatGPTによるBatch 12レビューが完了するまでローカル手順を開始しないでください。

## 対象commitの確定

基準commitは `c5382c24cfce9e44bfa339b14a7568a8b4c3aad4`、基準treeは `285053e91bb4b767c31c7cea50e7cbfd7eccd5b6` です。検証済みBatch 12差分はレビュー後に `renewal/develop` へ登録します。**次Batchの対象には移動ブランチ名ではなく、ChatGPTレビュー完了通知に記載する登録後40桁commit SHAを指定**し、その親commit/treeが確認できてからcheckoutしてください。レビュー前は対象SHA未確定です。

PowerShellでの事前確認例:

```powershell
$approvedSha = "<ChatGPTレビュー完了通知にある40桁SHA>"
git status --short
git fetch origin renewal/develop
git cat-file -t $approvedSha
git show --no-patch --format="%H%n%P" $approvedSha
git show -s --format="%T" $approvedSha
```

statusにローカル変更があれば触らず、個別に退避/保全方法を判断してください。checkoutは通常の利用中checkoutでなく、別ディレクトリのworktree/cloneを推奨します。mainや指示専用branchへ切り替えず、アンインストール・既存DataStore消去を行いません。

## Cloudでは未確認のビルド環境条件

- 既存Gradle Wrapperを維持する。Kotlin/JDKは17基準。
- Android Gradle Pluginが要求するAndroid SDK platform/build-toolsを、既存プロジェクト設定から確認。今回使ったAPI 35 android.jarはCloudのstub compile用で、正式Gradle buildの代替ではありません。
- Gradle dependency/plugin取得が必要な場合は既存lock/versionを確認し、依存更新・wrapper更新をしない。
- 署名鍵を取得/生成/変更/共有しない。debug/release署名の違いを確認するまでは既存インストール更新用APKとして扱わない。

## 後続レビュー承認後に実行する検証候補

リポジトリrootから、まず既存設定を読み取り、承認済みcommitに一致することを確認して順に実行します:

```powershell
.\gradlew.bat testDebugUnitTest
.\gradlew.bat lintRelease
.\gradlew.bat assembleRelease
.\gradlew.bat signingReport
Get-FileHash .\app\build\outputs\apk\release\app-release.apk -Algorithm SHA256
& "$env:ANDROID_HOME\build-tools\<installed-version>\apksigner.bat" verify --print-certs .\app\build\outputs\apk\release\app-release.apk
```

実際のSDK/build-tools pathとAPK pathはAGP出力で確認してください。ビルド設定・署名設定は変更せず、署名結果を現行インストールの署名と比較する方法を確認してから、別途許可を得た端末更新テストを検討します。秘密鍵/署名情報/APKをGitへ追加しません。

## 実機/端末での手動確認項目（後続許可が必要）

- 既存アプリを消さずに同一package/signature条件でupdateできるか、旧DataStore設定/個別Widget/保存ニュースを保持するか。
- Widget 4x2、最小250x110dp、横縦resize、既存ニュース領域/タップ/launcher/日付表示、文字拡大・明暗テーマ・長文・失敗時表示。
- 複数Widgetの個別設定/共通cache、News history 20件pagination、記事を開く/既読/保存、SAF export/import・cancel・bad file・複数Widget手動mapping。
- 節約モードOFF/ONと手動更新/再起動後の希望・実効interval。WorkManagerは指定時刻の厳密実行を保証しない。
- 現在地permission拒否/失効、固定地域、雨予報/forecastの古さ・失敗。自動警報取得/通知は未提供。公式警報リンクと公的情報の区別を確認。
- アクセシビリティ/スクリーンリーダー/大型font/色以外の状態識別、操作競合、レンダリング遅延、電池/通信回数を計測。計測前の削減率や速報性を断定しない。

SAF、Launcher、Android/Glance、WorkManager、network, accessibility, performance, signature, update compatibilityはCloud fixtureで代替確認できていません。次のローカル検証に進む条件と端末操作の承認はBatch 13の指示に従います。
