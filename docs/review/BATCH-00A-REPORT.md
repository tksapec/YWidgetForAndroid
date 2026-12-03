# Batch 00A 基準監査補完報告

## 1. 基準、指示、作業条件

- 製品基準コミット: `7e6923a989c2543a4afdd0e93bdc6a60714e3b31` (`main`)
- 前回作業基準: `renewal/develop` の `c6f9474c28a929c93f3261548f2031f0d81f55fc`
- 指示書コミット: `55caf83a18da0bd97ffcc6348f0a63d02a40f7f9`
- `BATCH-00.md` の blob SHA: `2ab14826317991f8f878425625386459338b6142`
- `BATCH-00A.md` の blob SHA: `68683f15a0c19e4c25386ff662207e8c07f9c120`
- いずれも GitHub connector の `review/instructions` ref から取得。作業ブランチに統合していない。
- 使用モデルは GPT-6 Luna。思考設定はこのセッションから確認できず、変更もできない。上位モデルは使っていない。
- 作業は監査補完だけ。製品コード、テスト、既存文書、Gradle/依存設定、署名、寸法は変更しない。main、PR #4、Actionsに操作しない。

## 2. Cloud環境の調査と復旧状況

この実行環境では `/workspace/YWidgetForAndroid` がブランチ `work`、HEADは製品基準SHA、追跡差分なしで始まった。remote URLはGitHub HTTPS、fetch refspecは `+refs/heads/main:refs/remotes/origin/main`。`git fetch origin renewal/develop` は `proxy port 8080` に接続できず失敗した。環境変数名だけ確認し、値、認証情報、proxy設定を出力・変更していない。ネットワーク制約を迂回していない。

前回の「SDK・署名ツールがない」という判断は誤りだった。既存の `/workspace/.ywidget-tools` に JDK 17.0.18、Android SDK platform 35 (revision 2)、Build Tools 34.0.0、Gradle 8.10.2、Gradle user home と既存キャッシュを確認した。前回の lock 失敗は `/home/agent/.gradle` が存在しなかったため。既存書込み可能領域を `GRADLE_USER_HOME` に指定し、タスクを試した。

Gradle Wrapper と展開済み Gradle の双方で `--offline --no-daemon` を指定しても、Gradle 8.10.2 が single-use daemon を作り、localhost socket bind に対し `java.net.SocketException: Operation not permitted` で停止した。daemon JVM argsも空にして一度再試行したが同じ結果。サンドボックス制限と判断し、環境設定の変更や権限回避は行わず再試行を終了した。

Git treeで `gradlew` は mode `100644`。checkout上のmode `600` と実行属性なしは展開差で、READMEの対象手順はWindows PowerShellの `gradlew.bat`。従ってR-002は製品欠陥でなく環境制約として整理する。treeにある全63ファイルのmode/blob SHAを基準commitから取得し、一覧を本書の付録に収録した。

## 3. 基準ファイル一覧

以下は `git ls-tree -r --long 7e6923a989c2543a4afdd0e93bdc6a60714e3b31` の出力。全ファイルのGit modeは `100644`。生成物は基準Git treeに含まれず、ソース一覧に混ぜていない。

| パス | 分類・役割 | 基準blob SHA |
|---|---|---|
| `.gitignore` | リポジトリ設定 | `7ae353f1bdf562753530669c95f6fd3a40d6f3a9` |
| `CHANGELOG.md` | 文書 | `d140b01ae61bce6578e9980a002a072354bf302a` |
| `README.md` | 文書・機能/ビルド案内 | `6b9b3d54dee07a43dd3f1dabb13f857518d0de0a` |
| `app/build.gradle.kts` | Androidビルド・依存設定 | `19b1467b1433837bf27fda717026cd6c9a53b981` |
| `app/src/main/AndroidManifest.xml` | 権限・Activity・receiver | `65e40d75ba99d79b35314e6a9f86bfe7363cb262` |
| `app/src/main/java/com/tksapec/ywidget/MainActivity.kt` | Compose設定画面・操作 | `f8fc25beb3f16f962b33ae8081bf0c96d7dbc935` |
| `app/src/main/java/com/tksapec/ywidget/data/Models.kt` | 設定/表示モデル、鮮度、分類 | `7f5dc05d2b6382101ae519ca83025019626530fa` |
| `app/src/main/java/com/tksapec/ywidget/data/RainAlert.kt` | 雨量地点・評価・期限 | `104d346dbef8e32375de58ac5f346601bae72778` |
| `app/src/main/java/com/tksapec/ywidget/data/RefreshPolicy.kt` | 世代・時刻・再試行・URL判定 | `8bcf5cc965f2ebdbaa500d263f93f8f3bf3e75d9` |
| `app/src/main/java/com/tksapec/ywidget/data/WidgetPreferences.kt` | DataStore読書き・キャッシュ・guard | `1f5548f7e6347fab45a375cb64ec927816a2c063` |
| `app/src/main/java/com/tksapec/ywidget/network/RssClient.kt` | RSS取得・XML解析 | `9808d00329b91acb36f1417480408a5aeff4f112` |
| `app/src/main/java/com/tksapec/ywidget/network/WeatherClient.kt` | 現在天気取得・JSON解析 | `4ea15bfab838d076eb9dd52cba036ba1ded077df` |
| `app/src/main/java/com/tksapec/ywidget/network/YahooRainClient.kt` | 雨データ取得・JSON/地点検証 | `cd62d9a45104af0bc4718e63863783a81c56bf97` |
| `app/src/main/java/com/tksapec/ywidget/widget/YWidget.kt` | Glance描画、Action、receiver | `8ecc866b75d9bfccdc9a36f4427c6a9145b901c3` |
| `app/src/main/java/com/tksapec/ywidget/work/RainAlertExpiryWorker.kt` | 雨情報期限処理 | `f72272f1aec87f34cc91291423657f6d82cd3ce9` |
| `app/src/main/java/com/tksapec/ywidget/work/RainAlertScheduleCoordinator.kt` | 雨予報登録の直列化 | `89c2814d5e665ed9c486ee958eeb8bd2136eea50` |
| `app/src/main/java/com/tksapec/ywidget/work/RainAlertWorker.kt` | 雨予報取得・世代/位置guard | `ec8e2f4bff077ad0e2e9e8e22d7e785b16be4924` |
| `app/src/main/java/com/tksapec/ywidget/work/RefreshEnqueueCoordinator.kt` | 更新予約の直列化 | `d13689df4307cb2763cab139df1bad07c6f10901` |
| `app/src/main/java/com/tksapec/ywidget/work/RefreshStateCleanupWorker.kt` | 更新中状態の期限回復 | `a4d3da4ab9e50ac21e5411f84fd9be386cb52536` |
| `app/src/main/java/com/tksapec/ywidget/work/RefreshTriggerWorker.kt` | 周期tickからの即時取得予約 | `38306491f20b052c3e6b18f0e1c1bea044a6e22d` |
| `app/src/main/java/com/tksapec/ywidget/work/RefreshWorker.kt` | ニュース/天気取得、現在地解決、Work登録 | `cebe769c6835c2dd0190eaebe410ef12ec209eee` |
| `app/src/main/java/com/tksapec/ywidget/work/WidgetRefreshSetupWorker.kt` | 配置/起動/時刻変更時の登録 | `e9dad2f81bda1db0587e88cb19acb486b035114a` |
| `app/src/main/res/drawable/ic_launcher_background.xml` | Launcher背景drawable | `6c9ee49798ed12d98378c96928c3727a9debd162` |
| `app/src/main/res/drawable/ic_launcher_foreground.xml` | Launcher前景drawable | `863beb0ebe406d5933c45e2c5a3f66072264892c` |
| `app/src/main/res/layout/glance_widget_loading.xml` | Widget初期layout | `adb5c077d1d63b711d37a8860e879f5cf3690e43` |
| `app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml` | Adaptive icon | `6b78462d615bfe7003b31d0534dcad416b75ad25` |
| `app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml` | Adaptive round icon | `6b78462d615bfe7003b31d0534dcad416b75ad25` |
| `app/src/main/res/values/strings.xml` | Android文字列 | `de9fe9eb7194ed6a06cbbbf4dbd0693e5149fa3c` |
| `app/src/main/res/values/styles.xml` | Androidテーマ | `263c9dbc87a118849a5d248ad8491d6ca92dee7a` |
| `app/src/main/res/xml/ywidget_info.xml` | Widgetサイズ/resize契約 | `0583bc257519eaf1b9a4bc07e5209f63dffd27aa` |
| `app/src/test/java/com/tksapec/ywidget/data/RainAlertOwnershipTest.kt` | 雨書込み世代・位置所有権 | `73f78f910a665973351110ab89611a4e3a88303e` |
| `app/src/test/java/com/tksapec/ywidget/data/RainAlertTest.kt` | 雨地点/閾値/鮮度/期限 | `fa71314046362d0b64e3cbfb2ec952fc4859d818` |
| `app/src/test/java/com/tksapec/ywidget/data/RefreshPolicyTest.kt` | 世代/鮮度/再試行/URL | `d918e7260ee243d82acb20c596f0c2ca84a21094` |
| `app/src/test/java/com/tksapec/ywidget/data/WidgetPreferencesTest.kt` | DataStore状態遷移/guard | `5c9aa168f159e85c869440d72ceedee57d4d1798` |
| `app/src/test/java/com/tksapec/ywidget/data/WidgetSettingsTest.kt` | 設定・更新状態ポリシー | `d3a73ff86e3b3a41bf8fb18b39df297674af326e` |
| `app/src/test/java/com/tksapec/ywidget/network/RssClientTest.kt` | RSS成功/parse/HTTP分類 | `21250d50692a762fac9dcacc49c2eecdf73665ce` |
| `app/src/test/java/com/tksapec/ywidget/network/WeatherClientTest.kt` | 天気JSON必須値/正常値 | `ba4c1a11dbabb609c5f53331b9094d9adf8707c7` |
| `app/src/test/java/com/tksapec/ywidget/network/YahooRainClientTest.kt` | 雨JSON解析/URL | `c89ca1b82c4b3221ad23f07505916dc7fb38fa27` |
| `app/src/test/java/com/tksapec/ywidget/network/YahooRainClientValidationTest.kt` | 座標/地点重複/欠損 | `f3d46aaaf22c0939e74fc078cf96d62573b813e1` |
| `app/src/test/java/com/tksapec/ywidget/widget/RainAlertDisplayTest.kt` | 雨表示状態 | `69d6445891a8957ec15777831fa8af61deb88980` |
| `app/src/test/java/com/tksapec/ywidget/widget/WeatherDisplayTest.kt` | 天気表示状態 | `8842d5056a6ee84dd90d802070c8807d3032c504` |
| `app/src/test/java/com/tksapec/ywidget/widget/WidgetDisplayStateTest.kt` | Widget表示状態 | `91d58797386d6fa55abb46a9b56f5dae366d891b` |
| `app/src/test/java/com/tksapec/ywidget/widget/WidgetUpdateResultTest.kt` | Glance更新結果 | `869ddbc1073cadc7a0a420a73879bc6f64797980` |
| `app/src/test/java/com/tksapec/ywidget/work/CurrentLocationFallbackTest.kt` | 現在地fallback | `593f1a554ed9cfcb254353c68724aef65a4e4011` |
| `app/src/test/java/com/tksapec/ywidget/work/RainAlertExpiryWorkerTest.kt` | 雨期限Worker | `9ef82718f0f312c76f5da794f6536728b883d6a6` |
| `app/src/test/java/com/tksapec/ywidget/work/RainAlertOptInTest.kt` | 雨機能opt-in | `9646ebdd6c940f4761d95b60feaa97d8124296d7` |
| `app/src/test/java/com/tksapec/ywidget/work/RainAlertScheduleCoordinatorTest.kt` | 雨schedule直列化/失敗 | `cffd232ab902a92a8947c108ce63ab54c52a046a` |
| `app/src/test/java/com/tksapec/ywidget/work/RainAlertWorkerTest.kt` | 雨Worker/位置/再試行 | `3a26040119000b1bfae067c51800e275682df2b9` |
| `app/src/test/java/com/tksapec/ywidget/work/RefreshEnqueueCoordinatorTest.kt` | 更新予約直列化 | `92c640646e31ff78391b238dcf3f26036486bc1e` |
| `app/src/test/java/com/tksapec/ywidget/work/RefreshWorkerPolicyTest.kt` | RefreshWorker状態/再試行 | `c19b82d3cdb9813640a4f32bdaf5fd9a1f03bfb9` |
| `build.gradle.kts` | Plugin version | `70dfb636259e810dd83b5be535d1a6ca39f3bfb3` |
| `docs/RELEASE.md` | 内部配布・署名文書 | `b78ee1d437ffdb231e8637bb8c416e1e9db212c5` |
| `docs/YAHOO_RAIN_API_SETUP.md` | 雨API設定/動作文書 | `a29a5e767231b4bbd94de205c86e54c9f7b9a99c` |
| `docs/superpowers/plans/2026-08-23-release-build.md` | Release実装計画 | `1df0ed7edb4a2b1a92f17416bc725f6cd2f1b3c1` |
| `docs/superpowers/plans/2026-08-23-yahoo-rain-alert.md` | 雨機能実装計画 | `7e9dd4429e7066b152d7d36d65df24664f4f05b0` |
| `docs/superpowers/specs/2026-08-23-release-build-design.md` | Release設計 | `71229d96baba6a7051431a17b8125656dd83ff06` |
| `docs/superpowers/specs/2026-08-23-yahoo-rain-alert.md` | 雨機能設計 | `1ab29b52398e363a31431ff353d87f2795b66c2f` |
| `gradle.properties` | Gradle project option | `5bac8ac504623a676070370da81ec518639e4829` |
| `gradle/wrapper/gradle-wrapper.jar` | Gradle Wrapper binary | `a4b76b9530d66f5e68d973ea569d8e19de379189` |
| `gradle/wrapper/gradle-wrapper.properties` | Wrapper 8.10.2設定 | `df97d72b8b91fa0e088ae27b1c84a6063481fe22` |
| `gradlew` | Unix Wrapper script | `f5feea6d6b116baaca5a2642d4d9fa1f47d574a7` |
| `gradlew.bat` | Windows Wrapper script | `9d21a21834d5195c278ba17baec3115b2aaab06e` |
| `settings.gradle.kts` | Repository/plugin/module設定 | `a4e652ca6f777a1aecd802216ef0d0611803cbdb` |

分類別件数は製品ソース17、テスト20、Android manifest/resource 9、文書8、build/wrapper 8、repository metadata 1。全63ファイル。テストは20クラスで、データ状態、ネットワークparse、Widget表示、Worker policyを単体検証する。統合/Android lifecycle/WorkManager実機挙動のテストはこの一覧では確認できない。

## 4. 監査補完

### WorkManager・状態遷移

Refresh経路は `YWidgetReceiver.onEnabled/onUpdate/onDisabled/onReceive` (`widget/YWidget.kt:621-648`) から `WidgetRefreshSetupWorker.enqueue` に集約される。setupは一意work `ywidget_refresh_setup` を `APPEND_OR_REPLACE` で登録し、widgetがない場合は終了、ある場合は周期更新を構成し、必要に応じて即時取得へ進む (`WidgetRefreshSetupWorker.kt:22-50, 53-72, 75-88`)。Refresh周期名は `yahoo_news_widget_periodic_refresh`、即時名は `yahoo_news_widget_refresh`。周期は `UPDATE`、ユーザー即時はgenerationを進め `REPLACE`、定期tickは状態staleなら `REPLACE`、それ以外は `KEEP`。enqueueは `RefreshEnqueueCoordinator` の Mutex/NonCancellable 区間で直列化され、ネットワーク制約・linear 10分backoff・最大3 attempt helperを持つ (`RefreshWorker.kt:479-594`, `RefreshEnqueueCoordinator.kt:8-17`, `RefreshPolicy.kt:41-48`)。

RefreshWorkerは入力generationとcurrent generationを照合し、所有できた場合だけ `markRefreshRunning`、更新状態cleanup予約、各取得・保存、finallyで `finishRefreshIfGeneration` と再描画を行う (`RefreshWorker.kt:76-101, 238-267`)。設定カテゴリ/天気位置切替、refresh state resetはgenerationをinvalidateし、旧Worker書込みを抑止する (`WidgetPreferences.kt:99-110, 143-173, 466-473`)。ニュースカテゴリ取得は並列、category/total timeoutあり。部分成功は成功記事を保持し失敗情報を表示する (`RefreshWorker.kt:103-163`)。手動 `REPLACE` による既存Worker cancellation は coroutine cancellation を再throwしfinallyで所有状態を終える経路がある。

雨経路は `yahoo_rain_alert_periodic` と `yahoo_rain_alert_immediate`、各15分周期・network constraint・linear backoff。schedule操作には専用Mutex/NonCancellable、実行Workerとexpiry Workerには実行Mutexがある。設定変更・opt-outでrain generation invalidate、cache clear、schedule cancelを行う。現在地の雨結果は世代と位置時刻/座標のwrite guardで保護。中心観測timestamp freshnessは15分以内かつ5分future skew以内。no widget / disabled時は取得せずcache clearする (`RainAlertWorker.kt:68-153, 340-419, 499-537`, `RainAlertScheduleCoordinator.kt:8-31`, `RainAlertExpiryWorker.kt:24-40, 71-85`, `WidgetPreferences.kt:132-173, 334-356, 397-463`)。

起動完了、package replaced、時刻/タイムゾーン変更でsetupを再評価する。最終Widget削除時は `onDisabled` でRefresh work cancel後、setup Workerがrain cancelと状態cleanupを行う。再起動後もWorkManager永続キューとreceiver再登録経路を前提にしている。強制停止、Doze、kill時のOS実挙動、enqueue/cancel境界の端末上競合は未検証。雨Workerの失敗はguard付き診断保存後にtransient分類しretry、HTTP非retryableではpolling cancel。部分成功時は成功キャッシュを保持する。レースの残余がないことを実機で証明したものではない。

### DataStore・保存互換性

DataStore名は `widget_settings`。`WidgetPreferences.Keys` に44個のtyped keyがある。category string、selected_categories string、display_count int、display_style string、update_interval_minutes long、news_json string、newsUpdatedAt long、newsRefreshing bool、refreshQueued bool、refreshStartedAt/refreshGeneration long、weatherEnabled bool、weatherLocationMode/locationLabel/fixedLocationQuery string、fixed coordinates double、weatherCode int、temperature double、weatherUpdatedAt long、weatherRefreshing bool、rain enabled bool/generation long/level string/minutes int/rainAt long/rainfall double/nearby bool/updatedAt long/errors string群、最終更新状態、現在地の座標/label/timestamp、launcher app slots JSONとlegacy JSON。

Defaultsは settingsFlow mapper にある。category Top、selected categoryは旧category fallback、displayCount 4を3..8にclamp、displayStyle Standard、interval 60分、取得/更新時刻0、状態flag false、generation 0、weather disabled、rain disabled、launcher slotsは空。enum unknown値は安全な既定enum、news/launcher JSON decode失敗は空一覧、legacy launcher JSONから新形式への読み出しfallback、slot正規化を行う。DataStore `edit` を個別更新に使用し、更新内の関連key変更はtransactional。明示的なmigration objectは確認されない。既存keyは保持条件であり改名/型変更にmigration設計が必要。

全widget共通の単一DataStore/settingsでありinstance ID別namespaceはない。個別Widget設定追加にはkey分割・既存default移行・同条件データ共有の設計が必要。破損したDataStore本体の復旧は本コードから確認できない。誤型のPreferences entryの挙動も専用テストが見当たらない。

### UI/Glance

設定画面はスクロール可能なCompose Columnでカテゴリ、style/count/interval、launcher app slot、weather location、Yahoo rain opt-in、location permission、固定地域入力、今すぐ更新/reset/診断を表示する (`MainActivity.kt:175-369`)。雨は初期off、Widgetがある場合のみ15分周期work。現在地権限はActivity result後に状態を再評価するが、権限取消後画面復帰時のpermission表示再同期は実機確認が必要。

Glanceは現行providerの4x2 target cell、250x110dp minimum、横縦resizeを維持する契約。描画は暗色固定背景、header/weather/refresh、任意rain bar、ニュース件数 `displayCount`、bottom actions。styleに応じたheader/item fontとvertical paddingがあり、ニュース項目のURLはHTTPS scheme/hostを確認してからACTION_VIEW。today Wikipedia、Yahoo app/web fallback、user選択アプリ起動actionがある (`YWidget.kt:155-183, 186-237, 443-490, 549-695`; URL policy `RefreshPolicy.kt:50-57`)。

Weather/rain/newsにはloading、error、cached success、stale/expiryを表示する分岐がある。GlanceはComposeと異なりAndroid RemoteViewsベース制約がある。文字拡大、幅の狭いリサイズ、複数launcher、dark/light theme適応、読み上げ・フォーカス順、位置権限取消後の画面を実機で検証していない。Widgetサイズは変更しない。

### ネットワーク、入力、プライバシー

RSS URLはNewsCategory内の固定Yahoo HTTPS URL。redirect追従は有効。HTTP timeout 10秒。HTTP failure時 `RssClient.kt:78-92` がerror streamに対して `readText().take(240)` を行うため240文字は読み取り上限ではなく、全bodyをメモリ読込してから切り詰めてログへ出す。これはR-001で確認済み。成功RSS parserはstream parseだがbyte/item/title/link長上限は見当たらない。XML parserでDTD/external entityを無効化する設定は見当たらない。安全性の実害は未再現で改善候補として扱う。

Weather/Yahoo JSONは全body `readText()` 後にparseし、response bytes、Content-Length、配列数、文字列長上限は見当たらない。10秒connect/read timeoutは設定。Weather requestは固定Open-Meteo HTTPS、Yahoo rain URLは固定HTTPS endpointでClient ID/coordinatesをquery parameterに載せる。位置情報利用時は選択地点の座標を外部weather serviceへ送信する。雨位置はforeground coarse/fine permissionと15分以内の位置キャッシュに制限。端末ログへ位置座標やClient IDを出す直接のlog文は見つからない。診断サマリーは状態時刻、更新状態、rainfall、エラー文字列等を含み座標/Client IDは含まない。RSS本文ログはR-001。

ManifestはINTERNET/NETWORK_STATE/FINE/COARSE/RECEIVE_BOOT_COMPLETED。cleartext許可設定は見当たらない。MainActivity exported trueはlauncher入口、Widget receiver exported false。client IDは公開クライアント識別子としてbuild configから参照される。Client Secretや署名passwordの平文をソースへ記載した証拠はない。releaseはdebug signing configであり、Cloudのdebug certificateを既存ユーザー端末のkeyと比較していない。

基準treeにLICENSE/NOTICEはない。Gradle cacheに複数バージョンを含む多数のPOMはあるが、キャッシュ全体は実際のrelease runtime dependency BOMではないためライセンス集計に使用していない。依存ライセンス一覧と最新API契約は未確認。README/CHANGELOGはYahoo API条件再確認を促しており、ここでは最新quota等を断定しない。

## 5. 指摘一覧（R-001〜R-011）

P0/P1相当の確認済み問題は今回見つからなかった。ただし、これは全環境・実機試験を含む不存在証明ではない。P0/P1の脅威・データ破壊は未確認として残す。

### 確認済み問題

#### R-001 — P2、通信/診断ログ/資源使用

- 確度: 高。`RssClient.kt:78-92`。非2xx時にerror body全文を`readText()`し、後から240文字に切り詰めてログへ出力。巨大bodyでも読み切り、body中の外部文字列もlogcatに残る。
- 修正案: bodyを読まずHTTP codeだけ記録し、既存`RssHttpException(responseCode)`と`finally disconnect()`を維持。
- 推奨テスト: fake connectionでerror streamが一度も読まれない、HTTP exception型/code、disconnectを確認。
- 重複整理: 前回報告のデータ/プライバシー指摘をこの一件に統合。

#### R-004 — P3、診断整合性

- 確度: 高。`RssClient.kt:28` と `WeatherClient.kt:36` はUser-Agent 1.1、`YahooRainClient.kt:38` は1.2。単一アプリ内の識別文字列が不一致。機能影響は確認されない。
- 修正案: version方針を一元化。推奨テストは3 clientのheader設定確認。

### 改善候補・確認を要する問題

#### R-002 — P3、Cloud実行制約。製品欠陥から除外

- 確度: Git modeは高、checkout filesystem上のmodeは環境固有。基準treeで`gradlew`は`100644`。READMEの実行例はWindows PowerShell `gradlew.bat`。Linuxで`./gradlew`が動かないのは期待されたmode設定に沿う。CloudのHOME未作成、daemon socket制限はenvironment側の原因。
- 製品修正案なし。Unix利用者向け追加手順は必要なら別仕様で検討。
- 推奨検証: LinuxでWrapperが必要な将来作業で、`bash gradlew`と実行環境のsocket許可を別々に確認。

#### R-003 — P2、通信入力サイズ・解析資源

- 確度: コードに明示的な上限がないことは高。実サービスが過大応答を返す可能性と実害は未測定。
- 根拠: `RssClient.kt:31,36-70,78-89`, `WeatherClient.kt:42`, `YahooRainClient.kt:43`。
- 内容: RSS XML stream parserに総byte/item/field上限なし。Weather/Rain JSONは全文readText。HTTP Content-Lengthを制限根拠にする処理もない。圧縮時サイズ、unknown-length応答も未評価。
- 修正案: 実データとAPI応答仕様から上限を定め、Content-Lengthだけに依存せずstream読取で上限を適用。RSS item/title/link、JSON array/depthも必要性を評価。根拠なく数値を決めない。
- 推奨テスト: 上限直前/超過、Content-Length欠落/不正、圧縮/部分応答、RSS要素数/文字列過多。

#### R-005 — P3、backup policy明確性

- 確度: lint警告は既存レポート上確認、実際のOS移行影響は未確認。`AndroidManifest.xml:18-24` は `allowBackup=false`。設定/配置保持を意図した製品でAPI 31+ transfer policyの明示状態を確認する余地がある。
- 修正案: 設定移行を許可するかしないかの製品方針を確認し、Android 12+ `dataExtractionRules`と旧API設定を整合させる。
- 推奨テスト: merged manifestと各backup transportのOS動作。

#### R-006 — P3、旧API Widget preview/cell metadata

- 確度: Lint report上確認。`ywidget_info.xml:7,9-10` のpreviewLayout/targetCell属性はAPI 31以降。API 26-30では無視され、旧minWidth/minHeightは存在する。
- 修正案/テスト: 旧APIと31+のlauncherでpreview/配置を確認後、必要なら専用resourceを検討。既定寸法は維持。

#### R-007 — P3、themed launcher icon

- 確度: adaptive iconにmonochrome layerがなくlint警告。対応launcherでthemed iconが提供されない可能性。
- 修正案/テスト: ブランド意図を確認して単色assetを検討し、themed icon launcherで確認。

#### R-008 — P3、loading layout overdraw可能性

- 確度: Lintが推定した可能性で、layout/theme紐付けの誤推定も説明に記載。性能実測なし。
- 根拠: `glance_widget_loading.xml:6` と既存lint `Overdraw`。
- 修正案/テスト: 実際のloading画面/themeを確認して描画測定。

#### R-009 — P3、resource qualifier整理

- 確度: mipmap-anydpi-v26 はminSdk 26なのでlintが不要qualifierと警告。機能不具合なし。
- 修正案/テスト: 全launcher icon resource選択を確認してから整理を判断。

#### R-010 — P2、雨量doubleの有限性/符号検証

- 確度: parserから評価/保存まで到達する境界はprobeで再現。実Yahooサービスがこれらの値を返すかは未確認。
- 根拠: `YahooRainClient.kt:127-136` は`doubleOrNull`後にfinite・非負確認なし。serialization-json 1.7.3のローカルprobeで`NaN`、`Infinity`、`-Infinity`、`1e999`、`-1`がprimitive doubleとして通ることを確認。`RainAlert.kt:144-156` の比較はNaNに対し閾値未満条件が成立しないためcandidateに残り得る。`RainAlertWorker.kt:117-135` は観測時刻以外のrainfall数値を拒否しない。`WidgetPreferences.saveRainAlert`がdouble保存し、`YWidget.rainAlertDisplay`が文字列化する。
- 発生条件/影響: API応答値が非有限または負値の場合、観測として保存/評価され、異常な警告表示や閾値選択になり得る。ここで実API再現はしていない。極端有限値の妥当範囲もサービス資料未確認。
- 修正案: parser境界で有限かつ非負を確認し、上限値はAPI資料から根拠を取る。無効値はparse errorとして扱う。
- 推奨テスト: NaN/±Infinity/1e999/負値/極端有限値/文字列Rainfall、JSON数値・string数値双方をparseからalert evaluationまで検証。

#### R-011 — P2、天気温度の妥当性/観測鮮度

- 確度: finite/range・観測timestamp未検証はコードで確認。APIが異常値を返す頻度と実害は未確認。
- 根拠: `WeatherClient.kt:49-85` はweather codeがintとして得られることだけ確認し、未知コードは `weatherIconForCode` でcloudy fallback。temperatureは`doubleOrNull`後にfinite・range検証なし。Json probeは非有限/指数overrunがdoubleとして通ることを確認。`RefreshWorker.kt:177-185` は取得後のローカル時刻を`weatherUpdatedAtMillis`に保存し、レスポンス観測時刻を保持しない。`WidgetPreferences.saveWeather`が値を保存し、`YWidget.weatherDisplay`は`temperature.toInt()`。
- 発生条件/影響: NaN/Infinity/極端値が応答すれば、異常表示または変換値になる可能性。正常JSONに`current` object、整数コード、double温度を持たせるだけでparseは通る。古い観測を新鮮なfetchとして保存する可能性はAPIの返却意味とtimestampを確認しないと確定できない。
- 修正案: API仕様に基づく有限性/範囲検証。返却時刻fieldの意味を確認後、観測時刻と取得時刻を区別して鮮度を評価。weather codeの未知値は現行fallback意図を確認。
- 推奨テスト: NaN/±Infinity/1e999/極端温度、unknown code、欠落/古い/未来観測時刻、parseからsave/displayまで。既存WeatherClientTestは欠損3と正常1の4テストで、数値境界とtimestampは未対象。

## 6. 検証結果

今回試行したコマンドと結果:

| コマンド/確認 | 結果 |
|---|---|
| `git status --porcelain=v2 --branch`, `git rev-parse HEAD`, branch/remote/refspec確認 | `work`、基準SHA、追跡差分なし。remote/refspecを記録 |
| `git ls-tree -r --long <base>` | 63 files、blob/mode/sizeを記録。gradlew mode 100644 |
| `git fetch origin renewal/develop` | proxy:8080 接続拒否、終了コード128 |
| `./gradlew ...` 前回試行 | permission denied、Cloud checkout wrapper mode |
| `bash gradlew --version` | `/home/agent/.gradle` lock parent missing |
| offline Gradle all-task batch、JDK17/SDK35/既存GRADLE_USER_HOME | Gradle 8.10.2起動後daemon localhost socket bind `Operation not permitted`で失敗 |
| offline直接Gradle all-task batch + daemon JVM args空 | 同じsocket bind制限で失敗 |
| Unit test XMLの既存20ファイル集計 | 178 tests / 0 failures / 0 errors / 0 skipped。既存出力であり今回の再実行結果でない |
| 既存release lint report | 8 warnings / 0 errors。既存出力であり今回の実行でない |
| 既存APK調査 | 9,397,187 bytes、両APK SHA-256 `97e90538d0689430a3e7cace50ad1ded555604f046d9ae8775c39e7294019a8d`。既存生成物 |
| `apksigner verify --print-certs` 既存APK | Signer DN `C=US, O=Android, CN=Android Debug`。fingerprintは非掲載。既存APK検証であり今回のassembleではない |
| 既存端末比較/実機/API/Doze/Widget UI | 実施なし |
| JSON double parser probe | serialization-json 1.7.3でNaN、±Infinity、1e999、負数がdoubleOrNullとして戻ること確認。基準コードは変更していない |

今回のassembleが失敗前に生成物を更新していないことはGradle daemon開始ログから判断できる。既存APKの時点と基準checkoutとの完全な対応は未確認。署名keyは取得・共有・変更していない。

## 7. Batch順序・残課題

Batch 01はR-001とR-010/011の入力境界のうち、ChatGPTが指定する最小範囲から着手する案。R-003はAPI応答規模を確認後にサイズ制限設計。Batch 02はHTTP/XML/JSON異常応答と失敗回復、03はWorkManager/位置/Doze/再起動、04はDataStore/責務分離と複数Widget基盤、05はGlance/Compose UIとアクセシビリティ、06は回帰・署名・release・依存ライセンスの順で再評価する。これは推奨順序のみで、製品コード修正の許可ではない。

残課題: socket制約を持たない正規Cloud実行環境での4 Gradle task、GitHub Actions workflow全treeと自動起動有無、remote renewal/develop の最終SHA確認、基準source内の全行単位UI/async追跡は一部未完了、実機/OS差、端末署名一致、実API異常応答、最新API条件、正式dependency license report、性能実測。Actionsの手動起動はしていない。workflow設定全treeはGitHub connectorでは確認できず404だった。基準treeに`.github/workflows/`は見つからなかったが、将来のpush自動起動なしとは保証しない。

## 8. セルフレビュー

既存BATCH-00-REPORT.mdは読取確認のみで変更していない。製品コード/テスト/Gradle/依存/署名は変更していない。今回のレポートは新規ファイルのみとして作成予定。指示書のcommit SHAとblob SHAを区別。上位モデル利用なし。API実測、実機確認、Gradle task成功、remote SHA一致は主張していない。Cloud Gradle復旧の前回誤判定を明示的に訂正。R-001〜R-011の優先度/確度を分け、R-010/011のパーサprobeは外部API実測でないことを記載。
