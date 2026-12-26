# VR Runtime 構成案（提出物 8）

仕様書 §2.2 / §8 への回答。

---

## 1. 全体構成

```
┌──────────────┐  ┌──────────────┐  ┌──────────────┐  ┌──────────────┐
│ OpenXR       │  │ OpenVR       │  │ VMC / OSC    │  │ (将来) その他 │
│ backend      │  │ backend      │  │ backend      │  │              │
└──────┬───────┘  └──────┬───────┘  └──────┬───────┘  └──────┬───────┘
       └─────────────────┴─────────────────┴─────────────────┘
                                 │
                    ┌────────────▼─────────────┐
                    │ TrackingFrame（共通）     │  ← Native 内部の唯一の形式
                    │  - devices[]             │
                    │  - 座標系は「ワールド」    │
                    │  - タイムスタンプ          │
                    └────────────┬─────────────┘
                                 │
                    ┌────────────▼─────────────┐
                    │ Skeleton Solver (IK/物理) │
                    └────────────┬─────────────┘
                                 │ JNI（共有バッファ）
                    ┌────────────▼─────────────┐
                    │ Java: アバター状態 → 描画  │
                    └──────────────────────────┘
```

**原則**: Runtime 固有の API 差異をこの層より上へ漏らさない（仕様書 §8.1）。

---

## 2. 共通データ形式 `TrackingFrame`

```rust
pub struct TrackingFrame {
    pub timestamp_ns: u64,          // 単調増加。補間に使う
    pub reference_space: Space,     // Local | LocalFloor | Stage
    pub devices: ArrayVec<TrackedDevice, 32>,
}

pub struct TrackedDevice {
    pub role: Role,
    pub id: u32,                    // Runtime 内 ID（永続とは限らない）
    pub pos: [f32; 3],              // メートル、ワールド座標
    pub rot: [f32; 4],              // クォータニオン xyzw、正規化済み
    pub linear_vel: [f32; 3],       // 任意
    pub angular_vel: [f32; 3],      // 任意
    pub flags: DeviceFlags,         // VALID | TRACKED | HAND | FINGERS | ...
    pub confidence: u8,             // 0-255（Runtime が提供しない場合は 255）
}

pub enum Role {
    Hmd,
    ControllerLeft, ControllerRight,
    HandLeft, HandRight,
    FingerLeft(u8), FingerRight(u8),   // 0..24（OpenXR の 26 ジョイント相当）
    ElbowLeft, ElbowRight,
    Waist, Chest,
    FootLeft, FootRight,
    KneeLeft, KneeRight,
    Extra(u8),                          // 追加トラッカー
}
```

- `ArrayVec` で**アロケーションなし**（毎フレーム生成しない）
- 未追跡デバイスも `flags` で表現し、**配列から消さない**（インデックスの安定性）

---

## 3. 座標系の統一（最も事故が起きやすい箇所）

### 3.1 各系の性質

| 系 | 手系 | 上 | 前 | 単位 | 備考 |
|---|---|---|---|---|---|
| OpenXR | 右手 | +Y | **-Z** | m | `LOCAL` / `LOCAL_FLOOR` / `STAGE` |
| OpenVR | 右手 | +Y | **-Z** | m | `Standing` / `Seated` universe |
| VMC/OSC | 右手 | +Y | +Z（VMC は -Z 前が一般的） | m | 実装により差がある `[U]` |
| **Minecraft** | 右手 | +Y | エンティティの yaw で決まる | ブロック | yaw 0 = **+Z（南）** |

### 3.2 Minecraft の角度規約（実装時に単体テストで固定する）

- `yaw = 0` → 視線は +Z（南）
- `yaw = 90` → -X（西）
- 方向ベクトル: `dir = (-sin(yaw), 0, cos(yaw))`
- `pitch` は**正が下向き**

> この規約は **必ず単体テストで固定**する。符号ミスは「後ろを向く」「上下逆」という形で出るため、
> 目視で気づきにくい。`track → mc_yaw` と `mc_yaw → dir` の往復テストを必須にする。

### 3.3 変換の責務

- **Native 側で Minecraft 座標へ変換してから Java に渡す**（変換式を 1 箇所に集約）
- 「トラッキング空間の原点」と「Minecraft のプレイヤー位置」の対応は
  - ルームスケール有効時: HMD の水平移動がプレイヤー位置に反映される（`scale` 設定、既定 1.0 = 1 block/m）
  - 無効時: HMD は回転のみ反映
- この `scale` と原点モードは**設定で切り替え可能**にする（仕様書 §13）

---

## 4. バックエンド

### 4.1 OpenXR

- 採用理由: Khronos 標準。SteamVR / VDXR / Quest Link いずれも OpenXR を提供
- 実装: Native（Rust `openxr` クレート、または公式 `openxr_loader` を C++ アダプタ経由）
- 扱う拡張（あれば使う方針）:

| 拡張 | 用途 | 状態 |
|---|---|---|
| `XR_EXT_hand_tracking` | 手指 26 ジョイント | `[U]` 実機で要確認 |
| `XR_HTCX_vive_tracker_interaction` | 汎用トラッカー（SlimeVR 等） | `[U]` Runtime 依存（U-09） |
| `XR_FB_body_tracking` | 体幹推定 | `[U]` |
| `XR_FB_face_tracking` / `XR_EXT_eye_gaze_interaction` | 表情・視線 | `[U]` **Quest 3 では顔/視線の専用 HW が無い** |
| `XR_KHR_vulkan_enable2` | VR 描画を Vulkan で行う場合 | D-04 次第 |

> **重要**: 拡張が無い Runtime でも動作しなければならない。すべて「あれば使う」扱い。

### 4.2 OpenVR（SteamVR）

- 採用理由: SlimeVR の OpenVR ドライバ経路、および OpenXR を提供しない古い構成への対応
- 実装: **C++ アダプタ**（公式 SDK が C++ ヘッダ主体）→ C ABI → Rust（`01-native.md` §3）
- SlimeVR は OpenVR ドライバとして仮想トラッカーを登録できる（`SlimeVR-OpenVR-Driver`）
  → OpenVR バックエンドでは**追加トラッカーとして見える**（`[U]` 実機確認）

### 4.3 VMC / OSC（Runtime 非依存）

- 採用理由: **U-09 の risk を回避する**。VDXR が仮想トラッカーを出すか不明でも、
  SlimeVR サーバーが VMC/OSC を出せれば FBT が成立する
- 実装: Native に OSC over UDP 受信（bundle 対応）＋ VMC メッセージ解釈
- 利点: Minecraft のプロセスとは独立。VR を起動していなくても FBT だけ使える
- 注意: VMC の座標規約は実装差がある `[U]` → 設定で「前方向の軸」を選べるようにする

### 4.4 Runtime 自動検出と手動選択

仕様書 §13「自動検出だけに依存しない」。

```
自動検出順（既定）:
  1. OpenXR（アクティブ Runtime があるか）
  2. OpenVR（SteamVR が起動しているか）
  3. VMC/OSC（UDP バインドして受信があるか）
  4. なし（デスクトップモード）
```

- 設定で明示指定可能。指定が失敗した場合は**理由を表示**する（黙ってフォールバックしない）
- 複数同時使用（例: OpenXR で HMD + VMC で FBT）を許容する設計にする

---

## 5. Quest 3 の機能の正確な区別（仕様書 §8.4）

| 機能 | Quest 3 単体 | PCVR 経由で PC が取得できるか |
|---|---|---|
| HMD/コントローラ 6DoF | ○ | ○（OpenXR/OpenVR） |
| 手のトラッキング | ○ | `[U]`（Runtime の対応次第） |
| アイトラッキング | **×（専用 HW なし）** | × |
| 顔トラッキング | 音声ベース推定（Meta Movement SDK） | `[U]` 未確認（U-11） |
| 体幹推定 | ○（Meta 内部） | `[U]` |

→ **表情・視線を前提にした設計にしない。** 供給されない場合の既定挙動を必ず用意する。

---

## 6. IK・アニメーションの境界（U-17 と連動）

```
TrackingFrame
    │
    ├─ 1. 役割解決: どのデバイスがどのボーンに対応するか（設定 + 自動推定）
    ├─ 2. 欠損補完: 追跡されていないボーンを、追跡済みの親から推定
    ├─ 3. IK ソルバ: 目標位置からボーン回転を求める
    ├─ 4. 物理: SpringBone / Jiggle を IK 結果の後に適用
    └─ 5. 出力: アバターのボーン行列（毎フレーム、共有バッファで Java へ）
```

**確定（U-17, 2026-12-26 / E2）**: 3 と 4 は Basis の実装をそのまま移植する。
詳細は [`../phase0/06-u17-ik-physics.md`](../phase0/06-u17-ik-physics.md)。

| 段 | 移植元 | 実装先 |
|---|---|---|
| 3. IK | `com.basis.eeriemovement`（全身 IK: 脊椎 `RalivIKSpine` / 腕 `BasisArmSolveCore` / 脚 `BasisLegSolveCore` / 骨格 / プランナ。いずれも MIT・フレームワーク非依存） | `native/crates/bmc-anim/src/{spine,arm,leg,two_bone,pose,plan,fit}.rs` |
| 4. 物理 | `JiggleJobSimulate`（Verlet + カプセル + 空間グリッド + substeps + 風） | `native/crates/bmc-anim/src/jiggle/` |

- 入力は「目標位置・回転 + ヒント（肘/膝）+ 曲げ軸 + 重み（`Weight` / `RotationWeight` / `Reach` /
  `ReachSoftness` / `Smoothing` / `RootFollow` 等）」— Basis の `SetTarget` / `SetHint` / `SetBendAxis` /
  `SetRoot` と同じ意味にする。
- **VRM SpringBone ではない**（`hvr-ik` / Animation Rigging / VRM SpringBone はいずれも未使用と確認）。
  前版の「VRM 仕様が基準かもしれない」という推測は否定された。
- `Cilbox`（Basis 固有のサンドボックス Mod VM）と `JiggleMemoryBus` は移植しない。

---

## 7. VR 表示（HMD への左右眼描画）について

**これは VR トラッキングとは別問題であり、スコープは D-06 で確定した（VR-3）。**

- トラッキング取得（本資料の範囲）は比較的容易
- HMD に Minecraft を表示するには、ゲーム全体のフレームを**左右眼 2 回**描画し、
  ヘッドトラッキングに追従させる必要がある。これは事実上「VR Mod の実装」であり、
  - Minecraft の描画パイプラインの置き換え
  - GUI/HUD のステレオ化
  - 26.2+ の Vulkan / 反転深度への対応
  - Iris との共存
  が必要になる

→ 選択肢と推奨は `06-rendering.md` §7 と `decisions/README.md` D-06。

---

## 8. 残っている課題

- `[U]` OpenXR の各拡張が VDXR / SteamVR / Quest Link で実際に使えるか（U-09/U-11）
- `[U]` VMC の座標規約の実装差（U-10）
- `[U]` Rust `openxr` クレートの成熟度。不足なら C++ アダプタへ切り替える
- `[A]` VR 表示のスコープ（D-06）
