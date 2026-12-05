# Batch 12 設計

## 基準と境界

- 基準コミット: `renewal/develop` `c5382c24cfce9e44bfa339b14a7568a8b4c3aad4`
- 基準tree: `285053e91bb4b767c31c7cea50e7cbfd7eccd5b6`
- 指示: `review/instructions` commit `4dbc134d932f6febbaf25b0425d730dbe71b4183`、BATCH-12 blob `a61b8909738f64c13c2559ab531984e6e1137081`、BATCH-00 blob `2ab14826317991f8f878425625386459338b6142`
- 共有作業treeではなく、上記treeと一致する隔離snapshotを使用。AndroidManifest、widget provider metadata、権限、Gradle設定/依存、version、署名、旧報告を変更しない。
- Widget寸法・基本レイアウト・resize/tap/launcherと既存の保存値は維持。既存の雨予報周期・地域上限は変更しない。

## A. 残件修正

### R-061: ニュース履歴一覧

最大300件の状態を「全記事・未読・保存済み」で絞り、タイトル/URL検索と20件単位のページ送りを追加する。保存済みも全件閲覧でき、削除・自動整理の追加はしない。記事を開くIntentと既読状態の更新を接続し、履歴の保存結果を画面に表示する。

### R-062: 個別ニュース設定の競合

操作開始時のWidget ID、incarnation、revision、画面scope tokenを捕捉する。編集更新は画面単位のMutexで直列化し、DataStore内でも捕捉世代を再検証する。画面scopeが切り替わった後に古い処理結果で新画面のメッセージを上書きしない。未保存の語句入力は、DataStore emissionが入力と一致するまで保持する。共通設定ではWidget世代を使わず、既存の共通更新経路を使う。

### R-063: 記事を開く操作

URLの許可検査後、外部ACTION_VIEWの起動成功時にだけ既読保存を試す。ここでの「既読」は記事を開く操作がOSに受理されたことを示し、記事を読了した意味ではない。起動失敗は既読化せず、履歴保存失敗も記事起動を取り消さない。既読保存成功後に既存Widgetをローカル再描画し、RSS/天気通信は追加しない。

### R-064: キーワード

区切りを画面案内どおりカンマだけに統一し、NFKC正規化と大文字小文字正規化後の重複除去後に20件上限を検証する。全体512文字/2048 UTF-8 byte、正規化後の語句各128文字/512 byte、制御文字・改行不可を共通/個別/バックアップcodecで共有する。超過時は保存を拒否し、値を切り捨てない。

### R-065: 天気/予報再試行

Workerから呼ばれる `executeWeatherRefresh` で、手動更新の初回要求は現状どおり強制取得する。WorkManager再試行では成功済み現在天気を再取得せず、共有cacheのcurrent/forecastごとのretry状態が示す失敗部分のみ再試行する。手動要求の完了ACKは天気と予報双方の永続化が終わった後に行う。共有地域/coalescingと予報opt-inを維持する。

### R-066: 履歴寿命・所有者

本番Workerから実配置Widget ID集合を履歴保存処理へ渡し、共通opt-inかつlive Widgetが存在する場合、またはlive個別Widgetのopt-inが一つ以上ある場合にだけ履歴を更新する。共通設定Widgetには個別recordがないためrecord有無に依存しない。保存済み記事は期限/容量整理で除外しない。壁時計が後退した場合は既存lastSeenを過去へ戻さず、期限判定で誤って消さない。壊れた/未知schemaの履歴は上書きせず、ニュースcache自体の保存を妨げない。

## B. 気象警報

気象庁の公開PULL XMLは警報・注意報の配信種別、技術資料、利用上の注意、訂正/取消の説明が公開され、一般の二次利用条件も示されている。一方、警報は二次細分区域（市町村を原則とし一部を分割）を対象にし、アプリが保持する固定地域検索語/座標から区域コードへの対応表・境界選択を本Batchでは検証していない。フィードは遅延/停止し得る。最新仕様・区域・訂正/取消の全状態を安全に解釈するproduction parserとfixtureもありません。

このため誤った地域への警報や「情報なし=警報なし」の表示を作らない。警報自動取得/推定/通知/Widget表示を実装せず、Settings画面にユーザーが押して開く気象庁公式警報ページへのリンクだけを追加した。公式ページへの遷移は自動取得と区別し、警報を唯一の情報源として保証しない。

確認した公式資料（確認日 2026-12-04）:

- [気象庁 防災情報XML PULL型の配信・注意事項](https://xml.kishou.go.jp/xmlpull) — Atom feed分類/更新頻度、配信停止・遅延、過量取得時の遮断、技術資料の事前理解。
- [気象庁 防災情報XML FAQ](https://xml.kishou.go.jp/qanda.html) — 最新DateTimeの扱い、訂正/取消の意味、仕様/コード表の変更、二次利用と商用利用の説明。
- [公開XML電文の利用上の留意事項 PDF](https://xml.kishou.go.jp/considerationforxml.pdf) — 遅延/停止時の免責、誤った警報事項の社会的影響、元電文と異なる意味への改変禁止。
- [警報・注意報の発表区域](https://www.jma.go.jp/jma/kishou/know/saibun/) — 二次細分区域は市町村等を原則とし一部は分割すること。
- 公式リンク: [気象庁 防災情報 警報・注意報](https://www.jma.go.jp/bosai/warning/)

## C. 設定バックアップ・復元

- 手動SAF `CreateDocument` / `OpenDocument`。共有先を利用者が選び、追加権限・クラウド同期・自動uploadはない。
- versioned strict JSON allowlist (schema v1, 256 KiB, 64個別profile)。共通設定/Widget表示/launcher/weather region query/forecast/rain/news管理/希望更新間隔/economyを保存する。住所検索語・キーワード・launcher一覧が個人情報を含み得ると操作前に表示する。
- Fixed modeのprofileはtrim後の固定地域queryを必須とし、空地域を復元してWorkerを失敗させない。
- 座標/現在地、cache/diagnostic、世代/queue/Worker状態、Widget ID/incarnation/revision、署名/credential、ニュース履歴/閲覧URL/保存記事は除外する。個別profileは元Widget IDなしで保存し、復元時に現在のlive Widgetへユーザーが割り当てる。
- UTF-8読取上限とbyte上限、厳密なschema/type/値検証を行い、previewと確認の後でのみ適用する。共通設定の変更一覧、profileの差分/割当先を表示する。common profileと各Widgetのincarnation/revisionをpreview時に捕捉し、DataStore transactionで再検証する。Widgetが新規のときは内部ID/世代をファイルから採用せずアプリ側で生成する。
- profile encodeを含め全入力検証後に1つのDataStore editで設定のみ更新する。世代/cache/予約/描画の補正はcommit後、予約と描画の結果は別表示する。transactionまたはscope検証失敗なら元設定を維持する。
- 保存済みニュース履歴やcacheは変更しない。固定地域を復元しても座標は移植せず再解決する。

## D. 節約モード

新しい共通boolean preferenceを既定OFFで追加し、希望更新間隔は変更しない。ON時だけ共有ニュースplanner、共有weather due判定、forecast interval、PeriodicWorkRequestの実効値を希望値の2倍（最大24時間）にする。例: 15→30、30→60、60→120分。OFFに戻せば希望間隔へ戻る。既存の取得coalescingを再利用し、Worker数・permission・常時処理を増やさない。手動要求のforceと失敗retryは保持し、雨予報の15分workerは別スケジュールなので変更しない。画面では希望/実効間隔を分け、WorkManagerの実行時刻・電池削減率は保証しない。
