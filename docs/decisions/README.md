# 設計判断レジスタ

仕様書 §17.4 に基づく設計判断の記録。**決定日: 2026-12-24。**

| ID | 論点 | 状態 |
|---|---|---|
| D-01 | Minecraft 向け BEE Section の方式 | ✅ 承認（推奨どおり） |
| D-02 | BEE 生成ツールの持ち方 | ✅ 承認（推奨どおり） |
| D-03 | Native の言語構成 | ✅ 承認（推奨どおり） |
| D-04 | 描画方式 | ✅ 承認（推奨どおり） |
| D-05 | VR Runtime 連携の配置 | ✅ 承認（推奨どおり） |
| D-06 | VR 表示のスコープ | ✅ 承認（推奨どおり = VR-3） |
| D-07 | Stonecutter 構成 / 26.4.1 NeoForge | ✅ 承認（**修正あり**） |
| D-08 | 機能差の許容範囲 / Basis 忠実性 | ✅ 承認（**条件付き**） |
| D-09 | ライセンス強制の範囲 | ✅ 承認（推奨どおり = 案B） |
| D-10 | 対象バージョンの優先順 | ✅ 承認（利用者指示 2026-12-29） |
| D-11 | アバターのモデル経路 | ✅ 承認（利用者指示 2026-12-29、Generic GLB を先行） |

> D-08 の承認には**追加条件**が付いた。逸脱のたびに「最大限の調査」を証跡として残すことを
> 必須とする。その手順を [`../policy/basis-fidelity.md`](../policy/basis-fidelity.md) に定めた。

---

## D-01 Minecraft 向け BEE Section の方式 — 承認

**決定**: `Platform: "Minecraft"` + `AssetMode: "MinecraftAvatar"`（中身は **GLB + MC 用メタ JSON**）。
併せて `Generic`(GLTF) Section をフォールバックとして実装する。

**根拠**:
- 未知の `Platform` は Basis 側で読み飛ばされる（`BasisBundleConnector.PlatformMatch`）[V] ため後方互換
- BEE コンテナ自体を置き換えない（仕様書 §6.3）
- glTF 2.0 は公開仕様でパーサが成熟している

**影響**: `reference/bee-format.md` §3.3 の Platform 選択規則に従う。
`tools/bee-writer` でこの Section を生成できるようにする（D-02）。

---

## D-02 BEE 生成ツールの持ち方 — 承認

**決定**: 独自 Rust ライター + 「既存 BEE に Minecraft Section を追記する」ツールを実装する。
先に `tools/bee-inspect`（既存 BEE のダンプ）を作り、Basis 生成物とのフィールド一致を確認してから
書き込み側を作る。Unity を開発パイプラインに含めない。

**影響**: Phase 1 で `tools/bee-inspect` 相当のリファレンス実装を先行させる
（本コミットで Python 版を実装済み。Rust 移植の基準にする）。

---

## D-03 Native の言語構成 — 承認

**決定**: Rust 主言語 + C++ は薄いアダプタ（OpenVR 等）に限定。境界は C ABI のみ。

**影響**: `architecture/01-native.md` の通り。`bmc-jni` / `bmc-gpu` / `bmc-track` のみ `unsafe` 許可。

---

## D-04 描画方式 — 承認

**決定**: Minecraft の **Entity 描画パイプラインに載せる**（案A）。Native Vulkan 独立描画（案B）は採用しない。

**根拠** [REL]: Minecraft 26.2 で Vulkan バックエンドが公式搭乗・26.4 で既定化方針。
一方 Iris は Vulkan 非対応。案A のみが Iris 互換を満たし、かつバックエンド変更に追従できる。

**付随決定**:
- 「Render thread 外での描画」（§9.2）は「**描画準備を別スレッド、発行は Render thread**」で部分実現する
- MToon 的質感は Shader Pack 無しのときのみカスタム Core Shader で近似する

**影響**: `bmc-gpu` crate は**作らない**（将来の再検討対象として記録）。

---

## D-05 VR Runtime 連携の配置 — 承認

**決定**: Native 側（Rust + C++ アダプタ）。Java はポーズ配列のみ受け取る。

**付随**: Phase 2 初期に「Minecraft 同梱 LWJGL に openxr が含まれるか」を実現性確認として調べる
（含まれる場合は将来の選択肢として記録。採用はしない）。

---

## D-06 VR 表示のスコープ — 承認（VR-3）

**決定**:
- Phase 2 は **VR-0**（トラッキングのみ。表示はモニタ）
- Phase 4 で **VR-1**（外部 VR Mod に表示を任せ、BasisMC は姿勢とアバターを供給）を**任意対応**
- **VR-2（自前ステレオ描画）は本プロジェクトの対象外**。別プロジェクト相当として記録

**根拠**: Minecraft 全体のステレオ描画は、Vulkan 化・Iris・複数バージョン対応と同時成立しない。
これは実装の簡略化ではなく、スコープの明示的分割。

**影響**: 仕様書 §9.1 の「VR描画」は VR-1 までを指すものとして扱う。

---

## D-07 Stonecutter 構成 / 26.4.1 NeoForge — 承認（修正あり）

**決定（構成）**: 推奨どおり。
- `core` を独立ビルド（Java 17、Minecraft 非依存、1 回だけビルド）
- `mc/tree-legacy` = 1.20.1 Forge 単独（ForgeGradle）
- `mc/tree-main` = Stonecutter ツリー（Loom + ModDevGradle をノード単位で適用）

**決定（26.4.1 NeoForge）— 利用者による修正**:

> 26.4.1 NeoForge を**将来の実装想定**とし今回は実装しない。**26.3 へのフォールバックも行わない。**

したがって:

| 対象 | 状態 |
|---|---|
| 26.4.1 **Fabric** | ✅ 実装対象 |
| 26.4.1 **NeoForge** | 🕒 **実装しない**（将来の実装想定として文書化のみ） |
| 26.3（全ローダー） | ❌ 対象外（フォールバックしない） |

**対象ノードは 7 つ**（従来案の 8 から 1 減）:

```
1.20.1-forge, 1.20.1-fabric,
1.21.1-fabric, 1.21.1-neoforge,
26.1.2-fabric, 26.1.2-neoforge,
26.4.1-fabric
```

**この決定の意味**:
- 26.4.1 の NeoForge 経路（ModDevGradle の 26.4 系ノード）は**作らない**
- 「26.4.1 で NeoForge を使いたい」利用者は、本プロジェクトの対応を待つか Fabric を使う
  → **リリースノートと README で明示する義務を負う**（未対応を「対応」と宣言しない）
- 26.4.1 NeoForge のベータ状況（`26.4.1.5-beta`）は、将来実装時の再評価項目として記録

**理由の記録**: 26.4.1 NeoForge は本調査時点でベータであり、破壊的変更が許容されている。
ベータ API に追随して 7 ノードの基盤を不安定にするより、安定した 6 ノード + 26.4.1 Fabric を
確実にすることを優先する判断。**利用者の明示的な指示による。**

---

## D-08 機能差の許容範囲 / Basis 忠実性 — 承認（条件付き）

### 決定 1: 「バージョン間で機能差を作らない」の適用範囲

> 適用範囲は **「ユーザー側」と「BasisMC の独自 API」** とする。
> ユーザー側では**制約による差分を除き**、すべてのローダー・バージョンで同じように見える。
> API も同じ。

これを検証可能な形に定義する。

| 層 | 適用 | 検証方法 |
|---|---|---|
| **ユーザー観測面**（表示・操作・設定項目・挙動） | **完全一致が必須**。例外は「制約による差分」のみ | 機能マトリクス（`architecture/04-commonization.md` §5）を CI で全 ✓ にする |
| **BasisMC の公開 API**（`io.github.riiimc.basismc.api.*`） | **完全一致が必須** | API 差分検査（`japicmp` 相当）を CI に入れる |
| 内部実装（Adapter 実装クラス、Mixin、描画フック） | 差を許容 | — |

**「制約による差分」の定義**（これに該当する場合のみ差分を許容し、必ず文書化する）:

1. 対象 Mod が存在しない（例: 1.20.1 Forge に Iris が無く Oculus 系になる）
2. Minecraft 側に API が存在しない／名前が変わった（例: `GuiGraphicsExtractor`）
3. ハードウェア／ドライバ制約（例: Vulkan 非対応 GPU で OpenGL にフォールバック）
4. VR Runtime が機能を提供しない（例: Quest 3 に視線追跡 HW が無い）

**差分を許容する場合の義務**: `docs/policy/basis-fidelity.md` の逸脱記録（DEV-xxx）を作成し、
ユーザー向け文書（README / リリースノート / 設定画面の注記）に反映する。

### 決定 2: BasisVR への忠実性と Minecraft 優先の関係

> BasisVR に忠実であるべきだが、**Minecraft に重大な影響を与える部分は Minecraft 側を優先**する。
> ただし**できる限り BasisVR に忠実にするべく最大限調べてから決断すること**。

これを手続きとして固定した → **`docs/policy/basis-fidelity.md`**

要点:
- 逸脱は「調査完了」が前提条件。調査せずに逸脱しない
- 調査の十分性を 4 段階の証跡レベルで判定する（E1: ドキュメントのみ / E2: ソース確認 /
  E3: 実物での動作確認 / E4: 実装間の一致検証）
- 「Minecraft に重大な影響」の判定基準を明文化する
- 逸脱は 1 件 1 レコード（DEV-xxx）で、理由・代替案・影響・再検討条件を残す

### 現在の逸脱候補（暫定）

| ID | 内容 | 証跡 | 状態 |
|---|---|---|---|
| DEV-001 | プロトコルバージョン不一致時に接続拒否せず機能無効化 | E1（Basis は [DOC] で拒否） | **暫定**（U-06 完了後に再判定） |
| DEV-002 | Relay を E2E 暗号化にせずクライアント↔サーバー区間の暗号化とする | E1 | **暫定**（U-07 完了後に再判定） |
| DEV-003 | 複数 Section 一致時に追加ダウンロードを行わない（採用結果は同一） | E2 | 確定（結果が同一のため逸脱に当たらない） |

> DEV-001 / DEV-002 は、D-08 の条件により **U-06 / U-07 の調査を完了するまで確定させない**。
> 調査完了まで、該当機能の実装は「暫定実装（設定で切替可能）」とする。

---

## D-09 ライセンス強制の範囲 — 承認（案B）

**決定**: ライセンス情報の取得・保存・表示 + 未記載時の警告 + ユーザーの確認記録まで。
**条件の自動判定によるロード拒否は行わない。**

**根拠**: Basis の `Tags` は「Honor system（強制力なし）」と明記 [V]。
機械可読な条件が無い現状で自動拒否すると、正当な利用を誤って妨げる。

**影響**: `phase0/03-security-licensing.md` §6.2 の表がそのまま実装方針となる。

---

## 決定の反映状況

| 反映先 | 状態 |
|---|---|
| `architecture/03-stonecutter.md` | ✅ 7 ノードに更新 |
| `architecture/04-commonization.md` | ✅ D-08 の適用範囲を反映 |
| `architecture/08-ci.md` | ✅ 7 ノードに更新 |
| `architecture/09-directory-layout.md` | ✅ 26.4.1-neoforge を将来枠として明記 |
| `roadmap/01-phases.md` | ✅ 開始条件を「承認済み」に更新 |
| `policy/basis-fidelity.md` | ✅ 新規 |
| `phase0/04-minecraft-platforms.md` | ✅ 26.4.1 NeoForge の扱いを追記 |

---

## D-10 対象バージョンの優先順 — 承認（利用者指示 2026-12-29）

**決定**: 最初の対象は **Minecraft 1.21.1 Fabric** とする。ただし**後から記載される（対応予定の）バージョンも必ず動作させる**。
後続バージョンは「未対応」のまま残してはならない。着手順だけを 1.21.1 Fabric が先になる、という意味。

**根拠**: 利用者の指示。段階的な開発を優先する。

**影響**: `roadmap/01-phases.md` の完了条件に「後続バージョンの動作確認」を明記する。
対象一覧（`reference/target-versions.md`）は消さない。

---

## D-11 アバターのモデル経路 — 承認（利用者指示 2026-12-29）

**決定**: BEE の中身は **Generic（glTF）Section の GLB を先行**して読む。Unity の AssetBundle を直接解析する経路は採らない。
Minecraft 専用の `MinecraftAvatar` Section（D-01）は、制作側が用意したものから後で読めるように残す。

**根拠**:
- Generic（glTF）Section は Basis 自身が読める標準形式（glTF 2.0 / GLB）。Unity の内部形式を再実装せずに済む。
- AssetBundle（UnityFS / LZ4 / Unity 固有のメッシュ・テクスチャ形式）は解析量が大きく、保守の負担も大きい。
- 利用者が glTF 経路を最適と判断した（「最適な手法があればそちらでも」）。

**確定（利用者指示 2026-12-29）**: Generic Section が無い BEE は **NG**。表示できないことを利用者に明示する。
代替（Unity 形式の解析など）は、BasisVR の仕組みを理解してから判断する（今は行わない）。
実装: `BeeConnector.select` が `null` を返す → 呼び出し側で NG。テスト `BeeConnectorTest` で固定。

**影響**: `core/.../avatar/GlbModel`（glTF 読み取り、Minecraft 非依存）と `AvatarLoader`（絶対パス・https の取得、上限つき、
Minecraft 非依存）を先に作る。描画は次の段階。

**依存（利用者指示 2026-12-29）**: Fabric API への依存は可。既に 1.21.1 Fabric が `fabric-api` を `modImplementation` で取っている。
