# BasisMC — Phase 0 調査・設計資料

`basismc` / `io.github.riiimc.basismc` — BasisVR のアバター基盤を Minecraft へ移植するプロジェクト。

**現在のフェーズ: Phase 0（調査・設計）— 実装コードは意図的に含まない。**
仕様書 §17.4「現時点では調査・設計フェーズを優先する。未解決事項を勝手に決定して実装へ進まないこと」に従い、
本リポジトリには調査結果と設計案のみを置いている。

---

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

### リファレンス

| 資料 | 内容 |
|---|---|
| [`reference/bee-format.md`](reference/bee-format.md) | **BEE バイナリ仕様（バイト単位・実装可能レベル）** |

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

### 決定事項

| 資料 | 内容 |
|---|---|
| [`decisions/README.md`](decisions/README.md) | **要承認の設計判断 D-01〜D-09**（回答待ち） |

---

## 現時点の結論（要約）

1. **BEE はバイト単位で完全に理解できた。** AES-256-CBC/PKCS7、PBKDF2-HMAC-SHA1 10,000 回、
   `salt(16)||IV(16)||ciphertext`、Int64 LE ヘッダ + 順次 Section。Rust/C++ での相互実装が可能。
2. **Minecraft 向け Section は「追加」で解決できる。** 未知の `Platform` は Basis 側で読み飛ばされるため、
   `Platform: "Minecraft"` を足しても BasisVR との後方互換は壊れない。
3. **Unity 依存の 2 点（AssetBundle ロード、CRC 検証）が移植の最大の断層。** ここは自前実装が必要。
4. **Minecraft 26.2 で Vulkan レンダラが公式に入った。** これは Native Vulkan 構想にとって追い風である一方、
   Iris が Vulkan 非対応であるため「Iris 互換」と「Vulkan 描画」は正面から衝突する。→ D-04
5. **VR 表示（HMD への左右眼描画）は Minecraft 側の描画パイプラインを乗っ取る必要があり、最大のスコープリスク。**
   → D-06 でスコープを確定する必要がある。
6. **1.20.1 Forge は Iris 非対応（Oculus/Embeddium 系）。** バージョン間で互換対象 Mod が異なるため、
   「全バージョンで機能差を作らない」方針と衝突する箇所がある。→ D-08

詳細は各資料と [`decisions/README.md`](decisions/README.md) を参照。
