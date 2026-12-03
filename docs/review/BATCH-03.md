# Batch 03 — 通信回帰修正・更新処理・キャッシュ・競合・省電力の総合改善
作成日: 2026-12-04
作業基準 renewal/develop: 7bb594c257bb02df964d56a5e135babc0073d8b7
製品原点 main: 7e6923a989c2543a4afdd0e93bdc6a60714e3b31
前回報告: docs/review/BATCH-02-REPORT.md
共通方針: BATCH-00.md、BATCH-01.md 第1A節、BATCH-02.md の開始・検証・登録方針を継承。本書を今回の変更範囲と合格基準に優先適用。
判定: Batch02条件付き受理。Android RSS互換性とredirectに重大な回帰が疑われる。Aを最優先し、B〜Fも同一Batchで可能な限り完了させる。リリース不可。

## 1. 共通制約と進め方
- GPT-6 Luna、通常軽を優先、不可欠な場合のみ上位モデル可、6.1 Terra上限維持。実際のモデル/思考設定を確認不能なら明記し、それのみで停止しない。
- 大きめのBatchとして、A〜Fの調査、設計、実装、検証、セルフレビュー、指摘修正を一括実施。途中の軽微な問題は範囲内で自律解決し、個別承認不要。独立した項目は一部がブロックされても進める。重大仕様変更、既存データ破壊、秘密情報、権限追加、基準不明、未検証コードの登録は許可しない。
- 現行Widget4x2、250x110dp、両方向resize、基本レイアウト/ニュース表示領域/タップ、既存設定・配置、署名、applicationIdを維持。新機能、設定キー変更・migration、依存更新、Gradle設定、version変更は対象外。main、指示書、既存報告、PR #4を変更しない。Actions、PR新規作成、merge、release禁止。
- 旧Cloud checkoutのSHAだけで停止しない。今回のremote基準までの製品/テスト全差分を取得し、確認済みtreeを隔離作業場所に構成（Batch02で成功した方法）。Batch01/02の変更をすべて含む基準で作業する。元checkoutの未コミット/未追跡を変更しない。remote HEAD確認とローカル実装を分離し、登録時の期待SHAは今回の基準。基準の完全性を確認できなければ当該作業は保留。
- 変更許可範囲: network/、data/、work/、widget/YWidget.ktとMainActivity.ktの更新・権限・ライフサイクル連携部分のみ（見た目変更禁止）、対応テスト、新規純粋Kotlin helper/test、検証専用tools、docs/review/BATCH-03-REPORT.md。実証できた課題のみ修正、不要なリファクタ禁止。

## 2. A — Batch02独立レビュー指摘の解消（最優先）
### R-012 (P1) Android RSS parser互換性
RssClient.kt:199付近のsecureXmlReaderはFEATURE_SECURE_PROCESSING、Apache disallow-doctype-decl、load-external-dtdを必須設定し、未対応であれば全RSS取得をparse失敗にする。JDKのSAXテストはAndroid標準Expat実装を保証しない。ChatGPTがAOSP ExpatReader.setFeature/getFeature（未知featureを例外にする）、Android SAXParserFactory、ExpatParser.startDtdを確認した。対象OSの実装でも再確認する。
- https://android.googlesource.com/platform/libcore/+/master/luni/src/main/java/org/apache/harmony/xml/ExpatReader.java
- https://android.googlesource.com/platform/libcore/+/master/luni/src/main/java/org/apache/harmony/xml/ExpatParser.java
- https://android.googlesource.com/platform/libcore/+/abf945fb9ce99d8c2769ac5b2691b2732fa59887/luni/src/main/java/javax/xml/parsers/SAXParserFactory.java
- Android API26以降で実際に使える公開APIのみを用い、安全性と正常RSS取得を両立させる。例えばXMLReaderの外部entity禁止設定・拒否EntityResolverと、必須LexicalHandlerのstartDTDで例外を投げる仕組みを検討。Expatで未対応のApache固有featureだけを必須にしない。別方式（XmlPullParser等）も安全性を実証できれば可。単に例外を無視して安全対策を外すことは禁止。安全性を保証できないproviderはfail closed。provider差、DTD callbackがentity展開前に発生する根拠、外部DTD/内部DTD/parameter/general entity禁止、リソース上限を確認。
- 実JDK parserおよびAndroidの実provider（利用可能ならAPI26/35等）で正常RSS・日本語・CDATA・XML標準文字参照・namespace付き一般RSSを確認。Android実providerが利用不能ならAOSP根拠と、未対応featureを再現するテスト用provider/注入テストで設定経路を検証し、実機未確認を明記。テスト用fakeを実機動作証明としない。DTD・外部entity・大量entityを安全なメモリfixtureで拒否するテスト。実ファイル/外部通信禁止。既存JVMテストも維持。
### R-013 (P2) RSS redirectのconnection再利用
RssClient.kt:18-24 は最初に開いた単一HttpURLConnectionをexecuteHttpRequestのfactory { connection } から毎回返す。redirect先のURLに対して新規connectionが生成されず、正常redirectでも失敗/同じ接続再利用の可能性がある。HttpTransport単体のloopテストだけでは検出できない。
- 本番fetchのfactoryをURLごとに新規connection生成する形に修正。テスト注入を同じ経路に統一。正常302/307の同一host相対/絶対URL、複数hop、loop、上限、cross-host拒否、URLごとに別connection生成、全hop disconnect、本文読み込みの正当性を実RSS clientで検証する。
### R-014 (P2) 例外分類・入力の整合性残件
- RssClientのHttpProtocolException/ZipException/EOFException/ResponseTooLargeException/IOExceptionの経路を実コードで追跡。破損圧縮・非対応encoding・サイズ超過は既存の非retryableデータエラー、真のI/O・timeoutはretryableへ一貫して分類する。YahooRainClientのInterruptedIOExceptionがURL等を含んでWorkerログ/保存に露出しないか確認。CancellationExceptionは再throwし、cancelを正常値や非retryable parse失敗にしない。元HTTP statusと非retry HTTP時の雨polling方針維持。
- RSS handlerのactiveField/fieldTextが他のnamespaceやnested要素で上書きされる可能性、文字数上限超過を切り詰め後trimで受理する可能性、末尾byte超過、redirect初期URL検証、gzipのbudget適用、複数URL判定関数のずれを調査し、再現できた問題のみ修正。標準RSS・正当な記事URL・既存の部分成功仕様を維持。
- Yahooのtype/date等の不正JSON型から生のserialization例外が出る経路、日付/地点重複、経度±180の照合、時刻差の丸めを確認。Open-Meteoのvalid time受入窓/取得時刻との区別は維持し、異常値をキャッシュへ保存しない。新たな根拠のない数値範囲制限は行わない。

## 3. B — WorkManager更新・競合・ライフサイクル
- RefreshWorker、RainAlertWorker、RefreshTriggerWorker、WidgetRefreshSetupWorker、Cleanup/Expiry、receiver、MainActivity、DataStoreの実データ流と状態遷移を確認する。世代番号、所有権、Mutex、enqueue/cancel/replace、失敗、retry、finally、再描画、Widget全削除後の動作を表にする。
- 特に WidgetRefreshSetupWorker.kt:25-32 は古いwidgetsDisabledイベントを受けると現在の配置数を確認する前にrain cancel・refresh state clearを実行する。削除直後に再配置された場合やsetup queue遅延で最新のWidgetがある状態を破壊する可能性 (R-015, P2仮説)。最新配置と設定を基準に整合し、no-widgetで不要work停止、再配置時の定期/即時再登録を維持。削除→再配置、逆順イベント、重複broadcast、起動/時刻変更のテスト。
- RefreshWorker.kt:536-549 でperiodic stale REPLACEがgenerationを進めた後enqueue失敗時のqueued状態、手動enqueueと異なる失敗回復を調査 (R-016, P2仮説)。一貫した失敗復帰、後続世代を消さないguard、既存WorkManager unique名とKEEP/REPLACE契約維持。古いcleanupが新しい更新を消さないこと、timeout後の回復、設定変更中/手動連打/periodic同時のテスト。
- RefreshWorkerのcategory/total timeoutで成功済みカテゴリを失う可能性 (R-017, P2仮説) を調査。部分成功を保ち、失敗カテゴリ・古い世代・全失敗時の表示/保存/再試行が整合する設計を検討。全件失敗で正常キャッシュを消さない。並列数、10秒connect/read、12秒category、20秒total、30秒transport budgetの関係を確認し、無意味な通信延長や増加を避ける。キャンセルとblocking IOの限界を明示。
- RainAlertWorkerのwithContext(IO) とRefreshWorkerのrunInterruptible差、cancel/権限取消/設定変更/旧世代結果、expiry/pollingの取消・再登録を横断確認。OS制約下の動作を根拠なく保証しない。最新設定を確認した安全な更新境界・既存雨opt-inと15分周期を維持。

## 4. C — キャッシュ・設定保存・位置情報の信頼性
- DataStoreのsaveNews/saveWeather/saveRainAlert、error系、generation/guard、current/fixed位置切替、clearCache/clearStateを横断。成功データと診断情報、取得時刻/有効時刻の意味を区別し、部分成功・全失敗・設定変更・時計逆行・期限切れで適切な状態を保つ。既存キー/型/デフォルト/JSON形式・設定互換性を保持。既存保存データのNaN/Infinity、欠損、不正enum/JSON/座標、異常timestamp、過大配列を調査し、読み取り境界の安全なfallbackを必要範囲で実装。設定全消去・migration・正当な履歴の消去は禁止。
- 現在地の権限チェック時点、位置キャッシュ鮮度、概略位置、権限取消直後、固定地域入力の競合を確認。古い権限・地域結果からの不要な送信やキャッシュ更新を防ぎ、個人情報のログを避ける。背景位置権限追加なし。
- 未来の個別Widget設定とデータ共有の阻害要因も整理するが、このBatchでは新機能/個別設定を実装しない。物理破損や型異常によるDataStore本体復旧はデータ保持方針が必要なら報告のみ。

## 5. D — 通信量・電池・更新効率
- ニュース/天気のdue判定がどのサービスの取得を引き起こすか、片方のみdue/部分失敗/手動更新/設定変更/複数Widget/Widgetなしを実コードで確認。必要な場合のみ取得するよう改善し、手動更新は利用者の意図を保持。現行の更新間隔と雨15分、リトライ最大回数、無効機能の停止を維持。取得失敗時の無限retryや不要再描画を抑制する。
- 一意work登録、設定変更やbroadcastの多重登録、再描画回数、メインスレッドI/O、位置取得/Geocoderの重複を調べ、測定可能なfake/testで取得回数等を比較。実機で測定していない電池削減率・通信量を断定しない。不要なネットワーク呼出をしないことをテストで確認。機能を落として性能を改善したと扱わない。

## 6. E — 検証基盤の拡張
- Batch02のtools/test-batch02-jvm.shを基に、73テストをすべて含み、可能な限り全純粋Kotlinテストと新規回帰テストをまとめて実行。再現→修正→再検証、固定時計/fixture/モック境界を使用。実際の製品実装をコンパイルし、偽の製品クラスを使わない。依存jarのバージョン、実コマンド、対象一覧、件数、exit code、失敗/skipを記録。
- Android/WorkManager/DataStore/Glanceの実依存AAR/JAR、SDK、Kotlin/Compose plugin等の既存キャッシュを利用して、変更するAndroid依存ソースを実コンパイルし対象テスト可能か確認。Android framework stubで実機動作を証明したとしない。検証不能なら設計やテスト案を報告し、実装の登録はしない。必要ならテスト可能な純粋ロジックを実製品が利用する形で切り出す（呼出し元の変更も実コンパイル必須）。サンドボックス制限を迂回せず、Gradleは環境変化の根拠がなければ再試行しない。既知の未検証事項を維持。
- tools scriptの安全性、実行mode、cache検索の再現性、欠損jar時の診断を改善可。既存テストの削除/弱体化/skipによる見かけ上の合格禁止。

## 7. F — 総合レビュー・完了条件・Git登録
- AのR-012/013を最優先で修正し検証。未解決時はP1残存として明示し、リリース不可。独立して検証できるB〜Eは継続可。すべての変更について実ソースのコンパイルと対象テスト合格、差分確認、既存互換性を必須にする。ブロックされた変更は登録から除外し、差分案/残件を報告。未検証変更と依存する変更をまとめて除外する。
- 基準との差分は許可範囲のみ。main、既存報告、Widget metadata、build/依存/署名/version、PRを維持。Actions自動起動の可能性を基準/変更treeで確認。登録直前remote HEAD、元blob、全差分を確認し、通常gitまたは前回成功した正規コネクタのtree/commit/期待SHA付き非force ref更新で完成内容を単一の整合commitへ。空ファイル仮登録・force・途中状態登録禁止。登録不可なら変更案/検証結果をチャットで提出。登録後remote SHA/親/差分/既存報告/Actions実行履歴を照合。
- BATCH-03-REPORT.mdに各ID（R-012〜017と追加ID）、A〜F対応表、確認済み事実/仮説、再現条件、修正根拠、テスト前後、ソース/テスト一覧、実行コマンド/結果、残件、モデル、基準/指示commitとblob、互換性・性能・セルフレビューを記録。全Gradle、Lint、APK、実機・Android実provider、WorkManager統合、実API未確認を明示。次のBatchへ自動着手せずChatGPTレビュー待ちで停止。
