# Batch 00A — 基準監査の補完・Cloud検証環境復旧
作成日: 2026-12-03
製品基準: 7e6923a989c2543a4afdd0e93bdc6a60714e3b31
作業基準 renewal/develop: c6f9474c28a929c93f3261548f2031f0d81f55fc
前回報告: docs/review/BATCH-00-REPORT.md
共通方針: review/instructions の docs/review/BATCH-00.md (コミット 55caf83a18da0bd97ffcc6348f0a63d02a40f7f9 で確認した内容を含む)。今回の補完指示と矛盾する場合は今回を優先する。
判定: Batch 00は部分合格。Batch 01の製品修正は未許可。

## 1. 範囲と前提
- GPT-6 Lunaを原則使用、通常は軽い思考設定。上位モデルは不可欠な局所作業のみ。6.1 Terraの利用枠消費レート上限を維持し、実際のモデル・思考設定・上位モデル使用理由を報告。モデル設定が確認/変更できない場合は明記。
- 今回は環境復旧と監査補完のみ。製品コード、テストコード、既存文書、Gradle設定、依存関係、署名、ウィジェット寸法等は変更禁止。
- 指示ブランチを参照のみとし、merge/cherry-pickしない。mainの変更、PR新規作成/レビュー依頼/マージ、Actions起動は禁止。既存Draft PR #4は操作しない。
- 作業前に git status、HEAD、branch、remote、refspec、差分を確認。未コミット変更を削除・上書き・stashしない。renewal/developが上記SHAと異なる場合は原因を報告し停止。初期checkoutがwork/mainの場合も内容を確認して正しい作業基準を取得する。
- GitHubでの確認済み事実: mainとの差分は報告書1ファイルのみ、remote renewal/developは前回報告SHAと一致。対象SHAのpush/pull_requestイベントのActions実行履歴は各0件。これは将来の自動起動がないことの保証ではない。GitHub側のworkflow path取得は404だったが、全tree確認を優先する。
- 前回報告の指示SHA 2ab14826317991f8f878425625386459338b6142 は blob SHAであり、正しい指示コミットは55caf83a18da0bd97ffcc6348f0a63d02a40f7f9。今回読んだ指示のcommit SHAとblob SHAを区別して記録する。

## 2. Cloud環境の復旧（優先）
- git fetch失敗: 前回proxy port 8080接続失敗。remote/refspec/接続経路・権限の状態を秘密値を出力せず調査。Cloudの正規の接続手段/既存の許可された接続のみ使用する。ネットワーク制約の回避、認証情報の抽出・転送、設定の無断変更は禁止。原因別に最小限の確認を行い、同一失敗を無意味に繰り返さない。接続復旧できなければ無理に続けず明示。
- git ls-tree -rで基準commitと作業commitのファイル一覧、blob SHA、modeを確認。gradlewのGit modeと展開後の実行属性を区別。Git modeが100644の場合は記録するのみ。今回はmode変更をコミットしない。必要ならbash gradlewを使用。
- Gradle user homeのlock失敗について、既存環境の読み書き権限、空き容量、環境変数を調査し、利用可能な書込み可能な一時ディレクトリをGRADLE_USER_HOMEに設定して検証（秘密情報のコピー、追跡ファイル変更は禁止）。既存のキャッシュ・配布物を優先、不要な取得を避ける。
- JDK 17を優先。既存のJAVA_HOMEとJDK、Android SDK、platform android-35、必要なbuild-tools、Gradle wrapper、既存キャッシュを確認。必要であればCloudの許可された手段で公式配布物を取得する。利用規約への同意・権限変更・有料サービス・外部への機密送信を勝手に実行しない。必要条件を満たせない場合はブロッカーを記録する。製品依存関係/SDK versionは変更しない。
- 可能なら基準コードに対して ./gradlew testDebugUnitTest lintRelease assembleRelease signingReport を実行（実行属性不足ならbash gradlew）。複数タスクの1回実行で無駄な再ビルドを避ける。失敗時はログと終了コードを記録し、原因別に必要なタスクのみ再実行。今回生成されたレポートと既存レポートを区別する。
- 既存結果178 tests/0 failures/0 errors/0 skipped、lint 8 warnings/0 errors、APK 9,397,187 bytes は今回の再実行値ではない。今回の検証結果、生成物のパス・サイズ・SHA-256・署名確認を独立記録。debug署名と既存端末との一致は実機側確認がない限り未確認。署名鍵を共有・取得・変更しない。
- 環境復旧に失敗しても既存の監査情報を破棄しない。可能な静的監査を続け、動的検証未達を残す。外部API実通信、実機・エミュレータを今回実行しない。

## 3. 監査補完
- 全追跡ファイルの一覧(パス、種別、役割、基準blob/mode、確認状況)、全製品ソース、テストの対象・不足点を網羅する。63ファイルという前回件数は実測し直す。基準SHA固定で取得して、ソースが混在しないようにする。生成物・バイナリは分類し、不要な全文調査をしない。確認不可は理由を示す。
- WorkManager: RefreshWorker、Trigger/Enqueue/Setup/Cleanup、RainAlertWorker/Schedule/Expiry、receiver、DataStoreの全更新経路を横断し、世代所有権、状態遷移、手動・自動更新競合、設定変更、cancel/例外/再試行、権限取消、古いデータ上書き、ウィジェット追加削除/再起動を調べる。ファイル/行/呼出し元と反例を示し、推測と確定を区別する。
- DataStore: 全キー、型、既定値、読書き、移行・互換性、壊れた値への対応、保存の原子性、個別Widget設定追加への設計課題。
- UI/Glance: 現行4x2、minWidth250dp/minHeight110dp、両方向リサイズを維持。実際のレイアウト分岐、表示状態、クリック処理、権限画面、更新失敗/古い値、文字拡大、明暗テーマ、複数配置の影響をレビュー。実機未確認は明記。
- ネットワーク/プライバシー: 全ログ/例外経路（位置情報、Client ID、応答本文）、URL/redirect、RSS/XML parser外部entity・DTD・巨大入力、ネットワーク失敗処理、時間/数値の異常値、通信・電池の影響を確認。依存/ライセンスは取得可能な既存情報で棚卸しし、最新外部API条件は未確認と区別する。

## 4. ChatGPTの独立レビュー指摘
既存R-001〜R-009のIDを維持し、重複整理・重大度見直しを行う。新規IDはR-010以降。
- R-001補強 (P2): RssClient.kt:78-92、特に82行 readText().take(240) は読み取り上限ではなく全文を読み込んだ後の切詰め。巨大エラー本文による資源消費と動的本文のログ出力の両方を確認。修正案として本文を読まずHTTPコードだけ記録、disconnect保証、HTTP例外型維持。既存RssClientTestは200成功と例外クラスの確認が中心。将来のfake connectionでエラーstreamを読まないこと、HTTP例外、disconnectを検証する案を示す。今回は修正しない。
- R-003 (P2): RssClient.kt:31,36-70、WeatherClient.kt:42、YahooRainClient.kt:43で受信サイズ上限が見当たらない。正常データの規模と妥当な上限、streamingでの上限、Content-Length不明/不正、圧縮、上限超過エラーの扱い、parserの項目数/深さ/文字列長を評価。根拠なしの上限値決定はしない。
- R-010 (追加調査): YahooRainClient.kt:127-136のdoubleOrNull後に有限値/非負検証なし、RainAlert.kt:155-156では雨量が閾値未満なら除外するがNaN比較は通常の小なりで除外されない。NaN/Infinity/負値/極端値/文字列型を、JSON parserと後段の判定・保存を含めて調査。実際に入力が通るかは未確定。既存テスト・可能な非変更の試行で確認し、未再現なら仮説と記載。将来の再現テスト案を示す。
- R-011 (追加調査): WeatherClient.kt:49-85、特に73-85の温度有限値チェックなし、観測時刻を取得・保持していない。未知コード、異常温度、古い観測、タイムゾーン、取得時刻と観測時刻の区別を下流表示/保存まで追跡。実害は未確定。既存WeatherClientTestの4テスト（欠損3、正常1）を踏まえて追加試験案を示す。
- R-004 (P3): RssClient.kt:28、WeatherClient.kt:36が1.1、YahooRainClient.kt:38が1.2。確認済み。後続で統一を検討。
- R-002: Cloudでの実行属性とGit tree modeを区別し、READMEの実際の記載と照合。環境問題なら製品コード欠陥の分類から外す。
- 新規指摘は根拠、発生条件、影響、修正案、推奨テスト、優先度、確度を明記。特にP0/P1の有無を評価し、未確認なら無いと断定しない。

## 5. 成果物と合格基準
新規 docs/review/BATCH-00A-REPORT.md のみを renewal/develop に追加する。既存報告書を削除・空ファイル化・上書きしない。
記載内容: 基準/指示SHA、モデル、環境復旧の原因と確認手順/結果、全ファイル一覧、監査分野ごとの根拠、R-001〜R-011の評価と新規指摘、実行した検証と既存結果の区別、未確認事項、推奨Batch順序、セルフレビュー。
正常なgit操作が可能なら、対象報告書だけstageし git diff --cached --check、git diff --cached --stat、git status を確認してcommit。workflowの有無とpush triggerを確認し、安全なら通常Push、remote SHAを確認。Actions自動起動の可能性を排除できない場合はPushを停止。Git接続不能の場合、コネクタ経由登録を代替手段として用いるのは対象ファイル・基準SHA・自動起動リスクを確認できる場合に限る。ローカルgitの検証未実施を明示し、新規PRを作成しない。ファイル更新に失敗した場合に空内容を送らない。既存報告を保護する。外部登録不可なら報告書の内容または確認済み結果をチャットで提示する。
完了報告には報告書URL、commit SHA、remote一致、重要指摘、実行した検証、制約、モデル設定を含める。ChatGPTの判定まで停止。ビルド環境が復旧しない場合も無限に再試行せず、原因・代替手段を明記して判断を委ねる。
