# Batch 02 — 通信・データ取得の総合改善
作成日: 2026-12-04
作業基準 renewal/develop: cdf3f0505920f13cf9e4b9c50cb136827c4f75af
元製品基準 main: 7e6923a989c2543a4afdd0e93bdc6a60714e3b31
前回報告: docs/review/BATCH-01-REPORT.md
共通指示: review/instructions の BATCH-00.md、BATCH-01.md 第1A節を継承。本書が今回の変更範囲・開始条件・合格条件を定める。
Batch 01は独立差分レビュー合格。対象25テスト成功はCodexの報告による。全Gradle/実機は引き続き未確認。

## 1. 作業方式（大きめのBatch）
ユーザーの要望により、関連項目をまとめ、調査→設計→実装→テスト→セルフレビュー→指摘修正まで一括で行う。内部でA〜Fの小区分に分けてもユーザーへの確認やChatGPTレビュー待ちは原則不要。独立した項目は一部がブロックされても他の検証可能項目を進める。実装結果は一括報告。仕様の重大変更、秘密情報、権限追加、データ消失リスク、基準不明、検証不能な変更の登録だけは別途判断が必要。原則GPT-6 Luna、軽を優先。不可欠な局所作業のみ上位モデル可、6.1 Terra上限維持。実際の設定を確認できない場合はその旨を報告し、それだけで停止しない。
現行Widget 4x2、250x110dp、両方向リサイズ、基本レイアウト・ニュース表示領域・配置・既存設定・タップ・署名を維持。新機能、依存更新、ビルド設定、version、main、PR #4、既存報告の変更、Actions起動、PR作成、merge、release禁止。

## 2. 開始条件・Cloud制約
- remote基準とローカル作業基準を区別する。前回の旧work checkout main SHAから今回の基準には実際に製品3・テスト4ファイルの変更が存在するため、前回と異なり同一コードと見なさない。
- GitHub APIのcommit比較で、今回の指定SHAがremote HEADに一致するか確認。直接git fetch可能なら、既存未追跡ファイルを保護しながら新規作業場所で基準を使用。既知のproxy拒否が変わっていなければ再試行を繰り返さない。
- 旧checkoutしか利用できない場合でも、既存の未コミット/未追跡ファイルに触れず、別の許可された一時作業ディレクトリに確認済み基準ソースを構成してよい。元mainから今回の基準までの全差分をGitHubのcommit比較で確認し、製品・テスト・build等を指定SHA固定の正規コネクタで取得して完全な内容・blob SHAを照合。報告書の追加は製品コンパイルに影響しないがremote登録では保持。前回の3 client/4 testは必ずBatch01の実コードに更新されていることを確認。全追跡製品・テスト・設定の一致の根拠（比較＋変更blobのハッシュ等）を記録し、既存作業ツリーを破壊しない。確認できない対象は実装を開始しない。remote現在HEADを確認できない場合でも固定基準の同一性が証明できればローカル実装・検証を続ける。登録は保留。
- Batch01で成功した通常JVM実コンパイル/JUnit経路を再利用（JDK17、Kotlin2.0.21、serialization1.7.3、JUnit4.13.2、kxml2 2.3.0、既存SDK35等）。既知のGradle localhost socket制限に環境変化がない限り再試行しない。実際の製品クラス・依存を使用し、偽クラスや同等ロジックprobeで代用しない。純粋Kotlin処理を中心にテスト可能な境界を設ける。Android依存変更も実ソースのコンパイルと対象テストを合格条件にする。Gradle全体・lint・APK・実機の未達を保持。

## 3. 変更対象と実装事項
基本範囲: app/src/main/java/com/tksapec/ywidget/network/、関連するdata/Models.kt、data/RefreshPolicy.kt、data/RainAlert.kt、必要最小限のRefreshWorker.kt/RainAlertWorker.ktおよび関連テスト、必要な新規純粋Kotlin helper/test、docs/review/BATCH-02-REPORT.md。Workerの全面改造、設定migration・Widgetレイアウト変更は対象外。追加範囲が必要なら対象外変更せず報告。既存の公開API/例外分類・キャッシュ保持・世代guard・位置権限・更新スケジュールを維持。

### A. R-003: HTTP受信量・解析資源制限
- RssClient.kt のstream parse、WeatherClient.kt/YahooRainClient.ktのreadTextを検証。全3サービスに入力streamの実読取りbyte上限を設ける。Content-Length単独に依存せず、欠落/虚偽/圧縮展開後も上限を適用する。上限ちょうどは許容し、超過は明示的な取得/parse失敗とする。切り詰めた不完全なデータを正常扱いしない。読み取り完了前の打切り、close/disconnect、リソースリーク防止。
- 上限はAPIのデータ構造・公式サンプル・既存fixtureと余裕を根拠にサービスごと定義。例としてRSS 1〜2 MiB、現在天気256 KiB、雨1 MiB等を検討できるが、保証されたAPI仕様値ではなくアプリ側の防御上限として根拠を記録する。過度に狭く正常データを拒絶しない。XML item数、field長、nesting、JSON depth、配列要素数をレビューし実際に資源制限の必要性がある範囲を実装。JSON parserが深い入力でStackOverflow等を起こす場合はparse前に安全な制限を設ける。Error全般を捕捉して隠さない。
- bounded streamは単体でread()/bulk read()/skip/EOF/close、境界、zero-length、不明長、圧縮、読み込み失敗を検証。各実clientのfake connectionでも上限超過・正常応答・disconnectを確認。

### B. RSS/XMLと外部URL
- RSS parserはDTD/外部entityを解釈しないことを確認、必要なら安全側に明示設定し、DOCTYPE/危険なentity入力を拒否。実Android parserと既存KXmlParserのfeature差を考慮し、feature設定の未対応を黙って成功扱いしない。標準のXML文字参照、CDATA、UTF-8/日本語、通常RSSを壊さない。XML parserにネットワークアクセスさせない。実ファイルや外部ネットワークを用いずfake/fixtureで検証。
- RSSのitem状態管理（nested item、タイトル/リンク欠損、長い文字列、複数要素、重複記事）を確認し、確認済みの問題のみ修正。カテゴリ間の現行表示順序・表示件数は維持する。
- RefreshPolicy.isAllowedExternalUrlのHTTPS/host判定について user-info、制御文字、異常port等をレビュー。記事リンクの既存正当な利用を壊さず、安全な構造検証を強化。任意のニュース配信元のhostを根拠なく一律禁止しない。記事を開く機能とAPI取得リダイレクトの許可方針を区別。

### C. HTTP redirect・timeout・エラー分類・診断
- RSSは自動redirect true、他clientも既定挙動に依存。固定API endpointからのredirectはHTTPS・許可されたhost・有限回数を強制できる設計にする。Yahoo Client ID/座標やOpen-Meteo座標を未許可hostへ転送しない。相対Location/同一host正当redirectを考慮し、cross-hostは公式根拠がある明示allowlistのみ、その他を拒否。redirect loop、missing/invalid Location、downgrade、userinfo、port、3xx/4xx/5xx、エラー本文未読、各connection disconnectをfakeで確認。外部APIの実通信は行わない。
- 10秒connect/read timeoutと既存category/total timeoutを維持しつつ、複数redirectや小分け応答による長時間占有への対策を検討し、実現可能な全体時間予算を単調時計で管理（タイムアウトの厳密保証が不可能なblocking IOを誇張しない）。キャンセルを成功/parse失敗に変換しない。RainAlertWorkerとRefreshWorkerの呼出し方の差も調査し、実証可能な範囲で改善。OS側の統合キャンセルは後続で検証する。
- R-004: 3 clientのUser-Agentを共通の方針/定数に統一（v1.2と整合、将来version更新時の保守性）。不要な依存は増やさない。
- RefreshWorker.kt:675-695 のHTTP status文字列regexとRainAlertWorker.kt:524-533の例外分類を確認。必要なら型付きHTTP/入力/通信エラーとテスト可能な純粋分類関数を導入。既存408/429/5xx retry、その他HTTP/parse非retry、最大attempt、雨非retry HTTP時のpolling方針を意図なしに変更しない。ネットワークI/Oとデータ形式エラーを分離し、RSS parse内部のI/O失敗を正しく分類できるか確認する。
- RainAlertWorker.kt:139-142 の例外全体ログとerror.message.take(160)保存、RefreshWorkerの例外/Geocoder診断を監査。URL query、座標、Client ID、外部本文、例外causeの内容がログ・設定・表示へ漏れる経路を検証。必要な箇所を安全な固定分類/HTTP codeに変更する。診断の有用性を保つ。実際の値を報告書に転載しない。全ログ経路を調べ、未検証部分を区別。

### D. R-011残件: 現在天気データと時刻の妥当性
- 公式資料 https://open-meteo.com/en/docs をChatGPTが2026-12-04確認。Currentは15分刻みの気象モデルデータに基づく（実測観測でもモデル初期化時刻でもない）。temperature_unit既定celsius、timeformat=unixtimeはUTC Unix秒。現在のWeatherClientは時刻を無視し取得時刻を保存。時刻の意味を明確にし、必要ならrequestにtimeformat=unixtimeを指定、current.timeを妥当なUnix秒として検証する。未来/過去の許容は15分刻みと時計ずれを踏まえたアプリ方針（例: 過去30分/未来5分）として根拠を示す。固定clockテスト、境界、欠損、型違い、overflow、端末TZ/DST非依存を確認する。API仕様/fixture根拠が不足する場合は拒否条件の強制を保留し、時刻取得と検証設計を報告。保存のweatherUpdatedAtMillisは取得時刻として維持し、既存DataStoreキーを変更しない。モデル更新鮮度を保証したと記載しない。
- 天気コードの未知値fallbackは現行仕様維持。明らかに異常な気温（非有限はBatch01対応済み）の範囲判定を評価。公式物理範囲が存在しなければ根拠なしの狭い上限は実装しない。単位の確認、finiteだがInt表示overflow等の実害を評価し必要な防御を行う。負温度・0・通常の数値文字列互換性を保持。

### E. Yahoo雨・位置・時刻境界
- 公式資料 https://developer.yahoo.co.jp/webapi/map/openlocalplatform/v1/weather.html をChatGPTが2026-12-04確認。GET、最大10地点、経度緯度順、5/10分間隔、60分先まで、Rainfallはmm/h・小数点以下2桁の精度、DateはYYYYMMDDHHMI。URL長2048byte以下。現行9地点・5分・past=0を維持。
- request座標/response座標の有限性・緯度経度範囲、probe ID/地点重複、日付厳密性（12桁ASCII数字、実在日時、全桁parse）、数値/配列/型異常を検証する。日時のタイムゾーンは現行Asia/Tokyo維持。日付単位、観測/予測の時刻重複・順序、既存timeline validationと責務を整理し、正常応答の順序非依存性や地点照合guardを壊さない。極端な有限雨量の上限は根拠がない限り強制しない。
- buildRainProbePointsの極/日付変更線/重複・非有限値の挙動を調査。地理的な正当範囲・既存日本の利用条件を守り、異常入力で無限ループや送信が発生しないよう必要な最小修正。地点の追加や位置権限変更は行わない。
- RainAlertの既存観測鮮度、予報有効期間、雨量閾値、古い結果保護を維持。過去の保存済み異常値の処理は調査し、DataStore migrationや設定変更が必要なら次段階へ回す。

### F. 回帰・テスト基盤と通信効率
- 前回25テストをすべて含め、変更対象・関連純粋Kotlinテストを最大限まとめて実行（network/data/Worker policy等、実クラスのコンパイルが可能な範囲）。各修正の前後再現、上限境界、壊れた応答、HTTP分類、キャンセル・close、正常応答の互換性を確認。外部通信なしのfake connection、固定clock、メモリ内streamを利用する。
- 通常JVM検証を後続Batchで再利用可能にする手順を報告書に記録（対象ソース・compiler/依存・コマンド・exit code・件数）。追加の実行scriptが必要なら検証専用の新規 tools/ 下ファイルのみ許可。既存環境依存パスを設定可能にし、ネットワークアクセスや秘密情報を含めず、実行確認した場合のみ登録。Gradle全体の代替と誤認しない。
- APIアクセス回数増加、追加worker・permission、新規有料サービスは不可。正常取得の通信回数/応答規模・CPU/メモリコストの改善見込みを根拠付きで評価。未実測の数値を断定しない。

## 4. 完了基準・登録方式
- A〜Fを可能な限り一括完了。軽微なテスト/レビュー指摘は範囲内で自律修正し、個別承認待ちは不要。変更項目ごとに実ソースのコンパイル・追加/回帰テスト成功・差分セルフレビューを必須とする。Gradle未達時は通常JVM実検証を許容するが、Android固有コードを実コンパイル/対象テストできない場合は、その変更を登録せず、検証済みで依存しない項目を先に完了させる。未検証変更に依存する部分も登録しない。安易なテスト削除・無効化・例外握りつぶし禁止。
- 全部がブロックされる場合は正確な差分・原因・テスト不能理由を提示。既存作業を壊してまで続行しない。動的検証できない設計提案は未実装として残す。
- 今回のremote基準が変化していないこと、全変更元blob、workflow自動起動リスクを確認。通常gitまたは前回成功した正規コネクタのtree/commit/expected SHA付き非force ref updateを使用。完成した検証済み変更と報告書を単一の整合したコミットにまとめる。空ファイル登録、段階的な不整合commit、force-push、既存報告の上書き禁止。登録不能ならローカル差分・結果をチャットで提出。登録後にremote HEAD・変更一覧・報告書・既存報告保持を照合。
- docs/review/BATCH-02-REPORT.mdに基準・指示commit/blob、モデル、作業区分ごとの対応/根拠/差分/合格テスト/残件、基準・修正後件数、実行コマンド、環境制約、性能評価、互換性、セルフレビュー、API一次資料URLを記録。Gradle全suite/lint/APK/signing/実機/実APIが未実施なら明示。成果物URLとSHA、概要、未確認事項を報告しChatGPTレビュー待ちで停止。
- Batch03以降は別指示。今後は更新/キャッシュ/保存/競合、UI・UX/保守性、統合検証、新機能の各テーマを大きめの単位で進める。
