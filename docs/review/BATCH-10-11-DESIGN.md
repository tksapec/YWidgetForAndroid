# Batch 10–11 設計

## 基準と範囲

- 作業基準: `renewal/develop` `c12b12a76ee57bd104e85cc99a2b5db56b8a3e0a`。
- 指示: `review/instructions` HEAD `6b6ef79c9f974703ee13630a8da7a07762361586` の `docs/review/BATCH-10-11.md`、blob `fbc0fb77563e679979209106ed325770a614594e`。共通方針 `BATCH-00.md` blob `2ab14826317991f8f878425625386459338b6142`。
- Batch 08/09 実装を含む基準内容を引き継ぎ、今回の追加範囲だけを積む。旧報告書は編集しない。

## A: 天気・降雨残件

- 天気fingerprintはモードと固定地域検索語を識別し、Geocoderが解決した座標は物理取得キー側で識別する。座標保存後に意味上同じ設定の更新を古いfingerprintとして拒否しない。
- SharedWeatherCacheのprune参照集合にcurrent/forecastの双方を含める。byte/record上限で今回要求したresultが落ちた場合、保存を成功・手動ACK扱いにしない。
- 同じ共有current ownerの要求間隔は全利用者の最小値、forecast間隔はforecast opt-in利用者だけの最小値とする。
- forecastはHTTP送信直前にCurrent位置権限を再確認する。同地点Fixed ownerが有効ならその需要を維持する。取消後のmarker cleanupはNonCancellableの世代guard経由で行う。
- 雨時系列は中心地点を優先し、周辺地点の集計結果はbounded nullable summary（true/false/unknown）に分ける。欠測を「雨なし」と解釈しない。期限切れのlevel/timeline/start/endをともに無効にする。
- 予報配列の整合性、時刻範囲、有効値を検査する。hourlyは最大24、dailyは最大7、timezoneは返却値のIANA zoneを使いlocal date/timeに変換する。

## B: ニュース管理

- 記事identityはRSSにあるURL文字列そのものとする。tracking query除去、redirect追跡、本文/画像の追加取得をしない。
- read/new/bookmark状態は全Widget/カテゴリ共通のversioned DataStore envelope、フィルターは共通値とnullable個別overrideに分ける。
- 初回有効化では現在のカテゴリーcacheを既知・既読・非新着として基準化する。以降RSS保存時に既知URLのread/saveを維持し、新規URLだけnew/unreadとする。記事を開く操作はreadにするが、閲覧完了の意味にはしない。
- keywordはカンマ/改行区切りのNFKC正規化・大小文字を区別しない部分一致。任意regexは使わない。取得とcacheは従来どおり共有し、後段projectionだけでfilterする。
- historyは件数、bytes、TTLでboundedにし、saved記事は通常TTLで消さない。破損store/容量不足は未変更またはエラー表示とし、全RSS cacheを消さない。
- Yahoo!ニュースの公式ヘルプが確認できるのはRSSの提供項目（見出し、提供日時）までで、アプリでの公開・再配信条件はこの作業では公式根拠まで確認できていない。実装は既存の見出し/記事URLに閉じ、本文/画像を取得しない。公開配布の許諾を示すものではない。

## C: 詳細とプレビュー

- 天気/既存降雨表示そのものをウィジェットから対象Widget ID・incarnation付きで詳細画面に渡す。Activityはlive ID、incarnation、scopeを照合し、削除・再利用されたIDは共通設定へ退避する。
- 設定プレビューは保存済みの同scope projection、件数、スタイル、新着marker、天気値を参照するサンプル表示とし、完全なGlance再現とは扱わない。操作は保存、通信、予約、記事起動を行わない。
- 既存の4x2/250x110dp/resize/`SizeMode.Exact`とニュース領域は維持する。新着機能は初期OFF。

## API・サービス条件の確認

- Open-Meteo公式API仕様に従い`forecast_hours=24`, `forecast_days=7`, `timezone=auto`, `timeformat=unixtime`, `temperature_unit=celsius`を使用。公式docsはtimezone由来のlocal time変換、hourly/dailyの配列とWMO codeを説明する: https://open-meteo.com/en/docs
- Open-Meteo公式条件ではFree APIは非商用利用に限り、CC BY 4.0帰属表示が必要。利用形態が適合するか作業者は確認できないため、配布・商用適合の承認とはしない: https://open-meteo.com/en/terms / https://open-meteo.com/en/license
- Yahoo!ニュース公式ヘルプ: https://support.yahoo-net.jp/PccNews/s/article/H000011243 。RSS見出しと提供日時の説明を確認。追加の公開/再配信権限は判断していない。
