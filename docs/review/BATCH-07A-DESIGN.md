# Batch 07A design

対象基準: `renewal/develop` `054dbd66313bed8e707945b449b7170450b16340` / tree `1d28fce8057b51226683ee1b19a2648affc9d825`

## 実装範囲

Batch 07Aでは、既存の `widget_settings` DataStoreを維持して、個別設定recordとカテゴリ別ニュースcacheを追加する。個別設定はOSのAppWidget IDをキーにした単一schema envelopeに保存し、最初の明示opt-in時に共通のカテゴリ・件数・表示形式・ランチャーslotsを一度だけsnapshotする。オフに戻してもrecordを保持する。未知schema、破損、上限超過は読取fallbackのみとし、書き戻さない。

ニュース結果はカテゴリごとの鮮度、エラー、retry状態と最大200記事/5MiBの既存上限を持つ。旧 `news_json` は共通表示向けに残し、カテゴリ不明の旧記事は個別projectionへ渡さない。Workerは配置済み各Widgetの有効カテゴリをunionし、カテゴリごとに一度だけfetchする。部分失敗カテゴリは旧cacheを保持し、再試行対象もそのカテゴリへ限定する。

`provideGlance` は `GlanceAppWidgetManager.getAppWidgetId(GlanceId)` を使って対象設定を読み、既存 `YWidgetContent` を再利用する。設定画面には共通/配置済みWidget ID選択と個別化opt-inを設ける。天気・雨予報・更新間隔は共通のままであることを明示する。新しい周期Workを作らず、既存unique refresh/rain workを維持する。

## 保持する契約

- 旧DataStore keys/types/defaults、共通カテゴリ、共通cache、天気/雨設定は読み続ける。
- ウィジェットの寸法、resize mode、Exact size mode、基本レイアウト、provider metadata、permissions、Gradle依存/バージョンは変更しない。
- 個別設定はニュースカテゴリ、件数、表示style、launcher shortcutsに限定する。weather locationやintervalの個別設定はこのBatchで追加しない。
- 同一カテゴリ要求は同じrefresh内で重複fetchせず、各widget projectionは設定カテゴリから共有cacheを読む。

## 既知の境界

Widget ID一覧はActivityの復帰時にOSから再取得する。設定recordのpruneは配置済みIDを確認した後に行う。OS実機でのWidget ID削除/同一ID再利用イベント順は、CloudにAndroid launcher実機がないためテスト未実施。未知cache/configを保持したまま書込みを拒否する動作と通常のDataStore統合はunit testで検証する。
