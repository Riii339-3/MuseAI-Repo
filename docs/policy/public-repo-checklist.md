# 公開リポジトリ化チェックリスト

GitHub Actions の課金を避けるためリポジトリを **public** にする。ただし公開は**取り消せない**
（一度公開された内容は、fork・キャッシュ・検索エンジンに残り得る）。以下を順に確認する。

最終確認日: **2026-12-24**（このリポジトリの実物を走査した結果に基づく）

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

## 2. 公開前にやること（ユーザー操作が必要）

`gh` のトークンでは実行できなかった（403）。GitHub の画面から行う。

- [ ] **Actions の Secret を削除**: Settings → Secrets and variables → Actions →
      `BASISMC_BEE_TEST_URL` / `BASISMC_BEE_TEST_PASSWORD` を削除。
      値は既に失効している（アップロード削除・パスワード変更済み）ため、残す理由がない。
- [ ] **Secret scanning と Push protection を有効化**（public なら無料）:
      Settings → Code security → 「Secret Protection」を有効化。
- [ ] **Dependabot alerts** を有効化（public なら無料）。
- [ ] **Fork からの PR の扱い**: Settings → Actions → General →
      「Fork pull request workflows」で **Require approval for all outside collaborators**
      を選ぶ（悪意ある PR でワークフローを走らせない）。
- [ ] **Workflow の権限**: Settings → Actions → General → Workflow permissions を
      **Read repository contents** にする（書き込み権限を既定で与えない）。
- [ ] **ブランチ保護（Ruleset）**: `main` を保護し、直接 push を禁止・PR 必須にする。
- [ ] 不要なブランチの整理（下記 §3）。

## 3. 他のブランチも公開される（要判断）

公開時点でリモートには次のブランチがある。**いずれも公開される。**

| ブランチ | 内容 | 判断 |
|---|---|---|
| `arena/9f1a6805-museai-repo` | 本プロジェクト（BasisMC） | 公開してよい |
| `arena/200a1a4d-museai-repo` | 別プロジェクト（`io.github.riiimc.createnucleartech`）。**`.ci/build.log` / `client.log` / `tests.log`（合計約 120KB のビルドログ）をコミットしている** | 公開不要なら削除推奨（ログは雑音。秘密は含まれていない） |
| `arena/43ae90ac-museai-repo`, `arena/5fcbeb0e-museai-repo` | 過去セッションの作業 | 公開不要なら削除推奨 |
| `create-cosmic-frontier`, `muse-runtime`, `shader-mod` | 別プロジェクト（内容未確認。`shader-mod` は 79 ファイル） | **中身を確認してから**公開するか判断 |
| `main` | README のみ | 公開してよい |

削除は `git push origin --delete <branch>`（ローカルの作業ブランチは消さないこと）。

## 4. 公開後にやること（こちらで対処）

- [ ] **ビルドスクリプトの書き直し**: `OddHero/minecraft-mod-template` は**ライセンス未表示**。
      コピーした `gradle/shared.gradle` 等を自作の表現で書き直す（[`THIRD_PARTY_NOTICES.md`](../../THIRD_PARTY_NOTICES.md) §3）。
      CI が復活してから、書き直し → 7 ノードのビルド確認、の順で行う。
- [ ] `core` のテスト失敗（1.10 投入時）の原因特定と修正
- [ ] 1.10（jar 同梱 + jar からのロード）の検証

## 5. 公開リポジトリでの CI 運用上の注意

- **public の標準ランナーは無料**（macOS / Windows も含む）だが、**同時実行数に上限**がある
  （無料プランは同時 20 ジョブ程度）。重いマトリクスを増やすと待ち時間が伸びる。
- **ログは誰でも読める。** 秘密を出力しない方針（`docs/policy/secret-handling.md`）を維持する。
  特に `tools/bee-smoke` は、公開後は**実 URL / 実パスワードで実行しない**こと
  （実行しても文言は出さない設計だが、リスクを増やさない）。
- `workflow_dispatch` は**書き込み権限を持つ人だけ**が実行できる。`pull_request_target` は使わない
  （fork の PR に秘密を渡してしまう事故の典型）。
- 依存の取得元（Maven / crates.io）は公開情報のみ。
