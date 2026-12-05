# Batch 07 design and safe baseline

基準: `renewal/develop` commit `cbb64f9c9f59e5534ec7c47ba03eb7fc3349b45a` / tree `03c33020a0409ea04fa19323a336935406bacc31`

## 結論

この登録単位では個別設定・地域別キャッシュ・複数地域取得を公開しない。現在の設定モデルは `WidgetSettings` に設定値、ニュース/天気/雨の取得結果、refresh世代、diagnosticsを集約し、`WidgetPreferences` はアプリ内で共有する単一DataStoreを使う。各Workerも一つの設定と一つのキャッシュへ書き込む。個別UIだけ追加すると、異なる地域の応答、失敗状態、retry世代が共有値を上書きして別Widgetへ誤表示される。

Batch07のFは、すべての要求を整合して検証できない場合に未完成worker/UIを登録しないことを明記し、独立した共通モード回帰修正のみの登録を許している。その条件に従い、この変更はR-033〜035の共通モード修正に限定する。

## 個別設定の次段階設計

- IDはGlance 1.1.1の公開 `GlanceAppWidgetManager.getAppWidgetId(GlanceId)` が返すOSのAppWidget IDとする。APIシグネチャはCloudキャッシュ内の実AARを確認した。配置順、画面位置、名前、hash値は使わない。
- 旧 `widget_settings` キーは削除・改名せず、既存共通モードの値とcacheをrollback源として残す。追加する設定recordは同じDataStoreインスタンス内に限定する。schema version、record個数上限、全record byte上限を持つ単一のbounded envelopeとし、未知version/破損時は読取り専用fallbackにして自動上書きしない。
- Widgetの未登録recordは共通モードで従来値を直接読む。明示的に個別化した最初の一回だけ共通設定をsnapshotし、以降はID単位のrevision/generation付きで更新する。共通モードへ戻しても個別recordを保持する。共通の変更は個別化済みrecordに伝播させない。
- 設定recordにはカテゴリ、表示件数/形式、間隔、天気モード、固定地域入力、雨opt-in、launcher slotsのみを保存する。取得結果/時刻/retry/diagnosticsは設定recordに置かない。書込みはDataStoreの単一 `edit` 内でrevisionを比較し、scope切替・旧callback・並行保存を拒否できるようにする。

## 共有要求とcache設計

- ニュースはカテゴリごとのsource/cache/freshness/error/retryを保持し、widgetごとのカテゴリ順と表示件数でprojectionを作る。成功カテゴリだけ置換し、部分失敗時はそのカテゴリの旧cacheを保持する。重複記事はURLで統合する。現在の200 itemと5 MiB防御を維持し、カテゴリ合計にも別の固定予算を適用する。
- 天気要求は有効な実座標の完全精度canonical representationとprovider/単位を含むrequest keyに束ねる。地域文字列は解決前に同一判定へ使わない。opaque digestのみ保存・ログに使い、座標・住所をwork名やdiagnosticsへ出さない。失敗・期限・cache値はrequest key別に隔離する。
- 雨は明示opt-inした配置済みWidgetの要求からだけ作る。同一地点の9地点probeは共有し、地点が違えば別要求にする。既存15分制約、鮮度期限、送信量とopt-inなしで要求しない条件は維持する。
- 単一Coordinatorが実配置ID、設定revision、要求key、due時刻を毎回再計算する。WorkManagerは既存の単一unique periodic refresh/rain workを維持し、同一keyを同じ実行内でdedupeする。取消は最後の参照者がなくなった時だけ行う。変更前に、旧workerとの二重要求がないこと、retry/中断/削除・再追加の世代所有権を試験する。

## UIと配置ライフサイクル

- MainActivityに共通/実配置済みIDの対象選択を追加し、現在値と個別化状態を明示する。provider metadata/configure、ウィジェットの階層、寸法、タップ領域は変更しない。
- `provideGlance(context,id)` は公開Manager APIでIDを取得してそのIDの設定recordと共有cache projectionを読み、現行 `YWidgetContent` を再利用する。
- `onDeleted`、`onDisabled`、`onUpdate`、boot/package replaced/time/timezoneイベントを一つの直列化reconcileへ送る。WorkManager cancellationをawait後に実配置を再取得し、再配置されていたらcleanupせずreconcileする。record cleanupはAppWidgetManagerの実ID確認後に同じ直列化経路で行う。

## このBatchで実施した設計差分

R-033はメッセージ文言から保存成否を推定せず、保存・予約・描画を別フィールドで返す。要求IDと入力値が一致するcallbackだけが未保存入力を解除する。

R-034はカテゴリ選択に操作ID、最新の保存値、pending件数を追加し、最新操作の失敗だけがrollbackする。更新はMutexで直列化する。DataStoreの既存各 `edit` は直列化されるが、個別Widget scopeごとのcallback分離は個別設定実装時に必要。

R-035は個別削除を含む `onDeleted` をreconcile経路へ送り、最終削除後のWorkManager cancel完了時にOS上の配置IDを再確認してから共通状態をclearする。
