# LOCAL-FINAL-SANITIZED — 公開可能な最終差分の統合・Push
2026-12-06
LOCAL-FINAL.md (381c598fda094873b28146f23d7790c4bad26b91) の継続指示。公開前検査で未公開のローカル履歴に端末識別番号とWindowsユーザー名を含むパスが見つかった。元履歴を書き換えることなく、新しい公開用コミットを作成してmainに統合する。個人専用・非商用アプリ。repositoryはPublic。ユーザーの明示した公開repoへのソース登録許可と下記方式の承認を起動指示で確認する。
固定基準: origin/main 7e6923a989c2543a4afdd0e93bdc6a60714e3b31、origin/renewal/develop 6a386c78807536853145068bb2435a84dfe20564、ローカル原本 local/verification-01 21756ecd8abddec242c13c49362e8d24625a97ad（cleanとの報告）。PR #4 open draft、head renewal/develop→main。現在のremoteは確認時点で不変。本書の公開用履歴作成の方法がLOCAL-FINALの統合方法に優先し、他の安全条件は継承する。

## 1. 方針・保全
- GPT-6 Luna・低を原則使用。上位モデルの自律使用禁止。既存Superpowersによる差分レビュー、独立レビュー、完了前検証を実施。新規ツール/SDK/依存導入、端末操作/ADB/Computer Use、新機能追加、不要な再build禁止。
- 原本branch、全既存commit・未コミット変更、現在のworktree、最新APK、必要な検証記録・鍵・設定を保全。原本のrebase/amend/reset、filter-branch/filter-repo、履歴書換え、force push、branch削除禁止。公開用候補の親をremote renewal/developの固定SHAとし、未公開原本のcommitは親として含めない。原本branchや全branch/tagをPushしない。原本の私的報告をローカル保全し、公開用資料のみに匿名化を施す。既存公開済み履歴に問題が発見された場合は別途報告し、勝手に改変しない。
- 実際のgit status、worktree list、AGENTS、origin、remote、原本HEAD、main、PR、workflowを確認。固定SHAと不一致、競合、未保存変更、権限問題があれば保護して調査。既存指示の許可範囲内で未コミット整理を行う。現行のAPK SHA256 C8351114CE0BB265B98652AF167F5108CBB924DBCEF40219F00A5EBE63F8D466、9,757,693 bytes、cert SHA256 C05BE01FB2AD7BC92FD844154E2A00460462B469FDA098A436EEF844F827E917、package com.tksapec.ywidget、versionName1.2/code3、既存392件成功・Lint0 errors/20 warningsの証拠を保全。APKは既存パスのまま保持。署名鍵・APKは公開対象外。
## 2. 新しい公開用候補の作成
- 既存のmain作業tree等を安全に利用するか、必要最小限の軽量worktreeを作り、origin/renewal/develop固定SHAから新規ローカル候補branch（例 local/final-public、既存なら衝突しない名前）を作成する。大容量clone、キャッシュ複製禁止。元worktreeのbranch切替や生成物消失を避ける。remoteや他branchを変更しない。
- 原本の最終treeと固定基点の差分を全て確認。通常の git merge --squash <原本固定SHA> 等で最終差分のみを適用することは許可するが、通常merge、原本commitのcherry-pickの連続、原本履歴の継承は行わない。差分適用後、commit前に個人情報・ローカル専用資料・秘密・巨大生成物を精査。必要なソース・テスト・公開可能な仕様/検証記録は欠落させない。原本報告から実機識別番号、Windowsユーザー名、ユーザープロファイルを含む絶対パス、位置・個人データ・トークン・私的ログ、秘密情報を除去または相対パス/匿名の表記に置換。公開不要なローカル専用報告は候補から外すが原本は保持。既存公開済みファイルの削除は不要な場合行わない。匿名化後の報告には検証結果、未実施事項、APKハッシュ、製品build元との対応を残す。秘密そのものは報告に転記しない。
- 変更内容を必要なファイル単位で確認してstage。候補の製品コード・テスト・ビルド構成・リソースのtree/blobが原本と完全一致することを実測確認する。差分が資料のみであることを確認し、392件テスト、Lint0/20、APK証拠を再利用。製品差分があれば意図しない差分を解消し、必要な修正は最小限に限定。実機未検証のナビゲーション視認性・最小幅・復元適用を合格としない。
- 公開用最終報告（docs/review/LOCAL-FINAL-REPORT.md等）を個人情報なしで作成。独立レビューとgit diff --checkを実施。秘密・端末ID・絶対パス・個人情報・鍵・APK・大容量生成物・不要ファイルが新規公開対象に含まれないことを全ての新規blob、ファイル名、commit message、author/committer metadataで検査。既存Gitの適切な公開用author identityを確認し、個人情報を意図せず公開する設定なら保留。認可のない外部secret scannerへの送信禁止。commit messageに私的履歴の内容を書かない。新しい公開用commitを作成する。
- 新規候補の親が固定公開基点であること、原本commitが新規候補の祖先でないこと、origin/mainが候補の祖先であること、origin/main..候補の全commit/新規到達可能blob（既存公開済み基点以降の範囲も含む）が安全であることを確認。git rev-list等で実際のPush対象を列挙し、公開用treeだけでなく履歴を検査する。問題が残る場合はPushせず原因を解消。候補の公開用commit作成前に漏えいを防ぐ。原本をrewriteしない。
## 3. 清掃・main統合・Push
- LOCAL-04-MANUAL/LOCAL-FINALの清掃条件を維持。前回拒否された削除は再試行/回避しない。現時点で安全かつ許可される不要生成物だけ整理。前回報告のC:空き15,285,837,824 bytesを参考に実測し、保全対象は削除しない。削除未完了は別途残件として報告し、main統合を妨げない。元branch/worktreeは私的履歴とAPKの保全のため今回削除しない。
- 公開repoへの登録許可と本方式の承認、候補の安全性、mainの競合なし、workflowが意図せず起動しないことを確認。安全な既存main作業場所で git merge --ff-only <公開用候補> を実施し、通常の git push origin main:main のみ実行。force、push --all、mirror、タグ、他branch Push、PRの手動操作、Actionsの明示起動、release、visibility変更は禁止。既存PRが祖先関係により自動で状態変更される可能性は記録。競合/保護/権限/公開前検査失敗時は停止し、問題を隠さない。
- 完了後、git ls-remote origin refs/heads/mainとGitHub APIで新main完全SHA/tree、local main一致、clean状態、原本commitがremote mainの祖先でないこと、公開された差分/履歴に対象情報がないこと、PR/Actions状態、APK存在/hash/署名を確認。製品差分がないため不要な再buildなし。公開前確認と実際の公開結果を区別。再Pushの反復は不要。
- 最終報告: 新main完全SHA、旧main、公開用基点、製品tree一致、原本保全、匿名化対象の分類のみ、最終履歴検査、Push/remote照合、PR/Actions、清掃結果・実測容量・保留理由、APK情報、既存テスト証拠、実機未確認、モデル実効識別の可否。公開完了と手動実機受入の完了は別判定。main登録と確認が終われば作業完了。公開が阻止された場合は必要な判断をまとめて報告。
