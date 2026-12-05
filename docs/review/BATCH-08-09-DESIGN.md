# Batch 07D残件・08・09 設計

作業基準: `renewal/develop` 713a4a60512c495d6a072eecb8ff47532df249b8（tree `822607ae3426b28bd57e080256304088176a6c64`）。
指示: `review/instructions` 6388844eb1dd32cf76d128abc43b5532a462d27f 内の `docs/review/BATCH-08-09.md`（blob `056adbd62fcd5b10f2c52c8f0c8eadb548af05b1`）。必須参照BATCH-07D commit `4212201251b8ef3e256cab3757d34e50e958e5fa` / blob `0d9f604d970f965d9e451e13d56c41ad32e10663`。作業開始時のremote `renewal/develop` は基準と同一。

## 設計判断

- R-049/050: settingsとcommon+instance configの実効天気識別子を一つのpure helperへ集約。共通owner判定、設定投影、Worker要求owner、手動要求owner、雨cache ownerが同じ実効fingerprintを使う。実座標による取得cache keyは設定fingerprintと独立させる。
- R-051/052: 手動要求は既存の永続queue/要求IDと実効ownerを維持。共通設定を継承するWidget要求は共通ownerで保存・ACKする。共有cacheがない旧設定fallbackは既存実装と回帰試験を維持する。
- R-053/054: 最大attempt後はretry対象を終端へ進める。取消cleanupは短いNonCancellable範囲で行い既存世代guardに従う。Workerと同じ`executeWeatherRefresh`/`executeRainRefresh`をDataStore結合fixtureで呼ぶ。
- 天気予報: Open-Meteoのhourly 24時間、daily 7日、時間帯自動判定、Unix秒を使う。共通/個別設定へ初期OFFのopt-inを足し、既存天気Worker・地域cacheに結び付ける。予報request keyはprovider、座標、field、期間、単位、timezone/timeformatを含む。既存天気領域から詳細画面へ移動し、Widget寸法とニュース領域を変えない。WorkManager既存更新だけを使い、予報専用周期処理は作らない。地域数16/Worker実行の上限を維持し、延期ownerを手動完了扱いにしない。
- 雨時系列: 現行Yahooレスポンスの観測/予報を利用し新規通信を増やさない。中心地点0.5 mm/h、最大60分の範囲で開始/終了を推定し、推定不能はnull/不明。時系列は地域共有rain recordに最大32点/地域保存し、全envelope 128KiB上限を守るため参照record優先・古い点/record間引きを行う。期限切れ時は関連timeline/予測時刻も破棄。
- 通知: Manifestの現状にAndroid 13以降の`POST_NOTIFICATIONS`がなく、指示は権限・Manifest変更を個別承認なしで禁止しているため実装しない。ON導線も表示しない。

## API根拠

- Open-Meteo公式資料（2026-12-04確認）: https://open-meteo.com/en/docs — `temperature_2m`, `weather_code`, `precipitation_probability`, daily max/min、7日予報、timezone auto、Unix秒。
- 利用条件（2026-12-04確認）: https://open-meteo.com/en/terms — Free APIの非商用限定、10,000 request/day等のrate limit、CC-BY 4.0。アプリ利用が非商用条件を満たすかは確認できていない。
- Yahoo! Open Local Platform天気API（2026-12-04確認）: https://developer.yahoo.co.jp/webapi/map/openlocalplatform/v1/weather.html — 既存9 probe結果の単位mm/hと最大60分の時系列に限る。実API通信・追加問い合わせはしない。
- Android通知権限（2026-12-04確認）: https://developer.android.com/develop/ui/compose/notifications/notification-permission — API 33以降は`POST_NOTIFICATIONS`権限が必要。
