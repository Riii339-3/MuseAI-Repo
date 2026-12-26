//! 脚の 2 ボーン IK（U-17 / P2-2）。`BasisLegSolveCore.Solve` の移植。
//!
//! # 移植元
//!
//! * `BasisVR/Basis` @ `881ebff4e6dd`
//!   `Basis/Packages/com.basis.eeriemovement/Limbs/BasisLegSolveCore.cs`（356 行）
//! * 入出力の構造体は同 `Structs/BasisLimbStructs.cs`
//! * 数学ヘルパーは [`crate::math`]（`BasisIKMath` / `BasisTwistSolveCore` 相当）
//!
//! **MIT License, Copyright (c) 2026 Raliv and Gator Dragon Games**（`THIRD_PARTY_NOTICES.md`）。
//!
//! # 座標系
//!
//! 上流は Unity の左手系。本移植は右手系（glam）で一貫させ、式の形はそのまま写している。
//! **左右の鏡像性は実機合わせ（E4）で確認する**（`math::look_rotation` の注記も参照）。
//!
//! # 上流との違い（安全弁）
//!
//! * 曲げ軸が完全にゼロになる病的な入力では、上流はゼロ除算で壊れた四元数を作る。
//!   ここでは `+Y` を代用して有限値を返す（[`solve`] 内のコメント参照）。
//! * 上流が `default`（成分 0 の四元数）を入れる箇所は、意図を保つため
//!   明示的に `Quat::from_xyzw(0,0,0,0)` を使う（`Quat::IDENTITY` とは別物）。

use crate::math::{
    angle_deg, from_to_rotation, look_rotation, project_on_plane, saturate, signed_angle_rad,
    signed_twist_angle_deg, soft_cap, triangle_angle, twist_angle_rad, vector_slerp,
    MAX_REACH_SOFT_FRACTION, SQR_EPSILON,
};
use glam::{Quat, Vec3};

/// ひざの内角の下限（度）。これ以上曲げない。
pub const MIN_KNEE_INTERIOR_DEG: f32 = 20.0;
/// ひざの内角の上限（度）。これ以上伸ばさない。
pub const MAX_KNEE_INTERIOR_DEG: f32 = 176.0;
/// 前方への曲げの「柔らかい」上限（度）。
pub const KNEE_ANTERIOR_SOFT_DEG: f32 = 85.0;
/// 前方への曲げの「固い」上限（度）。
pub const KNEE_ANTERIOR_HARD_DEG: f32 = 89.5;
/// 上限の圧縮をはじめる角度（度）。
pub const KNEE_ANTERIOR_TAPER_START_DEG: f32 = 160.0;
/// すねのねじれの上限（度）。
pub const TRACKER_SHIN_ROLL_MAX_DEG: f32 = 45.0;
/// ヒントを膝の前方へ押し出す量（脚長に対する比）。
pub const KNEE_HINT_FORWARD: f32 = 0.75;
/// 足の振りが「十分」とみなす余弦。
pub const KNEE_HINT_FOOT_SWING_FULL: f32 = 0.5;
/// 足の振りが「無い」とみなす余弦。
pub const KNEE_HINT_FOOT_SWING_ZERO: f32 = 0.26;
/// 足の向きがヒントに「一致」とみなす余弦。
pub const KNEE_HINT_FOOT_AGREE_FULL: f32 = -0.34;
/// 足の向きがヒントに「一致しない」とみなす余弦。
pub const KNEE_HINT_FOOT_AGREE_ZERO: f32 = -0.94;
/// ヒンジ方向を信頼し始める比。
pub const KNEE_HINT_HINGE_FADE_START: f32 = 0.4;
/// ヒンジ方向を完全に信頼する比。
pub const KNEE_HINT_HINGE_FADE_FULL: f32 = 0.6;
/// トラッカーの膝ヒントを押し出す量（脚長に対する比）。
pub const KNEE_TRACKER_HINT_BIAS: f32 = 0.06;
/// 太もものねじれを股関節と膝で分ける割合（膝側）。
pub const THIGH_TWIST_SHARE: f32 = 0.25;

/// レストの曲げ軸と解剖学的な曲げ軸が「同じ向き」とみなす余弦。
const REST_BEND_AGREE_COS: f32 = 0.94;
/// 上流 `epsilon`。
const EPSILON: f32 = crate::math::EPSILON;

/// 脚の 1 本分の入力（上流 `BasisLegSolveInput`）。
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct LegSolveInput {
    /// 股関節（ルート）の位置。
    pub root: Vec3,
    /// 膝（中間）の位置。
    pub mid: Vec3,
    /// 足首（先端）の位置。
    pub tip: Vec3,
    /// 股関節の回転。
    pub root_rotation: Quat,
    /// 膝の回転。
    pub mid_rotation: Quat,
    /// 足首の目標位置。
    pub target_position: Vec3,
    /// 足首の目標回転。
    pub target_rotation: Quat,
    /// 膝ヒントの位置。
    pub hint_position: Vec3,
    /// 膝ヒントの重み。
    pub hint_weight: f32,
    /// 到達の柔らかさ（0〜1）。
    pub reach_softness: f32,
    /// 目標回転に掛ける補正。
    pub target_offset: Quat,
    /// レスト時の曲げ軸（膝が曲がる向き）。
    pub bend_normal: Vec3,
    /// 前方向の法線（膝が前に出る向き）。
    pub anterior_normal: Vec3,
    /// 膝トラッカーの回転。
    pub hint_rotation: Quat,
    /// ヒントがトラッカー由来か。
    pub hint_is_tracker: bool,
    /// `hint_rotation` が有効か。
    pub has_hint_rotation: bool,
    /// 足の回転。
    pub foot_rotation: Quat,
    /// 体の上方向。
    pub up: Vec3,
    /// 骨盤の前方向。
    pub hips_forward: Vec3,
    /// 骨盤の右方向。
    pub hips_right: Vec3,
    /// 体の座標系が有効か。
    pub has_body_frame: bool,
}

impl Default for LegSolveInput {
    fn default() -> Self {
        Self {
            root: Vec3::ZERO,
            mid: Vec3::ZERO,
            tip: Vec3::ZERO,
            root_rotation: Quat::IDENTITY,
            mid_rotation: Quat::IDENTITY,
            target_position: Vec3::ZERO,
            target_rotation: Quat::IDENTITY,
            hint_position: Vec3::ZERO,
            hint_weight: 0.0,
            reach_softness: 0.0,
            target_offset: Quat::IDENTITY,
            bend_normal: Vec3::new(0.0, 0.0, 1.0),
            anterior_normal: Vec3::ZERO,
            hint_rotation: Quat::IDENTITY,
            hint_is_tracker: false,
            has_hint_rotation: false,
            foot_rotation: Quat::IDENTITY,
            up: Vec3::Y,
            hips_forward: Vec3::Z,
            hips_right: Vec3::X,
            has_body_frame: false,
        }
    }
}

/// 脚の 1 本分の結果（上流 `BasisLegSolveResult`）。
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct LegSolveResult {
    /// 実際に使った膝ヒントの位置。
    pub hint_position: Vec3,
    /// 膝の向き（極ベクトル）。
    pub pole_dir: Vec3,
    /// 膝に加えた曲げ。
    pub mid_delta: Quat,
    /// 股関節に加えた回転。
    pub root_delta: Quat,
    /// ヒント合わせの回転。
    pub hint_delta: Quat,
    /// すねの追加ロール。
    pub mid_post_roll: Quat,
    /// 足首の回転。
    pub tip_rotation: Quat,
    /// ヒントを適用したか。
    pub hint_applied: bool,
    /// すねのロール（度）。
    pub shin_roll_deg: f32,
    /// 解いた膝の位置。
    pub knee_solved: Vec3,
    /// 解いた足首の位置。
    pub foot_solved: Vec3,
    /// 解いた股関節の回転。
    pub root_rotation_solved: Quat,
    /// 解いた膝の回転。
    pub mid_rotation_solved: Quat,
    /// 太もものねじれ取り。
    pub thigh_untwist: Quat,
    /// 上の区間の長さ（太もも）。
    pub upper_length: f32,
    /// 下の区間の長さ（すね）。
    pub lower_length: f32,
    /// 到達率（目標距離 / 最大到達）。
    pub reach_ratio: f32,
    /// ひざの内角（度）。
    pub knee_angle_deg: f32,
    /// 曲げ軸をどこから取ったか（上流の `AxisSource`）。
    pub axis_source: u8,
}

impl Default for LegSolveResult {
    fn default() -> Self {
        Self {
            hint_position: Vec3::ZERO,
            pole_dir: Vec3::ZERO,
            mid_delta: Quat::IDENTITY,
            root_delta: Quat::IDENTITY,
            hint_delta: Quat::IDENTITY,
            mid_post_roll: Quat::IDENTITY,
            tip_rotation: Quat::IDENTITY,
            hint_applied: false,
            shin_roll_deg: 0.0,
            knee_solved: Vec3::ZERO,
            foot_solved: Vec3::ZERO,
            root_rotation_solved: Quat::IDENTITY,
            mid_rotation_solved: Quat::IDENTITY,
            thigh_untwist: Quat::IDENTITY,
            upper_length: 0.0,
            lower_length: 0.0,
            reach_ratio: 0.0,
            knee_angle_deg: 0.0,
            axis_source: 0,
        }
    }
}

/// ひざの内角に合わせて「曲げてよい角度」を丸める（上流 `ClampKneeSwivelDeg`）。
pub fn clamp_knee_swivel_deg(swivel_deg: f32, soft_deg: f32, hard_deg: f32) -> f32 {
    let wrapped = swivel_deg - 360.0 * ((swivel_deg + 180.0) / 360.0).floor();
    let mag = if wrapped < 0.0 { -wrapped } else { wrapped };

    if !(mag >= 0.0) {
        return 0.0;
    }
    if !(mag > soft_deg) {
        return wrapped;
    }

    let max_excess = hard_deg - soft_deg;
    if !(max_excess > 0.0) {
        return if wrapped < 0.0 { -soft_deg } else { soft_deg };
    }

    let excess = mag - soft_deg;
    let mut compressed = soft_deg + max_excess * excess / (max_excess + excess);
    let taper_span = 180.0 - KNEE_ANTERIOR_TAPER_START_DEG;
    if mag > KNEE_ANTERIOR_TAPER_START_DEG && taper_span > 0.0 {
        let mut u = (mag - KNEE_ANTERIOR_TAPER_START_DEG) / taper_span;
        if u > 1.0 {
            u = 1.0;
        }
        compressed *= 1.0 - u * u * (3.0 - 2.0 * u);
    }

    if wrapped < 0.0 {
        -compressed
    } else {
        compressed
    }
}

/// 脚を 1 本解く（上流 `BasisLegSolveCore.Solve`）。
pub fn solve(i: &LegSolveInput) -> LegSolveResult {
    let mut r = LegSolveResult::default();

    // 上流 `default` の四元数は「成分 0」であり、単位四元数ではない。
    let hint_rotation = if i.has_hint_rotation {
        i.hint_rotation
    } else {
        Quat::from_xyzw(0.0, 0.0, 0.0, 0.0)
    };

    let a_position = i.root;
    let mut b_position = i.mid;
    let mut c_position = i.tip;
    let mut root_rot = i.root_rotation;
    let mut mid_rot = i.mid_rotation;
    let t_position = i.target_position;
    let t_rotation = i.target_rotation * i.target_offset;

    let ab = b_position - a_position;
    let bc = c_position - b_position;
    let mut ac = c_position - a_position;
    let ab_len = ab.length();
    let bc_len = bc.length();
    let ac_len = ac.length();
    let max_reach = ab_len + bc_len;

    let mut hint_position = i.hint_position;
    let mut hint_weight = i.hint_weight;

    // 膝トラッカーが無いときは、体の向きからヒントを作る。
    if !i.hint_is_tracker && i.has_body_frame {
        let mut leg_axis = t_position - a_position;
        let leg_len = leg_axis.length();
        leg_axis = if leg_len > EPSILON {
            leg_axis / leg_len
        } else {
            -i.up
        };

        let hips_perp = project_on_plane(i.hips_forward, leg_axis);
        let mut push_dir = if hips_perp.length_squared() > SQR_EPSILON {
            hips_perp.normalize()
        } else {
            i.hips_forward
        };
        let hinge_dir = leg_axis.cross(i.hips_right);
        let hinge_len = hinge_dir.length();
        if hinge_len > EPSILON {
            let mut hinge_trust = ((hinge_len - KNEE_HINT_HINGE_FADE_START)
                / (KNEE_HINT_HINGE_FADE_FULL - KNEE_HINT_HINGE_FADE_START))
                .clamp(0.0, 1.0);
            hinge_trust = hinge_trust * hinge_trust * (3.0 - 2.0 * hinge_trust);
            push_dir = vector_slerp(push_dir, hinge_dir / hinge_len, hinge_trust).normalize_or_zero();
        }

        let leg_up = -leg_axis;
        let foot_offset = i.foot_rotation * look_rotation(push_dir, leg_up).inverse();
        let foot_twist = twist_angle_rad(foot_offset, leg_up);
        let twist_sin = foot_offset.x * leg_up.x + foot_offset.y * leg_up.y + foot_offset.z * leg_up.z;
        let swing_cos = (twist_sin * twist_sin + foot_offset.w * foot_offset.w).sqrt();
        let mut swing_trust = ((swing_cos - KNEE_HINT_FOOT_SWING_ZERO)
            / (KNEE_HINT_FOOT_SWING_FULL - KNEE_HINT_FOOT_SWING_ZERO))
            .clamp(0.0, 1.0);
        swing_trust = swing_trust * swing_trust * (3.0 - 2.0 * swing_trust);
        let agree = ((foot_twist.cos() - KNEE_HINT_FOOT_AGREE_ZERO)
            / (KNEE_HINT_FOOT_AGREE_FULL - KNEE_HINT_FOOT_AGREE_ZERO))
            .clamp(0.0, 1.0);
        let foot_trust = swing_trust * agree * agree * (3.0 - 2.0 * agree);
        push_dir = (Quat::from_axis_angle(leg_up, foot_twist * foot_trust) * push_dir).normalize_or_zero();

        // 脚の線の上、膝の高さから前方へ押し出す。
        let knee_frac = if max_reach > EPSILON {
            ab_len / max_reach
        } else {
            0.5
        };
        hint_position =
            a_position + leg_axis * (leg_len * knee_frac) + push_dir * (max_reach * KNEE_HINT_FORWARD);
        hint_weight = 1.0;
    }

    // 伸びきりではトラッカーの膝が脚の線に乗って向きが定まらない。曲げ方向を一定量押し出す。
    if i.hint_is_tracker && hint_weight > 0.0 {
        if let Some(tracker_bend_dir) = tracker_bend_dir(i, t_position - a_position) {
            hint_position += tracker_bend_dir * (KNEE_TRACKER_HINT_BIAS * max_reach);
        }
    }

    let has_hint = hint_weight > 0.0;
    let old_abc_angle = triangle_angle(ac_len, ab_len, bc_len);
    let at_corrected = t_position - a_position;
    let mut at_corrected_len = at_corrected.length();
    let min_flex_reach = min_flexion_reach(ab_len, bc_len);
    if at_corrected_len < min_flex_reach {
        at_corrected_len = min_flex_reach;
    }

    let max_ext_reach = max_extension_reach(ab_len, bc_len);
    at_corrected_len = soft_cap(
        at_corrected_len,
        max_ext_reach,
        max_ext_reach * MAX_REACH_SOFT_FRACTION * saturate(i.reach_softness),
    );

    let new_abc_angle = triangle_angle(at_corrected_len, ab_len, bc_len);
    let mut axis_source: u8 = 0;
    let rest_axis = ab.cross(bc);
    let mut bend_axis = rest_axis;
    let ab_n = if ab_len > EPSILON { ab / ab_len } else { Vec3::ZERO };
    let anat_axis = i.bend_normal - ab_n * i.bend_normal.dot(ab_n);
    let rest_bend = rest_axis.length_squared() >= SQR_EPSILON;
    let anatomical = ab_len > EPSILON
        && anat_axis.length_squared() > SQR_EPSILON
        && (!rest_bend
            || rest_axis.normalize_or_zero().dot(anat_axis.normalize_or_zero()) < REST_BEND_AGREE_COS);
    if anatomical {
        bend_axis = anat_axis;
        axis_source = 3;
    } else if !rest_bend {
        if has_hint {
            bend_axis = (hint_position - a_position).cross(bc);
            axis_source = 1;
        }
        if bend_axis.length_squared() < SQR_EPSILON {
            bend_axis = at_corrected.cross(bc);
            axis_source = 2;
        }
        if bend_axis.length_squared() < SQR_EPSILON {
            let bc_n = if bc_len > EPSILON { bc / bc_len } else { Vec3::ZERO };
            bend_axis = i.bend_normal - bc_n * i.bend_normal.dot(bc_n);
            axis_source = 3;
            if bend_axis.length_squared() < SQR_EPSILON {
                bend_axis = i.bend_normal;
            }
        }
    }

    bend_axis = bend_axis.normalize_or_zero();
    if bend_axis.length_squared() <= SQR_EPSILON {
        // 上流はここでゼロ軸のまま壊れた四元数を作る。落とさずに +Y で代用する（安全弁）。
        bend_axis = Vec3::Y;
    }

    let half = 0.5 * (old_abc_angle - new_abc_angle);
    let (sin_half, cos_half) = (half.sin(), half.cos());
    let mut delta_r = Quat::from_xyzw(
        bend_axis.x * sin_half,
        bend_axis.y * sin_half,
        bend_axis.z * sin_half,
        cos_half,
    );
    if anatomical {
        delta_r = Quat::from_axis_angle(bend_axis, std::f32::consts::PI - new_abc_angle);
        if rest_bend {
            delta_r = delta_r
                * Quat::from_axis_angle(rest_axis.normalize_or_zero(), old_abc_angle - std::f32::consts::PI);
        }
    }

    mid_rot = delta_r * mid_rot;
    c_position = b_position + delta_r * (c_position - b_position);
    ac = c_position - a_position;

    let mut root_delta = Quat::IDENTITY;
    if at_corrected_len > EPSILON {
        root_delta = from_to_rotation(ac, at_corrected);
        root_rot = root_delta * root_rot;
        b_position = a_position + root_delta * (b_position - a_position);
        c_position = a_position + root_delta * (c_position - a_position);
        mid_rot = root_delta * mid_rot;
    }

    let mut hint_r = Quat::IDENTITY;
    let mut hint_applied = false;
    let ac_final = c_position - a_position;
    let ac_final_sqr = ac_final.length_squared();
    if ac_final_sqr > SQR_EPSILON {
        let ac_norm = ac_final / ac_final_sqr.sqrt();
        let mut knee_dir = ac_norm.cross(root_delta * bend_axis);
        knee_dir -= ac_norm * knee_dir.dot(ac_norm);

        let mut bend_pole = ac_norm.cross(i.bend_normal);
        bend_pole -= ac_norm * bend_pole.dot(ac_norm);
        let has_bend_pole = bend_pole.length_squared() > SQR_EPSILON;
        let mut anterior_pole = bend_pole;
        let mut has_anterior_pole = has_bend_pole;
        if i.anterior_normal.length_squared() > SQR_EPSILON {
            let mut ap = ac_norm.cross(i.anterior_normal);
            ap -= ac_norm * ap.dot(ac_norm);
            if ap.length_squared() > SQR_EPSILON {
                anterior_pole = ap;
                has_anterior_pole = true;
            }
        }

        let mut pole = bend_pole;
        if has_hint {
            let ah = hint_position - a_position;
            let ah_proj = ah - ac_norm * ah.dot(ac_norm);
            if ah_proj.length_squared() > SQR_EPSILON {
                pole = ah_proj;
            }
        }
        pole -= ac_norm * pole.dot(ac_norm);

        pole = guard_pole_anterior(pole, anterior_pole, ac_norm, has_anterior_pole, &mut axis_source);
        if pole.length_squared() > SQR_EPSILON {
            r.pole_dir = pole.normalize();
        }

        let weight = if has_hint { hint_weight } else { 1.0 };

        if weight > 0.0
            && knee_dir.length_squared() > SQR_EPSILON
            && pole.length_squared() > SQR_EPSILON
        {
            let swivel = scale_swivel(signed_angle_rad(knee_dir, pole, ac_norm), weight);
            hint_r = Quat::from_axis_angle(ac_norm, swivel);

            root_rot = hint_r * root_rot;
            b_position = a_position + hint_r * (b_position - a_position);
            c_position = a_position + hint_r * (c_position - a_position);
            mid_rot = hint_r * mid_rot;
            hint_applied = has_hint;
        }
    }

    // トラッカーの回転から、すねのロールを上限つきで取り込む。
    let hint_rot_sqr = hint_rotation.length_squared();
    if i.hint_is_tracker && hint_rot_sqr > 0.5 {
        let shin_roll = c_position - b_position;
        if shin_roll.length_squared() > SQR_EPSILON {
            let shin_roll_n = shin_roll.normalize();
            let roll = twist_angle_rad(hint_rotation * mid_rot.inverse(), shin_roll_n);
            let mut roll_abs = roll.abs();
            let roll_cap = TRACKER_SHIN_ROLL_MAX_DEG.to_radians();
            if roll_abs > roll_cap {
                roll_abs = roll_cap;
            }
            if roll_abs > 1e-6 {
                let roll_signed = if roll < 0.0 { -roll_abs } else { roll_abs };
                r.mid_post_roll = Quat::from_axis_angle(shin_roll_n, roll_signed);
                mid_rot = r.mid_post_roll * mid_rot;
                r.shin_roll_deg = roll_signed.to_degrees();
            }
        }
    }

    // 太もものねじれを股関節と膝で分ける。
    r.thigh_untwist = Quat::IDENTITY;
    let thigh_rest = i.mid - i.root;
    let thigh_now = b_position - a_position;
    if THIGH_TWIST_SHARE < 1.0
        && thigh_rest.length_squared() > SQR_EPSILON
        && thigh_now.length_squared() > SQR_EPSILON
    {
        let thigh_n = thigh_now.normalize();
        let swing_only = from_to_rotation(thigh_rest, thigh_now) * i.root_rotation;
        let thigh_twist_deg = signed_twist_angle_deg(root_rot * swing_only.inverse(), thigh_n);
        let remove_deg = thigh_twist_deg * (1.0 - THIGH_TWIST_SHARE);
        if remove_deg > 0.001 || remove_deg < -0.001 {
            r.thigh_untwist = Quat::from_axis_angle(thigh_n, (-remove_deg).to_radians());
            root_rot = r.thigh_untwist * root_rot;
        }
    }

    r.hint_position = hint_position;
    r.mid_delta = delta_r;
    r.root_delta = root_delta;
    r.hint_delta = hint_r;
    r.tip_rotation = t_rotation;
    r.hint_applied = hint_applied;

    r.knee_solved = b_position;
    r.foot_solved = c_position;
    r.root_rotation_solved = root_rot;
    r.mid_rotation_solved = mid_rot;

    r.upper_length = ab_len;
    r.lower_length = bc_len;
    r.reach_ratio = if max_reach > EPSILON {
        at_corrected_len / max_reach
    } else {
        0.0
    };
    r.knee_angle_deg = angle_deg(a_position - b_position, c_position - b_position);
    r.axis_source = axis_source;
    r
}

/// 膝トラッカーの回転が示す曲げ方向（脚の軸に直交する成分）。
fn tracker_bend_dir(i: &LegSolveInput, axis: Vec3) -> Option<Vec3> {
    let axis_sqr = axis.length_squared();
    if axis_sqr < SQR_EPSILON {
        return None;
    }
    let axis = axis / axis_sqr.sqrt();
    let hinge = if i.has_hint_rotation {
        i.hint_rotation * (i.mid_rotation.inverse() * i.bend_normal)
    } else {
        i.bend_normal
    };
    let mut dir = axis.cross(hinge);
    dir -= axis * dir.dot(axis);
    let dir_sqr = dir.length_squared();
    if dir_sqr < SQR_EPSILON {
        return None;
    }
    Some(dir / dir_sqr.sqrt())
}

/// 前方への曲げを上限内に収める（上流 `GuardPoleAnterior`）。
fn guard_pole_anterior(
    pole: Vec3,
    anterior_pole: Vec3,
    ac_norm: Vec3,
    has_anterior_pole: bool,
    axis_source: &mut u8,
) -> Vec3 {
    if !has_anterior_pole || !(pole.length_squared() > SQR_EPSILON) {
        return pole;
    }

    let anterior = anterior_pole.normalize();
    let pole_deg = signed_angle_rad(anterior, pole, ac_norm).to_degrees();
    let guarded_deg = clamp_knee_swivel_deg(pole_deg, KNEE_ANTERIOR_SOFT_DEG, KNEE_ANTERIOR_HARD_DEG);

    if guarded_deg != pole_deg {
        *axis_source = 5;
        return Quat::from_axis_angle(ac_norm, guarded_deg.to_radians()) * anterior;
    }

    pole
}

/// 重みに応じて回転角を弱める（上流 `ScaleSwivel`）。
fn scale_swivel(radians: f32, weight: f32) -> f32 {
    if weight >= 1.0 {
        return radians;
    }
    if !(weight > 0.0) {
        return 0.0;
    }
    2.0 * (weight * (0.5 * radians).tan()).atan()
}

/// 曲げたときに届く最短距離（上流 `MinFlexionReach`）。
fn min_flexion_reach(upper: f32, lower: f32) -> f32 {
    let c = MIN_KNEE_INTERIOR_DEG.to_radians().cos();
    let d2 = upper * upper + lower * lower - 2.0 * upper * lower * c;
    if d2 > 0.0 {
        d2.sqrt()
    } else {
        0.0
    }
}

/// 伸ばしたときに届く最大距離（上流 `MaxExtensionReach`）。
fn max_extension_reach(upper: f32, lower: f32) -> f32 {
    let c = MAX_KNEE_INTERIOR_DEG.to_radians().cos();
    let d2 = upper * upper + lower * lower - 2.0 * upper * lower * c;
    if d2 > 0.0 {
        d2.sqrt()
    } else {
        0.0
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// 太もも 0.45、すね 0.45 の左脚。膝は前方（+Z）へ曲がっている。
    ///
    /// `bend_normal` は**ヒンジ軸**（上流のコメントで「レストのヒンジ = 骨盤の左右軸」）なので X。
    fn leg() -> LegSolveInput {
        LegSolveInput {
            root: Vec3::ZERO,
            mid: Vec3::new(0.0, -0.45, 0.05),
            tip: Vec3::new(0.0, -0.9, 0.0),
            target_position: Vec3::new(0.0, -0.9, 0.0),
            reach_softness: 0.0,
            bend_normal: Vec3::X,
            anterior_normal: Vec3::X,
            hint_position: Vec3::new(0.0, -0.45, 0.4),
            hint_weight: 1.0,
            has_body_frame: false,
            ..LegSolveInput::default()
        }
    }

    #[test]
    fn 目標がレストなら膝も足もほぼ動かない() {
        let input = leg();
        let result = solve(&input);

        assert!(
            (result.knee_solved - input.mid).length() < 1e-3,
            "{:?}",
            result.knee_solved
        );
        assert!(
            (result.foot_solved - input.tip).length() < 1e-3,
            "{:?}",
            result.foot_solved
        );
    }

    #[test]
    fn 届かない目標では伸びきりで止まる() {
        let mut input = leg();
        input.target_position = Vec3::new(0.0, -5.0, 0.0);
        let result = solve(&input);

        assert!(result.reach_ratio <= 1.0001, "{}", result.reach_ratio);
        // 伸ばしても内角の上限（176 度）を超えない。
        assert!(
            result.knee_angle_deg <= MAX_KNEE_INTERIOR_DEG + 0.5,
            "{}",
            result.knee_angle_deg
        );
    }

    #[test]
    fn 近すぎる目標でも下限まで曲げる() {
        let mut input = leg();
        input.target_position = Vec3::new(0.0, -0.05, 0.0);
        let result = solve(&input);

        assert!(
            result.knee_angle_deg >= MIN_KNEE_INTERIOR_DEG - 0.5,
            "{}",
            result.knee_angle_deg
        );
    }

    #[test]
    fn ヒントの向きに膝が寄る() {
        let mut input = leg();
        input.target_position = Vec3::new(0.0, -0.8, 0.0);

        input.hint_position = Vec3::new(0.0, -0.45, 2.0);
        let forward = solve(&input);
        assert!(forward.hint_applied);
        assert!(
            forward.knee_solved.z > 0.05,
            "膝が前方に来ていない: {:?}",
            forward.knee_solved
        );

        input.hint_position = Vec3::new(2.0, -0.45, 0.0);
        let sideways = solve(&input);
        assert!(
            sideways.knee_solved.x > 0.05,
            "膝が横に来ていない: {:?}",
            sideways.knee_solved
        );
    }

    #[test]
    fn 後方のヒントは前方向に丸められる() {
        // 膝は後ろに曲がらない（上流の `GuardPoleAnterior`）。
        let mut input = leg();
        input.target_position = Vec3::new(0.0, -0.8, 0.0);
        input.hint_position = Vec3::new(0.0, -0.45, -2.0);
        let result = solve(&input);

        assert!(
            result.knee_solved.z >= -0.02,
            "膝が後方へ曲がった: {:?}",
            result.knee_solved
        );
    }

    #[test]
    fn 長さゼロの脚でも有限の結果を返す() {
        let input = LegSolveInput {
            root: Vec3::ZERO,
            mid: Vec3::ZERO,
            tip: Vec3::ZERO,
            target_position: Vec3::new(0.0, -1.0, 0.0),
            hint_weight: 1.0,
            hint_position: Vec3::new(0.0, 0.0, 1.0),
            ..LegSolveInput::default()
        };
        let result = solve(&input);

        assert!(result.knee_solved.is_finite());
        assert!(result.foot_solved.is_finite());
        assert!(result.root_rotation_solved.is_finite());
        assert!(result.mid_rotation_solved.is_finite());
        assert!(result.reach_ratio.is_finite());
    }

    #[test]
    fn 体の向きから膝ヒントを作る() {
        let mut input = leg();
        input.hint_weight = 0.0;
        input.has_body_frame = true;
        input.up = Vec3::Y;
        input.hips_forward = Vec3::Z;
        input.hips_right = Vec3::X;
        input.target_position = Vec3::new(0.0, -0.85, 0.0);

        let result = solve(&input);
        // ヒント位置は股関節と足の間の高さ、脚の前方にある。
        assert!(result.hint_position.z > 0.0, "{:?}", result.hint_position);
        assert!(result.hint_applied);
    }

    #[test]
    fn すねのロールは上限を超えない() {
        let mut input = leg();
        input.hint_is_tracker = true;
        input.has_hint_rotation = true;
        input.hint_rotation = Quat::from_axis_angle(Vec3::new(0.0, 1.0, 0.0), 3.0);
        let result = solve(&input);

        assert!(
            result.shin_roll_deg.abs() <= TRACKER_SHIN_ROLL_MAX_DEG + 1e-3,
            "{}",
            result.shin_roll_deg
        );
    }

    #[test]
    fn 同じ入力なら同じ結果になる() {
        let input = leg();
        let first = solve(&input);
        let second = solve(&input);

        let bits = |r: &LegSolveResult| -> Vec<u32> {
            let mut out = Vec::new();
            for q in [
                r.mid_delta,
                r.root_delta,
                r.hint_delta,
                r.mid_post_roll,
                r.root_rotation_solved,
                r.mid_rotation_solved,
            ] {
                out.extend([q.x.to_bits(), q.y.to_bits(), q.z.to_bits(), q.w.to_bits()]);
            }
            for v in [r.knee_solved, r.foot_solved, r.pole_dir, r.hint_position] {
                out.extend([v.x.to_bits(), v.y.to_bits(), v.z.to_bits()]);
            }
            out
        };
        assert_eq!(bits(&first), bits(&second));
    }

    #[test]
    fn ひざの内角の丸めは単調で対称() {
        assert!((clamp_knee_swivel_deg(30.0, 85.0, 89.5) - 30.0).abs() < 1e-6);
        assert!((clamp_knee_swivel_deg(-30.0, 85.0, 89.5) + 30.0).abs() < 1e-6);

        let over = clamp_knee_swivel_deg(120.0, 85.0, 89.5);
        assert!(over > 85.0 && over <= 89.5, "{over}");

        // 180 度付近はテーパで 0 に落ちる。
        let near_half = clamp_knee_swivel_deg(179.0, 85.0, 89.5);
        assert!(near_half.abs() < 1.0, "{near_half}");
    }
}
