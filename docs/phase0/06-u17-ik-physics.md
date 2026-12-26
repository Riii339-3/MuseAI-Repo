# U-17: Basis の IK・物理の移植対象特定

**状態**: 調査完了（2026-12-26） / **証跡レベル E2**（Basis のソースコードで確認。実機実行はしていない）

Phase 2 の開始条件だった「BasisVR の実際の IK 仕様を調査し、独自の簡易 IK だけで代用しない」
（仕様書 §8.5 / `05-open-questions.md` U-17）に対する回答。**移植対象と移植しないものを確定**した。

---

## 1. 結論（要約）

1. Basis の IK は **独自実装 `Basis.IK`**（Unity Burst ジョブ）。外部の IK ライブラリではない。
   - リム（root/mid/tip）・腕（body/upper/lower/hand）・チェーン（任意ボーン列）・脊椎（hips→head）
2. Basis の物理は **`UnityJigglePhysics` のフォーク**（Verlet + カプセルコライダ + 空間グリッド）を
   リポジトリ内に同梱したもの。**VRM SpringBone ではない**。
3. したがって移植対象は次の 2 系統に絞られる。
   - **IK**: `BasisIKShim`（リム/腕/チェーン）＋ `RalivIKSpine`（脊椎）
   - **物理**: `JiggleJobSimulate`（＋パラメータ/コライダ定義）
4. **移植しないもの**: `hvr-ik`（FullTiger。Basis から参照 0 件）、`Cilbox`（Basis 固有のサンドボックス
   Mod 機構）、`JiggleMemoryBus` のメモリ管理（エンジン都合の最適化）、Unity Jobs/Burst そのもの。

5. `architecture/05-vr-runtime.md` §6 の「3. IK ソルバ」「4. 物理」は、本資料の内容で**確定**できる。
   実装先は `native/crates/bmc-anim`（`architecture/01-native.md` の計画どおり）。

---

## 2. 調査方法

- `api.github.com` 経由で上流のファイルを取得して読む（推測で書かない）。
- 対象コミット（2026-12-26 時点の HEAD）:

| リポジトリ | コミット | 日付 |
|---|---|---|
| `BasisVR/Basis` | `881ebff4e6dd` | 2026-12-23 |
| `BasisVR/hvr-ik` | `9fa10b01aa19` | 2026-02-14 |
| `BasisVR/UnityJigglePhysics` | `e27a3b8bb557` | 2026-05-05 |

- 証跡レベル: **E2**（ソース確認）。E3（実機での挙動観測）は Unity 実行環境が無いため未実施。
  E4（自作実装と Basis 出力の一致）は Phase 2 の完了条件に置く（§7）。

---

## 3. 事実: IK の実体

### 3.1 `BasisIKShim` — 公開 API とジョブ

`[SRC] Basis/Packages/com.basis.shim/Shims/BasisIKShim.cs`（33,985 バイト）

| 項目 | 内容 |
|---|---|
| 型 | `BasisIKShim` / `BasisIKBatch` / `BasisIKLimb` / `BasisIKArm` / `BasisIKChain` / `CilboxIKSolver` |
| 追加 API | `AddLimb(root, mid, tip)` / `AddArm(body, upper, lower, hand, isLeft)` / `AddChain(bones)` |
| 目標設定 | `SetTarget(position, rotation, withRotation)` / `SetHint(position, w)` / `SetBendAxis(axis)` / `SetRoot(position, rotation)` |
| 実行 | `Schedule()`（ジョブ投入）/ `Complete()`（完了待ち） |
| チューニング値 | `Weight` / `RotationWeight` / `Reach` / `ReachSoftness` / `Smoothing` / `RootFollow` / `RootRotationFollow` / `ShapeFollow` |
| Burst ジョブ | `CilboxIKReadJob` / `CilboxIKWriteJob` / `CilboxIKLimbJob` / `CilboxIKArmJob` / `CilboxIKChainJob` |
| バッファ | `NativeArray<CilboxIKLimbData>` / `CilboxIKArmData` / `CilboxIKChainData` / `RalivIKSpine.SpineData` |

要点: **「目標位置・回転」と「ヒント（肘/膝の向き）」「曲げ軸」を与え、到達度（Reach/ReachSoftness）と
回転の効き（RotationWeight）で重み付けする**方式。FABRIK のような汎用反復ではなく、
**2 ボーン IK（リム/腕）＋ チェーン**という構成。

### 3.2 `RalivIKSpine` — 脊椎

`[SRC] Basis/Packages/com.basis.eeriemovement/Spine/RalivIKSpine.cs`（20,701 バイト）

- 入力: `hipTargetPosition/Rotation`、`chestTargetPosition/Rotation`、`headTargetPosition/Rotation`
- 状態: `positions` / `rotations` / `restPositions` / `restRotations` / `t`（いずれも `FixedList512Bytes`）、`length`
- つまみ: `chestForward`、`chestHintWeight`、`chestIndex`、`clampHipDistance`、`hipPositionFollow`、
  `hipRotationFollow`、`headFollow`、`evenCurve`、`neckLook`
- 定数（上流の値。**そのまま移植する**）:

| 定数 | 値 | 意味（コメントから） |
|---|---|---|
| `iterations` | 10 | 本体の反復回数 |
| `curveIterations` | 6 | カーブ再構成の反復 |
| `curveNeckLook` | 0.35 | 首の向きの効き |
| `curveNeckTwist` | 0.5 | 首のねじれ |
| `curveMaxStep` | 90f | 1 ステップの最大角（度） |
| `curveTolerance` | 0.01f | 収束判定 |
| `curveLowerBias` | 0.4 | 下側ボーンへの配分 |
| `chestMaxOffset` | 0.2f | 胸の最大ずれ |
| `chestHorizontalWeight` | 0.8f | 胸の水平成分の重み |
| `chestBendFadeStart` / `End` | 20f / 60f | 胸の曲げのフェード範囲（度） |

- 挙動のコメント（上流の記述）: 股関節は「pinned（0）〜free（1）」で目標からどれだけ離れてよいかを決め、
  ヘッドの回転した**レスト形状**を脊椎が取り込む。仮想脊椎が股関節を固定した場合はレスト距離のまま。

### 3.3 統合点

`[SRC] Basis/Packages/com.basis.framework/Avatar/BasisAvatarIKStageCalibration.cs`（77,906 バイト）が
ステージ（トラッキング）とアバター骨格の対応付け・キャリブレーションを持つ。
`Basis/Packages/com.basis.framework/Avatar/BasisAvatarIKStageCalibration.Persistence.cs` に保存処理。
**どのデバイスをどのボーンに割り当てるかの解決**はここにある（詳細は Phase 2 で読む。今回は対象外）。

---

## 4. 事実: 物理の実体

`[SRC] Basis/Packages/com.gator-dragon-games.jigglephysics/Scripts/`（Basis に同梱されたフォーク）

| ファイル | バイト | 役割 |
|---|---|---|
| `JiggleJobSimulate.cs` | 49,877 | **本体**。1 フレーム分のシミュレーション（Burst ジョブ） |
| `JigglePhysics.cs` | 40,721 | コンポーネント（設定・初期化・ジョブ発行） |
| `JiggleMemoryBus.cs` | 83,127 | 粒子データのメモリ管理（SoA バッファ） |
| `JiggleJobs.cs` | 28,151 | 前後処理のジョブ群 |
| `JiggleTree*.cs` / `JiggleRigData.cs` | 4〜14KB | 骨ツリー構造と入力パラメータ |
| `JiggleCollider.cs` | 4,744 | カプセルコライダ（`JiggleColliderType` / `CapsuleAxis`） |
| `JigglePointParameters.cs` | 6,927 | 点ごとのパラメータ（`JiggleTreeCurvedFloat` 等） |

`JiggleJobSimulate` の公開フィールド（実測）: `timeStamp`(double) / `gravity`(float3) / `substeps` /
`sceneColliderCount` / `inputPoses`(NativeArray<JiggleTransform>) / `grabConstraintCount` /
`jiggleTrees` / `inverseCellSize` / `maxTreeCellSpan` / `windVelocity`(float3) / `windGust`。

コード内の出現回数（実測）: `math.` 134、`float3` 88、`Collider` 58、`collision` 12、`lerp` 8、
`elasticity` 7、`gravity` 5、`sqrt` 5、`airDrag` 3、`Verlet` 3。

→ **Verlet 積分 + 距離/曲げ拘束 + カプセルコライダ + 空間グリッドによる広域判定 + 風**、という構成。
`substeps` を持つので、フレーム時間を分割して安定化している。

---

## 5. 使われていないもの（重要な否定）

| 候補 | 判定 | 根拠 |
|---|---|---|
| `BasisVR/hvr-ik`（FullTiger、Burst の 2 ボーン/脊椎ソルバ） | **Basis から参照されていない** | `Basis` のコード検索で `HIKFullTiger` 0 件、`cross.ik` / `hai-vr` のパスも 0 件。移植**不要** |
| VRM SpringBone（`VRMC_springBone`） | **無い** | `springbone` / `VRMC` のパスは MToon シェーダ（`VrmMToon/Shaders/vrmc_materials_mtoon_*`）のみ。物理は JigglePhysics |
| Unity Animation Rigging / FinalIK | **使っていない** | `BasisIKShim` は自前の Burst ジョブで完結（`Unity.Jobs` / `Unity.Collections` / `Unity.Mathematics` のみ） |

これは `phase0/01-basis-spec.md` §5.3 の「VRM SpringBone が基準として妥当かもしれない」という
**推測を否定する**結果。基準にすべきは JigglePhysics の実装そのもの。

---

## 6. 移植対象の決定

移植先は `native/crates/bmc-anim`（純 Rust、`unsafe` 禁止。`architecture/01-native.md`）。

| 上流 | 移植先 | 方針 |
|---|---|---|
| `RalivIKSpine.SolveSpine`（+ 定数群） | `bmc-anim/src/spine.rs` | **アルゴリズムと定数をそのまま移植**。`FixedList512Bytes` → 固定長配列（上限 512、超過はエラー） |
| `BasisIKLimb` / `BasisIKArm`（2 ボーン + ヒント + Reach） | `bmc-anim/src/two_bone.rs` | そのまま移植。`SetHint` / `SetBendAxis` / `ReachSoftness` の意味を保つ |
| `BasisIKChain` | `bmc-anim/src/chain.rs` | そのまま移植 |
| `JiggleJobSimulate` | `bmc-anim/src/jiggle/`（`integrate` / `constraints` / `collide` / `grid`） | 数式（Verlet・減衰・弾性・カプセル）を保つ。`substeps` も同じ意味で持つ |
| `JigglePointParameters` / `JiggleCollider` | `bmc-anim/src/jiggle/params.rs` / `collider.rs` | フィールドと単位を保つ |
| `Unity.Mathematics`（`float3` / `quaternion` / `math.lerp` 等） | `glam`（`Vec3` / `Quat`） | 置換。**演算順序を変えない**（一致検証のため） |
| Unity Jobs / Burst（`IJobParallelFor`、`TransformAccessArray`） | 単一スレッド実装 → 必要なら `rayon` | まずは決定的な単一スレッド。性能要件を満たさない場合のみ並列化 |
| `JiggleMemoryBus`（SoA アロケータ） | Rust の `Vec`/`Box<[T]>` を自前で SoA に | **移植しない**（エンジン都合。同じデータ配置だけ再現） |
| `Cilbox`（サンドボックス Mod VM） | — | **移植しない**。Basis 固有のユーザースクリプト機構で、仕様書のスコープ外 |
| `BasisAvatarIKStageCalibration` | `core` の Java（Loader Adapter 側） | 骨格マッピング・キャリブレーションは Java 側。数値処理だけ Rust へ渡す |

**配置の考え方**: Java（`core`）は「どのボーンに何を割り当てるか」と Minecraft/ローダーとの変換を担当し、
毎フレームの数値処理（IK と物理）は Rust 側でまとめて行う。JNI 境界は既存の `bmc-jni` に閉じる。

---

## 7. 数値一致（E4）への道

Unity を実行できないため、**上流の出力を直接は取れない**。代わりに次の順で証跡を上げる。

1. **E2 のまま**: 定数・分岐・演算順序を上流と 1 対 1 で対応させる（コードレビューで担保）。
2. **不変条件テスト（E2）**: 到達不能な目標では腕が伸びきる / 目標が近ければ角度が収束する /
   物理は外力ゼロで静止する（エネルギーが増えない）/ カプセル内部に粒子が残らない。
3. **参照実装の再現テスト（E2〜E3）**: 同じ入力列を Rust と「上流の式をそのまま写した Java 実装」に
   与えて比較する（Java 側は `core` のテストとして同梱。両方自作なので E3 相当）。
4. **E4 は将来**: Basis 実機のポーズを録画できた時点で、同じ入力に対する出力差を許容誤差内に収める。

**重要**: 「Basis と同じ」と言えるのは E4 に到達してから。それまでは
「Basis の式を写した（E2）」と書き、挙動が同じだとは主張しない。

---

## 8. Phase 2 の作業分割（U-17 の出力）

| ID | 作業 | 完了条件 |
|---|---|---|
| P2-1 | 骨格データモデル（index ベースのポーズ、固定タイムステップ） | 90Hz 固定刻みで pose を進められる。テストで 1000 フレームの決定性を確認 |
| P2-2 | 2 ボーン IK（リム/腕）+ チェーン | 上記の不変条件テストが通る。定数・重みが上流と一致 |
| P2-3 | 脊椎ソルバ（`RalivIKSpine` 相当） | 定数 10 個を上流と同じ値で持ち、テストで収束する |
| P2-4 | Jiggle 物理（Verlet + カプセル + グリッド + substeps + 風） | 静止・落下・カプセル衝突のテストが通る |
| P2-5 | Java アダプタ + JNI バッファ | クライアント起動中に IK/物理を毎フレーム回して落ちない（CI のクライアント起動試験で確認） |

P2-1〜P2-4 は Minecraft に依存しないので、`core`/`native` の CI だけで検証できる（既存の構成の利点）。

---

## 9. リスク・未確定

| リスク | 内容 | 対応 |
|---|---|---|
| 実機挙動が不明（E3 未満） | 上流の「見た目」は未確認。式は写せても、重みの付け方や評価順が違うと結果が変わる | 演算順序まで合わせる。E4 は後日 |
| ステージ割り当ての仕様 | `BasisAvatarIKStageCalibration`（78KB）は未精読。デバイス→ボーンの解決規則が不明 | Phase 2 の P2-1 で読む（IK の数値部分とは独立） |
| アバターのボーン供給元 | Basis は Unity の Transform 階層。Minecraft 側で同等の階層をどう持つかは未設計 | `core` のスケルトン表現を P2-5 で決める（描画側は Phase 4） |
| 性能 | Burst + ジョブ前提のコードを単一スレッドにすると足りない可能性 | まず単一スレッドで計測。足りなければ `rayon` |
| `FixedList512Bytes` の上限 | 脊椎・チェーンは 512 バイト固定（float3 換算で約 42 要素） | Rust 側は明示的な上限を持ち、超過時はエラーコードで返す（文言は Java 側） |
| Cilbox 非対応 | Basis のユーザースクリプトで書かれた IK は動かない | 仕様書のスコープ外として明記（実装しない） |

---

## 10. 参照したファイル（すべて `BasisVR/Basis` @ `881ebff4e6dd`）

- `Basis/Packages/com.basis.shim/Shims/BasisIKShim.cs`
- `Basis/Packages/com.basis.eeriemovement/Spine/RalivIKSpine.cs`
- `Basis/Packages/com.basis.framework/Avatar/BasisAvatarIKStageCalibration.cs`（存在と規模のみ確認）
- `Basis/Packages/com.gator-dragon-games.jigglephysics/Scripts/JiggleJobSimulate.cs`
- `Basis/Packages/com.gator-dragon-games.jigglephysics/Scripts/JigglePhysics.cs`
- `Basis/Packages/com.gator-dragon-games.jigglephysics/Scripts/JigglePointParameters.cs`
- `Basis/Packages/com.gator-dragon-games.jigglephysics/Scripts/JiggleCollider.cs`
- `Basis/Packages/com.gator-dragon-games.jigglephysics/Scripts/JiggleMemoryBus.cs`（規模のみ）
