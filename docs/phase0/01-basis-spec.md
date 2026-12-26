# BasisVR 仕様調査結果（提出物 1）

本資料は仕様書 §5.2「調査対象」に対する回答である。**確認できたことと、できていないことを明確に分ける。**

---

## 1. 全体像

`[DOC]` + `[SRC] BasisVR/Basis@developer`

BasisVR は Unity 上の VR ソーシャル基盤で、構成要素は次のように整理できる。

| 層 | 実体 | BasisMC への影響 |
|---|---|---|
| コンテンツ形式 | `.bee`（Basis Encrypted Experience） | 最重要。`reference/bee-format.md` |
| コンテンツ解決 | HTTP Range / Hosted（サーバー配信） | Native 実装対象 |
| アセットロード | Unity AssetBundle / glTF(Generic) | **Minecraft では非互換。要差し替え** |
| 姿勢同期 | サーバー権威 + 距離依存更新頻度 | 設計の参考 |
| 暗号 | X25519 + HKDF + ChaCha20-Poly1305 / AES-256-CBC (BEE) | 移植対象 |
| トランスポート | LiteNetLib (UDP) | 参考。完全互換は必須でない |
| アバター | Unity prefab / ヒューマノイドリグ | **構造が根本的に異なる** |

> Basis は Unity / C# 前提であり、**アバターの実体は Unity の prefab とヒューマノイドリグ**である。
> Minecraft のプレイヤーモデル（`.player` ジオメトリ、PartPose ベース）とは構造が異なる。
> ここが「単純移植」を不可能にしている中心的な断層である。

---

## 2. アバターの構造とロード方式

### 2.1 確認できた事実 [V]

- アバターは BEE の Section から `AssetBundle` としてロードされ、`AssetToLoadName` で prefab を開く
- Section が無いプラットフォームでは `Generic`（GLTF）Section にフォールバックする
- Generic のロードは `BasisGltfAvatarLoader.LoadTemplate`（`[SRC] BasisBeeManagement.cs` から呼ばれる）
- コンテンツ種別は `MetaData.ContentKind = Avatar | Prop | Scene` で区別される
- アバターには「遠距離 LOD 用の小さな代替表現」(`FarLodBase64`) が Connector に同梱され得る
- パフォーマンス統計（三角形数・マテリアル数・ボーン数・テクスチャメモリ）が Connector に入る

### 2.2 未確認 [U]

- アバターのボーン構成・ヒューマノイドマッピングの実体（Unity Humanoid 依存度）
- 表情（viseme / eye / mouth）の配線（`GenericAvatarDataJson` のスキーマ）
- アバターコンポーネント（`BasisAvatar`）のフィールド

### 2.3 BasisMC への示唆

Minecraft で同じ情報を扱うには、**Basis のアバター記述を Minecraft の描画モデルへ写像する層**が必要。
これは「Adapter」ではなく「意味変換」であり、Phase 3 の主要設計項目になる。
→ `phase0/02-bee-compat.md` §4、決定 D-01。

---

## 3. キャッシュとメタデータ

### 3.1 確認できた事実 [V]

`[SRC] BasisBEEExtensionMeta.cs`, `BasisRemoteEncyptedBundle.cs`, `BasisBeeConstants.cs`

- キャッシュは「暗号化された `.bee`」+「メタファイル」の組
- メタは `StoredRemote`（取得元 URL・バージョンタグ）、`StoredLocal`、`UniqueVersion`、
  `DownloadedPlatform`、`CachedVersionTag`、`LastValidatedUnixUtc` を保持
- **`RemoteVersionTag` は HTTP の ETag / Last-Modified**（無ければ作成者のノンス）。
  「同じ URL に新しいバイト列を置く」ケースを検出するための仕組み
- キャッシュ領域は `BEEData` フォルダ、拡張子は `.BEE` / `.BEC`(connector) / `.BES`(section) / `.BME`(meta)
- メモリ解放猶予 `TimeUntilMemoryRemoval = 30`（秒）

**設計上の重要な学び**: 「URL だけでは内容の同一性を表せない」問題をバージョンタグで解決している。
BasisMC も同じ問題を抱えるため、同じ設計（ETag/Last-Modified をキャッシュキーに含める）を採用する。

### 3.2 未確認 [U]

- 参照カウントの有無と解放タイミングの厳密な条件（U-02）

---

## 4. ネットワーク

### 4.1 確認できた事実

`[DOC]` network-syncing / `[SRC]` `BasisNetworkCore/Encryption/*`

- クライアント・サーバー方式。サーバーが権威で状態を中継する
- トランスポートは LiteNetLib（UDP）。**Unreliable** を姿勢・音声に、**Reliable/Ordered** を所有権変更に使う
- 距離に応じて更新頻度を変える（近い人ほど高頻度）
- 補間・ジッタ吸収・ボーン回転ブレンドを行う
- **プロトコルバージョンが不一致のクライアントは接続拒否**
- P2P（Direct Connect）はサーバーを置き換えず、特定ペアの追加経路
- 暗号 [V]:
  - 鍵共有: X25519 → HKDF-SHA256
    - P2P: salt = 両公開鍵連結、info = `basis-crypto-v1-ab` / `basis-crypto-v1-ba`（公開鍵の順序で役割決定）
    - サーバー: salt = `clientPub||serverPub`、info = `basis-server-link-v1-c2s`
  - メッセージ: ChaCha20-Poly1305、AAD = domain byte `0x4D`
  - nonce = `counter(8, LE) || channel || deliveryMethod || stream || 0x4D`
  - パケット末尾に `tag(16) || counter(8)`、受信側は 1024 エントリのリプレイ窓

### 4.2 未確認 [U]

- パケット ID 体系・シリアライズ（U-06）
- Relay の暗号化範囲（U-07）

### 4.3 BasisMC への示唆

Minecraft サーバーは TCP（Netty）で、UDP の Reliable-UDP を別途併走させることになる。
「Minecraft の接続に相乗りする」のか「別トランスポートを張る」のかは Phase 5 の設計判断。
→ `architecture/07-networking.md`

---

## 5. IK・アニメーション・物理

**2026-12-26 追記: U-17 で解決した**（E2）。詳細は [`06-u17-ik-physics.md`](06-u17-ik-physics.md)。

### 5.1 確認できた事実 [V]

- IK は **Basis 独自実装**（`Basis.IK`）。`[SRC] Basis/Packages/com.basis.shim/Shims/BasisIKShim.cs`
  がリム（root/mid/tip）・腕（body/upper/lower/hand）・チェーンを Burst ジョブで解く。
  脊椎は `[SRC] Basis/Packages/com.basis.eeriemovement/Spine/RalivIKSpine.cs`（反復 10 回など定数あり）
- 物理は **`UnityJigglePhysics` のフォーク**を同梱している
  （`[SRC] Basis/Packages/com.gator-dragon-games.jigglephysics/Scripts/JiggleJobSimulate.cs`）。
  Verlet + カプセルコライダ + 空間グリッド + substeps + 風
- **外部 IK ライブラリは使っていない**（`hvr-ik` / Animation Rigging / FinalIK の参照なし）
- **VRM SpringBone は無い**（VRM 関連は MToon のシェーダのみ）

### 5.2 未確認 [U]（Phase 2 で読む）

- `BasisAvatarIKStageCalibration.cs`（78KB）のデバイス→ボーン割り当て規則
- 指の扱い（コントローラ入力からの推定か、トラッキングデータか）
- トラッキング欠損時の補間方法（IK の入力を作る層の話で、ソルバ本体とは別）

### 5.3 方針

仕様書 §8.5 に従い、**Basis の式と定数をそのまま移植する**（`native/crates/bmc-anim`）。
「独自の簡易 IK で代用する」ことはしない。証跡は E2 から始め、E4（実機との一致）は Phase 2 の
完了条件に置く（`06-u17-ik-physics.md` §7）。

## 6. Basis が提供する「保護」機構（重要）

`[SRC]` から判明した、仕様書 §7 に直結する事実。

| 機構 | 内容 | 状態 |
|---|---|---|
| BEE 暗号化 | パスワード由来鍵で Connector/Section を個別暗号化 | [V] |
| 鍵グラント | salt ごとの AES 鍵を配布し、パスワード配布を回避 | [V] |
| コンテンツ鍵プロトコル | `basis.contentkeys` メッセージで、保持者ピアから要求者ピアへグラントを渡す（X25519 + ChaCha20-Poly1305 で密封） | [V] |
| サーバーホスト型 BEE | サーバーが Range 供給と鍵供与を行う | [P] |
| ライセンス情報 | `Authorship { Author, Contact, License, Credits }` | [V] |
| タグ | `Tags[]`（「18+」「Horror」等、**強制力なしの紳士協定**） | [V] |
| コンテンツ種別 | `ContentKind` | [V] |

**注目すべき点**: Basis の `Tags` はコメントに「Honor system — accuracy is the creator's responsibility,
there is no enforcement」と明記されている [V]。
つまり Basis 自身、ライセンス制御を**強制していない**。BasisMC が強制機構を足すかは設計判断（D-09）。

---

## 7. まとめ：移植可能性の評価

| 領域 | 移植難度 | 理由 |
|---|---|---|
| BEE 形式・暗号 | **低**（仕様確定） | 標準プリミティブのみ。`reference/bee-format.md` |
| 取得シーケンス（Range） | **低** | 3 往復の単純な手順 |
| 暗号プロトコル（P2P/サーバー） | **低〜中** | 標準プリミティブ。ただしパケット体系は未調査 |
| トランスポート | **高** | LiteNetLib 相当の再実装は工数大 |
| アバター表現 | **高** | Unity prefab / Humanoid → Minecraft モデルの意味変換 |
| IK・物理 | **不明（最大のリスク）** | 移植対象が未特定 |
| 描画 | **高** | Minecraft の描画系は 1.21.9+ / 26.2 で大きく変動。Vulkan 化も進行 |
| VR 表示 | **極めて高** | ゲーム全体のステレオ描画を要する。スコープ要決定（D-06） |
