# LOCAL-06-FINAL — 実機解決確認後のコミット整理・main統合・Push
2026-12-06
ユーザー指示: 「問題は解決しています」「コミット整理、mainに統合、プッシュの指示を」。今回の天気オレンジ・更新中残留はユーザー本人の実機確認で解消したと扱う。他の未確認項目まで合格扱いしない。既存Publicリポジトリへの通常のソース登録・main Pushを実行する指示。個人専用・非商用、APK公開なし。
固定基準（ChatGPTのGitHub確認済み）: origin/main f56d0e6a5a6d48983ec37cce22ef19aef39bbdb5 / tree 6ff2383b0b935ce326b33ed09d18ec4dffa1cdeb / parent 6a386c78807536853145068bb2435a84dfe20564 (= origin/renewal/develop)。前回匿名化統合は完了済み、PR #4 closed/merged、mainへの前回push run0、対象treeにworkflowなし。mainのYWidget.ktにはまだLOCAL-06のFlow購読修正がない。
対象ローカル: local/weather-refresh-fix 38a46e5cd5fb2579be690320035ca5cc5abb6817。旧私的原本 local/verification-01 21756ecd8abddec242c13c49362e8d24625a97ad は保全。
参照: LOCAL-06.md (2d3364442e03518d7eac2dadf263c81dc76d41ee)、LOCAL-FINAL-SANITIZED.md (d43ffc7a09d1dca10f7da719711747b6a028bfae)、LOCAL-FINAL.md、LOCAL-04-MANUAL.md。今回の固定基準とmain統合・Push許可、実機確認結果を優先。過去基準からやり直さない。

## 1. 整理と事前検査
- GPT-6 Luna・低原則。上位モデル自律使用禁止。既存Superpowersで差分レビュー・完了前検証。新規SDK/ツール/依存/エミュレーター導入、Computer Use、ADB、端末操作は禁止。ユーザー実機確認済みの不具合を再試験させない。新機能追加・全面再レビュー・不要な再ビルド禁止。
- AGENTS.md、git worktree list --porcelain、origin、local/main、remote main、全関連branch/HEAD/status/diff（staged、unstaged、untracked、ignored）を確認。必要な未コミット変更は個別確認し、必要なソース/テスト/公開可能資料のみcommit。不要な生成物は安全に削除、帰属・必要性不明やユーザーの独自変更は保全し報告。新規変更で製品treeが変わる場合は検証済み状態と区別し、勝手に未検証変更を混ぜない。git add -A、git clean -xfd、reset --hard、force削除禁止。
- LOCAL-06の実際の差分、Flow購読、現在地権限補正、節約モード鮮度判定、回帰テスト3件増、LOCAL-05の視認性修正、以前のsafe-insets/ショートカット修正の維持を確認。報告済み395 tests成功、失敗/skip0、Release Lint0 errors/9 warnings/4 information、署名・Release APK生成成功の既存実体と照合。前回Lint20警告→9警告の差は既存Lintレポート・実行タスク・設定・差分から確認し、抑制/対象縮小/検証欠落がないか点検。資料不足なら未確認理由を記載し、同一条件での改善と断定しない。重大な検証欠落がなければ再build/test不要。必要な製品変更が発生した場合のみ最小修正・回帰・レビュー・正式Gradle・APK生成。ユーザー確認済み製品treeから変わる場合は実機未確認と区別。
- 最新APKは現在の通常repoの app/build/outputs/versioned-apk/release/YWidget-v1.2.apk（旧local01の出力先ではない）。SHA256 93CCA245D8E0ECDCD37F7801C1F112A7A753F5C293997059DD3B51F974DF458B、証明書SHA256 C05BE01FB2AD7BC92FD844154E2A00460462B469FDA098A436EEF844F827E917、package com.tksapec.ywidget、versionName1.2/code3、minSdk26/targetSdk35、実byte数を照合し、APK・署名鍵・必要なテスト/Lint/受入証跡を保持。APK実体・build元commit/treeの整合を確認。不要ファイルの削除はLOCAL-04-MANUALの安全条件に従い、既に拒否された操作を回避/反復せず、共用キャッシュや使用中のSDKを削除しない。原本worktreeやbranchを保全。削除未完了は統合を妨げない。

## 2. 公開用コミットの作成
- 実際の候補commitの親・祖先、origin/mainとのmerge-base、全新規到達可能commit/blob、現行mainとの差分を調査。候補が現在のmainの直接的な安全な子孫で、追加履歴のすべてに公開禁止情報がないことを確認できるなら、必要な最終報告commitのみ追加して通常のfast-forwardを使用可。旧基点由来の私的commitが混入する場合、または履歴が分岐している場合、現行mainを親とする新しい公開用commitに必要な最終差分のみ反映する（squash相当。分岐時は現在のmainとの差分と原本の変更意図を個別照合し、現在のmainの必要な修正・公開用資料を失わない）。原本をrewrite/rebase/amend/resetしない。旧原本commitを親にしたmergeや全履歴のPushを禁止。現行mainからの変更を最小化。新規branch/worktreeは必要最小限で、大容量clone禁止。
- 元の公開済みmainに含まれない新規commit/blobの全体（内容/ファイル名/commit message/author/committer metadata）を公開前確認。端末ID、Windowsユーザー名、個人識別可能なローカル絶対パス、位置情報、私的ログ、鍵/認証情報、実データ、APK、巨大生成物を公開対象に含めない。必要な報告は匿名化/相対パス化し、私的原本はローカルに残す。無許可外部scanner送信禁止。既存公開済み履歴に問題があれば別途報告。保全すべき原本の情報を既存履歴から削除しない。
- 公開用候補の全製品コード・テスト・リソース・ビルド構成のtree/blobが実機解決確認済みLOCAL-06候補と同一であることを実際に照合。資料差分は合理性を説明。現行mainの既存公開用資料は保持。差分が想定外の場合は統合せず調査。docs/review/LOCAL-06-FINAL-REPORT.md等に匿名化した修正結果・実機で当該不具合解消というユーザー報告・既存正式検証・残る未確認（権限取消のみで通知なしの場合の再描画、250dp等）・APK hash/版・製品build元を記録。記録に個人情報を含めない。独立レビュー、git diff --check、必要ファイルだけstage、commit。未確認を合格扱いしない。

## 3. main統合・Push・完了
- 最新remote mainが固定基準と一致するか再確認。変更があれば上書きせず、競合/既存変更を安全に評価。候補が現行mainの子孫、私的原本commitが新規公開履歴の祖先でないこと、公開検査合格、branch protection、workflowなし/意図しない起動なしを確認。安全な既存main worktreeで git merge --ff-only <公開用候補>、通常の git push origin main:main を実施。固定基準のmainから先の登録のみ。本指示とユーザーの起動指示により通常main Pushを許可済みとする。force push、push --all、mirror、他branch Push、履歴改変、branch削除、PR操作、Actions起動、tag/release作成、visibility変更は禁止。安全条件を満たせない場合のみ停止し、理由を報告。
- git ls-remote origin refs/heads/main、GitHub APIでlocal main/remote mainの完全SHA・tree一致、旧mainの祖先関係、新規公開履歴検査、PR #4/Actions状態、各作業treeのstatus、原本とAPKの存在/hash/署名保全を確認。製品差分がなければ再build不要。報告記録だけの追加Push反復禁止。完了報告に旧/new main完全SHA、統合方式、候補SHA、製品tree一致、Push結果、GitHub照合、未コミット整理/削除結果・空き容量・残件、395件/ Lint、APK path/hash/版、ユーザー実機解決、未確認事項、Superpowersレビュー、モデル実効確認可否を記載。main登録確認まで一括完了し、追加の無用な段階を設けない。ブロッカーがある場合は未完了と明記。
