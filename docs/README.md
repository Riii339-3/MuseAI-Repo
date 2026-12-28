# BasisMC — Phase 0 調査・設計資料

`basismc` / `io.github.riiimc.basismc` — BasisVR のアバター基盤を Minecraft へ移植するプロジェクト。

**現在のフェーズ: Phase 0 完了 → Phase 1（開発基盤）着手可能。**
設計判断 D-01〜D-09 は 2026-12-24 にすべて承認された（D-07・D-08 は利用者による修正・条件付き）。
実装は Phase 1 から段階的に追加する。

---

## 最優先の規則

実 BEE の配布 URL とパスワードは**外部へ公開しない**。リポジトリ・ログ・成果物のいずれにも書かない。
規則と技術的な強制手段は [`policy/secret-handling.md`](policy/secret-handling.md)。

## 検証マーカー（全資料共通）

| 記号 | 意味 |
|---|---|
| **[V]** | 一次資料（BasisVR の公開ソースコード、公式ドキュメント、公式リリース情報）で直接確認した |
| **[P]** | 部分的に確認。主要部は確認できたが、周辺が未確認 |
| **[U]** | 未確認。**確定事項として扱ってはならない** |
| **[A]** | 設計上の決定が必要（`docs/decisions/` に選択肢と推奨を記載） |

根拠を示すときは次の形式で書く。

- `[SRC] BasisVR/Basis@developer: <path>` … ソースコード
- `[DOC] <url>` … 公式ドキュメント
- `[REL] <url>` … リリース情報（Minecraft / ローダー / Mod）

> 注意: Minecraft 26.x 系・NeoForge・Iris/Sodium は**週単位で動く**。本資料の日付は 2026-12-24。
> バージョン番号を実装の前提にする場合は、着手時に必ず再確認する。

---

## 資料一覧

### Phase 0 調査結果

| # | 資料 | 内容 |
|---|---|---|
| 0 | [`phase0/00-plan.md`](phase0/00-plan.md) | 調査計画・方法・限界 |
| 1 | [`phase0/01-basis-spec.md`](phase0/01-basis-spec.md) | BasisVR 仕様調査（アバター／IK／物理／ネットワーク／ロード） |
| 2 | [`phase0/02-bee-compat.md`](phase0/02-bee-compat.md) | BEE 互換性調査（Minecraft 向け Section の扱い） |
| 3 | [`phase0/03-security-licensing.md`](phase0/03-security-licensing.md) | セキュリティ・ライセンス保護方針 |
| 4 | [`phase0/04-minecraft-platforms.md`](phase0/04-minecraft-platforms.md) | 対象 MC／ローダー／Java／Mod 互換の実測 |
| 5 | [`phase0/05-open-questions.md`](phase0/05-open-questions.md) | **U-01〜U-20 の記録（最重要）** |
| 6 | [`phase0/06-u17-ik-physics.md`](phase0/06-u17-ik-physics.md) | **U-17: IK・物理の移植対象（E2）** |

### リファレンス

| 資料 | 内容 |
|---|---|
| [`reference/bee-format.md`](reference/bee-format.md) | **BEE バイナリ仕様（バイト単位・実装可能レベル）** |
| [`reference/target-versions.md`](reference/target-versions.md) | 7 ノードの依存バージョン実測値と確認方法（E1） |

### アーキテクチャ設計案

| # | 資料 | 仕様書の要求項目 |
|---|---|---|
| 4 | [`architecture/01-native.md`](architecture/01-native.md) | Native アーキテクチャ案 |
| 5 | [`architecture/02-java-native-bridge.md`](architecture/02-java-native-bridge.md) | Java / Native 連携設計 |
| 6 | [`architecture/03-stonecutter.md`](architecture/03-stonecutter.md) | Stonecutter 構成案 |
| 7 | [`architecture/04-commonization.md`](architecture/04-commonization.md) | 全バージョン・ローダー共通化方針 |
| 8 | [`architecture/05-vr-runtime.md`](architecture/05-vr-runtime.md) | VR Runtime 構成案 |
| 9 | [`architecture/06-rendering.md`](architecture/06-rendering.md) | Rendering 構成案 |
| 10 | [`architecture/07-networking.md`](architecture/07-networking.md) | Networking 構成案 |
| 11 | [`architecture/08-ci.md`](architecture/08-ci.md) | GitHub Actions 構成案 |
| 12 | [`architecture/09-directory-layout.md`](architecture/09-directory-layout.md) | ディレクトリ構成案 |
| 13 | [`roadmap/01-phases.md`](roadmap/01-phases.md) | 実装フェーズと完了条件 |

### 決定事項・方針

| 資料 | 内容 |
|---|---|
| [`decisions/README.md`](decisions/README.md) | **設計判断 D-01〜D-09（承認済み）** と修正・条件の記録 |
| [`policy/basis-fidelity.md`](policy/basis-fidelity.md) | **BasisVR 忠実性ポリシー**（逸脱の手続き・証跡レベル・逸脱レジスタ） |
| [`policy/secret-handling.md`](policy/secret-handling.md) | **秘密情報の取り扱い（最優先規則）** — 実 BEE の URL / パスワード |

---

## 現時点の結論（要約）

1. **BEE はバイト単位で完全に理解できた。** AES-256-CBC/PKCS7、PBKDF2-HMAC-SHA1 10,000 回、
   `salt(16)||IV(16)||ciphertext`、Int64 LE ヘッダ + 順次 Section。Rust/C++ での相互実装が可能。
2. **Minecraft 向け Section は「追加」で解決できる。** 未知の `Platform` は Basis 側で読み飛ばされるため、
   `Platform: "Minecraft"` を足しても BasisVR との後方互換は壊れない。→ D-01 承認
3. **Unity 依存の 2 点（AssetBundle ロード、CRC 検証）が移植の最大の断層。** ここは自前実装が必要。
4. **Minecraft 26.2 で Vulkan レンダラが公式に入った。** Iris が Vulkan 非対応のため
   「Iris 互換」と「Native Vulkan」は排他。→ **D-04 承認: Entity 描画方式を採用**
5. **VR 表示（HMD への左右眼描画）は最大のスコープリスク。**
   → **D-06 承認: VR-0 → VR-1 まで。自前ステレオ描画は対象外**
6. **1.20.1 Forge は Iris 非対応（Oculus/Embeddium 系）。**
   → **D-08 承認: 適用範囲は「ユーザー側 + BasisMC 独自 API」。制約による差分のみ許容**

### 承認された対象環境（7 ノード）

```
1.20.1-forge, 1.20.1-fabric,
1.21.1-fabric, 1.21.1-neoforge,
26.1.2-fabric, 26.1.2-neoforge,
26.4.1-fabric
```

**26.4.1 NeoForge は実装しない**（D-07。将来の実装想定。26.3 へのフォールバックもしない）。

詳細は各資料と [`decisions/README.md`](decisions/README.md) を参照。

## 引継ぎ

別のエージェント・人へ作業を渡すときは **[handoff/AGENT-HANDOFF.md](handoff/AGENT-HANDOFF.md)** を最初に読む。
環境の制約（CI のみでビルド）・緑の基準・確定した BEE の形式・次の優先順・触るときの罠をまとめてある。
