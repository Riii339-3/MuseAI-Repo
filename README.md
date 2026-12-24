# BasisMC

**BasisVR のアバター基盤を Minecraft へ忠実に移植するプロジェクト。**

| 項目 | 値 |
|---|---|
| Project | BasisVR for Minecraft |
| Mod ID | `basismc` |
| Base package | `io.github.riiimc` |
| Mod class | `io.github.riiimc.basismc.BasisMCMod` |
| 現在のフェーズ | **Phase 0（調査・設計）** |

---

## このリポジトリの状態

**実装コードは意図的に含まれていない。**

仕様書 §17.4「現時点では調査・設計フェーズを優先する。未解決事項を勝手に決定して実装へ進まないこと」
に従い、本リポジトリには **Phase 0 の調査結果と設計案のみ**を置いている。

- 調査結果（U-01〜U-20）: [`docs/phase0/05-open-questions.md`](docs/phase0/05-open-questions.md)
- **BEE バイナリ仕様**: [`docs/reference/bee-format.md`](docs/reference/bee-format.md)
- 設計案（13 種類の提出物）: [`docs/README.md`](docs/README.md)
- **承認が必要な設計判断 D-01〜D-09**: [`docs/decisions/README.md`](docs/decisions/README.md)

---

## 現時点の要点

1. **BEE はバイト単位で互換実装が可能。** AES-256-CBC/PKCS7、PBKDF2-HMAC-SHA1 10,000 回、
   `salt(16)||IV(16)||ciphertext`、Int64 LE ヘッダ + 順次 Section。Basis のソースで確認済み。
2. **Minecraft 専用 Section は追加で解決できる。** 未知の `Platform` は Basis 側で読み飛ばされるため、
   `Platform: "Minecraft"` を足しても既存の BasisVR と後方互換。
3. **Unity 依存の 2 点が断層。** AssetBundle ロードと CRC 検証は自前実装が必要。
4. **Minecraft 26.2 で公式 Vulkan レンダラが入った。** 一方 Iris は Vulkan 非対応のため、
   「Iris 互換」と「Native Vulkan」は両立しない（→ D-04）。
5. **VR 表示（HMD へのステレオ描画）は最大のスコープリスク**（→ D-06）。
6. **Basis の IK・物理の実装が未特定**（U-17）。Phase 2 の開始条件。

---

## 対象環境（仕様書 §2.1）

| Minecraft | Loader | Java |
|---|---|---|
| 1.20.1 | Forge / Fabric | 17 |
| 1.21.1 | NeoForge / Fabric | 21 |
| 26.1.2 | NeoForge / Fabric | 25 |
| 26.4.1 | NeoForge / Fabric | 25 |

> Minecraft は 2026 年から `年.ドロップ.ホットフィックス` 形式（`1.22` は存在しない）。
> 26.4.1 の NeoForge は本調査時点でベータ。

---

## 次のステップ

1. [`docs/decisions/README.md`](docs/decisions/README.md) の D-01〜D-09 を承認する
2. Phase 1（開発基盤）に着手する
3. 並行して U-17（Basis の IK・物理の特定）を進める ※Phase 2 の開始条件
