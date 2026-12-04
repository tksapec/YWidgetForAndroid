# Batch 10–11 検証計画

## 検証範囲

1. R-055 prune/regenerationとforecast参照保持、cache上限時の未保存ACK防止をDataStore経由で確認する。
2. R-056 Worker本番関数で権限がcurrent取得後に取消された境界、Fixed同地域の許容、取消cleanupをfake API境界で確認する。
3. R-057 共通・個別scope projectionとWidget ID/incarnation付き詳細導線をソース/fixtureで確認する。
4. R-058 同owner利用者順を変えた場合のinterval最小値、forecast ON/OFFと独立retry/dueをWorker関数で確認する。
5. R-059中心点timeline優先、周辺summary true/false/unknown、None/stale expiry時のグラフ・予測消去をfixtureで確認する。
6. R-060 hourly/daily field alignment、時刻/zone/partial missing/out-of-rangeをnetwork fixtureで確認する。
7. News managerの旧記事baseline、新着/既読/保存、URL exact identity、filter、scope isolation、TTL/capacity、DataStore persistence/reopenを確認する。
8. previewのread-only動作、widgetサイズ・XML/Manifest/Gradle変更なし、Actions/PRなしを最終差分で確認する。

## 実行コマンド

```sh
JAVA_HOME=/workspace/.ywidget-tools/jdk-17 \
GRADLE_USER_HOME=/workspace/.ywidget-tools/gradle-home \
./tools/compile-batch04-android-sources.sh
git diff --check
```

このスクリプトはKotlin製品sourceをSDK 35 stub・既存cached artifactsでコンパイルし、JVMの全test classを実行する。正式Gradle task、Lint、APK/署名、実機/WorkManager、実API通信はこの検証に含めない。

## 期待する安全条件

- API送信なしのfake boundary testsでHTTP回数/座標可否を確認する。
- 新機能は初期OFF、OFF時のforecast/history追加動作なし。
- 古い設定・Widgetサイズ/基本layout・既存URL open、RSS fetch/category cacheは維持する。
- GitHub Actions、PR、実ユーザー端末を使わない。
