# LOCAL-05 設定画面ナビゲーションバー視認性 修正報告

作成日: 2026-12-06 (JST)

## 結果

設定画面の明るい背景に対して、ナビゲーション操作表示が暗色になるよう修正しました。既存のライトテーマ、ステータスバー、safe-drawing insets、minSdk/targetSdk、依存関係、署名、applicationId、version、ユーザーデータを変更していません。実機表示はユーザー確認待ちです。

## 原因と修正

- `Theme.YWidget`は`Theme.Material.Light.NoActionBar`を親にし、`navigationBarColor`を`#F7F7F7`に設定しています。Compose側の`MaterialTheme`/ルート`Surface`も明るいテーマで、設定画面の縦スクロール`Column`には`WindowInsets.safeDrawing`があります。
- 旧設定は明るいナビ領域を指定する一方、ナビゲーションアイコン/操作表示を暗色にする明示設定がありませんでした。targetSdk 35ではedge-to-edgeが強制され、ナビゲーション背景は従来の固定色だけでは決まりません。公式資料: [AndroidX WindowInsetsControllerCompat](https://developer.android.com/reference/androidx/core/view/WindowInsetsControllerCompat)、[System bar protection](https://developer.android.com/develop/ui/compose/system/system-bars)。
- 最初に`android:windowLightNavigationBar`をテーマに追加したところ、`lintRelease`が`NewApi`エラーを検出しました。この属性はminSdk 26に対してAPI 27が必要です。minSdkを変更したりLintを抑制せず、その属性を取り除きました。
- 最終修正は`MainActivity.onCreate()`で`super.onCreate()`直後、`setContent`前に`WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars = true`を設定するものです。既存の`androidx.core:core-ktx:1.15.0`を使い、新規依存はありません。API 26以降をサポートする互換APIです。
- edge-to-edgeのopt-out、ナビバー非表示、contrast enforcementの無効化、背景色変更、insets/padding、IME動作には触れていません。システムバー背景の不透明表示は保証しません。特にAPI 35のジェスチャーナビ背景は透明/システム制御になり得て、3ボタンではシステムのコントラストscrimが適用される場合があります。この変更はナビゲーション操作表示を暗くする要求であり、背景色を固定するものではありません。

## 独立レビュー

- 実装者とは別のGPT-6 Luna / Low reviewerが、修正差分、core 1.15.0、API 26、targetSdk 35、起動時の適用タイミング、既存safeDrawing、contrast enforcementを読取専用で確認しました。
- 指摘なし。設定は`setContent`より前に適用されるため初回描画前に要求され、ステータスバー属性やinsets処理との競合は見つかりませんでした。
- これは静的コードレビューです。Androidシステムが描く実際のジェスチャーバー背景・アイコン表示は実機確認していません。

## 正式Gradle検証

既存環境を使い、オフライン・単一worker・no-daemonで1回の修正後実行を行いました。ツールや依存を追加していません。

```text
:app:testDebugUnitTest :app:lintRelease :app:assembleRelease :app:signingReport
```

- `testDebugUnitTest`: 39 XML suites / 392 tests、failures 0 / errors 0 / skipped 0。修正後に実行済み。
- `lintRelease`: 0 errors / 20 warnings。20 warningsは既存評価値と同数です。初回のテーマ属性案だけはAPI 27要件で失敗し、互換APIへ修正してから成功しました。
- `assembleRelease`: 成功。versioned APK copy taskも成功。
- `signingReport`: release variantは既存debug signing configを使用。既存の証明書fingerprintを維持。
- 実機、ADB、Computer Use、外部API通信は使用していません。実効メインモデルは独立確認不能ですが、ローカルconfigはGPT-6 Luna / Low / defaultです。

## 最終APK

- Path: `app/build/outputs/versioned-apk/release/YWidget-v1.2.apk`
- Size: 9,757,693 bytes
- SHA-256: `C8351114CE0BB265B98652AF167F5108CBB924DBCEF40219F00A5EBE63F8D466`
- `apksigner verify`: exit 0
- Certificate SHA-256: `C05BE01FB2AD7BC92FD844154E2A00460462B469FDA098A436EEF844F827E917`
- Package: `com.tksapec.ywidget`; versionCode `3`; versionName `1.2`; minSdk `26`; targetSdk `35`。

## ユーザー実機確認

インストールや端末操作は行っていません。ユーザー側で、設定画面起動直後のナビゲーションアイコン/ジェスチャーハンドルの視認性、3ボタンとジェスチャーナビの背景挙動、最下部項目の表示、IME表示後のスクロールとsafe-areaを確認してください。システムのナビバー背景が透明またはscrim付きでも、操作表示が背景に対して読みやすいことを確認します。

## 差分・停止条件

変更は`app/src/main/java/com/tksapec/ywidget/MainActivity.kt`のimportと起動時設定、ならびに本報告のみです。製品コードの変更は上記のナビゲーション表示設定1行だけです。ChatGPTレビュー待ちで停止します。GitHub Push、Actions、PR変更、実機インストールはしていません。
