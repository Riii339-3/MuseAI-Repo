//! フレームごとの計画（U-17 / P2-3b）。`BasisEeriePlanner` の移植。
//!
//! # 移植元
//!
//! * `BasisVR/Basis` @ `881ebff4e6dd` / `Basis/Packages/com.basis.eeriemovement/Plan/BasisEeriePlanner.cs`
//!
//! **MIT License**（`THIRD_PARTY_NOTICES.md`）。
//!
//! # 移植のしかた
//!
//! 上流は `BasisEerieMovement`（巨大なジョブ構造体）のハンドル束縛状態を読み、
//! `BasisEeriePlan` を書き換える。本移植では**ハンドル束縛を [`Handles`]（bool の束）で表し**、
//! 計画を値として返す。計算式と分岐の順序は上流のまま。
//!
//! 移動の平滑化（`stationaryTimer` / `FootIK` のブレンド）は状態を持つので
//! [`FootIkState`] に分離した。

use crate::math::SQR_EPSILON;

/// 静止判定の遅延（秒）。
pub const STATIONARY_DELAY_SECONDS: f32 = 0.0;
/// 足 IK のブレンドイン速度。
pub const FOOT_IK_BLEND_IN_SPEED: f32 = 20.0;
/// 足 IK のブレンドアウト速度。
pub const FOOT_IK_BLEND_OUT_SPEED: f32 = 15.0;
/// 移動中も足 IK を回すか（上流の既定は無効）。
pub const LOCOMOTION_FOOT_IK: bool = false;
/// 足の回転をシミュレーションから取るか。
pub const FOOT_ROTATION_FROM_SIM: bool = true;

/// 腕の本数（上流 `BasisEerieMovement.armCount`）。
pub const ARM_COUNT: usize = 2;

/// 姿勢の要素ごとの供給元。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum LimbSource {
    /// 何も無い。
    None,
    /// トラッカー。
    Tracker,
    /// シミュレーション。
    Sim,
}

/// 肩の解き方。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ShoulderMode {
    /// 何もしない。
    None,
    /// トラッカーに従う。
    Tracker,
    /// ソルバで解く。
    Solve,
}

/// 使えるハンドル（上流の `IsBound` を bool で表す）。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct Handles {
    pub hips: bool,
    pub spine: bool,
    pub chest: bool,
    pub upper_chest: bool,
    pub neck: bool,
    pub head: bool,
    /// `chainHeadToSpine` の長さ。
    pub spine_chain_len: usize,
    /// `chainHeadToSpine` の全要素が束縛されているか。
    pub spine_chain_bound: bool,
    pub chain_chest_index: i32,
    pub left_upper_arm: bool,
    pub right_upper_arm: bool,
    pub left_shoulder: bool,
    pub right_shoulder: bool,
    pub left_toe: bool,
    pub right_toe: bool,
    pub left_upper_leg: bool,
    pub left_lower_leg: bool,
    pub left_foot: bool,
    pub right_upper_leg: bool,
    pub right_lower_leg: bool,
    pub right_foot: bool,
    pub left_lower_arm: bool,
    pub left_hand: bool,
    pub right_lower_arm: bool,
    pub right_hand: bool,
    pub left_upper_arm_twist: bool,
    pub left_lower_arm_twist: bool,
    pub right_upper_arm_twist: bool,
    pub right_lower_arm_twist: bool,
    /// `armState` が揃っているか。
    pub arm_state: bool,
    /// `legState` が揃っているか。
    pub leg_state: bool,
    /// `legDiagnostics` が揃っているか。
    pub leg_diagnostics: bool,
    /// 束縛済みスロットのビット列。
    pub bound_slots: u32,
}

/// 腕の計画。
#[derive(Debug, Clone, Copy, PartialEq, Default)]
pub struct ArmPlan {
    pub has: bool,
    pub has_upper_twist: bool,
    pub has_lower_twist: bool,
    pub weight: f32,
    pub solve: bool,
    pub tracker_hint: bool,
    pub hint_roll: bool,
    pub upper_twist: bool,
    pub lower_twist: bool,
}

/// 脚の計画。
#[derive(Debug, Clone, Copy, PartialEq, Default)]
pub struct LegPlan {
    pub has: bool,
    pub tracked: bool,
    pub knee_tracked: bool,
    pub target: LimbSource,
    pub weight: f32,
    pub solve: bool,
    pub preserve_tip: bool,
    pub hint_roll: bool,
}

const fn default_source() -> LimbSource {
    LimbSource::None
}

impl LegPlan {
    fn with_source(mut self) -> Self {
        self.target = default_source();
        self
    }
}

/// フレームの計画（上流 `BasisEeriePlan`）。
#[derive(Debug, Clone, PartialEq)]
pub struct Plan {
    // --- 束縛から決まる部分（`Bind`） ---
    pub has_hips: bool,
    pub has_spine: bool,
    pub has_chest: bool,
    pub has_upper_chest: bool,
    pub has_neck: bool,
    pub has_head: bool,
    pub has_spine_chain: bool,
    pub chest_idx: i32,
    pub has_body_right: bool,
    pub has_leg_frame: bool,
    pub has_left_shoulder: bool,
    pub has_right_shoulder: bool,
    pub has_left_toe: bool,
    pub has_right_toe: bool,
    pub has_arm_state: bool,
    pub has_leg_state: bool,
    pub has_leg_diagnostics: bool,
    pub bound_slots: u32,
    pub left_arm: ArmPlan,
    pub right_arm: ArmPlan,
    pub left_leg: LegPlan,
    pub right_leg: LegPlan,

    // --- フレームごとに決まる部分（`Frame`） ---
    pub hips_tracked: bool,
    pub chest_tracked: bool,
    pub prone: bool,
    pub chest_chain: bool,
    pub head_chain: bool,
    pub crouch_offset: bool,
    pub gait_pelvis: bool,
    pub head_pinned_hips: bool,
    pub left_shoulder_weight: f32,
    pub right_shoulder_weight: f32,
    pub left_shoulder: ShoulderMode,
    pub right_shoulder: ShoulderMode,
    pub left_toe_tracked: bool,
    pub right_toe_tracked: bool,
    pub left_toe_driven: bool,
    pub right_toe_driven: bool,
    pub left_toe_surface: bool,
    pub right_toe_surface: bool,
}

impl Default for Plan {
    fn default() -> Self {
        Self {
            has_hips: false,
            has_spine: false,
            has_chest: false,
            has_upper_chest: false,
            has_neck: false,
            has_head: false,
            has_spine_chain: false,
            chest_idx: -1,
            has_body_right: false,
            has_leg_frame: false,
            has_left_shoulder: false,
            has_right_shoulder: false,
            has_left_toe: false,
            has_right_toe: false,
            has_arm_state: false,
            has_leg_state: false,
            has_leg_diagnostics: false,
            bound_slots: 0,
            left_arm: ArmPlan::default(),
            right_arm: ArmPlan::default(),
            left_leg: LegPlan::default().with_source(),
            right_leg: LegPlan::default().with_source(),
            hips_tracked: false,
            chest_tracked: false,
            prone: false,
            chest_chain: false,
            head_chain: false,
            crouch_offset: false,
            gait_pelvis: false,
            head_pinned_hips: false,
            left_shoulder_weight: 0.0,
            right_shoulder_weight: 0.0,
            left_shoulder: ShoulderMode::None,
            right_shoulder: ShoulderMode::None,
            left_toe_tracked: false,
            right_toe_tracked: false,
            left_toe_driven: false,
            right_toe_driven: false,
            left_toe_surface: false,
            right_toe_surface: false,
        }
    }
}

/// 上流 `BasisEeriePlanner.Bind`。
pub fn bind(handles: &Handles) -> Plan {
    let mut plan = Plan::default();

    plan.has_hips = handles.hips;
    plan.has_spine = handles.spine;
    plan.has_chest = handles.chest;
    plan.has_upper_chest = handles.upper_chest;
    plan.has_neck = handles.neck;
    plan.has_head = handles.head;

    let chain_len = handles.spine_chain_len;
    plan.has_spine_chain = chain_len >= 3 && handles.spine_chain_bound;
    plan.chest_idx = if plan.has_spine_chain {
        handles.chain_chest_index
    } else {
        -1
    };

    plan.has_body_right = handles.left_upper_arm && handles.right_upper_arm;

    let leg_frame_to_bound = handles.chest || handles.spine || handles.neck || handles.head;
    plan.has_leg_frame = handles.left_upper_leg && handles.right_upper_leg && handles.hips && leg_frame_to_bound;

    plan.has_left_shoulder = handles.left_shoulder;
    plan.has_right_shoulder = handles.right_shoulder;
    plan.has_left_toe = handles.left_toe;
    plan.has_right_toe = handles.right_toe;
    plan.has_arm_state = handles.arm_state;
    plan.has_leg_state = handles.leg_state;
    plan.has_leg_diagnostics = handles.leg_diagnostics;
    plan.bound_slots = handles.bound_slots;

    plan.left_arm = ArmPlan {
        has: handles.left_upper_arm && handles.left_lower_arm && handles.left_hand,
        has_upper_twist: handles.left_upper_arm_twist
            && handles.left_upper_arm
            && handles.left_lower_arm,
        has_lower_twist: handles.left_lower_arm_twist
            && handles.left_lower_arm
            && handles.left_hand,
        ..ArmPlan::default()
    };
    plan.right_arm = ArmPlan {
        has: handles.right_upper_arm && handles.right_lower_arm && handles.right_hand,
        has_upper_twist: handles.right_upper_arm_twist
            && handles.right_upper_arm
            && handles.right_lower_arm,
        has_lower_twist: handles.right_lower_arm_twist
            && handles.right_lower_arm
            && handles.right_hand,
        ..ArmPlan::default()
    };

    let mut left_leg = LegPlan::default();
    left_leg.has = handles.left_upper_leg && handles.left_lower_leg && handles.left_foot;
    let mut right_leg = LegPlan::default();
    right_leg.has = handles.right_upper_leg && handles.right_lower_leg && handles.right_foot;
    plan.left_leg = left_leg;
    plan.right_leg = right_leg;

    plan
}

/// フレームの入力（上流 `BasisEerieFrameFacts` の計画に効く部分）。
#[derive(Debug, Clone, Copy, PartialEq, Default)]
pub struct FrameFacts {
    pub hips_tracked: bool,
    pub chest_tracked: bool,
    pub chest_follows_body: bool,
    pub prone: bool,
    pub seated: bool,
    pub foot_sim_ready: bool,
    pub foot_ik_setting: bool,
    pub upright: bool,
    pub moving: bool,
    pub delta_time: f32,
    pub left_leg_tracked: bool,
    pub right_leg_tracked: bool,
    pub left_knee_tracked: bool,
    pub right_knee_tracked: bool,
    pub left_knee_roll: bool,
    pub right_knee_roll: bool,
    pub left_sim_foot_rotation: bool,
    pub right_sim_foot_rotation: bool,
    pub left_foot_sim: f32,
    pub right_foot_sim: f32,
    pub left_shoulder_tracked: bool,
    pub right_shoulder_tracked: bool,
    pub left_shoulder_weight: f32,
    pub right_shoulder_weight: f32,
    pub left_toe_tracked: bool,
    pub right_toe_tracked: bool,
    pub left_toe_bend: bool,
    pub right_toe_bend: bool,
    pub left_hand_weight: f32,
    pub right_hand_weight: f32,
    pub left_elbow_tracked: bool,
    pub right_elbow_tracked: bool,
    pub left_elbow_roll: bool,
    pub right_elbow_roll: bool,
    /// 肩ソルバが有効か（上流 `job.shoulderSolveEnabled`）。
    pub shoulder_solve_enabled: bool,
}

/// 上流 `BasisEeriePlanner.Frame`。`plan` の束縛部分はそのまま使い、フレーム部分を書き換える。
pub fn frame(plan: &mut Plan, facts: &FrameFacts) {
    plan.hips_tracked = facts.hips_tracked;
    plan.chest_tracked = facts.chest_tracked;
    plan.prone = facts.prone && !facts.hips_tracked;
    plan.chest_chain = facts.chest_tracked && plan.has_chest;
    plan.head_chain = !plan.chest_chain && plan.has_head;

    let chest_pins_body = facts.chest_tracked && !facts.chest_follows_body;
    plan.crouch_offset = !chest_pins_body && !facts.hips_tracked && !facts.seated && !facts.prone;
    plan.gait_pelvis = !facts.hips_tracked
        && facts.foot_sim_ready
        && facts.left_foot_sim.min(facts.right_foot_sim) > 0.001;
    plan.head_pinned_hips =
        !facts.hips_tracked && !chest_pins_body && !facts.seated && !facts.prone;

    plan.left_shoulder_weight = if facts.left_shoulder_tracked {
        facts.left_shoulder_weight.clamp(0.0, 1.0)
    } else {
        0.0
    };
    plan.right_shoulder_weight = if facts.right_shoulder_tracked {
        facts.right_shoulder_weight.clamp(0.0, 1.0)
    } else {
        0.0
    };
    plan.left_shoulder = shoulder_mode(
        plan.has_left_shoulder,
        facts.shoulder_solve_enabled,
        plan.left_shoulder_weight > 0.0,
    );
    plan.right_shoulder = shoulder_mode(
        plan.has_right_shoulder,
        facts.shoulder_solve_enabled,
        plan.right_shoulder_weight > 0.0,
    );

    plan.left_toe_tracked = facts.left_toe_tracked;
    plan.right_toe_tracked = facts.right_toe_tracked;

    arm(
        &mut plan.left_arm,
        facts.left_hand_weight,
        facts.left_elbow_tracked,
        facts.left_elbow_roll,
    );
    arm(
        &mut plan.right_arm,
        facts.right_hand_weight,
        facts.right_elbow_tracked,
        facts.right_elbow_roll,
    );
    leg(
        &mut plan.left_leg,
        facts,
        true,
        facts.foot_sim_ready,
    );
    leg(
        &mut plan.right_leg,
        facts,
        false,
        facts.foot_sim_ready,
    );

    plan.left_toe_driven = plan.has_left_toe && facts.left_toe_tracked;
    plan.right_toe_driven = plan.has_right_toe && facts.right_toe_tracked;
    plan.left_toe_surface = plan.has_left_toe
        && !facts.left_toe_tracked
        && plan.left_leg.target == LimbSource::Sim
        && facts.left_toe_bend;
    plan.right_toe_surface = plan.has_right_toe
        && !facts.right_toe_tracked
        && plan.right_leg.target == LimbSource::Sim
        && facts.right_toe_bend;
}

fn shoulder_mode(has: bool, solve: bool, tracked: bool) -> ShoulderMode {
    if !has {
        ShoulderMode::None
    } else if tracked {
        ShoulderMode::Tracker
    } else if solve {
        ShoulderMode::Solve
    } else {
        ShoulderMode::None
    }
}

fn arm(arm: &mut ArmPlan, weight: f32, elbow_tracked: bool, roll: bool) {
    arm.weight = weight;
    arm.solve = weight > 0.0 && arm.has;
    arm.tracker_hint = elbow_tracked;
    arm.hint_roll = elbow_tracked && roll;
    arm.upper_twist = arm.has_upper_twist;
    arm.lower_twist = arm.has_lower_twist;
}

fn leg(leg: &mut LegPlan, facts: &FrameFacts, is_left: bool, foot_sim_ready: bool) {
    let tracked = if is_left {
        facts.left_leg_tracked
    } else {
        facts.right_leg_tracked
    };
    let knee_tracked = if is_left {
        facts.left_knee_tracked
    } else {
        facts.right_knee_tracked
    };
    let sim_rotation = if is_left {
        facts.left_sim_foot_rotation
    } else {
        facts.right_sim_foot_rotation
    };
    let roll = if is_left {
        facts.left_knee_roll
    } else {
        facts.right_knee_roll
    };
    let sim = if is_left {
        facts.left_foot_sim
    } else {
        facts.right_foot_sim
    };
    let sim_active = foot_sim_ready && sim > 0.001;

    leg.tracked = tracked;
    leg.knee_tracked = knee_tracked;
    leg.target = if tracked {
        LimbSource::Tracker
    } else if sim_active {
        LimbSource::Sim
    } else {
        LimbSource::None
    };
    leg.weight = if tracked {
        1.0
    } else if sim_active {
        sim
    } else {
        0.0
    };
    leg.solve = leg.weight > 0.0 && leg.has;
    leg.preserve_tip = leg.target == LimbSource::Sim && !sim_rotation;
    leg.hint_roll = knee_tracked && roll;
}

/// 足 IK の状態（上流はジョブが持つ `stationaryTimer` と左右のブレンド）。
#[derive(Debug, Clone, Copy, PartialEq, Default)]
pub struct FootIkState {
    pub stationary_timer: f32,
    pub left_blend: f32,
    pub right_blend: f32,
}

/// 足 IK の結果。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct FootIkDecision {
    /// 足 IK を回すか。
    pub simulate: bool,
    /// ブレンドが 0 から立ち上がったか（再エンゲージ）。
    pub reengage: bool,
}

/// 上流 `BasisEeriePlanner.FootIK`。`facts` の `left_foot_sim`/`right_foot_sim` は
/// 呼び出し側で `state` のブレンド値に書き戻すこと。
pub fn foot_ik(state: &mut FootIkState, facts: &FrameFacts) -> FootIkDecision {
    state.stationary_timer = if facts.moving {
        0.0
    } else {
        state.stationary_timer + facts.delta_time
    };

    let ready = facts.foot_sim_ready
        && (LOCOMOTION_FOOT_IK
            || (!facts.moving && state.stationary_timer >= STATIONARY_DELAY_SECONDS))
        && facts.foot_ik_setting
        && !facts.prone
        && facts.upright;
    let left_want = ready && !facts.left_leg_tracked;
    let right_want = ready && !facts.right_leg_tracked;

    if facts.left_leg_tracked {
        state.left_blend = 0.0;
    }
    if facts.right_leg_tracked {
        state.right_blend = 0.0;
    }

    let left_previous = state.left_blend;
    let right_previous = state.right_blend;
    state.left_blend = move_towards(
        state.left_blend,
        if left_want { 1.0 } else { 0.0 },
        (if left_want {
            FOOT_IK_BLEND_IN_SPEED
        } else {
            FOOT_IK_BLEND_OUT_SPEED
        }) * facts.delta_time,
    );
    state.right_blend = move_towards(
        state.right_blend,
        if right_want { 1.0 } else { 0.0 },
        (if right_want {
            FOOT_IK_BLEND_IN_SPEED
        } else {
            FOOT_IK_BLEND_OUT_SPEED
        }) * facts.delta_time,
    );

    FootIkDecision {
        simulate: facts.foot_sim_ready && (!facts.left_leg_tracked || !facts.right_leg_tracked),
        reengage: facts.foot_sim_ready
            && ((left_previous < 0.001 && state.left_blend >= 0.001)
                || (right_previous < 0.001 && state.right_blend >= 0.001)),
    }
}

/// `Mathf.MoveTowards`（符号差で切る）。
fn move_towards(current: f32, target: f32, max_delta: f32) -> f32 {
    let delta = target - current;
    if delta.abs() <= max_delta {
        target
    } else {
        current + delta.signum() * max_delta
    }
}

/// 上流 `Unit`: ほぼ零長の四元数を単位四元数にする。
pub fn unit(q: glam::Quat) -> glam::Quat {
    let magnitude_sq = q.length_squared();
    if magnitude_sq > SQR_EPSILON {
        q
    } else {
        glam::Quat::IDENTITY
    }
}

/// 上流 `Up`: 零長なら上向き、長さ 1 から外れていれば正規化する。
pub fn up(up: glam::Vec3) -> glam::Vec3 {
    let magnitude_sq = up.length_squared();
    if magnitude_sq < SQR_EPSILON {
        glam::Vec3::Y
    } else if (magnitude_sq - 1.0).abs() > 1e-6 {
        up / magnitude_sq.sqrt()
    } else {
        up
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// 主要なハンドルが全て束縛された人体。
    fn full_handles() -> Handles {
        Handles {
            hips: true,
            spine: true,
            chest: true,
            upper_chest: true,
            neck: true,
            head: true,
            spine_chain_len: 4,
            spine_chain_bound: true,
            chain_chest_index: 2,
            left_upper_arm: true,
            right_upper_arm: true,
            left_shoulder: true,
            right_shoulder: true,
            left_toe: true,
            right_toe: true,
            left_upper_leg: true,
            left_lower_leg: true,
            left_foot: true,
            right_upper_leg: true,
            right_lower_leg: true,
            right_foot: true,
            left_lower_arm: true,
            left_hand: true,
            right_lower_arm: true,
            right_hand: true,
            left_upper_arm_twist: true,
            left_lower_arm_twist: true,
            right_upper_arm_twist: true,
            right_lower_arm_twist: true,
            arm_state: true,
            leg_state: true,
            leg_diagnostics: true,
            bound_slots: 0b11,
        }
    }

    fn facts() -> FrameFacts {
        FrameFacts {
            hips_tracked: true,
            chest_tracked: false,
            chest_follows_body: true,
            prone: false,
            seated: false,
            foot_sim_ready: true,
            foot_ik_setting: true,
            upright: true,
            moving: false,
            delta_time: 1.0 / 90.0,
            left_foot_sim: 1.0,
            right_foot_sim: 1.0,
            left_shoulder_tracked: true,
            right_shoulder_tracked: true,
            left_shoulder_weight: 0.5,
            right_shoulder_weight: 2.0,
            left_hand_weight: 1.0,
            right_hand_weight: 0.0,
            left_elbow_tracked: true,
            left_elbow_roll: true,
            shoulder_solve_enabled: true,
            ..FrameFacts::default()
        }
    }

    #[test]
    fn 束縛から鎖と腕脚の可否が決まる() {
        let plan = bind(&full_handles());
        assert!(plan.has_spine_chain);
        assert_eq!(plan.chest_idx, 2);
        assert!(plan.has_body_right);
        assert!(plan.has_leg_frame);
        assert!(plan.left_arm.has);
        assert!(plan.left_arm.has_upper_twist);
        assert!(plan.left_leg.has);
        assert!(plan.right_leg.has);
    }

    #[test]
    fn 鎖が途中で切れていれば脊椎チェーンを使わない() {
        let mut handles = full_handles();
        handles.spine_chain_bound = false;
        let plan = bind(&handles);
        assert!(!plan.has_spine_chain);
        assert_eq!(plan.chest_idx, -1);
    }

    #[test]
    fn 鎖が短すぎれば脊椎チェーンを使わない() {
        let mut handles = full_handles();
        handles.spine_chain_len = 2;
        assert!(!bind(&handles).has_spine_chain);
    }

    #[test]
    fn 脚の枠は上半身のどれかが要る() {
        let mut handles = full_handles();
        handles.chest = false;
        handles.spine = false;
        handles.neck = false;
        handles.head = false;
        assert!(!bind(&handles).has_leg_frame);
    }

    #[test]
    fn 肩の重みは追跡時だけ丸められる() {
        let mut plan = bind(&full_handles());
        frame(&mut plan, &facts());
        assert_eq!(plan.left_shoulder_weight, 0.5);
        assert_eq!(plan.right_shoulder_weight, 1.0);
        assert_eq!(plan.left_shoulder, ShoulderMode::Tracker);

        let mut untracked = facts();
        untracked.left_shoulder_tracked = false;
        let mut plan = bind(&full_handles());
        frame(&mut plan, &untracked);
        assert_eq!(plan.left_shoulder_weight, 0.0);
        assert_eq!(plan.left_shoulder, ShoulderMode::Solve);
    }

    #[test]
    fn 伏せは腰が追跡されていなければ伏せのまま() {
        let mut plan = bind(&full_handles());
        let mut f = facts();
        f.prone = true;
        f.hips_tracked = true;
        frame(&mut plan, &f);
        assert!(!plan.prone);

        let mut plan = bind(&full_handles());
        f.hips_tracked = false;
        frame(&mut plan, &f);
        assert!(plan.prone);
        assert!(!plan.crouch_offset);
        assert!(!plan.head_pinned_hips);
    }

    #[test]
    fn 足は追跡優先でシミュレーションへ落ちる() {
        let mut plan = bind(&full_handles());
        let mut f = facts();
        f.left_leg_tracked = true;
        f.left_knee_tracked = true;
        frame(&mut plan, &f);
        assert_eq!(plan.left_leg.target, LimbSource::Tracker);
        assert_eq!(plan.left_leg.weight, 1.0);
        assert_eq!(plan.right_leg.target, LimbSource::Sim);
        assert_eq!(plan.right_leg.weight, 1.0);
        assert!(!plan.right_leg.preserve_tip);

        let mut f = facts();
        f.right_sim_foot_rotation = false;
        let mut plan = bind(&full_handles());
        frame(&mut plan, &f);
        assert!(plan.right_leg.preserve_tip);

        let mut f = facts();
        f.foot_sim_ready = false;
        let mut plan = bind(&full_handles());
        frame(&mut plan, &f);
        assert_eq!(plan.right_leg.target, LimbSource::None);
        assert!(!plan.right_leg.solve);
    }

    #[test]
    fn 腕は重みが無ければ解かない() {
        let mut plan = bind(&full_handles());
        frame(&mut plan, &facts());
        assert!(plan.left_arm.solve);
        assert!(!plan.right_arm.solve);
        assert_eq!(plan.left_arm.hint_roll, true);
    }

    #[test]
    fn 足_ik_は静止で立ち上がり移動で落ちる() {
        let mut state = FootIkState::default();
        let mut f = facts();
        f.delta_time = 0.1;

        let decision = foot_ik(&mut state, &f);
        assert!(decision.simulate);
        assert!(state.left_blend > 0.0 && state.left_blend <= 1.0);

        for _ in 0..30 {
            let decision = foot_ik(&mut state, &f);
            let _ = decision;
        }
        assert!((state.left_blend - 1.0).abs() < 1e-4);

        f.moving = true;
        let decision = foot_ik(&mut state, &f);
        assert!(!decision.reengage);
        for _ in 0..30 {
            foot_ik(&mut state, &f);
        }
        assert!(state.left_blend.abs() < 1e-4);
    }

    #[test]
    fn 追跡中の足は足_ik_を使わない() {
        let mut state = FootIkState::default();
        let mut f = facts();
        f.left_leg_tracked = true;
        f.right_leg_tracked = true;
        let decision = foot_ik(&mut state, &f);
        assert!(!decision.simulate);
        assert_eq!(state.left_blend, 0.0);
    }

    #[test]
    fn 上向きと四元数の正規化() {
        assert_eq!(up(glam::Vec3::ZERO), glam::Vec3::Y);
        assert!((up(glam::Vec3::new(0.0, 2.0, 0.0)) - glam::Vec3::Y).length() < 1e-6);
        assert_eq!(unit(glam::Quat::from_xyzw(0.0, 0.0, 0.0, 0.0)), glam::Quat::IDENTITY);
        let q = glam::Quat::from_xyzw(0.0, 0.0, 0.3, 0.7);
        assert_eq!(unit(q), q);
    }
}
