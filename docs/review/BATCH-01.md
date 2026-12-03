# Batch 01 — 通信入力・RSSエラー処理の最小修正
作成日: 2026-12-03
製品基準 main: 7e6923a989c2543a4afdd0e93bdc6a60714e3b31
作業基準 renewal/develop: f1fced1da350a4b557e226813a5a3701924028e6
前回指示: BATCH-00.md (55caf83a18da0bd97ffcc6348f0a63d02a40f7f9), BATCH-00A.md (b438e12fd8a165f072ef9c144e925eb31d5d8f66)
前回報告: docs/review/BATCH-00A-REPORT.md
判定: 静的監査を受理。Gradle/実機ベースライン未達は継続ブロッカー。今回のみ下記の小規模な修正を許可する。

## 1. 共通制約
- GPT-6 Lunaを原則使用、軽い思考設定を優先。不可欠な場合のみ上位モデル、6.1 Terra上限を維持。実際のモデル・思考設定を確認できなければ未確認と記載する。
- BATCH-00の共通方針（特に第8節の現行4x2/250x110dp/両方向リサイズ・既存UI・設定・配置・署名の維持）を継承。新機能は実装しない。
- 指示ブランチを参照のみ。作業開始時にrenewal/developの基準とCloud checkoutのHEAD・差分・未コミット変更を確認する。checkoutのSHAが異なることだけを理由に停止しない。以下の第1A節の代替開始条件を満たす場合は実装・検証を続行する。main、既存報告、PR #4、署名・ビルド設定・依存関係・versionを変更しない。新規PR、Actions起動、merge、release禁止。
- 前回報告のGit mode 100644、JDK17/SDK35/Gradle8.10.2キャッシュの存在と、proxy拒否・localhost socket bind拒否を前提にする。同一環境で同じ失敗を再試行しない。環境が変わった証拠がある場合のみ正規のCloud手段でGradleを試す。制約の回避、権限変更、秘密情報転送禁止。


## 1A. Cloud checkoutとremote基準が異なる場合の代替開始条件（2026-12-04追記、優先適用）
- ChatGPTがGitHub APIで確認済み: renewal/developの現在HEADは f1fced1da350a4b557e226813a5a3701924028e6。製品基準 7e6923a989c2543a4afdd0e93bdc6a60714e3b31 との差分は docs/review/BATCH-00-REPORT.md と docs/review/BATCH-00A-REPORT.md の追加のみ。製品・テスト・build設定は同一。これは指示更新時点の確認で、登録直前のremote HEADを保証しない。
- Cloudのworkブランチが製品基準7e6923a989c2543a4afdd0e93bdc6a60714e3b31であれば、git status / git diff / git diff --cached で追跡対象の既存変更がないことを確認し、製品・テスト・設定に影響する未追跡ファイルがないことを確認して、ローカル作業を開始してよい。既存の未追跡 docs/review/BATCH-00A-REPORT.md は変更・削除・退避・stageしない。その存在のみを理由に停止しない。可能なら変更前後のハッシュを確認する。
- Git fetchでremote基準を取得できる場合は、既存ファイルを上書きしない別の作業場所（許可された一時worktree等）で作業する選択肢もある。proxy制限が続く環境で無意味な再試行をしない。正規コネクタを利用できる場合、基準SHA固定で各変更対象ファイルのblobを取得し、変更前のローカルGit blobと照合する。基準コミット全体にアクセスできない場合でも、上記のChatGPT確認とローカル製品基準の一致・作業前差分の確認を根拠に、ローカル実装・検証を継続してよい。remote照合未達は登録時の制約として扱う。
- 追跡済み製品・テスト・設定に既存変更がある、作業対象に既存未追跡ファイルが衝突する、または基準製品コードとの同一性を確認できない場合は当該変更を保護し、無断で上書きしない。必要なら許可された別の作業場所で確認済み基準から実装・検証する。安全な作業場所も確保できなければ停止して理由を報告する。
- 実装・対象テストの合格条件は第3節のまま維持する。remote登録はローカル実装と分離する。通常gitで登録する場合は正しいremote基準を親にして既存報告書を保持すること。workの基準SHAから直接renewal/developへpushしない。force-push禁止。
- コネクタで登録する場合は f1fced1da350a4b557e226813a5a3701924028e6 のcommit/treeを基礎に、変更対象の元blob一致とworkflowの有無を確認し、検証済みの完全なファイルのみを追加・変更したtreeと単一commitを作成する。既存報告書を含む基準treeを維持する。ref更新は現行HEADが指定SHAと一致することを確認でき、expected SHA条件付きかつ非forceで安全に更新できる場合のみ許可する。更新後にremote HEAD・差分を確認する。HEAD照合、原子的更新、Actionsリスク確認のいずれかができなければ登録を行わない。ただしローカル実装・検証までは続け、変更diff（新規ファイルも含む）、基準、テスト結果をチャットで提出してレビュー待ちとする。ChatGPTが後続の登録可否を判断する。
- 今回の補足は作業開始条件のみの緩和であり、対象外変更、未検証コードの登録、既存状態の破壊、Actions起動を許可しない。モデル設定が確認不能であることだけで停止しない。次回以降も実装基準とremote登録基準を分け、不要な中断を避ける。

## 2. 修正対象
変更対象は network/RssClient.kt, network/YahooRainClient.kt, network/WeatherClient.kt と対応する既存単体テスト（必要な場合に限り小さな専用テスト追加）、新規 docs/review/BATCH-01-REPORT.md。その他は変更しない。
### R-001 RSSエラー本文の読み込み・ログ出力
- RssClient.kt:78-92。readText().take(240)は全文を読み込むため削除。非2xxではerrorStreamを取得・読み込みしない。外部本文をログ/例外に含めない。HTTP statusを既存RssHttpExceptionで伝達し、必要性を確認したうえでstatusのみのログまたは重複するログの削除。Android LogのJVMテスト用スタブが必要になるような変更は避ける。
- responseCodeを一度取得し、既存2xx判定、正常parse、空RSSエラー、タイムアウト、finally disconnectを維持。
- fake HttpURLConnectionで非2xx、errorStream getterが呼ばれない、本文が例外に入らない、HTTP code/型、disconnectが成功・失敗とも保証されることをテスト。既存成功/parseテスト維持。
### R-010 Yahoo雨量の有限値・非負検証
- YahooRainClient.kt:127-136。doubleOrNull後、isFinite()かつ0以上の条件を満たす値のみ許可。無効値は既存YahooRainParseException（固定のエラーメッセージ、応答値を含めない）とし、応答全体を失敗扱いにする。無効値を0に置換、黙って無視、キャッシュを正常値で上書きしない。既存の数値文字列許容、正常な0・小数・正値、全probe照合、時刻判定を維持。
- 正常とNaN、±Infinity、1e999、負値の数値/文字列入力、欠損、不正型を実parser経由で確認。中心・周辺/観測・予測の不正値の少なくとも代表ケースを含める。現行のWorker parse error分類/鮮度guardの維持を静的レビュー。
- 物理上限の新設、雨判定閾値変更、時刻処理変更、保存済み異常値の移行は今回は対象外。
### R-011 Open-Meteo気温の有限値検証（部分対応）
- WeatherClient.kt:73-85。doubleOrNull後にisFinite()を適用し、非有限値を既存WEATHER_TEMPERATURE_ERROR_MESSAGEのエラーとして扱う。既存の負温度・0・正値、数値文字列の扱い、weather code fallbackを維持。温度の物理上限・観測時刻の鮮度・未知コードの仕様変更は後続BatchでAPIの一次資料確認後に検討。
- 既存4テストを維持し、NaN/±Infinity/1e999、文字列入力、負温度、0、通常値を追加確認。エラーが正常値保存へ到達しないことを既存RefreshWorkerの経路で静的確認。

## 3. 検証方法と合格基準
- 可能な正規Cloud環境では基準コードと変更コードの testDebugUnitTest、lintRelease、assembleRelease を実施し、署名構成は変更しない。
- Gradleが引き続き実行不能な場合、既存の許可されたJDK/Kotlin compiler/JUnit/依存jarを使い、Gradleを起動しない通常のJVMコンパイル・JUnit実行が可能か確認する。実際の変更対象ソースと関連する実際の製品依存ソース、既存テスト、新規テストをコンパイル・実行すること。手書きの同等ロジックだけのprobe、偽の製品クラスや成功結果の代用は禁止。必要なAndroid依存が利用できなければその対象は未検証。Gradle未実行とJVM部分検証を明確に区別。使用したcompiler/依存バージョン、対象ファイル、コマンド、終了コード、テスト件数を記録する。既存生成物を今回の結果としない。
- 変更対象の実ソースがコンパイルされ、対象の回帰/追加テストが全て通った場合のみ製品変更をrenewal/developへ登録可（全suite/lint/APK未確認は明記し、リリース不可）。一部でもコンパイル/対象テスト未実施の場合は製品変更を登録せず、ローカルでの変更案・差分と検証不能の根拠を報告しChatGPT判断待ち。テストのためにサンドボックス制限を回避しない。
- 対象外差分なし、実コードのエラー処理と既存互換性、追加テストの意味、機密/座標/外部本文の露出、git diff --check相当をセルフレビュー。実機・外部API通信は今回未実施。
- Gitが利用可能なら対象ファイルだけstage、diff --cached --check/stat、通常commit/Push、remote SHA照合。基準/作業treeのworkflowとpush triggerを確認し、自動起動リスクが排除できない場合は登録を停止。
- Git接続不可の場合は、正規GitHubコネクタで基準と全変更対象blobを照合し、完全な最終内容を用いた単一の整合したコミットを優先する（利用可能ならtree/commit/refの原子的な更新、非force）。空ファイルの仮登録、途中状態の個別コミット、既存ファイルの削除・上書き事故を禁止。原子的登録ができない場合は製品変更の登録を停止し、差分と報告をチャットで提出。報告書のみ登録する場合も完全な内容で作成し、Actionsリスクを確認する。
- 既存の報告書は変更しない。新規BATCH-01-REPORT.mdに基準/指示SHA、モデル、R-001/010/011の変更・テスト対応表、確認コマンド/結果、差分、残件、未実施理由を記載する。登録後remote HEADと報告SHA・実ファイルを確認。完了報告はChatGPTレビュー待ちで停止する。

## 4. 後続に持ち越す事項
R-003応答サイズ上限・XML DTD/entity/深さ・redirect等の通信堅牢化、R-011観測鮮度/範囲、R-004 User-Agent統一、R-005〜009、実機・全Gradle基準/回帰・署名・性能・ライセンスは未解決。R-002のUnix wrapper modeは今回変更しない。新機能は既存品質改善後。Batch 02は別指示まで禁止。
