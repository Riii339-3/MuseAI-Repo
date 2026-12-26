#![forbid(unsafe_code)]
//! `bmc-anim` — 骨格・IK・揺れ物理。
//!
//! Basis の IK と物理を Rust へ移植する（`docs/phase0/06-u17-ik-physics.md` / U-17）。
//!
//! # 移植元とライセンス
//!
//! | モジュール | 移植元 | ライセンス |
//! |---|---|---|
//! | [`pose`] | `com.basis.eeriemovement/Core/BasisPoseSkeleton.cs` の考え方 | MIT |
//! | [`spine`] | `com.basis.eeriemovement/Spine/RalivIKSpine.cs` | MIT (c) 2026 Raliv and Gator Dragon Games |
//! | [`leg`] | `com.basis.eeriemovement/Limbs/BasisLegSolveCore.cs` | MIT (c) 2026 Raliv and Gator Dragon Games |
//! | [`shoulder`] | `com.basis.eeriemovement/Limbs/BasisArmSolveCore.cs` の `BasisShoulderSolveCore` | MIT (c) 2026 Raliv and Gator Dragon Games |
//! | [`arm`] | `com.basis.eeriemovement/Limbs/BasisArmSolveCore.cs`（`Solve` / `Pose` / 事前分布） | MIT (c) 2026 Raliv and Gator Dragon Games |
//! | [`jiggle`] | `com.gator-dragon-games.jigglephysics/Scripts/`（パラメータ・コライダ・積分） | MIT (c) naelstrof |
//! | [`plan`] | `com.basis.eeriemovement/Plan/BasisEeriePlanner.cs` | MIT (c) 2026 Raliv and Gator Dragon Games |
//! | [`fit`] | `com.basis.eeriemovement/Fitting/BasisBodyFitCores.cs` | MIT (c) 2026 Raliv and Gator Dragon Games |
//!
//! MIT の条件により、移植したファイルには出典と許諾表示の参照を残す
//! （全文は `THIRD_PARTY_NOTICES.md` と https://opensource.org/license/mit）。
//!
//! # 設計方針
//!
//! * **`unsafe` を禁止する**（`docs/architecture/01-native.md`）。IK・物理は入力次第で
//!   配列外参照を起こしやすいので、`Vec`/`slice` の境界検査に任せる。
//! * **Unity の `Transform` を持たない。** 骨格は「親インデックス + レスト姿勢」の配列で表し、
//!   ポーズは `Vec`（ローカル）と [`pose::WorldPose`]（ワールド）で持つ。Basis の
//!   `TransformAccessArray` を配列に置き換えた形。
//! * **決定性を優先する。** 固定刻み（[`pose::FixedStep`]）で進め、フレーム時間の揺れを
//!  シミュレーションに持ち込まない。並列化は性能測定の後（まず単一スレッド）。

mod math;

pub mod arm;
pub mod fit;
pub mod jiggle;
pub mod leg;
pub mod plan;
pub mod pose;
pub mod shoulder;
pub mod spine;

pub use pose::{Bone, FixedStep, LocalPose, Skeleton, SkeletonError, WorldPose, MAX_BONES};
pub use arm::{
    pose as pose_arm, solve as solve_arm, ArmSolveInput, ArmSolveResult, ArmState,
};
pub use fit::{
    body_fit_solve, scale_fit_solve, BodyFitMeasurements, BodyFitResult, BodyFitStatus,
    EvidenceSample, EvidenceState, EvidenceTrack, ScaleFitInput, ScaleFitResult, ScaleFitSample,
    ScaleFitStatus,
};
pub use leg::{solve as solve_leg, LegSolveInput, LegSolveResult};
pub use plan::{
    bind as bind_plan, foot_ik as plan_foot_ik, frame as plan_frame, FootIkDecision, FootIkState,
    FrameFacts, Handles, LimbSource, Plan, ShoulderMode,
};
pub use shoulder::{
    blend_rotation as blend_shoulder_rotation, blend_step as blend_shoulder_step, ShoulderSolveInput,
    ShoulderSolveResult,
};
pub use spine::{SpineError, SpineState, SpineTargets, MAX_SPINE_BONES};
