//! 脊椎 IK（U-17 / P2-3）。`RalivIKSpine.SolveSpine` の移植。
//!
//! # 移植元
//!
//! * `BasisVR/Basis` @ `881ebff4e6dd`
//!   `Basis/Packages/com.basis.eeriemovement/Spine/RalivIKSpine.cs`（420 行）
//! * `t` と `length` の作り方は `Spine/BasisEerieMovement.Spine.cs` の
//!   `InitalizeRalivSpineIK`（`index > 1` の区間だけを積む「hipless」長）
//! * `TwistAngleRad` は `Core/BasisLimbSolveCores.cs` の `BasisIKMath.TwistAngleRad`
//!
//! **MIT License, Copyright (c) 2026 Raliv and Gator Dragon Games**
//! 全文はリポジトリ直下の `THIRD_PARTY_NOTICES.md` を参照。
//!
//! # 忠実性について
//!
//! * 定数・分岐・演算順序は上流に合わせる（証跡 E2）。勝手に「良くしない」。
//! * 上流が**範囲外アクセスで落ちる入力**（胸ヒントを使うのにボーンが 4 本未満など）だけは、
//!   パニックさせずに**その機能を無効化**する。差異は [`solve`](SpineState::solve) の注記に書く。
//! * `BasisQuaternionExt.FromToRotation` は当該ファイルを特定できていないため、
//!   Unity の `Quaternion.FromToRotation` と同じ定義（最短回転。逆平行は直交軸まわり 180 度）で実装した。
//!   ここだけは上流の実装そのものを確認できていない（証跡 E1）。
//!
//! 角度の単位は上流に合わせ、**定数と中間計算は度**、四元数の生成時だけラジアンへ変換する。

use glam::{Quat, Vec3};

/// 脊椎チェーンの最大ボーン数（上流の `FixedList512Bytes<Vector3>` = 42 要素）。
pub const MAX_SPINE_BONES: usize = 42;

/// 上流 `BasisEerieMovement.epsilon`。
pub const EPSILON: f32 = 1e-5;
/// 上流 `BasisEerieMovement.sqrEpsilon`。
pub const SQR_EPSILON: f32 = 1e-8;

/// 上流 `RalivIKSpine.iterations`。
pub const ITERATIONS: u32 = 10;
/// 上流 `RalivIKSpine.curveIterations`。
pub const CURVE_ITERATIONS: u32 = 6;
/// 上流 `RalivIKSpine.curveNeckLook`。
pub const CURVE_NECK_LOOK: f32 = 0.35;
/// 上流 `RalivIKSpine.curveNeckTwist`。
pub const CURVE_NECK_TWIST: f32 = 0.5;
/// 上流 `RalivIKSpine.curveMaxStep`（度）。
pub const CURVE_MAX_STEP: f32 = 90.0;
/// 上流 `RalivIKSpine.curveTolerance`（度）。
pub const CURVE_TOLERANCE: f32 = 0.01;
/// 上流 `RalivIKSpine.curveLowerBias`。
pub const CURVE_LOWER_BIAS: f32 = 0.4;
/// 上流 `RalivIKSpine.chestMaxOffset`。
pub const CHEST_MAX_OFFSET: f32 = 0.2;
/// 上流 `RalivIKSpine.chestHorizontalWeight`。
pub const CHEST_HORIZONTAL_WEIGHT: f32 = 0.8;
/// 上流 `RalivIKSpine.chestBendFadeStart`（度）。
pub const CHEST_BEND_FADE_START: f32 = 20.0;
/// 上流 `RalivIKSpine.chestBendFadeEnd`（度）。
pub const CHEST_BEND_FADE_END: f32 = 60.0;
/// 上流 `t` の正規化で掛ける係数（`hipless / length * 0.8`）。
pub const T_NORMALIZE: f32 = 0.8;

/// 脊椎チェーンの不整合。上流が `SpineData = default` にして解くのを諦める条件に対応する。
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum SpineError {
    /// ボーンが 2 本未満（チェーンにならない）。
    TooFewBones { count: usize },
    /// [`MAX_SPINE_BONES`] を超えた。
    TooManyBones { count: usize },
    /// `positions` / `rotations` / `restPositions` / `restRotations` の要素数が揃っていない。
    LengthMismatch,
    /// レスト姿勢の長さが実質ゼロ（上流は `hipless <= epsilon` で解くのを諦める）。
    ZeroLength,
}

impl std::fmt::Display for SpineError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::TooFewBones { count } => write!(f, "脊椎のボーンが足りない（{count} < 2）"),
            Self::TooManyBones { count } => {
                write!(f, "脊椎のボーンが多すぎる（{count} > 上限 {MAX_SPINE_BONES}）")
            }
            Self::LengthMismatch => write!(f, "脊椎のレスト姿勢と作業姿勢の要素数が違う"),
            Self::ZeroLength => write!(f, "脊椎のレスト姿勢の長さがゼロ"),
        }
    }
}

impl std::error::Error for SpineError {}

/// 目標（トラッキングから来る値）。上流 `SpineData` の入力側。
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct SpineTargets {
    /// 股関節の目標位置。
    pub hip_target_position: Vec3,
    /// 股関節の目標回転。
    pub hip_target_rotation: Quat,
    /// 胸の目標位置（`chest_hint_weight > 0` のときだけ使う）。
    pub chest_target_position: Vec3,
    /// 胸の目標回転。
    pub chest_target_rotation: Quat,
    /// 頭の目標位置。
    pub head_target_position: Vec3,
    /// 頭の目標回転。**解いた後 `rotations[last]` はこれに一致する**。
    pub head_target_rotation: Quat,
    /// 胸の前方向（上流は `Vector3.forward` 固定）。
    pub chest_forward: Vec3,
    /// 胸ヒントの重み。0 なら胸を使わない。
    pub chest_hint_weight: f32,
    /// 胸のインデックス（上流は計算に使わず記録のみ）。
    pub chest_index: usize,
    /// 股関節-頭の距離をレスト距離に寄せるか。
    pub clamp_hip_distance: bool,
    /// 股関節位置を目標からどれだけ動かせるか（0 = 固定、1 = 自由）。
    pub hip_position_follow: f32,
    /// 股関節回転をどれだけ傾けられるか（0 = 固定、1 = 自由）。
    pub hip_rotation_follow: f32,
    /// 股関節と頭の間のボーンが頭のレスト形状をどれだけ取り込むか。
    pub head_follow: f32,
    /// 均等カーブ方式を使うか（上流は「hips がトラッキングされている」ときに真）。
    pub even_curve: bool,
    /// 首の向きの効き（上流は首があれば `curveNeckLook`、無ければ 0）。
    pub neck_look: f32,
}

impl SpineTargets {
    /// レスト姿勢をそのまま目標にしたもの（初期状態・テスト用）。
    pub fn from_rest(state: &SpineState) -> Self {
        let last = state.positions.len().saturating_sub(1);
        Self {
            hip_target_position: state.rest_positions.first().copied().unwrap_or(Vec3::ZERO),
            hip_target_rotation: state.rest_rotations.first().copied().unwrap_or(Quat::IDENTITY),
            chest_target_position: state.rest_positions.get(2).copied().unwrap_or(Vec3::ZERO),
            chest_target_rotation: state.rest_rotations.get(2).copied().unwrap_or(Quat::IDENTITY),
            head_target_position: state.rest_positions.get(last).copied().unwrap_or(Vec3::ZERO),
            head_target_rotation: state.rest_rotations.get(last).copied().unwrap_or(Quat::IDENTITY),
            chest_forward: Vec3::Z,
            chest_hint_weight: 0.0,
            chest_index: 2,
            clamp_hip_distance: false,
            hip_position_follow: 1.0,
            hip_rotation_follow: 1.0,
            head_follow: 1.0,
            even_curve: false,
            neck_look: 0.0,
        }
    }
}

/// 脊椎チェーンの状態。上流 `SpineData` の作業領域を含む。
///
/// `positions` / `rotations` は「解いた結果」であり、同時に次フレームの初期値でもある
/// （上流は毎フレーム `poseStream` から読み直す。ここでは呼び出し側が入れる）。
#[derive(Debug, Clone, PartialEq)]
pub struct SpineState {
    /// 作業中のワールド位置（`count` 個）。
    pub positions: Vec<Vec3>,
    /// 作業中のワールド回転（`count` 個）。
    pub rotations: Vec<Quat>,
    /// レスト時のワールド位置。
    pub rest_positions: Vec<Vec3>,
    /// レスト時のワールド回転。
    pub rest_rotations: Vec<Quat>,
    /// 股関節からの正規化距離（0〜0.8）。上流 `SpineData.t`。
    pub t: Vec<f32>,
    /// 頭を除いたレスト長（上流 `SpineData.length`）。
    pub length: f32,
    target_spine_positions: Vec<Vec3>,
    hip_target_aligned: Vec<Vec3>,
    head_target_aligned: Vec<Vec3>,
}

impl SpineState {
    /// レスト姿勢から作る。`t` と `length` は上流 `InitalizeRalivSpineIK` と同じ規則で求める
    /// （**股関節から最初の脊椎ボーンまでの区間は長さに含めない**）。
    pub fn from_rest(
        rest_positions: Vec<Vec3>,
        rest_rotations: Vec<Quat>,
    ) -> Result<Self, SpineError> {
        let count = rest_positions.len();
        if count < 2 {
            return Err(SpineError::TooFewBones { count });
        }
        if count > MAX_SPINE_BONES {
            return Err(SpineError::TooManyBones { count });
        }
        if rest_rotations.len() != count {
            return Err(SpineError::LengthMismatch);
        }

        let mut t = vec![0.0f32; count];
        let mut hipless = 0.0f32;
        for index in 0..count {
            if index > 1 {
                hipless += (rest_positions[index] - rest_positions[index - 1]).length();
            }
            t[index] = hipless;
        }
        if hipless <= EPSILON {
            return Err(SpineError::ZeroLength);
        }
        for value in &mut t {
            *value = *value / hipless * T_NORMALIZE;
        }

        Ok(Self {
            positions: rest_positions.clone(),
            rotations: rest_rotations.clone(),
            rest_positions,
            rest_rotations,
            t,
            length: hipless,
            target_spine_positions: vec![Vec3::ZERO; count],
            hip_target_aligned: vec![Vec3::ZERO; count],
            head_target_aligned: vec![Vec3::ZERO; count],
        })
    }

    /// ボーン数。
    pub fn count(&self) -> usize {
        self.positions.len()
    }

    /// 作業姿勢を外から入れ替える（要素数が一致しないときはエラー）。
    pub fn set_working_pose(
        &mut self,
        positions: &[Vec3],
        rotations: &[Quat],
    ) -> Result<(), SpineError> {
        if positions.len() != self.count() || rotations.len() != self.count() {
            return Err(SpineError::LengthMismatch);
        }
        self.positions.copy_from_slice(positions);
        self.rotations.copy_from_slice(rotations);
        Ok(())
    }

    /// 1 フレーム分を解く。上流 `RalivIKSpine.SolveSpine`。
    ///
    /// # 上流との違い（安全弁）
    ///
    /// 上流は胸ヒントを使うとき `positions[2]` / `positions[3]` を無条件に読むため、
    /// ボーンが 4 本未満だと例外になる。ここでは `chest_hint_weight > 0` でも
    /// **4 本未満なら胸ヒントを無効化**して続行する（落とさない）。
    pub fn solve(&mut self, targets: &SpineTargets) {
        let count = self.positions.len();
        if count < 2 {
            return;
        }
        let last = count - 1;
        let chest_active = targets.chest_hint_weight > 0.0 && count >= 4;

        let mut hip_target_position = targets.hip_target_position;
        let mut chest_target_position = targets.chest_target_position;

        // 1. 股関節-頭の距離をレスト距離に寄せる（頭が固定されているとき）。
        if targets.clamp_hip_distance {
            let hip_head_rest_distance = (self.rest_positions[last] - self.rest_positions[0]).length();
            let delta = hip_target_position - targets.head_target_position;
            if delta.length() > EPSILON {
                let head_to_hip = delta.normalize() * hip_head_rest_distance;
                hip_target_position =
                    hip_target_position.lerp(targets.head_target_position + head_to_hip, 0.5);
            }
        }

        // 2. 胸ターゲットを到達範囲へ。
        if chest_active {
            chest_target_position = self.clamp_chest_target_to_reach(
                hip_target_position,
                targets.head_target_position,
                chest_target_position,
            );
        }

        let hip_rotation_offset = targets.hip_target_rotation * self.rest_rotations[0].inverse();
        let head_rotation_offset = targets.head_target_rotation * self.rest_rotations[last].inverse();

        // 3. 目標となる脊椎カーブを作る。
        if targets.even_curve {
            self.build_even_curve(
                hip_target_position,
                targets.head_target_position,
                hip_rotation_offset,
                head_rotation_offset,
                targets.neck_look,
            );
            if chest_active {
                chest_target_position = self.limit_chest_target_to_curve(
                    hip_rotation_offset,
                    targets.chest_target_rotation,
                    chest_target_position,
                );
            }
        } else {
            self.build_blended_targets(targets, hip_target_position);
        }

        // 4. 位置を解き、回転を組み直す。
        if targets.even_curve && !chest_active {
            // 均等カーブはカーブそのものが答え。回転だけレストを掛けて確定する。
            self.positions.copy_from_slice(&self.target_spine_positions);
            for index in 0..last {
                self.rotations[index] = self.rotations[index] * self.rest_rotations[index];
            }
        } else {
            self.solve_soft_fabrik(chest_active, chest_target_position, targets);
            self.rebuild_rotations(
                hip_rotation_offset,
                head_rotation_offset,
                targets.even_curve,
                targets.hip_target_rotation,
                targets.hip_rotation_follow,
            );
        }
        self.rotations[last] = targets.head_target_rotation;

        // 5. 胸のひねりを下のボーンへ配る。
        let mut chest_rotate = 0.0f32;
        if chest_active {
            let down_bone = self.positions[3] - self.positions[2];
            let down_dir = down_bone.normalize_or_zero();
            let target_forward = project_on_plane(targets.chest_target_rotation * targets.chest_forward, down_dir)
                .normalize_or_zero();
            let current_forward =
                project_on_plane(self.rotations[2] * targets.chest_forward, down_dir).normalize_or_zero();
            let (axis, angle) = safe_from_to_rotation(current_forward, target_forward).to_axis_angle();
            let mut angle_deg = angle.to_degrees();
            if axis.dot(down_dir) < 0.0 {
                angle_deg = -angle_deg;
            }
            if angle_deg > 180.0 {
                angle_deg -= 360.0;
            }
            if angle_deg < -180.0 {
                angle_deg += 360.0;
            }
            chest_rotate = angle_deg;
        }

        if chest_active {
            for index in 0..last {
                let weight = match index {
                    1 => targets.chest_hint_weight * 0.5,
                    2 => targets.chest_hint_weight,
                    3 => targets.chest_hint_weight * 0.5,
                    _ => 0.0,
                };
                if weight.abs() <= 0.0 {
                    continue;
                }
                let down_bone = self.positions[index + 1] - self.positions[index];
                let axis = down_bone.normalize_or_zero();
                if axis.length_squared() <= SQR_EPSILON {
                    continue;
                }
                self.rotations[index] = Quat::from_axis_angle(
                    axis,
                    (chest_rotate * weight).to_radians(),
                ) * self.rotations[index];
            }
        }

        // 6. 頭を目標位置へ（股関節だけは追随度合いを掛ける）。
        let head_pin = targets.head_target_position - self.positions[last];
        for index in 0..count {
            let shift = if index == 0 {
                head_pin * targets.hip_position_follow
            } else {
                head_pin
            };
            self.positions[index] += shift;
        }
    }

    /// 上流 `BuildBlendedTargets`。
    fn build_blended_targets(&mut self, targets: &SpineTargets, hip_target_position: Vec3) {
        let count = self.positions.len();
        let last = count - 1;

        for index in 0..count {
            if index == last {
                self.head_target_aligned[index] = targets.head_target_position;
                continue;
            }
            let head_space = self.rest_positions[index] - self.rest_positions[last];
            let head_space = self.rest_rotations[last].inverse() * head_space;
            self.head_target_aligned[index] =
                targets.head_target_rotation * head_space + targets.head_target_position;
        }

        for index in 0..count {
            if index == 0 {
                self.hip_target_aligned[index] = hip_target_position;
                continue;
            }
            let hip_space = self.rest_positions[index] - self.rest_positions[0];
            let hip_space = self.rest_rotations[0].inverse() * hip_space;
            self.hip_target_aligned[index] =
                targets.hip_target_rotation * hip_space + hip_target_position;
        }

        for index in 0..count {
            let follow = if index > 0 && index < last {
                targets.head_follow
            } else {
                1.0
            };
            self.target_spine_positions[index] = self.hip_target_aligned[index]
                .lerp(self.head_target_aligned[index], self.t[index] * follow);
        }
    }

    /// 上流 `SolveSoftFabrik`。
    fn solve_soft_fabrik(
        &mut self,
        chest_active: bool,
        chest_target_position: Vec3,
        targets: &SpineTargets,
    ) {
        let count = self.positions.len();
        for iteration in 0..ITERATIONS {
            let length_constraint = iteration as f32 / ITERATIONS as f32;
            let curve_constraint = 1.0 - length_constraint;

            for index in 0..count {
                self.positions[index] =
                    self.positions[index].lerp(self.target_spine_positions[index], curve_constraint);
            }

            if chest_active {
                let mut spine_offset = chest_target_position - self.positions[2];
                spine_offset *= targets.chest_hint_weight * curve_constraint;
                self.positions[2] += spine_offset;
                self.positions[3] += spine_offset * 0.5;
            }

            // 頭から股へ向かって長さを揃える。
            for index in (0..count - 1).rev() {
                let target_index = index + 1;
                let target_offset = self.positions[index] - self.positions[target_index];
                let bone_length =
                    (self.rest_positions[target_index] - self.rest_positions[index]).length();
                let target_offset = target_offset.normalize_or_zero() * bone_length;
                let target_position = self.positions[target_index] + target_offset;
                let pull = if index == 0 {
                    length_constraint * targets.hip_position_follow
                } else {
                    length_constraint
                };
                self.positions[index] = self.positions[index].lerp(target_position, pull);
            }

            // 股から頭へ向かって長さを揃える。
            for index in 1..count {
                let target_index = index - 1;
                let target_offset = self.positions[index] - self.positions[target_index];
                let bone_length =
                    (self.rest_positions[target_index] - self.rest_positions[index]).length();
                let target_offset = target_offset.normalize_or_zero() * bone_length;
                let target_position = self.positions[target_index] + target_offset;
                self.positions[index] = self.positions[index].lerp(target_position, length_constraint);
            }
        }
    }

    /// 上流 `RebuildRotations`。
    fn rebuild_rotations(
        &mut self,
        hip_rotation_offset: Quat,
        head_rotation_offset: Quat,
        even_curve: bool,
        hip_target_rotation: Quat,
        hip_rotation_follow: f32,
    ) {
        let count = self.positions.len();
        for index in 0..count - 1 {
            let pre_rotation = if even_curve {
                self.rotations[index]
            } else {
                hip_rotation_offset.slerp(head_rotation_offset, self.t[index])
            };
            let rest_parent_offset =
                pre_rotation * (self.rest_positions[index + 1] - self.rest_positions[index]);
            let parent_offset = self.positions[index + 1] - self.positions[index];
            let from_to = safe_from_to_rotation(rest_parent_offset, parent_offset);
            self.rotations[index] = from_to * pre_rotation * self.rest_rotations[index];
        }
        // 組み直した股関節の回転は脊椎の行き先へ傾く。目標回転を保ちたい場合は混ぜる。
        if hip_rotation_follow < 1.0 {
            self.rotations[0] = hip_target_rotation.slerp(self.rotations[0], hip_rotation_follow);
        }
    }

    /// 上流 `BuildEvenCurve`。
    fn build_even_curve(
        &mut self,
        hip_target_position: Vec3,
        head_target_position: Vec3,
        hip_rotation_offset: Quat,
        head_rotation_offset: Quat,
        neck_look: f32,
    ) {
        let count = self.rest_positions.len();
        let last = count - 1;
        let segments = last.saturating_sub(1);

        let mut reach = 0.0f32;
        let mut weighted_reach = 0.0f32;
        for index in 0..last {
            self.rotations[index] = hip_rotation_offset;
            let length = if index > 0 {
                (self.rest_positions[index + 1] - self.rest_positions[index]).length()
            } else {
                0.0
            };
            reach += length;
            weighted_reach += length * bend_weight(index, segments);
        }

        if weighted_reach > EPSILON && reach > EPSILON {
            let to_head = head_target_position - hip_target_position - self.curve_segment(0);
            let share =
                ((to_head.length() / reach - 0.1) * 5.0).clamp(0.0, 1.0) * reach / weighted_reach;
            self.bend_curve_to_head(to_head, share);

            let mut remaining = head_rotation_offset * self.rotations[last - 1].inverse();
            if segments >= 2 && neck_look > 0.0 {
                let neck_dir = self.curve_segment(last - 1).normalize_or_zero();
                let twist = twist_angle_rad(remaining, neck_dir);
                let swing = remaining * Quat::from_axis_angle(neck_dir, twist).inverse();
                self.rotations[last - 1] =
                    Quat::IDENTITY.slerp(swing, neck_look) * self.rotations[last - 1];
                self.bend_curve_to_head(to_head, share);
                remaining = head_rotation_offset * self.rotations[last - 1].inverse();
            }

            if segments >= 2 {
                let neck_dir = self.curve_segment(last - 1).normalize_or_zero();
                let twist = twist_angle_rad(remaining, neck_dir).to_degrees();
                self.rotations[last - 1] = Quat::from_axis_angle(
                    neck_dir,
                    (twist * CURVE_NECK_TWIST).to_radians(),
                ) * self.rotations[last - 1];
            }
        }

        self.target_spine_positions[0] = hip_target_position;
        for index in 0..last {
            let segment = self.curve_segment(index);
            self.target_spine_positions[index + 1] = self.target_spine_positions[index] + segment;
        }
    }

    /// 上流 `BendCurveToHead`。
    fn bend_curve_to_head(&mut self, to_head: Vec3, share: f32) {
        let last = self.rest_positions.len() - 1;
        if last < 2 {
            return;
        }
        for _ in 0..CURVE_ITERATIONS {
            let mut to_tip = Vec3::ZERO;
            for index in 1..last {
                to_tip += self.curve_segment(index);
            }
            let axis = to_tip.cross(to_head);
            let angle = axis.length().atan2(to_tip.dot(to_head)).to_degrees();
            if angle <= CURVE_TOLERANCE {
                break;
            }
            if axis.length_squared() <= SQR_EPSILON {
                break;
            }
            let axis = axis.normalize();
            let step = (angle * share).min(CURVE_MAX_STEP / (last as f32 - 1.0));
            for index in 1..last {
                self.rotations[index] = Quat::from_axis_angle(
                    axis,
                    (step * bend_weight(index, last - 1)).to_radians(),
                ) * self.rotations[index];
            }
        }
    }

    /// 上流 `CurveSegment`。
    fn curve_segment(&self, index: usize) -> Vec3 {
        self.rotations[index] * (self.rest_positions[index + 1] - self.rest_positions[index])
    }

    /// 上流 `ClampChestTargetToReach`。
    fn clamp_chest_target_to_reach(
        &self,
        hip_target_position: Vec3,
        head_target_position: Vec3,
        chest_target_position: Vec3,
    ) -> Vec3 {
        const CHEST: usize = 2;
        let count = self.rest_positions.len();
        if count <= CHEST + 1 {
            return chest_target_position;
        }

        let mut hips_to_chest = 0.0f32;
        let mut chest_to_head = 0.0f32;
        for index in 0..count - 1 {
            let length = (self.rest_positions[index + 1] - self.rest_positions[index]).length();
            if index < CHEST {
                hips_to_chest += length;
            } else {
                chest_to_head += length;
            }
        }

        let mut target = chest_target_position;
        let from_hips = target - hip_target_position;
        if from_hips.length_squared() > hips_to_chest * hips_to_chest {
            target = hip_target_position + from_hips.normalize() * hips_to_chest;
        }
        let from_head = target - head_target_position;
        if from_head.length_squared() > chest_to_head * chest_to_head {
            target = head_target_position + from_head.normalize() * chest_to_head;
        }
        target
    }

    /// 上流 `LimitChestTargetToCurve`。
    fn limit_chest_target_to_curve(
        &self,
        hip_rotation_offset: Quat,
        chest_target_rotation: Quat,
        chest_target_position: Vec3,
    ) -> Vec3 {
        const CHEST: usize = 2;
        if self.target_spine_positions.len() <= CHEST + 1 {
            return chest_target_position;
        }

        let curve_chest = self.target_spine_positions[CHEST];
        let mut chest_up = self.target_spine_positions[CHEST + 1] - curve_chest;
        if chest_up.length_squared() < SQR_EPSILON {
            return chest_target_position;
        }
        chest_up = chest_up.normalize();

        let mut offset = chest_target_position - curve_chest;
        let along = chest_up * offset.dot(chest_up);
        offset = along + (offset - along) * CHEST_HORIZONTAL_WEIGHT;

        let max_offset = self.length * CHEST_MAX_OFFSET;
        if offset.length_squared() > max_offset * max_offset {
            offset = offset.normalize() * max_offset;
        }

        let chest_rotation_offset = chest_target_rotation * self.rest_rotations[CHEST].inverse();
        let hip_to_chest = chest_rotation_offset * hip_rotation_offset.inverse();
        let twist = twist_angle_rad(hip_to_chest, chest_up);
        let hip_to_chest_bend = hip_to_chest * Quat::from_axis_angle(chest_up, twist).inverse();
        let hip_to_chest_angle = Quat::IDENTITY.angle_between(hip_to_chest_bend).to_degrees();
        offset *= 1.0
            - inverse_lerp(CHEST_BEND_FADE_START, CHEST_BEND_FADE_END, hip_to_chest_angle);

        curve_chest + offset
    }

}

/// 上流 `BendWeight`。
fn bend_weight(index: usize, joints: usize) -> f32 {
    if joints <= 1 {
        return index as f32;
    }
    let k = index as f32;
    let joints = joints as f32;
    k + CURVE_LOWER_BIAS * (k - k * (k - 1.0) / (joints - 1.0))
}

/// Unity `Vector3.ProjectOnPlane`（法線は正規化済みを前提にする）。
fn project_on_plane(vector: Vec3, normal: Vec3) -> Vec3 {
    vector - normal * vector.dot(normal)
}

/// `Mathf.InverseLerp`。
fn inverse_lerp(a: f32, b: f32, value: f32) -> f32 {
    if (b - a).abs() <= f32::EPSILON {
        return 0.0;
    }
    ((value - a) / (b - a)).clamp(0.0, 1.0)
}

/// `BasisIKMath.TwistAngleRad`（ラジアン）。
fn twist_angle_rad(q: Quat, axis: Vec3) -> f32 {
    let mut s = q.x * axis.x + q.y * axis.y + q.z * axis.z;
    let mut c = q.w;
    if c < 0.0 {
        s = -s;
        c = -c;
    }
    if !(s * s + c * c > SQR_EPSILON) {
        return 0.0;
    }
    2.0 * s.atan2(c)
}

/// 上流 `SafeFromToRotation`。
fn safe_from_to_rotation(from: Vec3, to: Vec3) -> Quat {
    if from.length_squared() > SQR_EPSILON && to.length_squared() > SQR_EPSILON {
        from_to_rotation(from, to)
    } else {
        Quat::IDENTITY
    }
}

/// Unity `Quaternion.FromToRotation`（最短回転。逆平行は直交軸まわり 180 度）。
fn from_to_rotation(from: Vec3, to: Vec3) -> Quat {
    let from = from.normalize();
    let to = to.normalize();
    let dot = from.dot(to).clamp(-1.0, 1.0);
    if dot >= 1.0 - 1e-6 {
        return Quat::IDENTITY;
    }
    if dot <= -1.0 + 1e-6 {
        // 真逆。どの軸でもよいので直交する軸を選ぶ。
        let axis = if from.x.abs() < 0.9 {
            from.cross(Vec3::X)
        } else {
            from.cross(Vec3::Y)
        };
        let axis = axis.normalize_or_zero();
        return Quat::from_axis_angle(
            if axis.length_squared() > SQR_EPSILON {
                axis
            } else {
                Vec3::Y
            },
            std::f32::consts::PI,
        );
    }
    let axis = from.cross(to).normalize_or_zero();
    let angle = dot.acos();
    if axis.length_squared() <= SQR_EPSILON {
        return Quat::IDENTITY;
    }
    Quat::from_axis_angle(axis, angle)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// 6 本の背骨（股 → 頭）。上に 0.15 ずつ伸びる。
    fn spine_state() -> SpineState {
        let positions: Vec<Vec3> = (0..6).map(|i| Vec3::new(0.0, 0.15 * i as f32, 0.0)).collect();
        let rotations = vec![Quat::IDENTITY; 6];
        SpineState::from_rest(positions, rotations).expect("脊椎を作れる")
    }

    #[test]
    fn t_normalizes_with_hipless_length() {
        let state = spine_state();
        // index 0,1 は 0。index 2 以降に 0.15 ずつ積まれる（index 2..5 = 0.45）。
        assert!((state.t[0]).abs() < 1e-6);
        assert!((state.t[1]).abs() < 1e-6);
        assert!((state.length - 0.6).abs() < 1e-5, "{}", state.length);
        assert!((state.t[5] - 0.8).abs() < 1e-5, "{}", state.t[5]);
    }

    #[test]
    fn rest_targets_keep_pose() {
        let mut state = spine_state();
        let before = state.positions.clone();
        let targets = SpineTargets::from_rest(&state);
        state.solve(&targets);

        for (index, (now, rest)) in state.positions.iter().zip(before.iter()).enumerate() {
            assert!((*now - *rest).length() < 1e-3, "index {index}: {now:?} vs {rest:?}");
        }
        for (index, rest) in state.rest_rotations.iter().enumerate() {
            let angle = state.rotations[index].angle_between(*rest).to_degrees();
            assert!(angle < 0.5, "index {index}: {angle} 度ずれた");
        }
    }

    #[test]
    fn head_rotation_matches_target() {
        let mut state = spine_state();
        let mut targets = SpineTargets::from_rest(&state);
        targets.head_target_rotation = Quat::from_rotation_z(0.4);
        state.solve(&targets);

        let last = state.count() - 1;
        assert!(state.rotations[last].angle_between(targets.head_target_rotation) < 1e-5);
    }

    #[test]
    fn head_position_matches_target() {
        let mut state = spine_state();
        let mut targets = SpineTargets::from_rest(&state);
        targets.head_target_position = Vec3::new(0.2, 0.75, 0.1);
        state.solve(&targets);

        let last = state.count() - 1;
        assert!(
            (state.positions[last] - targets.head_target_position).length() < 1e-3,
            "{:?}",
            state.positions[last]
        );
    }

    #[test]
    fn bone_lengths_stay_near_rest() {
        let mut state = spine_state();
        let mut targets = SpineTargets::from_rest(&state);
        targets.head_target_position = Vec3::new(0.25, 0.4, 0.0);
        state.solve(&targets);

        for index in 0..state.count() - 1 {
            let length = (state.positions[index + 1] - state.positions[index]).length();
            let rest = (state.rest_positions[index + 1] - state.rest_positions[index]).length();
            // 頭の固定補正（最後）は平行移動なので、区間の長さは保たれる。
            // ソフト FABRIK は長さを「徐々に」合わせるので厳密一致はしない。
            assert!((length - rest).abs() < 0.05, "index {index}: {length} vs {rest}");
        }
    }

    #[test]
    fn clamp_hip_distance_keeps_hip_head_distance() {
        let mut state = spine_state();
        let mut targets = SpineTargets::from_rest(&state);
        targets.clamp_hip_distance = true;
        targets.head_target_position = Vec3::new(0.3, 0.9, 0.0);
        let rest_distance = (state.rest_positions[5] - state.rest_positions[0]).length();
        state.solve(&targets);

        // 頭の固定補正の後でも、股関節-頭の距離はレスト距離に近いこと。
        let distance = (state.positions[5] - state.positions[0]).length();
        assert!(
            (distance - rest_distance).abs() < 0.2,
            "距離 {distance} がレスト {rest_distance} から離れすぎ"
        );
    }

    #[test]
    fn even_curve_reaches_head() {
        let mut state = spine_state();
        let mut targets = SpineTargets::from_rest(&state);
        targets.even_curve = true;
        targets.neck_look = CURVE_NECK_LOOK;
        targets.head_target_position = Vec3::new(0.35, 0.55, 0.0);
        state.solve(&targets);

        let last = state.count() - 1;
        assert!(
            (state.positions[last] - targets.head_target_position).length() < 1e-3,
            "{:?}",
            state.positions[last]
        );
    }

    #[test]
    fn chest_hint_stays_finite() {
        let mut state = spine_state();
        let mut targets = SpineTargets::from_rest(&state);
        targets.chest_hint_weight = 1.0;
        targets.chest_target_position = Vec3::new(0.1, 0.4, 0.15);
        targets.chest_target_rotation = Quat::from_rotation_x(0.3);
        state.solve(&targets);

        for (index, position) in state.positions.iter().enumerate() {
            assert!(position.is_finite(), "index {index} が有限でない");
        }
        for (index, rotation) in state.rotations.iter().enumerate() {
            assert!(rotation.is_finite(), "index {index} の回転が有限でない");
        }
    }

    #[test]
    fn chest_hint_disabled_below_four_bones() {
        // 上流は positions[3] を読んで例外になるケース。落ちずに解けること。
        let positions = vec![Vec3::ZERO, Vec3::new(0.0, 0.1, 0.0), Vec3::new(0.0, 0.2, 0.0)];
        let rotations = vec![Quat::IDENTITY; 3];
        let mut state = SpineState::from_rest(positions, rotations).expect("作れる");

        let mut targets = SpineTargets::from_rest(&state);
        targets.chest_hint_weight = 1.0;
        targets.chest_target_position = Vec3::new(0.2, 0.1, 0.0);
        state.solve(&targets);

        for position in &state.positions {
            assert!(position.is_finite());
        }
    }

    #[test]
    fn zero_length_rest_is_rejected() {
        let positions = vec![Vec3::ZERO; 4];
        let rotations = vec![Quat::IDENTITY; 4];
        assert_eq!(
            SpineState::from_rest(positions, rotations).unwrap_err(),
            SpineError::ZeroLength
        );
    }

    #[test]
    fn same_input_gives_identical_output() {
        let solve = || {
            let mut state = spine_state();
            let mut targets = SpineTargets::from_rest(&state);
            targets.head_target_position = Vec3::new(0.1, 0.7, 0.05);
            targets.head_target_rotation = Quat::from_rotation_y(0.2);
            for step in 0..20 {
                targets.head_target_position.x = 0.01 * step as f32;
                state.solve(&targets);
            }
            (state.positions.clone(), state.rotations.clone())
        };

        let (first_positions, first_rotations) = solve();
        let (second_positions, second_rotations) = solve();

        let bits = |positions: &[Vec3], rotations: &[Quat]| -> Vec<u32> {
            positions
                .iter()
                .flat_map(|v| [v.x.to_bits(), v.y.to_bits(), v.z.to_bits()])
                .chain(
                    rotations
                        .iter()
                        .flat_map(|q| [q.x.to_bits(), q.y.to_bits(), q.z.to_bits(), q.w.to_bits()]),
                )
                .collect()
        };
        assert_eq!(
            bits(&first_positions, &first_rotations),
            bits(&second_positions, &second_rotations)
        );
    }
}
