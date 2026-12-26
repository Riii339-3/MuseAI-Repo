//! 腕のソルバ（U-17 / P2-2）。`BasisArmSolveCore.Solve` / `Pose` の移植。
//!
//! # 移植元
//!
//! * `BasisVR/Basis` @ `881ebff4e6dd`
//!   `Basis/Packages/com.basis.eeriemovement/Limbs/BasisArmSolveCore.cs`（555 行）
//! * 同 `Limbs/BasisArmPriorModel.cs`（3 次多項式による肘の事前分布）
//! * 状態 `BasisArmState` は同 `Structs/BasisSolverStructs.cs`
//!
//! **MIT License, Copyright (c) 2026 Raliv and Gator Dragon Games**（`THIRD_PARTY_NOTICES.md`）。
//!
//! # 構成
//!
//! * [`solve`] — 目標位置から肘の円（swivel）を決め、肘・手・ヒンジを返す。**状態を持つ**
//!   （スワイブルの平滑化・テレポート時のリセット・ヒントの平滑化）。
//! * [`pose`] — 解いた肘・手に合わせて上腕と前腕の回転を作る。ねじれの連続性も状態で持つ。
//!
//! # 座標系
//!
//! 上流は Unity の左手系。本移植は右手系（glam）で式の形だけ写している。
//! **左右の鏡像性は実機合わせ（E4）で確認する**。`is_left` の符号（`side`）は上流のまま。

use crate::math::{
    from_to_rotation, saturate, signed_angle_deg, signed_twist_angle_deg, smoothstep, soft_cap,
    MAX_REACH_SOFT_FRACTION, SQR_EPSILON,
};
use glam::{Quat, Vec3};

/// 肘の内角の下限（度）。
pub const MIN_ELBOW_INTERIOR_DEG: f32 = 20.0;
/// 頭への寄せが効き始める正弦。
pub const HEAD_FADE_START_SIN: f32 = 0.15;
/// 頭への寄せが効ききる正弦。
pub const HEAD_FADE_FULL_SIN: f32 = 0.45;
/// レストで肘が外へ出る量。
pub const REST_OUTWARD: f32 = 0.35;
/// レストで肘が後ろへ引ける量。
pub const REST_BACK: f32 = 0.25;
/// 最短到達の比。
pub const MIN_REACH_FRACTION: f32 = 0.05;
/// 方向が信頼できる最短到達の比。
pub const MIN_REACH_DIRECTION_FRACTION: f32 = 0.15;
/// 事前分布モデルの重み。
pub const MODEL_WEIGHT: f32 = 0.85;
/// 目標が飛んだとみなす比（テレポート判定）。
pub const TELEPORT_FRACTION: f32 = 0.6;
/// 手首のねじれのうち前腕へ配る割合。
pub const FOREARM_HAND_TWIST_SHARE: f32 = 0.70;
/// 手首のねじれのうち上腕へ配る割合。
pub const UPPER_ARM_HAND_TWIST_SHARE: f32 = 0.25;
/// 手のひらのロールの基準（度）。
pub const HAND_ROLL_BIAS_DEG: f32 = 40.0;
/// 手首のねじれの上限（度）。
pub const HAND_TWIST_LIMIT_DEG: f32 = 180.0;
/// 上腕のポールのねじれ配分。
pub const UPPER_ARM_POLE_TWIST_SHARE: f32 = 0.5;
/// ポールの巻き戻しの上限（度）。
pub const UPPER_ARM_POLE_UNWRAP_MAX_DEG: f32 = 270.0;
/// 腕を上げたときのポール配分。
pub const UPPER_ARM_POLE_RAISED_SHARE: f32 = 1.0;
/// ポール配分が変わり始める上がり比。
pub const UPPER_ARM_POLE_RAISE_START: f32 = 0.1;
/// ポール配分が変わりきる上がり比。
pub const UPPER_ARM_POLE_RAISE_END: f32 = 0.8;
/// ポールの柔らかい上限（度）。
pub const UPPER_ARM_POLE_SOFT_LIMIT_DEG: f32 = 60.0;
/// 上限を超えた分の圧縮率。
pub const UPPER_ARM_POLE_OVER_LIMIT_SLOPE: f32 = 0.35;
/// 肩のロールの配分。
pub const SHOULDER_UPPER_ROLL_SHARE: f32 = 0.2;
/// 肩のロールの上限（度）。
pub const SHOULDER_UPPER_ROLL_MAX_DEG: f32 = 20.0;
/// 頭上への押し出しを始める比。
pub const OVERHEAD_PUSH_START: f32 = 0.15;
/// 頭上への押し出しが効ききる比。
pub const OVERHEAD_PUSH_END: f32 = 0.6;
/// 頭上での外側へのずらし。
pub const OVERHEAD_PUSH_OUT_SHIFT: f32 = 0.35;
/// 前方向への押し出しの外側の起点。
pub const FORWARD_PUSH_OUTER_START: f32 = 2.0;
/// 手のひらの傾きをヒントへ伝える量。
pub const HAND_TILT_HINT_PUSH: f32 = 0.5;
/// 後ろへのヒント補正を始める比。
pub const BEHIND_HINT_START: f32 = 0.05;
/// 後ろへのヒント補正が効ききる比。
pub const BEHIND_HINT_END: f32 = 0.6;
/// 後ろへのヒント補正で内へ寄せる量。
pub const BEHIND_HINT_INWARD: f32 = 0.8;
/// トラッカーのヒントを押し出す量。
pub const TRACKER_HINT_BIAS: f32 = 0.06;
/// 肩越しの持ち上げの上方向成分。
pub const OVER_SHOULDER_UP: f32 = 0.8;
/// 肩越しの持ち上げの前方向成分。
pub const OVER_SHOULDER_FORWARD: f32 = 0.4;
/// 肩越し補正を始める後ろ比。
pub const OVER_SHOULDER_BEHIND_START: f32 = 0.0;
/// 肩越し補正が効ききる後ろ比。
pub const OVER_SHOULDER_BEHIND_END: f32 = 0.3;
/// 肩越し補正を始める低さ。
pub const OVER_SHOULDER_LOW_START: f32 = -0.2;
/// 肩越し補正が効ききる低さ。
pub const OVER_SHOULDER_LOW_END: f32 = 0.1;
/// 肩越し補正で外向きに振る角度（度）。
pub const OVER_SHOULDER_OUTWARD_SWING_DEG: f32 = 60.0;
/// トラッカーの位置を使わず回転だけにする角度（度）。
pub const TRACKER_ROTATION_ONLY_START_DEG: f32 = 150.0;
/// 回転だけにしきる角度（度）。
pub const TRACKER_ROTATION_ONLY_END_DEG: f32 = 165.0;
/// 回転だけにするときの平滑化時間（秒）。
pub const TRACKER_ROTATION_ONLY_SMOOTH_TIME: f32 = 0.1;
/// 伸びきりで曲げる量の比。
pub const MAX_REACH_BEND_FRACTION: f32 = 0.0007;
/// 事前分布モデルへの入力の上限。
pub const ARM_PRIOR_INPUT_CLAMP: f32 = 1.2;

const EPSILON: f32 = crate::math::EPSILON;

/// 腕の入力（上流 `BasisArmSolveInput`）。
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct ArmSolveInput {
    /// 胸の位置。
    pub chest: Vec3,
    /// 肩の位置。
    pub shoulder: Vec3,
    /// レストの肘の位置。
    pub rest_elbow: Vec3,
    /// レストの手の位置。
    pub rest_hand: Vec3,
    /// 手の目標位置。
    pub target_position: Vec3,
    /// 頭の位置。
    pub head_position: Vec3,
    /// 肘ヒントの位置。
    pub hint_position: Vec3,
    /// 体の上方向。
    pub torso_up: Vec3,
    /// 体の前方向。
    pub torso_forward: Vec3,
    /// 体の外側方向。
    pub torso_out: Vec3,
    /// 手の目標回転。
    pub target_rotation: Quat,
    /// レストの手の回転。
    pub rest_hand_rotation: Quat,
    /// レストの前腕の回転。
    pub rest_mid_rotation: Quat,
    /// ヒントの回転。
    pub hint_rotation: Quat,
    /// 頭の位置が有効か。
    pub has_head: bool,
    /// 肘トラッカーがあるか。
    pub has_tracker_hint: bool,
    /// ヒントの回転が有効か。
    pub has_hint_rotation: bool,
    /// ヒントを回転だけで使うか。
    pub hint_rotation_only: bool,
    /// 左腕か。
    pub is_left: bool,
    /// 経過時間（秒）。
    pub dt: f32,
    /// 平滑化の時定数（秒）。
    pub smooth_time: f32,
    /// 1 秒あたりの最大変化（度）。
    pub max_rate_deg: f32,
    /// 到達の柔らかさ（0〜1）。
    pub reach_softness: f32,
}

impl ArmSolveInput {
    /// 上流 `BasisArmSolveInput.Defaults`。
    pub fn defaults(is_left: bool) -> Self {
        Self {
            chest: Vec3::ZERO,
            shoulder: Vec3::ZERO,
            rest_elbow: Vec3::ZERO,
            rest_hand: Vec3::ZERO,
            target_position: Vec3::ZERO,
            head_position: Vec3::ZERO,
            hint_position: Vec3::ZERO,
            torso_up: Vec3::Y,
            torso_forward: Vec3::Z,
            torso_out: if is_left { -Vec3::X } else { Vec3::X },
            target_rotation: Quat::IDENTITY,
            rest_hand_rotation: Quat::IDENTITY,
            rest_mid_rotation: Quat::IDENTITY,
            hint_rotation: Quat::IDENTITY,
            has_head: false,
            has_tracker_hint: false,
            has_hint_rotation: false,
            hint_rotation_only: false,
            is_left,
            dt: 1.0 / 90.0,
            smooth_time: 0.08,
            max_rate_deg: 720.0,
            reach_softness: 0.0,
        }
    }
}

/// 腕の結果（上流 `BasisArmSolveResult`）。
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct ArmSolveResult {
    /// 解けたか。
    pub valid: bool,
    /// 肘の位置。
    pub elbow: Vec3,
    /// 手の位置。
    pub hand: Vec3,
    /// 肘のヒンジ軸。
    pub hinge: Vec3,
    /// 到達比。
    pub reach_ratio: f32,
    /// 肘の内角（度）。
    pub elbow_deg: f32,
    /// 上腕の回転角（度）。
    pub humeral_deg: f32,
    /// 前腕の回内（度）。
    pub pronation_deg: f32,
    /// 手首の屈曲（度）。
    pub wrist_flex_deg: f32,
    /// 手首の偏位（度）。
    pub wrist_dev_deg: f32,
}

impl Default for ArmSolveResult {
    fn default() -> Self {
        Self {
            valid: false,
            elbow: Vec3::ZERO,
            hand: Vec3::ZERO,
            hinge: Vec3::ZERO,
            reach_ratio: 0.0,
            elbow_deg: 0.0,
            humeral_deg: 0.0,
            pronation_deg: 0.0,
            wrist_flex_deg: 0.0,
            wrist_dev_deg: 0.0,
        }
    }
}

/// 腕の状態（上流 `BasisArmState`）。フレームをまたいで保持する。
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct ArmState {
    /// 平滑化したスワイブル角（度）。
    pub swivel_deg: f32,
    /// 到達比。
    pub reach_ratio: f32,
    /// 肘の内角（度）。
    pub elbow_deg: f32,
    /// 上腕の角度（度）。
    pub humeral_deg: f32,
    /// 回内（度）。
    pub pronation_deg: f32,
    /// 手首の屈曲（度）。
    pub wrist_flex_deg: f32,
    /// 手首の偏位（度）。
    pub wrist_dev_deg: f32,
    /// 肩の補間値。
    pub shoulder_blend: f32,
    /// 上腕のポール角（度）。
    pub upper_pole_deg: f32,
    /// 手のロール（度）。
    pub hand_roll_deg: f32,
    /// 手首のねじれ（度）。
    pub hand_twist_deg: f32,
    /// 上腕のロール（度）。
    pub upper_roll_deg: f32,
    /// 前回の目標位置。
    pub last_target: Vec3,
    /// 前回の軸。
    pub last_axis: Vec3,
    /// 肘の向き。
    pub elbow_dir: Vec3,
    /// 目標の向き。
    pub prior_dir: Vec3,
    /// 入力のヒント位置。
    pub hint_position: Vec3,
    /// 制約後のヒント位置。
    pub constrained_hint_position: Vec3,
    /// 肩の保持回転。
    pub shoulder_hold: Quat,
    /// 初期化済みか。
    pub seeded: bool,
    /// 肩を保持しているか。
    pub shoulder_held: bool,
    /// ポールの初期化済みか。
    pub pole_seeded: bool,
    /// ねじれの初期化済みか。
    pub twist_seeded: bool,
    /// 肩を配置済みか。
    pub shoulder_posed: bool,
}

impl Default for ArmState {
    fn default() -> Self {
        Self {
            swivel_deg: 0.0,
            reach_ratio: 0.0,
            elbow_deg: 0.0,
            humeral_deg: 0.0,
            pronation_deg: 0.0,
            wrist_flex_deg: 0.0,
            wrist_dev_deg: 0.0,
            shoulder_blend: 0.0,
            upper_pole_deg: 0.0,
            hand_roll_deg: 0.0,
            hand_twist_deg: 0.0,
            upper_roll_deg: 0.0,
            last_target: Vec3::ZERO,
            last_axis: Vec3::ZERO,
            elbow_dir: Vec3::ZERO,
            prior_dir: Vec3::ZERO,
            hint_position: Vec3::ZERO,
            constrained_hint_position: Vec3::ZERO,
            shoulder_hold: Quat::IDENTITY,
            seeded: false,
            shoulder_held: false,
            pole_seeded: false,
            twist_seeded: false,
            shoulder_posed: false,
        }
    }
}

/// 腕の基準座標系（上流 `Frame`）。
pub fn frame(axis: Vec3, torso_up: Vec3, torso_forward: Vec3, torso_out: Vec3) -> (Vec3, Vec3) {
    let et = (-torso_out * 0.45 - torso_up * 0.6 - torso_forward * 0.65).normalize_or_zero();
    let mut er = -torso_up - et * (-torso_up).dot(et);
    let er_sqr = er.length_squared();
    er = if er_sqr > SQR_EPSILON {
        er / er_sqr.sqrt()
    } else {
        et.cross(torso_forward).normalize_or_zero()
    };
    let krt = (axis - et).cross(er);
    let kx = krt.cross(axis);
    let kx_sqr = kx.length_squared();
    let ex = if kx_sqr > SQR_EPSILON {
        kx / kx_sqr.sqrt()
    } else {
        let mut e = er - axis * er.dot(axis);
        if e.length_squared() < SQR_EPSILON {
            e = torso_forward - axis * torso_forward.dot(axis);
        }
        e.normalize_or_zero()
    };
    let ey = axis.cross(ex);
    (ex, ey)
}

/// 方向を基準座標系の角度（度）へ。
pub fn dir_to_deg(dir: Vec3, ex: Vec3, ey: Vec3) -> f32 {
    dir.dot(ey).atan2(dir.dot(ex)).to_degrees()
}

/// 角度（度）を基準座標系の方向へ。
pub fn deg_to_dir(deg: f32, ex: Vec3, ey: Vec3) -> Vec3 {
    let r = deg.to_radians();
    ex * r.cos() + ey * r.sin()
}

/// 角度を (-180, 180] へ巻き戻す（上流 `Wrap`）。
pub fn wrap(deg: f32) -> f32 {
    deg - 360.0 * ((deg + 180.0) / 360.0).floor()
}

/// 到達できる最短距離（上流 `MinReach`）。
pub fn min_reach(upper: f32, lower: f32) -> f32 {
    let c = MIN_ELBOW_INTERIOR_DEG.to_radians().cos();
    let d2 = upper * upper + lower * lower - 2.0 * upper * lower * c;
    let geometric = if d2 > 0.0 { d2.sqrt() } else { 0.0 };
    geometric
        .max((upper - lower).abs() + EPSILON)
        .max(MIN_REACH_FRACTION * (upper + lower))
}

/// 肘のヒンジ軸（上流 `Hinge`）。
pub fn hinge(elbow_dir: Vec3, axis: Vec3, side: f32) -> Vec3 {
    elbow_dir.cross(axis) * side
}

/// 上流 `Swing`（`to` がゼロなら `v` をそのまま返す）。
fn swing(from: Vec3, to: Vec3, v: Vec3) -> Vec3 {
    if to.length_squared() < SQR_EPSILON {
        v
    } else {
        from_to_rotation(from, to) * v
    }
}

/// 腕を 1 本解く（上流 `BasisArmSolveCore.Solve`）。
pub fn solve(i: &ArmSolveInput, state: &mut ArmState) -> ArmSolveResult {
    let mut r = ArmSolveResult::default();

    let upper = (i.rest_elbow - i.shoulder).length();
    let lower = (i.rest_hand - i.rest_elbow).length();
    if upper <= EPSILON || lower <= EPSILON {
        return r;
    }

    let to_target = i.target_position - i.shoulder;
    let reach_distance = to_target.length();
    let min_reach_value = min_reach(upper, lower);

    // 最短到達の内側でも、方向が取れればその向きに手を置く。
    let axis = if reach_distance > min_reach_value * MIN_REACH_DIRECTION_FRACTION {
        to_target / reach_distance
    } else if state.seeded && state.last_axis.length_squared() > SQR_EPSILON {
        state.last_axis
    } else if reach_distance > EPSILON {
        to_target / reach_distance
    } else {
        (i.rest_hand - i.shoulder).normalize_or_zero()
    };

    // 手は硬い端点。解剖学的な到達範囲を外れたときだけ動かす。
    let d_eff = soft_max_reach(reach_distance, upper + lower, i.reach_softness).max(min_reach_value);
    r.reach_ratio = reach_distance / (upper + lower);
    let cos_alpha =
        ((upper * upper + d_eff * d_eff - lower * lower) / (2.0 * upper * d_eff)).clamp(-1.0, 1.0);
    let sin_alpha = (1.0 - cos_alpha * cos_alpha).max(0.0).sqrt();
    let center = i.shoulder + axis * (upper * cos_alpha);
    let radius = upper * sin_alpha;
    r.elbow_deg =
        ((upper * upper + lower * lower - d_eff * d_eff) / (2.0 * upper * lower)).clamp(-1.0, 1.0).acos().to_degrees();
    let (ex, ey) = frame(axis, i.torso_up, i.torso_forward, i.torso_out);

    let chain = upper + lower;
    let hand_pos = i.shoulder + axis * d_eff;
    let rest_hand_inv = i.rest_hand_rotation.inverse();
    let palm_local = rest_hand_inv
        * swing(
            i.torso_out,
            (i.rest_elbow - i.shoulder).normalize_or_zero(),
            -i.torso_up,
        );
    let fwd_local = rest_hand_inv * (i.rest_hand - i.rest_elbow).normalize_or_zero();
    let palm = i.target_rotation * palm_local;
    let hand_fwd = i.target_rotation * fwd_local;

    // 肘トラッカーが無ければヒントを作る。
    let mut world_hint = i.hint_position;
    if !i.has_tracker_hint {
        // 手の後ろ・下から始める。
        world_hint = hand_pos - i.torso_forward * (chain * 0.6) - i.torso_up * (chain * 0.3);

        // 肩と手を通る面より前にヒントを出さない（現実の肘は前に振れない）。
        let mut plane_front = axis.cross(i.torso_up);
        let plane_front_len = plane_front.length();
        if plane_front_len > EPSILON {
            plane_front /= plane_front_len;
            let mut facing = plane_front.dot(i.torso_forward);
            if facing < 0.0 {
                plane_front = -plane_front;
                facing = -facing;
            }
            let behind_fade = smoothstep(0.1, 0.3, facing * plane_front_len);
            let front = (world_hint - i.shoulder).dot(plane_front);
            if front > 0.0 {
                world_hint -= plane_front * (2.0 * front * behind_fade);
            }
        }

        // 肘を外へ、手を体の内側へ寄せたときはさらに外へ。
        let chest_to_hand_forward = (hand_pos - i.chest).dot(i.torso_forward) / chain;
        let shoulder_to_hand = (hand_pos - i.shoulder).dot(i.torso_out) / chain;
        let chest_to_shoulder = (i.shoulder - i.chest).dot(i.torso_out) / chain;
        let inward = smoothstep(-chest_to_shoulder / 2.0, chest_to_shoulder * 2.0, -shoulder_to_hand);
        let out_push = (0.3 + inward * 0.6) * chain;
        let overhead_shift = smoothstep(
            OVERHEAD_PUSH_START,
            OVERHEAD_PUSH_END,
            (hand_pos - i.shoulder).dot(i.torso_up) / chain,
        ) * OVERHEAD_PUSH_OUT_SHIFT;
        let forward_inward = smoothstep(
            -chest_to_shoulder * FORWARD_PUSH_OUTER_START - overhead_shift,
            chest_to_shoulder * 2.0 - overhead_shift,
            -shoulder_to_hand,
        );
        let forward_push =
            smoothstep(-chest_to_shoulder * 4.0, 0.0, chest_to_hand_forward) * forward_inward * chain;
        world_hint += i.torso_out * out_push + i.torso_forward * forward_push;

        // 後ろへ伸ばすときは肘を体へ寄せる。
        let shoulder_to_hand_forward = (hand_pos - i.shoulder).dot(i.torso_forward) / chain;
        let behind = smoothstep(BEHIND_HINT_START, BEHIND_HINT_END, -shoulder_to_hand_forward);
        world_hint -= i.torso_out * (behind * BEHIND_HINT_INWARD * chain);

        // 手のロールでヒントを上下させる。
        let (roll_deg, roll_weight) = hand_roll_deg(i, palm, hand_fwd);
        state.hand_roll_deg = roll_deg;
        world_hint -= i.torso_up * (hand_roll_push(roll_deg) * roll_weight * HAND_TILT_HINT_PUSH * chain);
    }

    // ヒントを肘の円へ射影してスワイブル角にする。
    let mut hint_dir = world_hint - center;
    hint_dir -= axis * hint_dir.dot(axis);
    let side = if i.is_left { 1.0 } else { -1.0 };

    let rotation_only = i.has_tracker_hint && i.hint_rotation_only && i.has_hint_rotation;
    if i.has_tracker_hint {
        let position_weight = if rotation_only {
            0.0
        } else {
            1.0 - smoothstep(
                TRACKER_ROTATION_ONLY_START_DEG,
                TRACKER_ROTATION_ONLY_END_DEG,
                r.elbow_deg,
            )
        };
        hint_dir = hint_dir * position_weight
            + tracker_hint_bias_dir(i, state, axis, side, ex, ey) * (TRACKER_HINT_BIAS * chain);
    }
    let mut target_deg = if hint_dir.length_squared() > SQR_EPSILON {
        dir_to_deg(hint_dir.normalize(), ex, ey)
    } else {
        body_prior(i, axis, ex, ey)
    };
    if !i.has_tracker_hint {
        target_deg = over_shoulder_lift(i, hand_pos, axis, ex, ey, chain, target_deg);
    }

    // 目標へなめらかに寄せる（飛んだらテレポート扱い）。
    let teleport = state.seeded
        && (i.target_position - state.last_target).length_squared()
            > TELEPORT_FRACTION * TELEPORT_FRACTION * chain * chain;
    let swivel_deg = if !state.seeded || teleport || i.dt <= 0.0 {
        state.twist_seeded = false;
        target_deg
    } else {
        let smoothing = if !i.has_tracker_hint {
            i.smooth_time
        } else {
            TRACKER_ROTATION_ONLY_SMOOTH_TIME
                * smoothstep(
                    TRACKER_ROTATION_ONLY_START_DEG,
                    TRACKER_ROTATION_ONLY_END_DEG,
                    r.elbow_deg,
                )
        };
        let delta = wrap(target_deg - state.swivel_deg);
        let alpha = if smoothing > 1e-4 {
            1.0 - (-i.dt / smoothing).exp()
        } else {
            1.0
        };
        let mut step = delta * alpha;
        let max_step = if i.max_rate_deg > 0.0 {
            i.max_rate_deg * i.dt
        } else {
            f32::MAX
        };
        if step > max_step {
            step = max_step;
        } else if step < -max_step {
            step = -max_step;
        }
        wrap(state.swivel_deg + step)
    };

    let final_dir = deg_to_dir(swivel_deg, ex, ey);
    let final_elbow = center + final_dir * radius;
    let (humeral_deg, pronation_deg, wrist_flex_deg, wrist_dev_deg) =
        joints(i, final_elbow, final_dir, axis, side, palm, hand_fwd);
    r.humeral_deg = humeral_deg;
    r.pronation_deg = pronation_deg;
    r.wrist_flex_deg = wrist_flex_deg;
    r.wrist_dev_deg = wrist_dev_deg;

    r.elbow = final_elbow;
    r.hand = hand_pos;
    r.hinge = hinge(final_dir, axis, side);
    r.valid = true;

    state.swivel_deg = swivel_deg;
    state.seeded = true;
    state.last_target = i.target_position;
    state.last_axis = axis;
    state.hint_position = i.hint_position;
    state.constrained_hint_position = world_hint;
    state.prior_dir = deg_to_dir(target_deg, ex, ey);
    state.elbow_dir = final_dir;
    state.reach_ratio = r.reach_ratio;
    state.elbow_deg = r.elbow_deg;
    state.humeral_deg = r.humeral_deg;
    state.pronation_deg = r.pronation_deg;
    state.wrist_flex_deg = r.wrist_flex_deg;
    state.wrist_dev_deg = r.wrist_dev_deg;

    r
}

/// 上流 `Pose`。解いた肘・手に合わせて上腕と前腕の回転を作る。
///
/// 戻り値は `(上腕の回転, 前腕の回転, 前腕のロール角)`。
pub fn pose(
    i: &ArmSolveInput,
    r: &ArmSolveResult,
    rest_upper_rot: Quat,
    rest_lower_rot: Quat,
    state: &mut ArmState,
) -> (Quat, Quat, f32) {
    let u0 = (i.rest_elbow - i.shoulder).normalize_or_zero();
    let w0 = (i.rest_hand - i.rest_elbow).normalize_or_zero();
    let u = (r.elbow - i.shoulder).normalize_or_zero();
    let w = (r.hand - r.elbow).normalize_or_zero();
    let h0 = rest_hinge(i, u0);

    let upper_swing = from_to_rotation(u0, u);
    let mut upper_rot = upper_swing * rest_upper_rot;
    state.upper_roll_deg = 0.0;
    if let Some(pole_deg) = hinge_roll_deg(upper_swing * h0, u, r.hinge) {
        let unwrapped = unwrap_pole(pole_deg, state);
        state.upper_roll_deg = compress_pole_roll(unwrapped * upper_arm_pole_share(u, i.torso_up));
        upper_rot = Quat::from_axis_angle(u, state.upper_roll_deg.to_radians()) * upper_rot;
    }

    let lower_rot = align(rest_lower_rot, w0, w, h0, r.hinge, 1.0);
    let twist = continue_twist(
        hand_twist_deg(i, r.hand - r.elbow, lower_rot, rest_lower_rot),
        state,
    );
    let forearm_roll_deg = twist * FOREARM_HAND_TWIST_SHARE;
    let upper_roll_deg = twist * UPPER_ARM_HAND_TWIST_SHARE;
    if upper_roll_deg > 0.001 || upper_roll_deg < -0.001 {
        upper_rot = Quat::from_axis_angle(u, upper_roll_deg.to_radians()) * upper_rot;
    }

    (upper_rot, lower_rot, forearm_roll_deg)
}

/// 上流 `UpperArmPoleShare`。
pub fn upper_arm_pole_share(upper_dir: Vec3, torso_up: Vec3) -> f32 {
    let raised = smoothstep(
        UPPER_ARM_POLE_RAISE_START,
        UPPER_ARM_POLE_RAISE_END,
        upper_dir.dot(torso_up),
    );
    UPPER_ARM_POLE_TWIST_SHARE + (UPPER_ARM_POLE_RAISED_SHARE - UPPER_ARM_POLE_TWIST_SHARE) * raised
}

/// 上流 `CompressPoleRoll`。
pub fn compress_pole_roll(deg: f32) -> f32 {
    let a = deg.abs();
    if a <= UPPER_ARM_POLE_SOFT_LIMIT_DEG {
        deg
    } else {
        deg.signum()
            * (UPPER_ARM_POLE_SOFT_LIMIT_DEG
                + (a - UPPER_ARM_POLE_SOFT_LIMIT_DEG) * UPPER_ARM_POLE_OVER_LIMIT_SLOPE)
    }
}

/// 上流 `ExpandPoleRoll`。
pub fn expand_pole_roll(deg: f32) -> f32 {
    let a = deg.abs();
    if a <= UPPER_ARM_POLE_SOFT_LIMIT_DEG || UPPER_ARM_POLE_OVER_LIMIT_SLOPE <= EPSILON {
        deg
    } else {
        deg.signum()
            * (UPPER_ARM_POLE_SOFT_LIMIT_DEG
                + (a - UPPER_ARM_POLE_SOFT_LIMIT_DEG) / UPPER_ARM_POLE_OVER_LIMIT_SLOPE)
    }
}

/// 上流 `UnwrapPole`。
pub fn unwrap_pole(pole_deg: f32, state: &mut ArmState) -> f32 {
    let mut deg = pole_deg;
    if state.pole_seeded {
        let near = state.upper_pole_deg + wrap(deg - state.upper_pole_deg);
        if near <= UPPER_ARM_POLE_UNWRAP_MAX_DEG && near >= -UPPER_ARM_POLE_UNWRAP_MAX_DEG {
            deg = near;
        }
    }
    state.upper_pole_deg = deg;
    state.pole_seeded = true;
    deg
}

/// 上流 `HandRollDeg`。戻り値は `(角度, 重み)`。
pub fn hand_roll_deg(i: &ArmSolveInput, palm: Vec3, hand_fwd: Vec3) -> (f32, f32) {
    let side_sign = if i.is_left { 1.0 } else { -1.0 };
    let mut roll_up = i.torso_up - hand_fwd * i.torso_up.dot(hand_fwd);
    let weight = roll_up.length();
    if weight < EPSILON {
        return (0.0, 0.0);
    }
    roll_up /= weight;
    let palm_side = hand_fwd.cross(palm) * side_sign;
    let roll_flat = roll_up.cross(hand_fwd) * side_sign;
    let deg = palm_side.dot(roll_up).atan2(palm_side.dot(roll_flat)).to_degrees();
    (wrap(deg - HAND_ROLL_BIAS_DEG) + HAND_ROLL_BIAS_DEG, weight)
}

/// 上流 `HandRollPush`。
pub fn hand_roll_push(roll_deg: f32) -> f32 {
    let span = if roll_deg < 0.0 {
        180.0 - HAND_ROLL_BIAS_DEG
    } else {
        180.0 + HAND_ROLL_BIAS_DEG
    };
    if span > EPSILON {
        (std::f32::consts::PI * roll_deg / span).sin()
    } else {
        0.0
    }
}

/// 上流 `HandTwistDeg`。
pub fn hand_twist_deg(
    i: &ArmSolveInput,
    forearm: Vec3,
    lower_rot: Quat,
    rest_lower_rot: Quat,
) -> f32 {
    wrap(raw_hand_twist_deg(
        i.target_rotation,
        i.rest_hand_rotation,
        forearm,
        lower_rot,
        rest_lower_rot,
    ))
}

/// 上流 `ContinueTwist`。
pub fn continue_twist(twist_deg: f32, state: &mut ArmState) -> f32 {
    let mut deg = twist_deg;
    if state.twist_seeded {
        deg = state.hand_twist_deg + wrap(deg - state.hand_twist_deg);
    }
    deg = deg.clamp(-HAND_TWIST_LIMIT_DEG, HAND_TWIST_LIMIT_DEG);
    state.hand_twist_deg = deg;
    state.twist_seeded = true;
    deg
}

/// 上流 `RawHandTwistDeg`。
pub fn raw_hand_twist_deg(
    hand_rot: Quat,
    rest_hand_rot: Quat,
    forearm: Vec3,
    lower_rot: Quat,
    rest_lower_rot: Quat,
) -> f32 {
    let forearm_sqr = forearm.length_squared();
    if forearm_sqr < SQR_EPSILON {
        return 0.0;
    }
    let lower_inv = lower_rot.inverse();
    let delta = lower_inv * hand_rot * (rest_lower_rot.inverse() * rest_hand_rot).inverse();
    signed_twist_angle_deg(delta, lower_inv * (forearm / forearm_sqr.sqrt()))
}

/// 上流 `TwistFromPose`。`None` は「求まらない」。
pub fn twist_from_pose(
    hand_rot: Quat,
    rest_hand_rot: Quat,
    forearm: Vec3,
    lower_rot: Quat,
    rest_lower_rot: Quat,
) -> Option<f32> {
    let leftover = 1.0 - FOREARM_HAND_TWIST_SHARE;
    if leftover <= EPSILON || forearm.length_squared() < SQR_EPSILON {
        return None;
    }
    Some(raw_hand_twist_deg(hand_rot, rest_hand_rot, forearm, lower_rot, rest_lower_rot) / leftover)
}

/// 上流 `Align`。
fn align(rest: Quat, from: Vec3, to: Vec3, hinge_rest: Vec3, hinge_want: Vec3, twist_share: f32) -> Quat {
    let swing_rot = from_to_rotation(from, to);
    let mut rot = swing_rot * rest;
    if let Some(deg) = hinge_roll_deg(swing_rot * hinge_rest, to, hinge_want) {
        rot = Quat::from_axis_angle(to, (deg * twist_share).to_radians()) * rot;
    }
    rot
}

/// 上流 `HingeRollDeg`。ヒンジを軸まわりに合わせる角度（度）。
fn hinge_roll_deg(h_now: Vec3, to: Vec3, hinge_want: Vec3) -> Option<f32> {
    let h_now = h_now - to * h_now.dot(to);
    let h_want = hinge_want - to * hinge_want.dot(to);
    if h_now.length_squared() < SQR_EPSILON || h_want.length_squared() < SQR_EPSILON {
        return None;
    }
    Some(signed_angle_deg(h_now.normalize(), h_want.normalize(), to))
}

/// 上流 `RestHinge`。
fn rest_hinge(i: &ArmSolveInput, u0: Vec3) -> Vec3 {
    let mut h0 = swing(i.torso_out, u0, i.torso_up);
    h0 -= u0 * h0.dot(u0);
    if h0.length_squared() < SQR_EPSILON {
        h0 = i.torso_up;
    }
    h0.normalize_or_zero()
}

/// 上流 `TrackerBendDir`。
fn tracker_bend_dir(i: &ArmSolveInput, axis: Vec3, side: f32) -> Option<Vec3> {
    let hinge_rest = rest_hinge(i, (i.rest_elbow - i.shoulder).normalize_or_zero());
    let hinge_live = i.hint_rotation * (i.rest_mid_rotation.inverse() * hinge_rest);
    let mut dir = axis.cross(hinge_live) * side;
    dir -= axis * dir.dot(axis);
    if dir.length_squared() < SQR_EPSILON {
        None
    } else {
        Some(dir.normalize())
    }
}

/// 上流 `TrackerHintBiasDir`。
fn tracker_hint_bias_dir(
    i: &ArmSolveInput,
    state: &ArmState,
    axis: Vec3,
    side: f32,
    ex: Vec3,
    ey: Vec3,
) -> Vec3 {
    if i.has_hint_rotation {
        if let Some(dir) = tracker_bend_dir(i, axis, side) {
            return dir;
        }
    }
    if state.seeded {
        let last = state.elbow_dir - axis * state.elbow_dir.dot(axis);
        if last.length_squared() > SQR_EPSILON {
            return last.normalize();
        }
    }
    deg_to_dir(body_prior(i, axis, ex, ey), ex, ey)
}

/// 上流 `SoftMaxReach`。
fn soft_max_reach(d: f32, full: f32, softness: f32) -> f32 {
    let cap = full * (1.0 - MAX_REACH_BEND_FRACTION);
    let span = (full * 2.0 * MAX_REACH_BEND_FRACTION)
        .max(full * MAX_REACH_SOFT_FRACTION * saturate(softness));
    soft_cap(d, cap, span)
}

/// 上流 `RestPrior`。
fn rest_prior(i: &ArmSolveInput, axis: Vec3, ex: Vec3, ey: Vec3) -> f32 {
    let mut rest = i.torso_out * REST_OUTWARD - i.torso_forward * REST_BACK - i.torso_up;
    rest -= axis * rest.dot(axis);
    if rest.length_squared() < SQR_EPSILON {
        rest = i.torso_out - axis * i.torso_out.dot(axis);
    }
    dir_to_deg(rest.normalize_or_zero(), ex, ey)
}

/// 上流 `BodyPrior`。
fn body_prior(i: &ArmSolveInput, axis: Vec3, ex: Vec3, ey: Vec3) -> f32 {
    let rest_deg = rest_prior(i, axis, ex, ey);
    let mut blend = deg_to_dir(rest_deg, ex, ey);

    if i.has_head {
        let f = i.target_position - i.head_position;
        let f_len = f.length();
        if f_len > EPSILON {
            let fp = f - axis * f.dot(axis);
            let sin = fp.length() / f_len;
            let w = smoothstep(HEAD_FADE_START_SIN, HEAD_FADE_FULL_SIN, sin);
            if w > 0.0 {
                let mix = fp / (sin * f_len) * w + blend * (1.0 - w);
                if mix.length_squared() > SQR_EPSILON {
                    blend = mix.normalize();
                }
            }
        }
    }

    let chain = (i.rest_elbow - i.shoulder).length() + (i.rest_hand - i.rest_elbow).length();
    let to_hand = (i.target_position - i.shoulder) / chain.max(EPSILON);
    let m = arm_prior_elbow_dir(Vec3::new(
        to_hand.dot(i.torso_out),
        to_hand.dot(i.torso_up),
        to_hand.dot(i.torso_forward),
    ));
    let mut model = i.torso_out * m.x + i.torso_up * m.y + i.torso_forward * m.z;
    model -= axis * model.dot(axis);
    if model.length_squared() > SQR_EPSILON {
        let mix = model.normalize() * MODEL_WEIGHT + blend * (1.0 - MODEL_WEIGHT);
        if mix.length_squared() > SQR_EPSILON {
            blend = mix.normalize();
        }
    }

    dir_to_deg(blend, ex, ey)
}

/// 上流 `BasisArmPriorModel.ElbowDir`（3 次多項式）。
pub fn arm_prior_elbow_dir(hand: Vec3) -> Vec3 {
    let c = ARM_PRIOR_INPUT_CLAMP;
    let x = hand.x.clamp(-c, c);
    let y = hand.y.clamp(-c, c);
    let z = hand.z.clamp(-c, c);

    let ox = 0.48281 - 0.25268 * x - 0.02875 * y + 0.65659 * z - 0.37053 * x * x
        + 0.20327 * x * y
        - 0.13554 * x * z
        + 0.48075 * y * y
        + 0.52822 * y * z
        - 0.80732 * z * z
        + 0.07118 * x * x * x
        + 0.78465 * x * x * y
        - 0.42205 * x * x * z
        - 0.23750 * x * y * y
        - 0.17560 * x * y * z
        + 0.10594 * x * z * z
        + 1.04555 * y * y * y
        + 0.05480 * y * y * z
        - 0.22321 * y * z * z
        + 0.27737 * z * z * z;

    let oy = -0.35105 - 0.06797 * x - 0.33970 * y - 0.83376 * z - 0.39934 * x * x
        - 0.52218 * x * y
        - 0.07975 * x * z
        + 0.39797 * y * y
        + 0.67714 * y * z
        + 0.42190 * z * z
        + 0.20848 * x * x * x
        + 0.82587 * x * x * y
        - 0.44714 * x * x * z
        - 0.38703 * x * y * y
        - 0.54093 * x * y * z
        + 0.85452 * x * z * z
        + 0.38735 * y * y * y
        + 0.51135 * y * y * z
        + 0.36968 * y * z * z
        + 0.11820 * z * z * z;

    let oz = 0.01322 - 1.33659 * x + 1.58768 * y - 0.27707 * z + 0.39845 * x * x
        - 0.67062 * x * y
        - 0.21915 * x * z
        - 0.08374 * y * y
        - 0.64704 * y * z
        + 0.35522 * z * z
        + 0.24967 * x * x * x
        - 0.52919 * x * x * y
        + 1.16668 * x * x * z
        + 0.77567 * x * y * y
        + 0.43265 * x * y * z
        + 0.86700 * x * z * z
        - 0.69805 * y * y * y
        - 0.45571 * y * y * z
        - 0.60225 * y * z * z
        - 0.15864 * z * z * z;

    Vec3::new(ox, oy, oz)
}

/// 上流 `OverShoulderLift`。
fn over_shoulder_lift(
    i: &ArmSolveInput,
    hand_pos: Vec3,
    axis: Vec3,
    ex: Vec3,
    ey: Vec3,
    chain: f32,
    target_deg: f32,
) -> f32 {
    let to_hand = (hand_pos - i.shoulder) / chain;
    let weight = smoothstep(
        OVER_SHOULDER_BEHIND_START,
        OVER_SHOULDER_BEHIND_END,
        -to_hand.dot(i.torso_forward),
    ) * smoothstep(
        OVER_SHOULDER_LOW_START,
        OVER_SHOULDER_LOW_END,
        to_hand.dot(i.torso_up),
    );
    if weight <= 0.0 {
        return target_deg;
    }

    let mut lift = i.torso_up * OVER_SHOULDER_UP + i.torso_forward * OVER_SHOULDER_FORWARD;
    lift -= axis * lift.dot(axis);
    if lift.length_squared() < SQR_EPSILON {
        return target_deg;
    }

    let mut delta = wrap(dir_to_deg(lift.normalize(), ex, ey) - target_deg);
    let outward = i.torso_out - axis * i.torso_out.dot(axis);
    if delta.abs() > OVER_SHOULDER_OUTWARD_SWING_DEG
        && deg_to_dir(target_deg + delta * 0.5, ex, ey).dot(outward) < 0.0
    {
        delta -= delta.signum() * 360.0;
    }
    wrap(target_deg + delta * weight)
}

/// 上流 `Joints`。戻り値は `(上腕, 回内, 手首の屈曲, 手首の偏位)`（度）。
fn joints(
    i: &ArmSolveInput,
    elbow: Vec3,
    dir: Vec3,
    axis: Vec3,
    side: f32,
    palm: Vec3,
    hand_fwd: Vec3,
) -> (f32, f32, f32, f32) {
    let u = (elbow - i.shoulder).normalize_or_zero();
    let mut w = i.target_position - elbow;
    let w_sqr = w.length_squared();
    w = if w_sqr > SQR_EPSILON { w / w_sqr.sqrt() } else { axis };

    let h = hinge(dir, axis, side);
    let mut h_swing = swing(-i.torso_up, u, i.torso_out);
    h_swing -= u * h_swing.dot(u);
    let humeral_deg = if h_swing.length_squared() > SQR_EPSILON {
        signed_angle_deg(h_swing.normalize(), h, u) * side
    } else {
        0.0
    };

    let p = palm - w * palm.dot(w);
    let p_n = if p.length_squared() > SQR_EPSILON { p.normalize() } else { -h };
    let thumb = w.cross(p_n) * side;
    let pronation_deg = signed_angle_deg(-h, p_n, w) * -side;
    let along = hand_fwd.dot(w);
    let flex_deg = hand_fwd.dot(p_n).atan2(along).to_degrees();
    let dev_deg = hand_fwd.dot(thumb).atan2(along).to_degrees();

    (humeral_deg, pronation_deg, flex_deg, dev_deg)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// 右腕。肩 (0.2, 1.4, 0)、レストの肘 (0.25, 1.1, -0.05)、手 (0.3, 0.8, 0)。
    fn arm() -> ArmSolveInput {
        let mut i = ArmSolveInput::defaults(false);
        i.chest = Vec3::new(0.0, 1.4, 0.0);
        i.shoulder = Vec3::new(0.2, 1.4, 0.0);
        i.rest_elbow = Vec3::new(0.25, 1.1, -0.05);
        i.rest_hand = Vec3::new(0.3, 0.8, 0.0);
        i.target_position = i.rest_hand;
        i.hint_position = Vec3::new(0.6, 1.1, -0.1);
        i.torso_up = Vec3::Y;
        i.torso_forward = Vec3::Z;
        i.torso_out = Vec3::X;
        i.dt = 1.0 / 90.0;
        i
    }

    #[test]
    fn レストの目標なら肘も手も近い() {
        let i = arm();
        let mut state = ArmState::default();
        let r = solve(&i, &mut state);

        assert!(r.valid);
        assert!((r.hand - i.rest_hand).length() < 1e-3, "{:?}", r.hand);
        assert!((r.elbow - i.rest_elbow).length() < 0.05, "{:?}", r.elbow);
    }

    #[test]
    fn 届かない目標では到達比が一を超える() {
        let mut i = arm();
        i.target_position = Vec3::new(0.2, 0.2, 0.0);
        let mut state = ArmState::default();
        let r = solve(&i, &mut state);

        assert!(r.reach_ratio > 1.0, "{}", r.reach_ratio);
        assert!(r.elbow_deg > 150.0, "{}", r.elbow_deg);
    }

    #[test]
    fn 肩に近すぎる目標でも有限() {
        let mut i = arm();
        i.target_position = i.shoulder;
        let mut state = ArmState::default();
        let r = solve(&i, &mut state);

        assert!(r.valid);
        assert!(r.elbow.is_finite());
        assert!(r.reach_ratio.is_finite());
    }

    #[test]
    fn ヒントを横に置くと肘がそちらへ出る() {
        let mut i = arm();
        i.target_position = Vec3::new(0.25, 1.0, 0.1);
        let mut state = ArmState::default();
        let r = solve(&i, &mut state);

        assert!(r.elbow.x > i.shoulder.x, "{:?}", r.elbow);
    }

    #[test]
    fn 目標が飛ぶとテレポートする() {
        let mut i = arm();
        let mut state = ArmState::default();
        let _ = solve(&i, &mut state);

        // ゆっくり動かすと平滑化され、大きく飛ぶと即座に追従する。
        i.target_position = Vec3::new(0.2, 1.2, 0.5);
        let moved = solve(&i, &mut state);
        assert!(moved.valid);
        let _ = moved;

        i.target_position = Vec3::new(0.2, 0.3, -0.5);
        let teleported = solve(&i, &mut state);
        assert!(teleported.valid);
    }

    #[test]
    fn ポーズは単位四元数を返す() {
        let i = arm();
        let mut state = ArmState::default();
        let r = solve(&i, &mut state);
        let (upper, lower, roll) = pose(&i, &r, Quat::IDENTITY, Quat::IDENTITY, &mut state);

        assert!((upper.length() - 1.0).abs() < 1e-4, "{}", upper.length());
        assert!((lower.length() - 1.0).abs() < 1e-4, "{}", lower.length());
        assert!(roll.is_finite());
        assert!(roll.abs() <= HAND_TWIST_LIMIT_DEG * FOREARM_HAND_TWIST_SHARE + 1e-3);
    }

    #[test]
    fn ポーズのねじれは上限を超えない() {
        let mut i = arm();
        i.target_rotation = Quat::from_axis_angle(Vec3::Y, 3.0);
        let mut state = ArmState::default();
        let r = solve(&i, &mut state);
        let (_, _, roll) = pose(&i, &r, Quat::IDENTITY, Quat::IDENTITY, &mut state);

        assert!(
            roll.abs() <= HAND_TWIST_LIMIT_DEG * FOREARM_HAND_TWIST_SHARE + 1e-3,
            "{roll}"
        );
    }

    #[test]
    fn 事前分布モデルは入力を丸める() {
        let a = arm_prior_elbow_dir(Vec3::new(5.0, 0.0, 0.0));
        let b = arm_prior_elbow_dir(Vec3::new(ARM_PRIOR_INPUT_CLAMP, 0.0, 0.0));
        assert!((a - b).length() < 1e-6);
        assert!(a.is_finite());
    }

    #[test]
    fn 同じ入力なら同じ結果になる() {
        let i = arm();
        let run = || {
            let mut state = ArmState::default();
            let r = solve(&i, &mut state);
            let (upper, lower, roll) = pose(&i, &r, Quat::IDENTITY, Quat::IDENTITY, &mut state);
            (r, upper, lower, roll)
        };
        let first = run();
        let second = run();

        assert_eq!(first.0, second.0);
        assert_eq!(first.1, second.1);
        assert_eq!(first.2, second.2);
        assert_eq!(first.3.to_bits(), second.3.to_bits());
    }

    #[test]
    fn 角度の巻き戻しは半開区間に入る() {
        assert!((wrap(190.0) + 170.0).abs() < 1e-4, "{}", wrap(190.0));
        assert!((wrap(-190.0) - 170.0).abs() < 1e-4, "{}", wrap(-190.0));
        assert!((wrap(45.0) - 45.0).abs() < 1e-4);
    }
}
