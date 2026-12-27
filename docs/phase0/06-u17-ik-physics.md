# U-17: Basis の IK・物理の移植対象特定

**状態**: 調査完了（2026-12-26） / **証跡レベル E2**（Basis のソースコードで確認。実機実行はしていない）

Phase 2 の開始条件だった「BasisVR の実際の IK 仕様を調査し、独自の簡易 IK だけで代用しない」
（仕様書 §8.5 / `05-open-questions.md` U-17）に対する回答。**移植対象と移植しないものを確定**した。

---

## 1. 結論（要約）

1. Basis の IK は **独自実装**。本体は同梱パッケージ **`com.basis.eeriemovement`**（MIT、
   「framework-free な全身 IK」と明記）で、腕・脚・脊椎・骨格・プランナ・フィットを含む。
   `BasisIKShim` はそれを Cilbox（ユーザースクリプト）から呼ぶための**アダプタ**。
   - 腕（body/upper/lower/hand）・脚・リム（root/mid/tip）・チェーン・脊椎（hips→head）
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

### 3.1 本体は `com.basis.eeriemovement`（MIT・フレームワーク非依存）

パッケージ説明（`package.json` より）: 「Full-body IK solver for the Basis framework: spine, arms, legs and
the anatomical cores behind them. Framework-free by design — the runtime assembly depends only on Unity
math/collections, so the solver can be tested and driven without the rest of Basis.」

`[SRC] Basis/Packages/com.basis.eeriemovement/` の構成（`.cs` をサイズ順）:

| ファイル | バイト | 役割 |
|---|---|---|
| `Limbs/BasisArmSolveCore.cs` | 33,888 | **腕**のソルバ本体 |
| `Limbs/BasisLegSolveCore.cs` | 17,395 | **脚**のソルバ本体 |
| `Spine/RalivIKSpine.cs` | 20,701 | **脊椎**のソルバ本体（§3.3） |
| `Spine/BasisSpineBendCore.cs` | 3,504 | 脊椎の曲げ補助 |
| `Core/BasisPoseSkeleton.cs` | 14,837 | 骨格の表現（ポーズの入れ物） |
| `Core/BasisPoseStream.cs` | 9,872 | ポーズのストリーム（バッファ受け渡し） |
| `Core/BasisLimbSolveCores.cs` | 5,572 | リム（2 ボーン）のコア |
| `Core/BasisNodPivotEstimatorCore.cs` | 5,505 | 首の支点推定 |
| `Solver/BasisEerieMovement.cs` / `.Shared.cs` | 13,214 / 14,780 | 全体の駆動 |
| `Limbs/BasisEerieMovement.{Arms,Legs}.cs` | 12,379 / 8,825 | 腕・脚の組み立て |
| `Fitting/BasisBodyFitCores.cs` | 14,496 | 体格フィット（アバターの寸法合わせ） |
| `Plan/BasisEeriePlanner.cs` | 10,009 | 解く順序の計画 |
| `Limbs/BasisFootSimulateJob.cs` | 13,903 | 足の接地シミュレーション |
| `Diagnostics/*` | 25KB / 23KB | ギズモ表示（**移植しない**） |

→ **移植対象はこのパッケージ**。`Framework-free by design` なので、Unity の Transform 階層を持たない
Minecraft 側でも同じ構造（インデックス参照の骨格配列）で動かせる。

### 3.2 `BasisIKShim` は Cilbox 向けアダプタ（移植しない）

`[SRC] Basis/Packages/com.basis.shim/Shims/BasisIKShim.cs`（33,985 バイト、MIT）

- 型: `BasisIKShim` / `BasisIKBatch` / `BasisIKLimb` / `BasisIKArm` / `BasisIKChain` / `CilboxIKSolver`
- API: `AddLimb(root, mid, tip)` / `AddArm(body, upper, lower, hand, isLeft)` / `AddChain(bones)`、
  目標は `SetTarget(position, rotation, withRotation)` / `SetHint(position, w)` / `SetBendAxis(axis)` / `SetRoot(position, rotation)`
- 実行: `Schedule()` / `Complete()`、チューニング値は `Weight` / `RotationWeight` / `Reach` / `ReachSoftness` /
  `Smoothing` / `RootFollow` / `RootRotationFollow` / `ShapeFollow`
- ジョブ: `CilboxIKReadJob` / `WriteJob` / `LimbJob` / `ArmJob` / `ChainJob`
- バッファ: `NativeArray<CilboxIKLimbData | CilboxIKArmData | CilboxIKChainData | RalivIKSpine.SpineData>`

**入力の意味（目標位置・回転、ヒント、曲げ軸、重み）はこの API を仕様として引き継ぐ**が、Cilbox 自体は
移植しないので、このファイルのコードは移植しない（A/B の比較対象として読むだけ）。

### 3.3 `RalivIKSpine` — 脊椎

`[SRC] .../Spine/RalivIKSpine.cs`（420 行、MIT / Copyright (c) 2026 Raliv and Gator Dragon Games）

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

- 初期化の規則（`[SRC] Spine/BasisEerieMovement.Spine.cs` の `InitalizeRalivSpineIK`）:
  `t[i]` は**股関節から最初の脊椎ボーンまでを含めない**累積長を、全長で割って `0.8` を掛けた値。
  全長が `epsilon` 以下なら解かずに諦める（`SpineData = default`）
- 閾値と既定値（`[SRC] Solver/BasisEerieMovement.cs`, `Core/BasisLimbSolveCores.cs`）:
  `epsilon = 1e-5f` / `minMag = 1e-6f` / `sqrEpsilon = 1e-8f`、
  `SharedLockHipFollow = 0.5f`、`SpineHeadFollow = 0.3f`（頭は固定・トラッカー無しのときの追随）
- `SolveSpine` の処理順（`[V]` コードで確認）:
  1. `clampHipDistance` なら股関節-頭の距離をレスト距離に寄せる（lerp 0.5）
  2. `chestHintWeight > 0` なら胸ターゲットを到達範囲にクランプ
  3. 股・頭の回転オフセット（目標回転 × レスト回転の逆）を求める
  4. `evenCurve` なら均等カーブを構築（+ 胸の制限）、そうでなければブレンドしたターゲットを構築
  5. ソフト FABRIK（`SolveSoftFabrik`）で位置を解き、回転を再構築。頭の回転は目標をそのまま
  6. 胸のひねり（`chestFromTo` の角度）を求め、ボーン 1/2 に配分

### 3.4 統合点

`[SRC] Basis/Packages/com.basis.framework/Avatar/BasisAvatarIKStageCalibration.cs`（77,906 バイト）が
ステージ（トラッキング）とアバター骨格の対応付け・キャリブレーションを持つ。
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
| `Spine/RalivIKSpine.cs`（+ 定数群） | `bmc-anim/src/spine.rs` | **アルゴリズムと定数をそのまま移植**。`FixedList512Bytes` → 固定長配列（上限 512、超過はエラー） |
| `Limbs/BasisArmSolveCore.cs` | `bmc-anim/src/arm.rs` | そのまま移植（ヒント・曲げ軸・Reach の意味を保つ） |
| `Limbs/BasisLegSolveCore.cs` | `bmc-anim/src/leg.rs` | そのまま移植 |
| `Core/BasisLimbSolveCores.cs`（2 ボーン） | `bmc-anim/src/two_bone.rs` | そのまま移植 |
| `Core/BasisPoseSkeleton.cs` / `BasisPoseStream.cs` | `bmc-anim/src/pose.rs` | 「インデックス参照の骨格」として再実装（Unity の Transform を持たないため） |
| `Plan/BasisEeriePlanner.cs` / `Fitting/BasisBodyFitCores.cs` | `bmc-anim/src/plan.rs` / `fit.rs` | そのまま移植（解く順序と体格合わせ） |
| `BasisIKShim`（Cilbox アダプタ） | — | **移植しない**（API の意味だけ仕様として引き継ぐ） |
| `Diagnostics/*`（ギズモ） | — | 移植しない（Minecraft 側の可視化は別途） |
| `JiggleJobSimulate` | `bmc-anim/src/jiggle/`（`integrate` / `constraints` / `collide` / `grid`） | 数式（Verlet・減衰・弾性・カプセル）を保つ。`substeps` も同じ意味で持つ（**積分は未着手**） |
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

| ID | 作業 | 状態 | 完了条件 |
|---|---|---|---|
| P2-1 | 骨格データモデル（index ベースのポーズ、固定タイムステップ） | ✅ **完了**（`pose.rs`、12 テスト） | 90Hz 固定刻みで pose を進められる。テストで 1000 フレームの決定性を確認 |
| P2-3 | 脊椎ソルバ（`RalivIKSpine` 相当） | ✅ **完了**（`spine.rs`、11 テスト） | 定数 10 個を上流と同じ値で持ち、テストで収束する |
| P2-2a | 脚の 2 ボーン IK（`BasisLegSolveCore`） | ✅ **完了**（`leg.rs`、10 テスト） | 膝の内角上限・下限、ヒントの反映、後方曲げの丸め、ねじれ上限 |
| P2-2b | 肩（`BasisShoulderSolveCore`） | ✅ **完了**（`shoulder.rs`、8 テスト） | 上げ・前出し・引き・すくみが上流の式どおり |
| P2-2c | 腕の本体（`BasisArmSolveCore.Solve` / `Pose`） | ✅ **完了**（`arm.rs`、10 テスト） | 状態（スワイブルの平滑化・テレポート判定・ねじれの連続性）を含めて移植 |
| P2-4a | 揺れ物理のパラメータ・コライダ | ✅ **完了**（`jiggle/params.rs` 10 テスト / `jiggle/collider.rs` 6 テスト） | 曲線つき係数・検証・球/カプセル/平面のワールド変換 |
| P2-4b | 揺れ物理の積分（`JiggleJobSimulate`） | ✅ **完了**（`jiggle/sim.rs`、7 テスト） | Verlet・拘束・カプセル衝突・substeps・風。掴みと広域マップは移植せず（線形走査で代替、doc に明記） |
| P2-3b | プランナ・体格フィット（`BasisEeriePlanner` / `BasisBodyFitCores`） | ✅ **完了**（`plan.rs` 11 テスト / `fit.rs` 14 テスト） | フレーム計画（肩・腕・脚・足 IK の可否）と体格フィット（対数空間の帯・証拠の蓄積） |
| P2-4 | Jiggle 物理（Verlet + カプセル + グリッド + substeps + 風） | **入力側のみ完了**（P2-4a）。積分は未着手 | 静止・落下・カプセル衝突のテストが通る |
| P2-5 | Java アダプタ + JNI バッファ | ✅ **完了**（`AnimRuntime` / `SkeletonDriver` / `SkeletonBinding` / 一括転送。Rust 157 テスト / Java 72 テスト） | JNI バッファ境界・90Hz 固定刻み・骨格の役割対応・1 フレーム 10 回未満の呼び出し |
| P2-6 | クライアント配線（7 ノード） | ✅ **完了** | 全ノードでクライアント tick、4 本の起動試験が green |
| P2-7 | 描画（部位の分割） | ✅ **3 ノードで完了**（1.20.1 Fabric / 1.21.1 Fabric / 1.21.1 NeoForge） | 分割メッシュ・モデル差し替え・肘への反映・Mixin 設定の読み込みを CI で確認 |
| P2-8 | 描画の残り | 未（26.x は延期指示・見た目の目視確認・目標の実入力は Phase 3） | — |

移植済みのコードは `native/crates/bmc-anim/`（`pose.rs` / `spine.rs` / `leg.rs` / `shoulder.rs` / `arm.rs` /
`plan.rs` / `fit.rs` / `math.rs` / `jiggle/{params,collider,sim}.rs`）。`cargo test --workspace` で検証し、`native.yml` は
**テスト 0 件と `bmc-anim` のテスト未実行を失敗**にする。
2026-12-26 時点で **108 テスト**（pose 12 / fit 14 / plan 11 / spine 11 / leg 10 / arm 10 / params 10 /
math 9 / shoulder 8 / sim 7 / collider 6）が CI で green（`cargo test --workspace` 全体では 125 件）。

P2-1〜P2-4 は Minecraft に依存しないので、`core`/`native` の CI だけで検証できる（既存の構成の利点）。

---

## 9. リスク・未確定

| リスク | 内容 | 対応 |
|---|---|---|
| 座標系の handedness | 上流は Unity の左手系。本移植は右手系（glam）で式の形だけ写している。**左右の鏡像性は未検証** | 入力側を右手系に統一して自己整合を取る。E4（実機合わせ）で鏡像の有無を確認する |
| 補助関数 1 つの実装が未確認 | `BasisQuaternionExt.FromToRotation` を定義しているファイルを特定できていない。Unity の `Quaternion.FromToRotation` と同義とみて実装した（この 1 点だけ **E1**） | 上流の該当ファイルを見つけたら差分を確認する |
| 実機挙動が不明（E3 未満） | 上流の「見た目」は未確認。式は写せても、重みの付け方や評価順が違うと結果が変わる | 演算順序まで合わせる。E4 は後日 |
| ステージ割り当ての仕様 | `BasisAvatarIKStageCalibration`（78KB）は未精読。デバイス→ボーンの解決規則が不明 | Phase 2 の P2-1 で読む（IK の数値部分とは独立） |
| アバターのボーン供給元 | Basis は Unity の Transform 階層。Minecraft 側で同等の階層をどう持つかは未設計 | `core` のスケルトン表現を P2-5 で決める（描画側は Phase 4） |
| 性能 | Burst + ジョブ前提のコードを単一スレッドにすると足りない可能性 | まず単一スレッドで計測。足りなければ `rayon` |
| `FixedList512Bytes` の上限 | 脊椎・チェーンは 512 バイト固定（float3 換算で約 42 要素） | Rust 側は明示的な上限を持ち、超過時はエラーコードで返す（文言は Java 側） |
| Cilbox 非対応 | Basis のユーザースクリプトで書かれた IK は動かない | 仕様書のスコープ外として明記（実装しない） |

---

## 10. ライセンス（移植の前提）

**移植対象はすべて MIT**。表記義務を満たすため、移植したファイルの冒頭に由来と MIT 全文の参照を書く
（`THIRD_PARTY_NOTICES.md` にも追記済み）。

| 上流 | ライセンス | 根拠 |
|---|---|---|
| `com.basis.eeriemovement`（IK 本体） | **MIT** | `package.json` の `"license": "MIT"`、`RalivIKSpine.cs` の MIT ヘッダ（Copyright (c) 2026 Raliv and Gator Dragon Games） |
| `com.basis.shim`（`BasisIKShim.cs`） | **MIT** | `package.json` の `"license": "MIT"`（ファイル単体のヘッダは無い） |
| `com.gator-dragon-games.jigglephysics`（物理） | **MIT** | 同梱 `LICENSE` が MIT（Copyright (c) naelstrof）。上流 `BasisVR/UnityJigglePhysics` も MIT |
| `BasisVR/Basis` リポジトリ全体 | ⚠ `NOASSERTION`（"Other"） | リポジトリ直下の LICENSE は GitHub が判定できない。**パッケージ単位の MIT を根拠にする** |

⚠ 注意: `Basis` リポジトリ全体のライセンスは GitHub 上 `NOASSERTION` なので、
「Basis は MIT」と一般化して書かない。**移植したファイルのパッケージ license を個別に示す**。

## 11. 参照したファイル（すべて `BasisVR/Basis` @ `881ebff4e6dd`）

- `Basis/Packages/com.basis.shim/Shims/BasisIKShim.cs`
- `Basis/Packages/com.basis.eeriemovement/Spine/RalivIKSpine.cs`
- `Basis/Packages/com.basis.framework/Avatar/BasisAvatarIKStageCalibration.cs`（存在と規模のみ確認）
- `Basis/Packages/com.gator-dragon-games.jigglephysics/Scripts/JiggleJobSimulate.cs`
- `Basis/Packages/com.gator-dragon-games.jigglephysics/Scripts/JigglePhysics.cs`
- `Basis/Packages/com.gator-dragon-games.jigglephysics/Scripts/JigglePointParameters.cs`
- `Basis/Packages/com.gator-dragon-games.jigglephysics/Scripts/JiggleCollider.cs`
- `Basis/Packages/com.gator-dragon-games.jigglephysics/Scripts/JiggleMemoryBus.cs`（規模のみ）
