# Batch 02 通信・データ取得の総合改善報告

## 1. 基準・指示・作業条件

- リポジトリ: `tksapec/YWidgetForAndroid`
- 製品基準: `main` / `7e6923a989c2543a4afdd0e93bdc6a60714e3b31`
- 作業基準: `renewal/develop` / `cdf3f0505920f13cf9e4b9c50cb136827c4f75af`、tree `16f6733713065ccfeb0afcc2b043c8cbc5913071`
- 指示: `review/instructions` commit `7c0aa2162cc8d3f80e9805b820b7904a21684878` の `docs/review/BATCH-02.md` blob `8b12014e41881d1a7f95254acdb0389242e5ed3c`
- 継承指示: 同commitの `docs/review/BATCH-00.md` blob `2ab14826317991f8f878425625386459338b6142`、`docs/review/BATCH-01.md` blob `0744f51453e6125e2d878b5306dfcd31650fa34d`（特に第1A節）。指示ブランチは参照のみで、merge/cherry-pick/変更なし。
- `main` と作業基準のGitHub compareは5 commit、追跡ファイル10件（Batch 01のnetwork 3・test 4と既存report 3）。基準treeは66ファイルで、`/tmp/YWidgetForAndroid-batch02-cdf3` のtree SHAがremoteの `16f673...` と一致することを確認してから開始した。local作業用commit SHAは `41d595e8604b093956955bed4f44b634655bc8d1` で、remote登録の親には使わない。
- 基準にある既存報告書のblobは `BATCH-00-REPORT.md`=`92dd609a03c5c440feb3db0ffdf4c1485001d690`、`BATCH-00A-REPORT.md`=`380b70667233802d76167226eb7b87a6abd6fa20`、`BATCH-01-REPORT.md`=`2425e57d977f6737d642acaa28a0841c1f463eb2`。今回のtreeでは保持する。
- 既存 `/workspace/YWidgetForAndroid` のステージ済み・未追跡差分には触れず、確認済み基準から作った一時作業場所のみを変更した。
- 指定モデルはGPT-6 Luna。実際のモデルID/思考設定は実行環境で照会できないため未確認。上位モデルを指定・使用した事実はない。
- Cloud: Linux x86_64、JDK 17.0.18、Gradle Wrapper 8.10.2、Android SDK platform 35。GitHub APIで登録直前のrenewal HEADが基準SHAと一致することを確認する。基準recursive treeに `.github` のパスはなく、GitHub Actions workflowは存在しない。Actionsは手動・自動とも起動していない。
- 製品コード、テスト、必要な検証手順と本報告の範囲内で変更。4x2、250x110dp、両方向リサイズ、UI、既存設定・配置・タップ、署名、build設定、依存関係、version、main、既存report、PR #4は変更しない。PR新規作成、merge、releaseなし。

## 2. 対応内容（A〜F）

| 項目 | 実施内容 | 根拠・検証 |
|---|---|---|
| A — HTTP本文・parse資源 | 共通 `HttpTransport` に実読取り量を数えるstreamを追加。Content-Lengthに依存せず、gzip展開後にRSS 2 MiB、Open-Meteo 256 KiB、Yahoo雨1 MiBを適用。上限ちょうどを受け入れ、1 byte超過を明示失敗にする。read/bulk/skip/EOF/zero-length/close/mark-resetを制御し、gzipヘッダ異常、上流read失敗、本文超過でstream closeとdisconnectを確認。 | `ClientTransportTest`、`HttpTransportTest`。偽/欠落Content-Length、gzip展開後、ちょうど/超過を実クライアントで検証。上限はAPI保証ではなく、通常の小さなcurrent JSON/約9地点の雨応答とRSSに余裕を持たせるアプリ防御値。実測値とは主張しない。 |
| A — XML/JSON計算量 | RSSは最大200 item、XML深さ64、title 16 Ki文字、link 4 Ki文字。Open-Meteo JSONは深さ16・構造要素/区切り256、Yahoo JSONは深さ64・4096。JSONの文字列内の括弧を除外して構造を線形走査し、シリアライザへ渡す前に超過を拒否。 | RSS長文/過剰item/深さ、Weather/Yahoo深いJSONの固定fixtureテスト。本文byte上限と合わせ、メモリ/再帰消費を上限化。 |
| B — RSS/XMLと記事URL | KXmlの任意DOCDECL feature差に依存せず、JAXP SAXに切替。secure processing、DOCTYPE拒否、外部general/parameter entity無効、外部DTD読込無効を必須設定し、未対応なら固定parse失敗。EntityResolverも拒否。UTF-8、通常entity、CDATA、日本語を維持。nested item、重複title/link、欠損field、長さ、記事URLのHTTPS/host/user-info/control/portを検査。URLのhost allowlistは導入しない。 | `RssClientTest` でJDK実SAX parserによる日本語/CDATA、内部DOCTYPE/entity、通常RSS、欠損・重複fixtureを確認。外部ファイル/外部ネットワークへのアクセスはしていない。Android SAX providerが必要featureを備えるかは未確認で、欠ける場合は仕様どおり閉じる。RefreshPolicyのHTTPS/host条件にuser-info、制御文字、port判定を追加。 |
| C — HTTP・redirect・例外 | 3サービスを共通transportへ統合。User-Agentを `YWidgetForAndroid/1.2` に統一。connect/read 10秒を維持し、redirectは自動追従を無効化して最大5回・HTTPS・同一host/標準443・相対Locationのみ。cross-host、downgrade、userinfo、非標準port、欠落/不正Location、loopを拒否。非2xx本文は読まない。単調時計30秒の協調request budgetを使い、本文readごとに残時間へreadTimeoutを短縮。 | `HttpTransportTest` と実クライアントfake接続でredirect、loop、timeout/User-Agent、本文・close/disconnectを確認。1回のblocking connect/readそのものを30秒で厳密中断できる保証とは表現しない。外部通信なし。 |
| C — retry/診断 | HTTP status例外にstatusのみを持たせる。408/429/5xxは既存regex/type経路で再試行対象、その他HTTPは非再試行。parse/size/redirect/不正compressionは既存Workerの分類が非再試行になる例外階層・固定メッセージに整理。RSS streamのIOExceptionはXML形式エラーから分離し、TransportException（IOException）で既存retry判定へ渡す。Yahoo parse/transport例外は本文・causeを保持しない。 | `RefreshWorker`/`RainAlertWorker`自体は変更なし。既存分類関数と新例外型の関係を静的確認。RainAlertWorkerの `withContext(IO)` は残り、OS interruptによる統合cancelは未検証。Android依存Worker変更は実コンパイル/対象testを用意できなかったため登録差分から除外。 |
| D — Open-Meteo | `timeformat=unixtime` とUTCをrequestし、`current.time`をUnix秒の整数として必須検証、乗算overflowを拒否。固定clockで過去30分以内・未来5分以内を許容するアプリ方針を実装。気温はfiniteかつInt表示範囲に収まることを確認。 | Open-Meteo currentは15分刻みのモデル由来で実測観測ではない。`validAtMillis` は取得結果に持つが、DataStore `weatherUpdatedAtMillis` はWorkerの取得時刻のまま。既存未知weather code fallback・負温度・0・数値文字列を維持。 |
| E — Yahoo雨/位置 | 最大10地点・経度,緯度順・9地点・interval=5・past=0維持。request/response座標のfinite/range、request ID/座標の重複、response重複、Date 12桁ASCII・実在日時・全桁roundtrip、2048 UTF-8 byte URL上限を検証。probe longitudeを剰余で正規化し、非finite/radius/入力範囲/生成重複を拒否。 | Yahoo公式仕様に合わせたfixture、日付/座標/重複テスト。応答順序に依存せず既存probe対応・center観測・timeline/閾値/鮮度guardを保持。極位置で重複する点は送信前に拒否。根拠のない降雨量上限は追加しない。 |
| F — 回帰・手順 | `/workspace/.ywidget-tools` などの実依存を参照し、通常Kotlin/JUnitを再現する新規 `tools/test-batch02-jvm.sh` を追加。JDK/cache場所を `JAVA_HOME`/`GRADLE_USER_HOME` で設定可能。ネットワーク・秘密情報なし。 | `GRADLE_USER_HOME=/workspace/.ywidget-tools/gradle-home JAVA_HOME=/workspace/.ywidget-tools/jdk-17 ./tools/test-batch02-jvm.sh` — 終了コード0、73 tests、0 failures。コンパイル対象はModels/RainAlert/RefreshPolicy、3 clientと新規network helper、関連network/dataテスト（スクリプト内一覧）。Kotlin compiler embeddable 2.0.21、serialization plugin/runtime 2.0.21/1.7.3、JUnit 4.13.2、JDK17.0.18、target17。Gradle全suiteの代替ではない。 |

## 3. 仕様資料と設計判断

- Open-Meteo公式資料: https://open-meteo.com/en/docs — currentは15分刻みのモデル由来データ。`timeformat=unixtime` はUTC epoch秒で、current timeはvalid time。実測観測時刻と扱わない。過去30分/未来5分はサービス保証ではなく、15分刻みと時計ずれを考慮したアプリ側受入窓。
- Yahoo!デベロッパーネットワーク公式資料: https://developer.yahoo.co.jp/webapi/map/openlocalplatform/v1/weather.html — GET、最大10地点、経度緯度順、5/10分間隔、60分先まで、Rainfall mm/h、Date `YYYYMMDDHHMI`、URL 2048 byte。既存request頻度・地点数・雨量thresholdは変更なし。
- byte/構造上限は公開APIの最大保証値ではない。現行fixture/データ用途に比べ余裕を置いたアプリ保護上限で、上限超過は切り詰めて保存せず失敗にする。
- メモリ性能は計測していない。bounded streamは読み取りを上限で止め、JSON本文とparse treeは各上限内、RSSはitem/field制約内となる。JSON先行走査は上限内の線形CPU処理。追加requestやpollingはないため通信回数は増えない。実測性能改善を断定しない。

## 4. 検証・未実施

- 通常JVM compile/JUnit: 成功。検証専用scriptを実行し、全対象ソースを実Kotlin compiler 2.0.21でコンパイル。73 tests / 0 failures。外部APIアクセスなし。
- `git diff --check`: 成功。
- `./gradlew :app:testDebugUnitTest --no-daemon`: Gradle 8.10.2 daemonがsandboxのlocalhost TCP socket作成で `java.net.SocketException: Operation not permitted`。既知の制限のため同一失敗を繰り返さず、Gradle検証は未達。
- 未実施: Gradle全test suite、lintRelease、assembleRelease、signingReport/APK、Android端末/Emulator、Android実SAX provider確認、Worker end-to-end/cancellation、実API、外部ネットワークでのredirect。
- `RefreshWorker`/`RainAlertWorker`を変えていないためAndroid依存変更の未検証コードは含めない。RainAlertWorkerのinterruptible I/O改善とWorker policy testは後続のAndroid compile可能な検証段階に残す。

## 5. セルフレビューと差分範囲

- sourceは3 network client、共通HTTP/JSON helper、RefreshPolicy/RainAlertの純粋Kotlin実装のみ。testは該当network/dataのみ。検証手順と本報告を追加。Worker/UI/settings/DataStore/build/version/resource/signing/dependencyファイルは差分なし。
- redirect/HTTP/parse/timeout分類は既存Worker側の条件を静的確認。Yahooの固定例外messageに外部本文/URL queryを含めず、parse/transport error causeを保存しない。RSS例外もcause本文を保持しない。
- XML SAX featureのいずれかが未対応の端末ではRSS parseが失敗し、機能が一時的に使用できない可能性がある。Android providerでの検証が残るため、実機統合で確認する。
- 署名・依存・ビルド設定・DataStore key・widget metadataは変更なし。Widget既存サイズ・配置・UI/UX・refresh schedulingに変更なし。

## 6. 登録・レビュー待ち

- 登録直前にGitHub APIで `renewal/develop` HEADが `cdf3f0505920f13cf9e4b9c50cb136827c4f75af` のままであること、基準treeに `.github` path/workflowがないことを確認。remote基準treeと既存reportを保持し、検証済み変更と本報告を1 commitにまとめてexpected SHA付き・非forceで更新する。PRは作成しない。
- 登録後はbranch HEAD、commit parent、changed paths、新規報告、既存report blobをGitHub APIで再照合し、Actions runは作らず、ChatGPTレビュー待ちで停止する。
