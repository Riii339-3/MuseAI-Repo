# 公開リポジトリ化チェックリスト

GitHub Actions の課金を避けるためリポジトリを **public** にする。ただし公開は**取り消せない**
（一度公開された内容は、fork・キャッシュ・検索エンジンに残り得る）。以下を順に確認する。

最終確認日: **2026-12-24**（このリポジトリの実物を走査した結果に基づく）
更新: **2026-12-26**（公開化の完了と、ブランチ運用の方針を反映）

## 0. ブランチ運用の前提（2026-12-26 決定）

このリポジトリは **AI 作業用の総合リポジトリ**で、**ブランチごとに別プロジェクト**を持つ。

- **`main` には何もマージしない。** `main` は後で全体の説明を書く枠として空けておく。
  （作業ブランチ → `main` のマージ、`main` への直接 push のどちらも行わない）
- 各プロジェクトは自分の `arena/*` ブランチの中で完結させる。**他のブランチには触らない**
  （削除・整理の対象にしない。§3）。
- そのため `main` に `SECURITY.md` / `LICENSE` が無く、GitHub の
  `securityPolicyUrl` と `licenseInfo` は**空のまま**になる。これは既知の帰結として受け入れる
  （`LICENSE` と `SECURITY.md` は各プロジェクトのブランチ内に置く）。

---

## 1. 走査結果（済み・問題なし）

| 項目 | 結果 |
|---|---|
| 実 BEE ファイルの混入 | **なし**（履歴全体・全ブランチを走査。`.bee` は `tests/vectors/` の合成ベクタ 11 個のみ） |
| 実 BEE の URL / パスワード | **なし**（変数名 `BASISMC_BEE_TEST_URL` 等と、プレースホルダ `'...'` のみ） |
| トークン・秘密鍵（`ghp_`, `AKIA`, `PRIVATE KEY` 等） | **なし** |
| 個人情報（氏名・メール・住所） | **なし**（著者メールは GitHub の noreply アドレスと作業用のみ） |
| `bee-smoke` ワークフローの実行履歴 | **なし**（未実行。したがって秘密を含むログは存在しない） |

> 合成ベクタのパスワード `correct horse battery staple` は XKCD の例示文字列。
> **実際に使ったパスワードと同一でないこと**を念のため確認しておく（同一なら履歴の書き換えが必要）。

## 2. 公開リポジトリの設定（ユーザー操作が必要）

`gh` のトークンでは実行できなかった（403）。GitHub の画面から行う。
**上から順に**やると、事故の影響が大きいものから潰せる。所要 10〜15 分。

### 2-1. Actions の Secret を消す（最優先）

- 目的: 使わない認証情報をリポジトリに残さない（値は既に失効済みだが、残す理由が無い）。
- 手順: Settings → Secrets and variables → **Actions** → `BASISMC_BEE_TEST_URL` /
  `BASISMC_BEE_TEST_PASSWORD` を削除。
- 確認: 一覧が空になっていること。ワークフロー側は未設定でも動く（`bee-smoke` は手動のみ、
  未設定ならスキップする作り）。

### 2-2. Secret scanning と Push protection を有効化

- 目的: 以後の push に秘密が混ざったとき、**コミットされる前に**止める。
  public リポジトリなら無料。過去の履歴は消せないので「今後の防止」が目的。
- 手順: Settings → **Code security** → Secret Protection（Secret scanning）と
  Push protection を有効化。
- 確認: Code security の画面で両方 Enabled。

### 2-3. Dependabot alerts（＋ security updates）

- 目的: 依存（Gradle / npm / cargo）の既知脆弱性を通知させる。このリポジトリは
  `.github/dependabot.yml` を置いてあるので、有効化すれば更新 PR も来る。
- 手順: Settings → Code security → **Dependabot alerts** を有効化
  （必要なら Dependabot security updates も）。
- 確認: Insights → Dependency graph に依存が出ていること。

### 2-4. Actions の権限を最小化

- 目的: ワークフローが既定で書き込み権限を持たないようにする（侵害時の被害を限定）。
- 手順: Settings → Actions → General →
  - **Workflow permissions** = *Read repository contents and packages permissions*
  - **Allow GitHub Actions to create and approve pull requests** は**オフ**
- 確認: 同上。既存ワークフローは `permissions: contents: read` を明示済みなので壊れない。

### 2-5. Fork からの PR は承認制にする

- 目的: 外部の PR でワークフローを勝手に走らせない（`pull_request_target` は使っていないが、
  実行回数とランナー消費を抑える意味でも有効）。
- 手順: Settings → Actions → General → Fork pull request workflows →
  **Require approval for all outside collaborators**。
- 確認: 同上。

### 2-6. `main` を保護する（Ruleset）

- 目的: `main` は「後で全体説明を書く枠」なので、**直接 push を禁止**して内容を保つ（§0）。
- 手順: Settings → **Rules** → Rulesets → New branch ruleset
  - Target: `main`
  - **Require a pull request before merging** を有効（承認 0 でもよい）
  - **Block force pushes** を有効
- 確認: `git push origin main` が拒否されること（やらなくてよい。画面の表示で確認可）。
- 補足: 作業ブランチ `arena/*` は各自の持ち物なので保護しない（§0）。

### 2-7.（任意）Actions の同時実行を絞る

- 目的: 無料枠の同時実行数（20 ジョブ程度）を、重いマトリクスで埋め尽くさない。
- 手順: 各ワークフローに `concurrency:` を入れる（`mod` / `core` / `native` は設定済み）。
- 確認: 同じブランチへの連続 push で古い実行が `cancelled` になること。

## 3. 他のブランチも公開される（方針: そのまま残す）

公開時点でリモートには次のブランチがある。**いずれも公開される。**
§0 の決定により、**どれも削除しない**（それぞれ別プロジェクトの成果物）。

| ブランチ | 内容 | 方針 |
|---|---|---|
| `arena/9f1a6805-museai-repo` | 本プロジェクト（BasisMC） | このブランチで作業を続ける |
| `arena/200a1a4d-museai-repo` | 別プロジェクト（`io.github.riiimc.createnucleartech`）。`.ci/*.log`（約 120KB）を含む | そのまま残す（ログに秘密は無いと確認済み） |
| `arena/43ae90ac-museai-repo`, `arena/5fcbeb0e-museai-repo` | 過去セッションの作業 | そのまま残す |
| `create-cosmic-frontier`, `muse-runtime`, `shader-mod` | 別プロジェクト（本セッションでは内容未確認） | そのまま残す。気になる場合は**そのプロジェクト側で**確認する |
| `main` | README のみ（将来ここに全体説明を書く） | マージしない（§0） |

## 4. 公開後にやること（こちらで対処）

- [ ] **ビルドスクリプトの書き直し**: `OddHero/minecraft-mod-template` は**ライセンス未表示**。
      コピーした `gradle/shared.gradle` 等を自作の表現で書き直す（[`THIRD_PARTY_NOTICES.md`](../../THIRD_PARTY_NOTICES.md) §3）。
      CI が復活してから、書き直し → 7 ノードのビルド確認、の順で行う。
- [x] `core` のテスト失敗（1.10 投入時）の原因特定と修正
      → 原因は `sourcesJar` が `bundleNative` の出力を依存宣言なしに使っていたこと
      （`sourcesJar FAILED`）。ソース jar から `basismc/native/**` を除外し `dependsOn` を明示して解決。
      経緯は [`docs/roadmap/01-phases.md`](../roadmap/01-phases.md) §1.10。
- [x] 1.10（jar 同梱 + jar からのロード）の検証（`core` / `native` とも success）

## 5. 公開リポジトリでの CI 運用上の注意

- **public の標準ランナーは無料**（macOS / Windows も含む）だが、**同時実行数に上限**がある
  （無料プランは同時 20 ジョブ程度）。重いマトリクスを増やすと待ち時間が伸びる。
- **ログは誰でも読める。** 秘密を出力しない方針（`docs/policy/secret-handling.md`）を維持する。
  特に `tools/bee-smoke` は、公開後は**実 URL / 実パスワードで実行しない**こと
  （実行しても文言は出さない設計だが、リスクを増やさない）。
- `workflow_dispatch` は**書き込み権限を持つ人だけ**が実行できる。`pull_request_target` は使わない
  （fork の PR に秘密を渡してしまう事故の典型）。
- 依存の取得元（Maven / crates.io）は公開情報のみ。
