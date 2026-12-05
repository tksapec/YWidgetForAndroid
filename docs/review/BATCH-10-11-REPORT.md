# Batch 10–11 実装・検証報告

## 作業基準と成果

- `renewal/develop` 基準: `c12b12a76ee57bd104e85cc99a2b5db56b8a3e0a`（tree `e99b787ca9cb10450b90204778137cb2b7fb55fa`）。登録前にGitHub上の `renewal/develop` HEADがこのSHAであることを再確認。
- 指示: `review/instructions` HEAD `6b6ef79c9f974703ee13630a8da7a07762361586` の `docs/review/BATCH-10-11.md`、blob `fbc0fb77563e679979209106ed325770a614594e`。共通方針 `docs/review/BATCH-00.md` blob `2ab14826317991f8f878425625386459338b6142` も参照。
- 基準とは別の隔離作業ツリーで変更し、共有workspaceの元checkoutは編集していない。基準に既に含まれるBatch 08–09実装・三文書を保持し、過去の報告書は変更していない。
- 今回追加文書: `BATCH-10-11-DESIGN.md`, `BATCH-10-11-VALIDATION-PLAN.md`, 本報告書。

## 実装内容

### 天気・降雨残件 (R-055〜R-060)

- weather cache pruningはcurrent/forecast両方のbinding参照を保持する。サイズ制限で要求された結果が落ちた場合は保存失敗として返し、手動更新要求を完了扱いにしない。
- 天気設定fingerprintを位置モードと固定地域検索語に限定し、Geocoderによる座標確定後も同じ意味の設定を古い設定と誤認しないよう変更。
- current取得間隔は同一共有ownerの最短値、forecastは有効な利用者だけの最短値で評価。forecastの未取得・期限切れ・retryをdue判定に加え、currentの成功をforecast retryで巻き戻さない。
- forecast API直前にCurrent位置permissionを再確認。同じ座標のFixed利用者がいる場合はその需要を継続。取消時のrefresh marker cleanupを世代guard付きNonCancellable区間に置いた。
- permission拒否を表示用エラーへ変換した後、永続cacheの再検証で別エラーに変わり保存拒否される問題を再現し、正規化を冪等化。Weather workerテストでは位置permissionを現地取得後に取り消し、forecast送信が0回、エラー投影が永続することを確認。
- 降雨の中心時系列を優先し、近隣全地点から得たbounded nullable状態を別保持。データ不足はunknown。古い時系列・level・開始/終了予測を同時に無効化し、乾燥やグラフを誤表示しない。
- Open-Meteo forecast parserで配列整合、日時・範囲・順序、有効値、timezone/local dateを確認し、不正なforecastをfresh扱いしない。

### ニュース管理

- DataStoreのversioned共有履歴に初回baseline、新着/既読/保存、TTLと件数/bytes上限を実装。記事URLはRSSに含まれる文字列そのものをidentityにし、既存見出しとリンクのみ扱う。
- TTLのlastSeen更新はbaseline後に実際に成功したカテゴリの記事だけに限定。byte上限では最古の未保存記事から整理して新着/保存済みを優先し、保存済みデータのみで上限を超える場合は変更を拒否。壊れた/容量不足の管理storeがRSS cache保存を止めないよう分離し、管理画面に保存領域エラーを表示。管理機能は壊れたstoreでもOFFへ戻せる。
- 共通/個別のopt-in・未読のみ・含む/除外keyword設定を実装。キーワードはNFKC/大小文字無視の部分一致で、RSS取得/cacheを分岐させず表示projectionに適用。
- 設定画面のニュース管理一覧から既読/未読、保存/解除が可能。記事リンクを開く本番Widget経路は共有履歴へ既読を記録する。保存不可やnetwork failureと条件一致0件を区別。
- 新機能は初期OFF。RSS本文/画像取得、redirect追跡、URL query除去、通知は追加していない。Yahoo! RSSの再配信許諾は確認できていないため、既存の見出しとURLの範囲に限定。

### 詳細表示・プレビュー

- 天気/雨の表示箇所から対象Widget ID、incarnation、detail種別を渡し、Activity側でlive IDと設定scopeを照合。Current位置権限がなくなった場合はCurrentの詳細を無効化。
- 設定previewは選択scopeの保存済みprojection、件数、style、weather/newsのサンプルを表示し、架空/Glance完全再現ではないことを明示。previewによる保存・通信・予約・記事起動は行わない。
- 標準4x2・最小250x110dp・resize policy・既存基本レイアウト/ニュース領域を維持。Manifest、Widget metadata、権限、Gradle依存、version、署名設定は変更なし。

## 指摘の再現・修正

- R-055: 現在結果だけを参照集合にするpruneと、byte上限で必須結果を失っても保存成功し得る経路を修正。current/forecast両キーを持つfixtureと保存結果欠落のDataStore検証を追加。
- R-056: current解決/取得後、forecast直前に権限をfalseへ切替えるfixtureを追加。失敗時に正規化文の再検証がcache writeを拒否する問題も再現・修正し、0 forecast requestと永続エラー投影を確認。
- R-057: 共通`settingsFlow`もweather/rain shared projectionを通すようにし、保存処理はraw common settingsを使う。Widget ID/detail/incarnationと起動・scopeの連携を追加。
- R-058: 同一ownerの15/60分利用者を逆順でも評価するテスト、forecast opt-in時の本番Worker処理・失敗retry・OFF時送信ゼロを追加。
- R-059: 中心/周辺の状態分離、欠測unknown、鮮度切れとlevel None時のcache cleanup/displayをテスト。
- R-060: 列長不一致、時間範囲外、全欠測の応答を拒否するテストを追加。テストの降雨評価基準時刻がfixture値より前であった箇所も整合させ、過去/未来データ検査を保持。
- 追加回帰: ニュース初回baseline後の新規URL、同一URL状態維持、NFKC filter、個別scope、saved履歴TTL、カテゴリ間TTL、byte上限/保存済み優先、壊れた管理storeとRSS cache独立性をDataStoreテストで確認。エラー文の表示・保存再検証安定性を追加。

## 検証結果

実行:

```sh
JAVA_HOME=/workspace/.ywidget-tools/jdk-17 \
GRADLE_USER_HOME=/workspace/.ywidget-tools/gradle-home \
tools/compile-batch04-android-sources.sh
```

- 終了コード: 0。
- Kotlin製品コード13 core source + 23 Android依存sourceをAndroid API 35 stubと既存依存cacheでコンパイル。
- 35 test classes、363 tests、全件成功。
- `git diff --check`: 成功。
- 実API通信、端末/実機、実WorkManager、APK/署名、正式Gradle task/Lintは未実施。GitHub Actions/PRは起動・作成していない。基準treeに`.github/workflows`は存在しない。
- UIはソースとテストfixtureで確認。スクリーンショット/実機表示は未確認。

## 独立レビューと登録状態

- 独立レビュー: 別エージェントによるread-onlyレビューでP2を2件（未更新カテゴリのTTL延長、管理履歴のbyte上限超過時にRSS保存まで止まる）指摘。成功update itemのみをingestし、byte-aware削減とRSS/履歴保存の失敗分離を追加。対象差分の再レビューで両件解消、追加指摘なし。全363 testsは修正後に再実行して成功。
- `renewal/develop` 登録: 本報告書確定後、確認済みHEAD `c12b12a76ee57bd104e85cc99a2b5db56b8a3e0a` をexpected SHAに指定し、non-forceで更新する。

## 制約・残存課題

- Open-Meteo Free APIは公式条件上、非商用利用とCC BY 4.0帰属表示が条件。利用形態に適合するかは確認できず、配布・商用適合の承認ではない。
- Yahoo! RSS公式ヘルプから見出し/提供日時の仕様は確認したが、再配信・保存の許諾までは確認できていない。実装は本文/画像取得をしない。
- 通知は追加permission承認がないため未実装・未公開。正式Androidビルド、実機UI/Glance、実API通信が未検証。
- 実行環境上、メインモデル名、推論強度、token利用量を独立して確認できないため、GPT-6 Luna使用実績として断定しない。ユーザー指定を優先してモデルを切替可能な範囲で使用し、サブエージェントは独立レビューのみ再利用。
- Batch 12には着手しない。
