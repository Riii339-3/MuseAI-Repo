# BEE 互換性調査結果（提出物 2）

仕様書 §6.3「Minecraft 向け Section」および §5.1「既存仕様の互換実装／プロトコルの移植／データ形式の互換実装」への回答。

---

## 1. 結論

| 問い | 答え | 根拠 |
|---|---|---|
| BEE コンテナ自体を置き換える必要があるか | **不要。** そのまま読める | `reference/bee-format.md` [V] |
| 既存 BEE を Minecraft で読めるか | **Connector まで含めて読める。** Section の中身だけが問題 | [V] |
| Minecraft 専用 Section を追加できるか | **できる。既存 Basis クライアントを壊さない** | `[SRC] BasisBundleConnector.PlatformMatch` [V] |
| Generic GLB Section は使えるか | **使える（フォールバックとして有効）** | `[SRC] BasisBundleConnector.GetPlatform` [V] |
| BEE 生成ツールとの互換性 | **形式は互換。ただし生成は Unity SDK 依存** | U-05 [P] |

---

## 2. 未知 Platform の追加が安全である根拠

`[SRC] Basis/Packages/com.basis.sdk/Scripts/BasisBundleConnector.cs`

```csharp
public static bool PlatformMatch(string platformRequest) {
    return platformMappings.TryGetValue(platformRequest, out var validPlatforms)
        && validPlatforms.Contains(Application.platform);
}
```

- `platformMappings` は Unity の `BuildTarget` 名 → `RuntimePlatform` 集合の固定辞書 [V]
- 辞書に無い文字列は `TryGetValue` が false → 例外にならず「一致しない」[V]
- `DownloadBEEEx` は一致しない Section を単に読み飛ばし、`EndByte` を加算して次へ進む [V]
- 一致が 1 つも無ければ初めて `Generic` を探す [V]

**したがって `Platform: "Minecraft"` を追加しても:**

- BasisVR クライアント: その Section を無視する（従来どおり自プラットフォーム or Generic を使う）
- BasisMC: 自 Section を使う
- 同じファイルに両方を入れておけば、**1 つの BEE が両者で動く**

これは仕様書 §6.3 の「BEEコンテナ全体を独自形式に置き換えない」「既存BEEとの後方互換性」を
同時に満たす唯一の設計である。

---

## 3. Section 追加時の注意（実装上の制約）

Section の位置は `EndByte` の累積で決まるため、追加時に守るべき条件がある。[V]

1. **`EndByte` は暗号化後のバイト長**（salt 16 + IV 16 + ciphertext）。復号後長ではない
2. Section 間に隙間・パディングを入れてはならない（`start = 前の end + 1`）
3. 既存 Section の `EndByte` と順序を**書き換えない**こと。
   追記は「配列の末尾に追加」だけにする（既存クライアントのオフセット計算を乱さないため）
4. Connector 長が変わるため、**ヘッダ 8 バイトの値も更新**が必要。
   結果としてファイル全体が再構成される（部分的に差し替えることはできない）

> 4 は重要: BEE は「Connector が先頭、Section が後続」という前詰め構造のため、
> Connector を書き換えると全 Section のオフセットが動く。
> **配信後に Section を追加するには、ファイル全体を再生成して同じ URL に置く**しかない。
> これは Basis が `RemoteVersionTag` で再検証している理由でもある [V]。

---

## 4. Minecraft 向け Section の設計選択肢

### 案 1: Generic（GLTF）Section をそのまま使う

- 長所: 追加実装ゼロ。Basis が生成した `.glb` をそのまま読める
- 短所:
  - `GenericAvatarDataJson` は **Unity のヒューマノイド記述**であり、Minecraft のボーンへ写像できない [P]
  - 表情・視線の配線が Unity 前提
  - マテリアルが Unity のシェーダ前提（glTF の PBR を Minecraft の描画へ落とす必要）
- 評価: **フォールバックとしては必須。主経路には不適**

### 案 2: `Platform: "Minecraft"` + 新 `AssetMode`（推奨）

```
Platform  : "Minecraft"
AssetMode : "MinecraftAvatar"   (新規。既存値 Scene/GameObject/GLTF と衝突しない)
```

Section の中身は暗号化された自前コンテナ。中身の候補:

- (a) **GLB + Minecraft 用メタデータ JSON**（推奨）
  - glTF 2.0 は公開仕様で、Rust/C++ のパーサが成熟している
  - Basis の Generic と同じ「glb + JSON」という発想を踏襲でき、仕様書 §5.1 の
    「データ形式の互換実装」に最も近い
- (b) 完全独自バイナリ
  - 長所: 無駄がない
  - 短所: ツールが無い。Basis との対応関係が説明しにくい

- 長所: Minecraft の制約（ボーン数・マテリアル・描画パス）に最適化できる。Basis 互換も維持
- 短所: 生成ツールを自作する必要がある（D-02）
- 評価: **推奨**

### 案 3: 既存 Section（AssetBundle）を Minecraft で解釈する

- 評価: **不可**。AssetBundle は Unity のシリアライズ形式で、Unity ランタイム無しの解釈は非現実的

---

## 5. 完全性検証の扱い（Basis との差分）

| 項目 | Basis | BasisMC |
|---|---|---|
| Section の完全性 | Unity の `LoadFromMemoryAsync(bytes, crc)` が CRC を検証 | **自前で CRC32 を計算して `AssetBundleCRC` と比較**（Basis と同じ値を同じ意味で使う） |
| Minecraft Section の完全性 | — | Section 内に自前の `SHA-256` を置き、復号後に検証 |
| Connector の完全性 | 検証なし（暗号化のみ） | 検証なし（**Basis と同じ。ここを勝手に拡張しない**） |

**Connector に署名を足すと Basis 互換が壊れる**ため、Connector は Basis 仕様のままにする。
改ざん検知は「Section 側」と「取得経路（TLS）」で担保する。詳細は `phase0/03-security-licensing.md` §3。

---

## 6. 配信・キャッシュ互換

| 項目 | 仕様 |
|---|---|
| リモート形式 | Int64 LE ヘッダ（Basis と同一） |
| キャッシュ形式 | **Basis と同じ Int32 LE ヘッダ形式を採用**（相互運用の余地を残す） |
| 再検証 | `ETag` → `If-None-Match`、無ければ `Last-Modified` → `If-Modified-Since` [V: Basis と同じ] |
| Range 非対応ホスト | **エラーとして扱う**（Basis と同じ。200 応答は失敗）[V] |
| Hosted（サーバー配信） | Basis の `BasisServerHostedBee` 相当を Minecraft サーバー側に実装する場合は Phase 5 |

---

## 7. 残っている課題

- `[U]` 実際の BEE ファイルでの動作確認（テストベクタが無い）
- `[U]` `GenericAvatarDataJson` のスキーマ（Generic をフォールバックとして使うなら必須）
- `[A]` `Platform` 文字列を `"Minecraft"` にするか、Basis 公式に Platform ID を提案するか（D-01）
- `[A]` Section の中身を GLB+JSON にするか独自形式にするか（D-01）
