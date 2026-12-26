# 対象ノードの依存バージョン（実測値）

このファイルは **推測ではなく実物から確認した値** を記録する。値の出所と確認方法を必ず併記する。

- 確認日: **2026-12-24**
- 確認方法: `.github/workflows/versions-probe.yml` を CI 上で実行し、各リポジトリの
  `maven-metadata.xml` を読み、存在確認は `.pom` の HTTP ステータスで行った。
  - 開発環境（サンドボックス）からは Maven 系ホストへ到達できない（`curl` → `000`）ため、
    調査も CI 上でしか行えない。
  - 証跡レベル: **E1**（一次配布物のメタデータを直接取得）。ただし「どの
    Architectury バージョンがどの Minecraft に対応するか」はメタデータに書かれていないため、
    ビルド成功（コンパイル + jar 生成）を **E2** の裏付けとして併用する。

## 7 ノード

| ノード | Minecraft | Loader | Java | ツリー | ビルディングブロック | 状態 |
|---|---|---|---|---|---|---|
| 1 | 1.20.1 | Forge `1.20.1-47.4.32` | 17 | `mc/tree-legacy` | architectury **9.2.14** | ✅ ビルド成功 |
| 2 | 1.20.1 | Fabric | 17 | `mc/tree-legacy` | fabric-api `0.92.13+1.20.1` | ✅ ビルド成功 |
| 3 | 1.21.1 | Fabric | 21 | `mc/tree-main` | fabric-api `0.116.17+1.21.1` | ✅ ビルド成功 |
| 4 | 1.21.1 | NeoForge | 21 | `mc/tree-main` | neoforge `21.1.259` | ✅ ビルド成功 |
| 5 | 26.1.2 | Fabric | 25 | `mc/tree-main` | fabric-api `0.155.5+26.1.2` | ✅ ビルド成功 |
| 6 | 26.1.2 | NeoForge | 25 | `mc/tree-main` | neoforge `26.1.2.130` | ✅ ビルド成功 |
| 7 | 26.4.1 | Fabric | 25 | `mc/tree-2641` | fabric-api `0.170.1+26.4.1` | ✅ ビルド成功 |
| — | 26.4.1 | **NeoForge** | 25 | — | — | **実装しない**（D-07） |

共通: `fabric-loader 0.20.1`（実測した最新）、Stonecutter `0.9.8`、Architectury Loom `1.17-SNAPSHOT`、
`architectury-plugin 3.5-SNAPSHOT`、`com.gradleup.shadow 9.6.1`、Gradle `9.5.1`。

Architectury API（`dev.architectury:architectury-<loader>`）:

| ノード群 | バージョン | 根拠 |
|---|---|---|
| 1.20.1 | `9.2.14` | メタデータに存在 + ビルド成功 |
| 1.21.1 | `13.0.11` | メタデータに存在 + ビルド成功 |
| 26.1.2 | `20.2.21` | メタデータに存在 + ビルド成功 |
| 26.4.1 | `23.3.6` | メタデータ上の最新。**ビルド成功で 26.4 系と確認**（暫定 → 成功により確定扱い） |

## 26.4.1 NeoForge を実装しない根拠（D-07 の裏付け）

`net.neoforged:neoforge` のメタデータで 26.4 系を列挙した結果、**すべて `-beta`**:

```
26.4.0.0-beta … 26.4.0.34-beta, 26.4.1.0-beta … 26.4.1.5-beta
```

一方 26.1.2 系は `26.1.2.130` のような**正式版**が存在する。
「beta しか無いバージョンへの対応を宣言しない」という D-07 の判断は、この実測で裏付けられた。

## 再確認の手順

値が古くなった疑いがあるときは、`versions-probe.yml` を編集して push する
（このワークフローは自分自身の変更で起動する。`workflow_dispatch` は既定ブランチに
ファイルが無いと使えないため）。結果は実行のアノテーションに出る:

```bash
gh run list --workflow=versions-probe.yml --limit 1
gh api repos/<owner>/<repo>/check-runs/<job-id>/annotations
```
