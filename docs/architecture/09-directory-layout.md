# ディレクトリ構成案（提出物 12）

```
MuseAI-Repo/
├── README.md
├── docs/                                  # 本資料一式（Phase 0 の成果物）
│   ├── README.md
│   ├── phase0/
│   ├── reference/
│   ├── architecture/
│   ├── decisions/
│   └── roadmap/
│
├── core/                                  # ★純 Java 17・Minecraft 非依存（1 回ビルド）
│   ├── build.gradle.kts
│   └── src/
│       ├── main/java/io/github/riiimc/basismc/
│       │   ├── api/                       # Adapter インターフェース
│       │   ├── bee/model/                 # Connector/Section DTO
│       │   ├── bee/policy/                # 上限・Platform 選択・検証
│       │   ├── license/                   # Authorship・警告判定
│       │   ├── config/                    # 設定スキーマ
│       │   └── nativebridge/              # native メソッド宣言・ハンドル型
│       └── test/java/                     # JUnit 5
│
├── native/                                # ★Rust workspace
│   ├── Cargo.toml
│   ├── rust-toolchain.toml
│   ├── crates/
│   │   ├── bmc-core/                      # ハンドル・エラー・ログ紅葉
│   │   ├── bmc-bee/                       # BEE パース・AES/PBKDF2・CRC
│   │   ├── bmc-http/                      # Range 取得・再検証・キャッシュ
│   │   ├── bmc-net/                       # UDP・X25519/HKDF/ChaCha20
│   │   ├── bmc-track/                     # OpenXR/OpenVR/VMC 正規化
│   │   ├── bmc-anim/                      # IK・物理
│   │   ├── bmc-jni/                       # JNI エクスポート（唯一の unsafe 許可）
│   │   └── bmc-cpp-bridge/                # C++ アダプタ（cc + build.rs）
│   │       ├── include/basismc_vr_abi.h
│   │       └── src/openvr_impl.cpp
│   └── xtask/                             # 配布物の組み立て
│
├── mc/                                    # ★Minecraft 側
│   ├── tree-legacy/                       # Tree A: 1.20.1 Forge のみ
│   │   ├── settings.gradle.kts
│   │   ├── build.gradle.kts
│   │   └── versions/1.20.1-forge/
│   ├── tree-2641/                         # Tree C: 26.4.1 Fabric のみ（NeoForge は beta のみ、D-07）
│   ├── tree-main/                         # Tree B: 1.21.1 / 26.1.2 × Fabric/NeoForge（Stonecutter）
│       ├── settings.gradle.kts
│       ├── stonecutter.gradle.kts
│       ├── build.gradle.kts
│       ├── gradle.properties
│       ├── src/                           # 共通ソース（アクティブツリー）
│       │   ├── main/java/io/github/riiimc/basismc/
│       │   │   ├── BasisMCMod.java
│       │   │   ├── platform/              # Version Adapter（//? if で分岐）
│       │   │   ├── loader/                # Loader Adapter
│       │   │   ├── render/                # 描画フック
│       │   │   ├── avatar/                # 状態管理・同期
│       │   │   ├── mixin/
│       │   │   └── client/                # 設定 UI
│       │   └── main/resources/
│       │       ├── basismc.mixins.json    # ノードごとに生成
│       │       └── assets/basismc/
│       └── versions/
│           ├── 1.20.1-fabric/
│           ├── 1.21.1-fabric/
│           ├── 1.21.1-neoforge/
│           ├── 26.1.2-fabric/
│           ├── 26.1.2-neoforge/
│           └── 26.4.1-fabric/
│               # 26.4.1-neoforge は D-07 により実装しない（将来の実装想定）
│
├── tests/
│   ├── vectors/                           # ★BEE テストベクタ（§5）
│   ├── jni/                               # ABI 境界テスト
│   └── compat/                            # Mod 組合せ検証スクリプト
│
├── tools/
│   ├── bee-writer/                        # BEE 生成ツール（D-02 次第）
│   └── bee-inspect/                       # 既存 BEE のダンプ・検証
│
└── .github/
    └── workflows/
        ├── pr-fast.yml
        ├── pr-full.yml
        ├── nightly.yml
        ├── release.yml
        └── compat.yml
```

---

## 1. 設計意図

| 判断 | 理由 |
|---|---|
| `core` を独立 Gradle ビルドに | 7 環境で同一バイナリを共有するため（`03-stonecutter.md` §3.3） |
| `mc` を `tree-legacy` / `tree-main` に分割 | ForgeGradle と Loom/ModDev の同居回避（`03-stonecutter.md` §3.1） |
| `native` を独立ワークスペースに | Cargo の依存管理とクロスコンパイルを Gradle から分離 |
| `docs` を最上位に | Phase 0 の成果物が実装より先に存在することを示す |
| `tests/vectors` を独立に | core と native の両方から参照する共通資産 |
| `tools/` を分離 | 配布物に含めない開発用ツールであることを明確に |

---

## 2. `.gitignore` 方針

- ネイティブのビルド成果物（`native/target/`）は**コミットしない**
- Stonecutter の生成物（`mc/*/versions/*/build/`）は**コミットしない**
- **テストベクタ（`tests/vectors/**/*.bee`）はコミットする**（重要資産。サイズは小さい）
- `run/`（Minecraft の開発実行ディレクトリ）は除外
- 大きなバイナリ（実 BEE のサンプル）は、ライセンス上問題が無いものだけを置き、出所を README に記載

---

## 3. 命名規約

| 対象 | 規約 |
|---|---|
| Java パッケージ | `io.github.riiimc.basismc.*` |
| Mod ID | `basismc` |
| Rust crate | `bmc-*` |
| ネイティブライブラリ | `basismc_native`（OS ごとの拡張子は JVM が解決） |
| Mixin 設定 | `basismc.mixins.json`（+ `basismc.client.mixins.json`） |
| 設定ファイル | `config/basismc.json`（秘密情報を含めない） |

---

## 4. 未解決

- `[A]` `tools/bee-writer` を実装するか（D-02）
- ~~`bmc-gpu`~~ は D-04 で取り下げ（Entity-pipeline 案A、native Vulkan なし）。本節の旧記述は無効。
- `[U]` 26.x のリソースパック形式変更（26.4 で resource pack format 104）への追従方法
