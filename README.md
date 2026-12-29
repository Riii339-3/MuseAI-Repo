# BasisMC

**BasisVR のアバター基盤を Minecraft へ忠実に移植するプロジェクト。**

| 項目 | 値 |
|---|---|
| Project | BasisVR for Minecraft |
| Mod ID | `basismc` |
| Base package | `io.github.riiimc` |
| Mod class | `io.github.riiimc.basismc.BasisMCMod` |
| 現在のフェーズ | **Phase 1（開発基盤）** — 7 ノードのビルドが CI で緑 |

---

## 対象環境

| Minecraft | Loader | Java | 状態 |
|---|---|---|---|
| 1.20.1 | Forge | 17 | ✅ ビルド確認（起動試験は未実施） |
| 1.20.1 | Fabric | 17 | ✅ ビルド確認（起動試験は未実施） |
| 1.21.1 | Fabric | 21 | ✅ ビルド確認（起動試験は未実施） |
| 1.21.1 | NeoForge | 21 | ✅ ビルド確認（起動試験は未実施） |
| 26.1.2 | Fabric | 25 | ✅ ビルド確認（起動試験は未実施） |
| 26.1.2 | NeoForge | 25 | ✅ ビルド確認（起動試験は未実施） |
| 26.4.1 | Fabric | 25 | ✅ ビルド確認（起動試験は未実施） |
| 26.4.1 | **NeoForge** | 25 | 🕒 **未対応**（将来の実装想定） |

> **26.4.1 NeoForge には未対応です。** 設計判断 D-07 により、今回は実装しません
> （26.3 へのフォールバックも行いません）。将来の実装は想定していますが、時期は未定です。
> 26.4.1 で NeoForge が必要な場合は Fabric 版をご利用ください。

> Minecraft は 2026 年から `年.ドロップ.ホットフィックス` 形式です（`1.22` は存在しません）。

---

## ビルドするには

手順は [`BUILD.md`](BUILD.md) を参照してください。
**全環境をビルドする必要はなく、普段は「1.21.1 + Fabric」だけ**で十分です
（JDK 21 が必要で、Gradle 本体のインストールは不要です）。

---

## リポジトリの状態

Phase 0（調査・設計）の成果物と、Phase 1 の開発基盤が入っています。

- **BEE バイナリ仕様**: [`docs/reference/bee-format.md`](docs/reference/bee-format.md)
- 調査結果（U-01〜U-20）: [`docs/phase0/05-open-questions.md`](docs/phase0/05-open-questions.md)
- 設計案（13 種類の提出物）: [`docs/README.md`](docs/README.md)
- 設計判断 D-01〜D-09（承認済み）: [`docs/decisions/README.md`](docs/decisions/README.md)
- **BasisVR 忠実性ポリシー**: [`docs/policy/basis-fidelity.md`](docs/policy/basis-fidelity.md)
- **秘密情報の取り扱い（最優先）**: [`docs/policy/secret-handling.md`](docs/policy/secret-handling.md)

---

## 設計の要点

1. **BEE はバイト単位で互換実装が可能。** AES-256-CBC/PKCS7、PBKDF2-HMAC-SHA1 10,000 回、
   `salt(16)||IV(16)||ciphertext`、Int64 LE ヘッダ + 順次 Section。Basis のソースで確認済み。
2. **Minecraft 専用 Section は追加で解決。** 未知の `Platform` は Basis 側で読み飛ばされるため、
   `Platform: "Minecraft"` を足しても既存の BasisVR と後方互換。
3. **描画は Minecraft の Entity パイプラインに載せる。** Native Vulkan 独立描画は採用しない
   （26.2 で Minecraft 自身が Vulkan 化し、Iris は Vulkan 非対応のため）。
4. **VR は トラッキング + アバター表示まで。** 自前のステレオ描画は対象外。
5. **ネットワーク・暗号処理は Native（Rust）で実装。** Java は Minecraft との接続に専念する。

### BasisVR との関係

BasisVR の仕様を基準としますが、**Minecraft に重大な影響を与える箇所では Minecraft 側を優先**します。
その場合も、**最大限の調査を完了してから**判断し、根拠を
[`docs/policy/basis-fidelity.md`](docs/policy/basis-fidelity.md) に記録することを必須としています。

---

## 秘密情報の扱い

実 BEE の配布 URL とパスワードは**外部へ公開しない**（最優先規則）。

- リポジトリ・ログ・成果物のいずれにも書かない
- ツールは環境変数からのみ受け取る（`tools/bee-smoke/`）
- CI は手動実行のみ・Secrets 経由・出力を検査・成果物を残さない
- **BEE の Section（アセット本体）は取得も復号もしない**

詳細と、漏洩時の手順は [`docs/policy/secret-handling.md`](docs/policy/secret-handling.md)。

## 次のステップ

Phase 1（開発基盤）:

1. 7 ノードの Gradle 骨組み
2. `core`（純 Java 17・Minecraft 非依存）の骨組み
3. `native`（Rust）の骨組みと BEE 実装
4. **BEE テストベクタ**と適合テスト
5. JNI 往復、CI（build / unit / GameTest / smoke）、ネイティブの jar 同梱

並行して **U-17（Basis の IK・物理の実装の特定）** を進めます。これは Phase 2 の開始条件です。

---

## ライセンス

**MIT**（[`LICENSE`](LICENSE)）。第三者ソフトウェアの扱いは
[`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md) を参照。

脆弱性の報告方法は [`SECURITY.md`](SECURITY.md) を参照（**公開 Issue には書かない**）。

jar のメタデータ（`fabric.mod.json` / `mods.toml` / `neoforge.mods.toml`）と
Rust workspace（`native/Cargo.toml`）も同じライセンスを宣言している。

> このライセンスは **BasisMC 自身のソースコード**に対するもので、ロードしたアバター
> （BEE の中身）の権利には影響しない。BEE 内のライセンス・クレジット情報は
> 作者の指定に従って表示する（`docs/phase0/03-security-licensing.md` §6）。
