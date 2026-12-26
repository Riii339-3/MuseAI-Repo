//! 肩のソルバ（U-17 / P2-2）。`BasisShoulderSolveCore.Solve` の移植。
//!
//! # 移植元
//!
//! * `BasisVR/Basis` @ `881ebff4e6dd`
//!   `Basis/Packages/com.basis.eeriemovement/Limbs/BasisArmSolveCore.cs` の
//!   `BasisShoulderSolveCore`（約 90 行）と `BasisShoulderBlendCore`（5 行）
//! * 入出力の構造体は同 `Structs/BasisLimbStructs.cs`
//!
//! **MIT License, Copyright (c) 2026 Raliv and Gator Dragon Games**（`THIRD_PARTY_NOTICES.md`）。
//!
//! 腕を上げると鎖骨が上がり（elevation）、前に伸ばすと肩が前に出る（protraction）。
//! 手を肩へ寄せると肩がすくむ（shrug）。**状態を持たない**ので、毎フレームそのまま呼べる。
//! 滑らかにするのは呼び出し側（[`blend_step`] / [`blend_rotation`]）。

use crate::math::{angle_deg, from_to_rotation, saturate, smoothstep, SQR_EPSILON};
use glam::{Quat, Vec3};

/// 腕を上げ始める角度（度）。
pub const ELEVATION_START_DEG: f32 = 80.0;
/// 腕を上げきる角度（度）。
pub const ELEVATION_END_DEG: f32 = 180.0;
/// 肩の上がり量の上限（度）。
pub const ELEVATION_MAX_DEG: f32 = 45.0;
/// 肩を引く動きを始める角度（度）。
pub const RETRACTION_START_DEG: f32 = 70.0;
/// 肩を引く量の傾き。
pub const RETRACTION_SLOPE: f32 = -0.22;
/// 肩を引く量の切片。
pub const RETRACTION_INTERCEPT: f32 = 15.4;
/// 肩を引く量の配分。
pub const RETRACTION_SHARE: f32 = 0.5;
/// 前に伸ばし始める比。
pub const FORWARD_REACH_START: f32 = 0.35;
/// 前に伸ばしきったときの肩の前出し（度）。
pub const FORWARD_REACH_FULL_DEG: f32 = 30.0;
/// 体の前を横切るときの肩の前出し（度）。
pub const CROSS_BODY_DEG: f32 = 20.0;
/// 後ろへ伸ばし始める比。
pub const BEHIND_START: f32 = 0.05;
/// 後ろへ伸ばしきる比。
pub const BEHIND_END: f32 = 0.8;
/// 後ろへ伸ばしたときの肩の引き（度）。
pub const BEHIND_FULL_DEG: f32 = 17.5;
/// 後ろへ伸ばしたときの肩のひねり（度）。
pub const BEHIND_TWIST_DEG: f32 = 20.0;
/// 肩の可動上限（度）。
pub const MAX_ELBOW_DEG: f32 = 90.0;
/// 頭へ手を伸ばすときの前出し（度）。
pub const HEAD_REACH_PROTRACT_DEG: f32 = 15.0;
/// 頭への伸ばしを始める上がり比。
pub const HEAD_REACH_UP_START: f32 = 0.1;
/// 頭への伸ばしが効ききる上がり比。
pub const HEAD_REACH_UP_END: f32 = 0.6;
/// 頭への伸ばしを始める内側比。
pub const HEAD_REACH_IN_START: f32 = -0.25;
/// 頭への伸ばしが効ききる内側比。
pub const HEAD_REACH_IN_END: f32 = 0.25;
/// すくみを始める近さ。
pub const SHRUG_SQUEEZE_START: f32 = 0.02;
/// すくみが最大になる近さ。
pub const SHRUG_SQUEEZE_FULL: f32 = 0.3;
/// すくみの上限（度）。
pub const SHRUG_MAX_DEG: f32 = 30.0;
/// 手のひらが上を向いたとみなす比。
pub const UPSIDE_DOWN_FULL: f32 = 0.9;
/// 逆さまのときに早めに上げる角度（度）。
pub const UPSIDE_DOWN_EARLY_DEG: f32 = 40.0;
/// 逆さま補正が効き始める到達比。
pub const UPSIDE_DOWN_NEAR_REACH: f32 = 0.3;
/// 逆さま補正が効き終わる到達比。
pub const UPSIDE_DOWN_FAR_REACH: f32 = 0.7;
/// 肩の補間の既定時間（秒）。
pub const DEFAULT_BLEND_TIME: f32 = 0.25;

const EPSILON: f32 = crate::math::EPSILON;

/// 肩の入力（上流 `BasisShoulderSolveInput`）。
#[derive(Debug, Clone, Copy, PartialEq, Default)]
pub struct ShoulderSolveInput {
    /// 肩の付け根。
    pub shoulder_pos: Vec3,
    /// 上腕の付け根（鎖骨の先）。
    pub upper_arm_pos: Vec3,
    /// 手の目標位置。
    pub hand_target_pos: Vec3,
    /// 体の上方向。
    pub torso_up: Vec3,
    /// 体の前方向。
    pub torso_forward: Vec3,
    /// 体の外側方向（左右）。
    pub torso_out: Vec3,
    /// 腕の長さ（肩から手まで）。
    pub arm_length: f32,
    /// 上がり量の倍率。
    pub elevation_factor: f32,
    /// 前出し量の倍率。
    pub protraction_factor: f32,
    /// 肘トラッカーがあるか。
    pub has_elbow: bool,
    /// 肘トラッカーの位置。
    pub elbow_pos: Vec3,
    /// 上腕の長さ（レスト）。
    pub upper_arm_length: f32,
    /// 手の甲が向く方向（不明ならゼロ）。
    pub hand_back: Vec3,
}

impl ShoulderSolveInput {
    /// 倍率 1 で作る（上流の既定に相当）。
    pub fn new(shoulder_pos: Vec3, upper_arm_pos: Vec3, hand_target_pos: Vec3) -> Self {
        Self {
            shoulder_pos,
            upper_arm_pos,
            hand_target_pos,
            torso_up: Vec3::Y,
            torso_forward: Vec3::Z,
            torso_out: Vec3::X,
            arm_length: 0.6,
            elevation_factor: 1.0,
            protraction_factor: 1.0,
            has_elbow: false,
            elbow_pos: Vec3::ZERO,
            upper_arm_length: 0.0,
            hand_back: Vec3::ZERO,
        }
    }
}

/// 肩の結果（上流 `BasisShoulderSolveResult`）。
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct ShoulderSolveResult {
    /// 肩を動かすか（偽なら [`delta`](Self::delta) を使ってはいけない）。
    pub apply: bool,
    /// 鎖骨に掛ける回転。
    pub delta: Quat,
    /// 上がり量（度）。
    pub elevation_deg: f32,
    /// 前出し量（度）。
    pub protraction_deg: f32,
    /// 腕の高さ（度。生の値）。
    pub humeral_elevation_deg: f32,
    /// 到達比。
    pub reach_ratio: f32,
    /// すくみ（度）。
    pub shrug_deg: f32,
}

impl Default for ShoulderSolveResult {
    fn default() -> Self {
        Self {
            apply: false,
            delta: Quat::IDENTITY,
            elevation_deg: 0.0,
            protraction_deg: 0.0,
            humeral_elevation_deg: 0.0,
            reach_ratio: 0.0,
            shrug_deg: 0.0,
        }
    }
}

/// 肩を 1 つ解く（上流 `BasisShoulderSolveCore.Solve`）。
pub fn solve(i: &ShoulderSolveInput) -> ShoulderSolveResult {
    let mut r = ShoulderSolveResult::default();

    let clavicle = i.upper_arm_pos - i.shoulder_pos;
    let to_hand = i.hand_target_pos - i.upper_arm_pos;
    let clav_len = clavicle.length();
    let arm_len = if i.arm_length > EPSILON {
        i.arm_length
    } else {
        EPSILON
    };
    let reach = to_hand.length();
    if clav_len < EPSILON || reach < EPSILON {
        return r;
    }

    // 前へ伸ばすと肩が前に出て、後ろへ引くと引ける。
    let forward = to_hand.dot(i.torso_forward) / arm_len;
    let medial = -to_hand.dot(i.torso_out) / arm_len;
    let mut prot = smoothstep(FORWARD_REACH_START, 1.0, forward) * FORWARD_REACH_FULL_DEG
        + saturate(medial) * CROSS_BODY_DEG;

    // 腕が上がると肩が上がる。肘トラッカーがあれば上腕の実際の向きを優先する。
    let to_elbow = i.elbow_pos - i.upper_arm_pos;
    let use_elbow = i.has_elbow && to_elbow.length_squared() > SQR_EPSILON;
    let dir = if use_elbow {
        to_elbow.normalize_or_zero()
    } else {
        to_hand / reach
    };
    let elevation = angle_deg(-i.torso_up, dir);
    let mut lift_start = ELEVATION_START_DEG;
    let mut shrug = 0.0f32;
    if use_elbow {
        // 肘が肩へ寄るほど肩をすくめる。
        if i.upper_arm_length > EPSILON {
            let squeeze = (i.upper_arm_length - to_elbow.length()) / i.upper_arm_length;
            shrug = SHRUG_MAX_DEG * smoothstep(SHRUG_SQUEEZE_START, SHRUG_SQUEEZE_FULL, squeeze);
        }
    } else if i.hand_back.length_squared() > SQR_EPSILON {
        // 手のひらが上を向いて肩に近いときは早めに上げる。
        let upside_down = smoothstep(0.0, UPSIDE_DOWN_FULL, -i.hand_back.normalize_or_zero().dot(i.torso_up));
        let near = 1.0 - smoothstep(UPSIDE_DOWN_NEAR_REACH, UPSIDE_DOWN_FAR_REACH, reach / arm_len);
        lift_start -= UPSIDE_DOWN_EARLY_DEG * upside_down * near;
    }

    // 腕の高さ由来の上げと、すくみの大きい方を使う（足し合わせない）。
    let mut elev = (ELEVATION_MAX_DEG * smoothstep(lift_start, ELEVATION_END_DEG, elevation)).max(shrug);
    let behind = smoothstep(BEHIND_START, BEHIND_END, -forward);
    prot -= behind * BEHIND_FULL_DEG;

    let raised_up = to_hand.dot(i.torso_up) / arm_len;
    let head_reach = smoothstep(HEAD_REACH_UP_START, HEAD_REACH_UP_END, raised_up)
        * smoothstep(HEAD_REACH_IN_START, HEAD_REACH_IN_END, medial)
        * (1.0 - behind);
    prot += head_reach * HEAD_REACH_PROTRACT_DEG;

    // 高く上げるほど肩を後ろへ引く。
    if elevation > RETRACTION_START_DEG {
        prot += (RETRACTION_SLOPE * elevation + RETRACTION_INTERCEPT) * RETRACTION_SHARE;
    }

    elev = (elev * i.elevation_factor).clamp(-MAX_ELBOW_DEG, MAX_ELBOW_DEG);
    prot = (prot * i.protraction_factor).clamp(-MAX_ELBOW_DEG, MAX_ELBOW_DEG);
    let twist = (behind * BEHIND_TWIST_DEG).clamp(-MAX_ELBOW_DEG, MAX_ELBOW_DEG);

    let c0 = clavicle / clav_len;
    let mut up = i.torso_up - c0 * i.torso_up.dot(c0);
    let mut fwd = i.torso_forward - c0 * i.torso_forward.dot(c0);
    if up.length_squared() < SQR_EPSILON || fwd.length_squared() < SQR_EPSILON {
        return r;
    }
    up = up.normalize();
    fwd = fwd.normalize();

    let e = elev.to_radians();
    let p = prot.to_radians();
    let c1 = (c0 * e.cos() + up * e.sin()).normalize_or_zero();
    let c2 = (c1 * p.cos() + fwd * p.sin()).normalize_or_zero();
    r.delta = from_to_rotation(c0, c2);

    // 後ろへ伸ばしたときだけ、鎖骨の軸まわりに肩をひねる（上腕の位置は変えない）。
    if twist.abs() > EPSILON {
        let roll_axis = if up.cross(fwd).dot(c0) >= 0.0 { c2 } else { -c2 };
        r.delta = Quat::from_axis_angle(roll_axis, twist.to_radians()) * r.delta;
    }

    r.elevation_deg = elev;
    r.protraction_deg = prot;
    r.humeral_elevation_deg = elevation;
    r.shrug_deg = shrug;
    r.reach_ratio = reach / arm_len;
    r.apply = true;
    r
}

/// 上流 `BasisShoulderBlendCore.Step`（`MoveTowards`）。
pub fn blend_step(blend: f32, target: f32, dt: f32, blend_time: f32) -> f32 {
    if blend_time <= 0.0 {
        return target;
    }
    let step = dt.max(0.0) / blend_time;
    let delta = target - blend;
    if delta.abs() <= step {
        target
    } else if delta > 0.0 {
        blend + step
    } else {
        blend - step
    }
}

/// 上流 `BasisShoulderBlendCore.Blend`。
pub fn blend_rotation(fallback: Quat, tracked: Quat, blend: f32) -> Quat {
    if blend <= 0.0 {
        fallback
    } else if blend >= 1.0 {
        tracked
    } else {
        fallback.slerp(tracked, blend)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// 肩の付け根 (0.2, 1.4, 0)、上腕の付け根 (0.4, 1.4, 0)、腕の長さ 0.6。
    fn shoulder() -> ShoulderSolveInput {
        ShoulderSolveInput::new(
            Vec3::new(0.2, 1.4, 0.0),
            Vec3::new(0.4, 1.4, 0.0),
            Vec3::new(0.4, 0.8, 0.0),
        )
    }

    #[test]
    fn 腕を下げているときは肩が動かない() {
        let result = solve(&shoulder());
        assert!(result.apply);
        assert!(result.elevation_deg.abs() < 1e-3, "{}", result.elevation_deg);
        assert!(result.protraction_deg.abs() < 1e-3, "{}", result.protraction_deg);
    }

    #[test]
    fn 腕を上げると肩が上がる() {
        let mut input = shoulder();
        input.hand_target_pos = Vec3::new(0.4, 2.0, 0.0);
        let result = solve(&input);

        assert!(result.elevation_deg > 1.0, "{}", result.elevation_deg);
        assert!(result.elevation_deg <= MAX_ELBOW_DEG);
    }

    #[test]
    fn 前へ伸ばすと肩が前に出る() {
        let mut input = shoulder();
        input.hand_target_pos = Vec3::new(0.4, 1.3, 0.6);
        let result = solve(&input);

        assert!(result.protraction_deg > 1.0, "{}", result.protraction_deg);
    }

    #[test]
    fn 後ろへ引くと肩が引ける() {
        let mut input = shoulder();
        input.hand_target_pos = Vec3::new(0.4, 1.3, -0.6);
        let result = solve(&input);

        assert!(result.protraction_deg < -1.0, "{}", result.protraction_deg);
    }

    #[test]
    fn 肘トラッカーが近いと肩をすくめる() {
        let mut input = shoulder();
        input.has_elbow = true;
        input.upper_arm_length = 0.3;
        input.elbow_pos = input.upper_arm_pos + Vec3::new(0.0, -0.15, 0.0);
        input.hand_target_pos = Vec3::new(0.4, 1.1, 0.0);

        let result = solve(&input);
        assert!(result.shrug_deg > 0.0, "{}", result.shrug_deg);
        assert!(result.shrug_deg <= SHRUG_MAX_DEG);
    }

    #[test]
    fn 縮んだ鎖骨では何もしない() {
        let mut input = shoulder();
        input.upper_arm_pos = input.shoulder_pos;
        let result = solve(&input);

        assert!(!result.apply);
        assert_eq!(result.delta, Quat::IDENTITY);
    }

    #[test]
    fn 補間は移動量を超えない() {
        assert!((blend_step(0.0, 1.0, 0.05, 0.25) - 0.2).abs() < 1e-6);
        assert!((blend_step(0.9, 1.0, 0.05, 0.25) - 1.0).abs() < 1e-6);
        assert!((blend_step(0.3, 0.0, 0.05, 0.0) - 0.0).abs() < 1e-6);
    }

    #[test]
    fn 同じ入力なら同じ結果になる() {
        let input = shoulder();
        let first = solve(&input);
        let second = solve(&input);
        assert_eq!(first, second);
    }
}
