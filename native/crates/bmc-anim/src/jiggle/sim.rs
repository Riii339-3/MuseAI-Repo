//! 揺れ物理の積分（U-17 / P2-4）。`JiggleJobSimulate` の移植。
//!
//! # 移植元
//!
//! * `BasisVR/Basis` @ `881ebff4e6dd`
//!   `Basis/Packages/com.gator-dragon-games.jigglephysics/Scripts/JiggleJobSimulate.cs`（922 行）
//! * 点の構造は同 `JiggleSimulatedPoint.cs`、`Sanitize` も同ファイル
//!
//! **MIT License, Copyright (c) naelstrof**（`THIRD_PARTY_NOTICES.md`）。
//!
//! # 移植した範囲
//!
//! * [`SimTree::step`] — substeps のループ（積分 → 拘束）
//! * `VerletIntegrate` — 根元の平行移動、空気抵抗、抵抗、重力、風
//! * `Constrain` — 衝突 → 根元の特別解 → 子への逆伝播 → 角度拘束 → 長さ拘束 → 角度制限
//! * `DoDepenetration` / `DepenetrateCollider` — 球・カプセル・平面
//! * `ApplyPose` — 子への向きから回転を作る（ブレンドは `blend`）
//! * `Sanitize` — 非有限値と暴走の修復
//!
//! # 移植していない範囲（意図的）
//!
//! * **掴み（`JiggleGrabConstraint`）** — Basis 固有の操作。仕様書のスコープ外
//! * **広域マップ（`broadPhaseMap` / `globalCell`）** — 代わりに**全コライダを線形に走査**する。
//!   遠いコライダは上流と同じ「距離による棄却」で落ちるので結果は同じだが、
//!   `reach` が走査中に伸びるため**棄却の順序が違いうる**（病的な配置でのみ差が出る）
//! * **木ごとの風の上書き（`tree.hasWind`）** — 設定側の風だけを使う
//! * **`WriteOutputPose` の根元スナップ補間** — 出力は「シミュレーション位置 + ブレンド回転」を
//!   そのまま返す。根元の補間は次の段階で移植する
//! * 個人コライダ（木ごとの `colliderCount`）— いまは 1 本のコライダ列を渡す
//!
//! # 座標系
//!
//! 上流は Unity の左手系。本移植は右手系（glam）で式の形を写している。

use crate::jiggle::collider::{Collider, ColliderType};
use crate::jiggle::params::PointParameters;
use glam::{Quat, Vec3};

/// 1 点の最大の子数（上流 `MAX_CHILDREN`）。
pub const MAX_CHILDREN: usize = 32;
/// 1 本の木の最大点数（上流 `MAX_POINTS`）。
pub const MAX_POINTS: usize = 10_000;
/// 風の抵抗係数（上流 `WindDragPerSpeed`）。
pub const WIND_DRAG_PER_SPEED: f32 = 0.06;
/// 風の波数（上流 `WindWaveNumber`）。
pub const WIND_WAVE_NUMBER: f32 = 3.0;

/// シミュレーションの 1 点（上流 `JiggleSimulatedPoint`）。
#[derive(Debug, Clone, PartialEq)]
pub struct SimPoint {
    /// 前フレームの位置。
    pub last_position: Vec3,
    /// 現在の位置。
    pub position: Vec3,
    /// 拘束を解く作業位置。
    pub working_position: Vec3,
    /// アニメーション上の位置。
    pub pose: Vec3,
    /// 親のアニメーション上の位置。
    pub parent_pose: Vec3,
    /// 親までの目標長。
    pub desired_length_to_parent: f32,
    /// 当たり判定の半径。
    pub world_radius: f32,
    /// 根元からの距離。
    pub distance_from_root: f32,
    /// 親のインデックス（根元は `-1`）。
    pub parent_index: i32,
    /// 子のインデックス。
    pub children: Vec<u16>,
    /// 対応する Transform があるか。
    pub has_transform: bool,
    /// アニメーションで動くか。
    pub animated: bool,
}

impl Default for SimPoint {
    fn default() -> Self {
        Self {
            last_position: Vec3::ZERO,
            position: Vec3::ZERO,
            working_position: Vec3::ZERO,
            pose: Vec3::ZERO,
            parent_pose: Vec3::ZERO,
            desired_length_to_parent: 0.1,
            world_radius: 0.0,
            distance_from_root: 0.1,
            parent_index: -1,
            children: Vec::new(),
            has_transform: false,
            animated: false,
        }
    }
}

impl SimPoint {
    /// 親のインデックス（根元は `None`）。
    pub fn parent(&self) -> Option<usize> {
        if self.parent_index < 0 {
            None
        } else {
            Some(self.parent_index as usize)
        }
    }

    /// 非有限値と暴走を修復する（上流 `JiggleSimulatedPoint.Sanitize`）。
    ///
    /// 修復先はワールド原点ではなく**アニメーション上の位置**。壊れた値でも有限なら
    /// `distanceFromRoot * 4`（最低 10）を超える移動は「暴走」とみなして戻す。
    pub fn sanitize(&mut self) {
        if !self.distance_from_root.is_finite() {
            self.distance_from_root = 0.1;
        }
        if !self.pose.is_finite() {
            self.pose = Vec3::ZERO;
        }
        if !self.parent_pose.is_finite() {
            self.parent_pose = self.pose;
        }
        if !self.desired_length_to_parent.is_finite() {
            self.desired_length_to_parent = 0.1;
        }
        if !self.world_radius.is_finite() {
            self.world_radius = 0.0;
        }

        let max_deviation = (10.0f32).max(self.distance_from_root * 4.0);
        let max_deviation_sq = max_deviation * max_deviation;

        if !self.position.is_finite() || (self.position - self.pose).length_squared() > max_deviation_sq
        {
            self.position = self.pose;
        }
        if !self.last_position.is_finite()
            || (self.last_position - self.pose).length_squared() > max_deviation_sq
        {
            self.last_position = self.position;
        }
        if !self.working_position.is_finite()
            || (self.working_position - self.pose).length_squared() > max_deviation_sq
        {
            self.working_position = self.position;
        }
    }
}

/// 1 本の揺れチェーン（上流 `JiggleTreeJobData` の要点）。
#[derive(Debug, Clone, PartialEq, Default)]
pub struct SimTree {
    /// 点（親が先に来ていること）。
    pub points: Vec<SimPoint>,
    /// 点ごとのパラメータ（`points` と同じ長さ）。
    pub parameters: Vec<PointParameters>,
    /// 木の識別子。
    pub root_id: u32,
}

impl SimTree {
    /// 点とパラメータから作る（子の一覧は `parent_index` から組み立てる）。
    pub fn new(root_id: u32, points: Vec<SimPoint>, parameters: Vec<PointParameters>) -> Self {
        let mut tree = Self {
            points,
            parameters,
            root_id,
        };
        tree.rebuild_children();
        tree
    }

    /// `parent_index` から `children` を作り直す。
    pub fn rebuild_children(&mut self) {
        for point in &mut self.points {
            point.children.clear();
        }
        for index in 0..self.points.len() {
            if let Some(parent) = self.points[index].parent() {
                if parent < index && self.points[parent].children.len() < MAX_CHILDREN {
                    self.points[parent].children.push(index as u16);
                }
            }
        }
    }

    /// 点の数。
    pub fn len(&self) -> usize {
        self.points.len()
    }

    /// 点が無いか。
    pub fn is_empty(&self) -> bool {
        self.points.is_empty()
    }

    /// 子のインデックス（上流 `GetChild`）。
    pub fn child(&self, point: usize, slot: usize) -> Option<usize> {
        self.points
            .get(point)
            .and_then(|p| p.children.get(slot))
            .map(|index| *index as usize)
    }

    /// 全点を修復する（上流 `JiggleTreeJobData.Sanitize`）。
    pub fn sanitize(&mut self) {
        for point in &mut self.points {
            point.sanitize();
        }
    }

    /// ステップを進める（上流 `Execute` の substeps ループ）。
    ///
    /// `colliders` は全コライダ（広域マップの代わりに線形走査する）。
    pub fn step(&mut self, config: &SimConfig, colliders: &[Collider]) {
        let substeps = config.substeps.max(1);
        let wind = self.wind(config);
        for _ in 0..substeps {
            self.verlet_integrate(config, &wind);
            self.constrain(config, colliders);
        }
        self.sanitize();
    }

    /// 風（上流 `TreeWind`）。戻り値は `(風の加速度, 位相, 空気の移動量, 風速ベクトル, 突風)`。
    fn wind(&self, config: &SimConfig) -> Wind {
        let velocity = config.wind_velocity;
        let gust = config.wind_gust;
        let speed_sq = velocity.length_squared();
        if speed_sq < 1e-4 {
            return Wind::default();
        }
        let speed = speed_sq.sqrt();
        let direction = velocity / speed;
        let side = wind_side(direction);
        let root = self
            .points
            .first()
            .map(|p| p.position)
            .unwrap_or(Vec3::ZERO);
        let phase = root.dot(Vec3::new(0.37, 0.11, 0.53));
        let t = (config.time_stamp % 3600.0) as f32 * wind_rate(speed);
        let layered = 0.5 * (t * 0.73 + phase).sin()
            + 0.3 * (t * 1.91 + phase * 1.3).sin()
            + 0.2 * (t * 4.37 + phase * 2.1).sin();
        let burst_base = (t * 0.21 + phase * 0.7).sin().max(0.0);
        let burst_base = burst_base * burst_base;
        let burst = burst_base * burst_base;
        let strength = (0.05f32).max(1.0 + gust * (0.6 * layered + 1.2 * burst - 0.2));
        let sway = gust * (0.35 * (t * 1.27 + phase * 0.9).sin() + 0.15 * (t * 3.1 + phase).sin());
        let lift = gust * 0.12 * (t * 2.3 + phase * 1.4).sin();
        let blow = (direction + side * sway + Vec3::new(0.0, lift, 0.0)).normalize_or_zero();
        let dt = config.delta_time();
        Wind {
            acceleration: blow * (speed_sq * WIND_DRAG_PER_SPEED * strength),
            phase,
            air_step: blow * (speed * strength * dt),
            velocity,
            gust,
        }
    }

    /// 上流 `VerletIntegrate`。
    fn verlet_integrate(&mut self, config: &SimConfig, wind: &Wind) {
        let dt2 = config.delta_time() * config.delta_time();
        let has_wind = wind.acceleration.length_squared() > 0.0;
        let wind_speed = wind.velocity.length();
        let wind_direction = if has_wind {
            wind.velocity / wind_speed.max(f32::EPSILON)
        } else {
            Vec3::ZERO
        };
        let flutter_time = (config.time_stamp % 3600.0) as f32 * 5.1 * wind_rate(wind_speed) + wind.phase;
        let wave_direction = wind_direction * WIND_WAVE_NUMBER;
        let cross_wind = if has_wind {
            wind_side(wind_direction) * (wind.acceleration.length() * wind.gust * 0.3)
        } else {
            Vec3::ZERO
        };
        let along_amount = wind.gust * 0.45;

        let (root_working, root_last) = match self.points.first() {
            Some(p) => (p.working_position, p.position),
            None => return,
        };
        let root_delta = root_working - root_last;

        for index in 0..self.points.len() {
            if self.points[index].parent_index == -1 {
                continue;
            }
            let parent_index = self.points[index].parent_index as usize;
            let own = self.parameters.get(index).copied().unwrap_or_default();

            // 根元の平行移動を、無視量に応じて各点へ配る。
            let root_shift = root_delta * own.ignore_root_motion;
            self.points[index].last_position += root_shift;
            self.points[index].position += root_shift;

            let delta = self.points[index].position - self.points[index].last_position;
            let parent_delta =
                self.points[parent_index].position - self.points[parent_index].last_position;
            let local_space_velocity = delta - parent_delta;
            let velocity = delta - local_space_velocity;
            let parameters = if self.points[parent_index].parent_index != -1 {
                self.parameters.get(parent_index).copied().unwrap_or_default()
            } else {
                own
            };

            let mut working = self.points[index].position
                + velocity * (1.0 - parameters.air_drag)
                + wind.air_step * parameters.air_drag
                + local_space_velocity * (1.0 - parameters.drag)
                + config.gravity * parameters.gravity_multiplier * dt2;

            if has_wind {
                let wave = flutter_time - self.points[index].position.dot(wave_direction);
                let (sin_wave, cos_wave) = wave.sin_cos();
                working += (wind.acceleration * (1.0 + along_amount * sin_wave)
                    + cross_wind * cos_wave)
                    * dt2;
            }

            self.points[index].working_position = working;
        }
    }

    /// 上流 `Constrain`（掴みは移植していない）。
    fn constrain(&mut self, config: &SimConfig, colliders: &[Collider]) {
        for index in 0..self.points.len() {
            if self.points[index].parent_index == -1 {
                continue;
            }
            let parent_index = self.points[index].parent_index as usize;

            // 1. 衝突（この点と、親・子を結ぶ区間）。
            if self.points[index].has_transform && self.points[index].world_radius != 0.0 {
                let mut reach_sq = (self.points[index].working_position
                    - self.points[parent_index].working_position)
                    .length_squared();
                for slot in 0..self.points[index].children.len() {
                    if let Some(child) = self.child(index, slot) {
                        reach_sq = reach_sq.max(
                            (self.points[index].working_position
                                - self.points[child].working_position)
                                .length_squared(),
                        );
                    }
                }
                let mut reach = reach_sq.sqrt();
                for collider in colliders {
                    self.depenetrate_collider(index, parent_index, collider, &mut reach);
                }
            }

            // 2. 根元に直接つながる点は特別扱い。
            if self.points[parent_index].parent_index == -1 {
                let Some(child) = self.child(index, 0) else {
                    continue;
                };
                let root_elasticity = self.parameters[index].root_elasticity;
                self.points[index].working_position = self.points[index].working_position.lerp(
                    self.points[index].pose,
                    root_elasticity * root_elasticity,
                );
                let head = self.points[index].pose;
                let tail = self.points[child].pose;
                self.points[parent_index].working_position =
                    self.points[index].working_position + (head - tail);
                self.points[index].last_position = self.points[index].position;
                self.points[index].position = self.points[index].working_position;
                continue;
            }

            // 3. 子への motion 逆伝播（衝突を有効にした鎖のため）。
            if !self.points[index].children.is_empty() {
                if let Some(child) = self.child(index, 0) {
                    if self.points[child].has_transform {
                        let length_elasticity = self.parameters[index].length_elasticity;
                        let child_length_elasticity = length_elasticity * length_elasticity;
                        let parent_to_child_pose =
                            self.points[child].pose - self.points[parent_index].pose;
                        let parent_to_child = self.points[child].working_position
                            - self.points[parent_index].working_position;
                        let pose_normalized = normalize_fallback(parent_to_child_pose);
                        let now_normalized = normalize_fallback(parent_to_child);
                        let rot_correction =
                            from_to_rotation_normalized(pose_normalized, now_normalized);

                        let target_vect = self.points[index].pose - self.points[parent_index].pose;
                        let current_length = (self.points[index].working_position
                            - self.points[parent_index].working_position)
                            .length();
                        let target_vect = normalize_fallback(target_vect) * current_length;
                        let mut target_pos =
                            rot_correction * target_vect + self.points[parent_index].working_position;

                        let from_child = target_pos - self.points[child].working_position;
                        target_pos = self.points[child].working_position
                            + from_child.lerp(
                                normalize_fallback(from_child)
                                    * self.points[child].desired_length_to_parent,
                                child_length_elasticity,
                            );

                        let not_folded_back = (-normalize_fallback(
                            self.points[parent_index].working_position
                                - self.points[index].working_position,
                        )
                        .dot(normalize_fallback(
                            self.points[child].working_position
                                - self.points[index].working_position,
                        )) + 1.0)
                            .clamp(0.0, 1.0);
                        let angle_elasticity = self.parameters[index].angle_elasticity;
                        let child_angle_elasticity = angle_elasticity * angle_elasticity;
                        self.points[index].working_position = self.points[index]
                            .working_position
                            .lerp(target_pos, child_angle_elasticity * not_folded_back);
                    }
                }
            }

            // 4. 角度拘束。
            let parent_parent_working = if self.points[parent_index].parent_index != -1 {
                self.points[self.points[parent_index].parent_index as usize].working_position
            } else {
                self.points[parent_index].parent_pose
            };
            let length_elasticity = self.parameters[parent_index].length_elasticity;
            let parent_aim_pose = normalize_fallback(
                self.points[index].parent_pose - self.points[parent_index].parent_pose,
            );
            let parent_aim =
                normalize_fallback(self.points[parent_index].working_position - parent_parent_working);
            let from_to_rot = from_to_rotation_normalized(parent_aim_pose, parent_aim);
            let constraint_target = from_to_rot
                * (self.points[index].pose - self.points[index].parent_pose);
            let desired_position = self.points[parent_index].working_position + constraint_target;

            let soften_exponent = self.parameters[parent_index].elasticity_soften;
            let error = if soften_exponent == 0.0 {
                1.0
            } else {
                let current_length = (self.points[index].working_position
                    - self.points[parent_index].working_position)
                    .length();
                let mut error =
                    (self.points[index].working_position - desired_position).length();
                if current_length != 0.0 {
                    error /= current_length;
                }
                error.min(1.0).powf(soften_exponent)
            };
            let angle_elasticity = self.parameters[parent_index].angle_elasticity;
            self.points[index].working_position = self.points[index]
                .working_position
                .lerp(desired_position, angle_elasticity * error);

            // 5. 長さ拘束。
            let offset = self.points[index].working_position - self.points[parent_index].working_position;
            let normalized = normalize_fallback(offset);
            self.points[index].working_position = self.points[parent_index].working_position
                + offset.lerp(
                    normalized * self.points[index].desired_length_to_parent,
                    length_elasticity * length_elasticity,
                );

            // 6. 角度制限。
            if self.parameters[parent_index].angle_limited {
                let current_angle_error = angle_between(
                    normalize_fallback(
                        self.points[index].working_position
                            - self.points[parent_index].working_position,
                    ),
                    normalize_fallback(desired_position - self.points[parent_index].working_position),
                );
                let limit = self.parameters[parent_index].angle_limit * std::f32::consts::PI * 0.5;
                if current_angle_error > limit {
                    let included = angle_between(
                        self.points[index].working_position - desired_position,
                        self.points[parent_index].working_position - desired_position,
                    );
                    let b = (self.points[parent_index].working_position - desired_position).length();
                    let other_angle = std::f32::consts::PI - limit - included;
                    let sine = other_angle.sin();
                    let a = if sine == 0.0 { 0.0 } else { b * limit.sin() / sine };

                    let correction = desired_position - self.points[index].working_position;
                    let direction = normalize_fallback(correction);
                    let distance = correction.length();
                    let correction_distance = (distance - a).max(0.0);
                    let soften = self.parameters[parent_index].angle_limit_soften;
                    self.points[index].working_position +=
                        direction * correction_distance * (1.0 - soften * 0.5);
                }
            }

            // 7. ステップを進める（上流は掴みの後で行う）。
            self.points[index].last_position = self.points[index].position;
            self.points[index].position = self.points[index].working_position;
        }

        if let Some(root) = self.points.first_mut() {
            root.last_position = root.position;
            root.position = root.working_position;
        }

        // 上流は `Sanitize` を Execute の最後に呼ぶが、ここでも安価に守る。
        let _ = config;
    }

    /// 上流 `DepenetrateCollider`。
    fn depenetrate_collider(
        &mut self,
        index: usize,
        parent: usize,
        collider: &Collider,
        reach: &mut f32,
    ) {
        if !collider.enabled {
            return;
        }

        // 保守的な棄却（平面は無限なので棄却しない）。
        if collider.kind != ColliderType::Plane {
            let bound = collider.world_radius
                + self.points[index].world_radius
                + *reach
                + if collider.kind == ColliderType::Capsule {
                    collider.world_height * 0.5
                } else {
                    0.0
                };
            if (collider.world_position() - self.points[index].working_position).length_squared()
                > bound * bound
            {
                return;
            }
        }

        let mut depenetration =
            do_depenetration(&self.points[index], &self.points[parent], &self.parameters[parent], collider);
        let mut max_magnitude = depenetration.length();

        let children = self.points[index].children.clone();
        for slot in children {
            let child = slot as usize;
            if child >= self.points.len() {
                continue;
            }
            let extra = do_depenetration(
                &self.points[index],
                &self.points[child],
                &self.parameters[index],
                collider,
            );
            max_magnitude = max_magnitude.max(extra.length());
            depenetration += extra;
        }

        if max_magnitude > 0.0 {
            let direction = normalize_fallback(depenetration);
            self.points[index].working_position += direction * max_magnitude;
            *reach += max_magnitude;
        }
    }

    /// 上流 `ApplyPose`。各点の出力位置と回転を返す。
    ///
    /// `input_rotations` は点ごとのアニメーション回転（上流の `inputPoses`）。
    /// 根元スナップの補間（`WriteOutputPose`）はまだ移植していない。
    pub fn apply_pose(&self, input_rotations: &[Quat]) -> Vec<PoseOut> {
        let mut out = Vec::with_capacity(self.points.len());
        if self.points.len() < 2 {
            return out;
        }

        for index in 0..self.points.len() {
            let point = &self.points[index];
            let parameters = self.parameters.get(index).copied().unwrap_or_default();
            let rotation = input_rotations
                .get(index)
                .copied()
                .unwrap_or(Quat::IDENTITY);

            if point.children.is_empty() || point.parent_index == -1 {
                out.push(PoseOut {
                    position: point.working_position,
                    rotation,
                    is_virtual: !point.has_transform,
                });
                continue;
            }

            let (cached_animated, simulated) = if point.children.len() <= 1 {
                let child = &self.points[point.children[0] as usize];
                (
                    normalize_fallback(child.pose - point.pose),
                    normalize_fallback(child.working_position - point.working_position),
                )
            } else {
                let mut animated_sum = Vec3::ZERO;
                let mut simulated_sum = Vec3::ZERO;
                for slot in &point.children {
                    let child = &self.points[*slot as usize];
                    animated_sum += normalize_fallback(child.pose - point.pose);
                    simulated_sum +=
                        normalize_fallback(child.working_position - point.working_position);
                }
                let count = point.children.len() as f32;
                (
                    normalize_fallback(animated_sum * (1.0 / count)),
                    normalize_fallback(simulated_sum * (1.0 / count)),
                )
            };

            let swing = from_to_rotation_normalized(cached_animated, simulated);
            let anim_to_physics = Quat::IDENTITY.slerp(swing, parameters.blend);

            out.push(PoseOut {
                position: point.working_position,
                rotation: anim_to_physics * rotation,
                is_virtual: !point.has_transform,
            });
        }

        out
    }
}

/// 出力姿勢（上流 `JiggleTransform` 相当）。
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct PoseOut {
    /// 位置。
    pub position: Vec3,
    /// 回転。
    pub rotation: Quat,
    /// 対応する Transform が無い（仮想点）か。
    pub is_virtual: bool,
}

/// ステップの設定。
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct SimConfig {
    /// 重力。
    pub gravity: Vec3,
    /// 1 フレームあたりの substeps。
    pub substeps: u32,
    /// **substep 1 回分**の時間（秒）。`delta_time_squared` はこの 2 乗。
    pub fixed_delta: f32,
    /// 風速。
    pub wind_velocity: Vec3,
    /// 突風の強さ。
    pub wind_gust: f32,
    /// 時刻（秒）。
    pub time_stamp: f64,
}

impl Default for SimConfig {
    fn default() -> Self {
        Self {
            gravity: Vec3::new(0.0, -9.81, 0.0),
            substeps: 1,
            fixed_delta: 1.0 / 90.0,
            wind_velocity: Vec3::ZERO,
            wind_gust: 0.0,
            time_stamp: 0.0,
        }
    }
}

impl SimConfig {
    /// substep 1 回分の時間。
    pub fn delta_time(&self) -> f32 {
        self.fixed_delta
    }
}

#[derive(Debug, Clone, Copy, Default)]
struct Wind {
    acceleration: Vec3,
    phase: f32,
    air_step: Vec3,
    velocity: Vec3,
    gust: f32,
}

fn wind_rate(speed: f32) -> f32 {
    0.6 + speed * 0.08
}

fn wind_side(direction: Vec3) -> Vec3 {
    let side = Vec3::Y.cross(direction);
    let length_squared = side.length_squared();
    if length_squared > 1e-6 {
        side / length_squared.sqrt()
    } else {
        Vec3::X
    }
}

/// `math.normalizesafe(v, (0,0,1))`。
fn normalize_fallback(v: Vec3) -> Vec3 {
    let normalized = v.normalize_or_zero();
    if normalized.length_squared() > 0.0 {
        normalized
    } else {
        Vec3::Z
    }
}

/// 上流 `FromToRotationFromNormalizedVectors`（正規化済みの入力を前提にする）。
fn from_to_rotation_normalized(from: Vec3, to: Vec3) -> Quat {
    let c = from.cross(to);
    let q = Quat::from_xyzw(c.x, c.y, c.z, 1.0 + from.dot(to));
    let len_sq = q.length_squared();
    if len_sq < 1e-12 {
        return Quat::from_xyzw(0.0, 0.0, 1.0, 0.0);
    }
    Quat::from_xyzw(
        q.x / len_sq.sqrt(),
        q.y / len_sq.sqrt(),
        q.z / len_sq.sqrt(),
        q.w / len_sq.sqrt(),
    )
}

/// 上流 `float3Angle`。
fn angle_between(a: Vec3, b: Vec3) -> f32 {
    normalize_fallback(a).dot(normalize_fallback(b)).acos()
}

/// 上流 `GetClosestPointOnLineSegment`。
fn closest_point_on_segment(point: Vec3, seg_a: Vec3, seg_b: Vec3) -> (Vec3, f32) {
    let ab = seg_b - seg_a;
    let ab_sq = ab.length_squared();
    if ab_sq <= f32::EPSILON {
        return (seg_a, 0.0);
    }
    let t = ((point - seg_a).dot(ab) / ab_sq).clamp(0.0, 1.0);
    (seg_a + ab * t, t)
}

/// 上流 `ClosestPointOnSegment`（`out closest` 版）。
fn closest_point_on_segment_out(point: Vec3, seg_a: Vec3, seg_b: Vec3) -> Vec3 {
    closest_point_on_segment(point, seg_a, seg_b).0
}

/// 上流 `ClosestPointsOnTwoSegments`。
fn closest_points_on_two_segments(
    a0: Vec3,
    a1: Vec3,
    b0: Vec3,
    b1: Vec3,
) -> (Vec3, Vec3, f32) {
    let d1 = a1 - a0;
    let d2 = b1 - b0;
    let r = a0 - b0;
    let a = d1.length_squared();
    let e = d2.length_squared();
    let f = d2.dot(r);
    let eps = f32::EPSILON;

    if a <= eps && e <= eps {
        return (a0, b0, 0.0);
    }
    if a <= eps {
        let t = (f / e).clamp(0.0, 1.0);
        return (a0, b0 + d2 * t, t);
    }
    let c = d1.dot(r);
    if e <= eps {
        let s = (-c / a).clamp(0.0, 1.0);
        return (a0 + d1 * s, b0, 0.0);
    }
    let b = d1.dot(d2);
    let denom = a * e - b * b;

    let mut s = if denom != 0.0 {
        ((b * f - c * e) / denom).clamp(0.0, 1.0)
    } else {
        0.0
    };
    let mut t = (b * s + f) / e;
    if t < 0.0 {
        t = 0.0;
        s = (-c / a).clamp(0.0, 1.0);
    } else if t > 1.0 {
        t = 1.0;
        s = ((b - c) / a).clamp(0.0, 1.0);
    }

    (a0 + d1 * s, b0 + d2 * t, t)
}

/// 上流 `DoDepenetration`。
fn do_depenetration(
    point: &SimPoint,
    other: &SimPoint,
    other_parameters: &PointParameters,
    collider: &Collider,
) -> Vec3 {
    if !collider.enabled
        || !point.has_transform
        || !other.has_transform
        || point.world_radius == 0.0
        || other.world_radius == 0.0
    {
        return Vec3::ZERO;
    }

    let fully_elastic = other_parameters.angle_elasticity == 1.0
        && other_parameters.root_elasticity == 1.0
        && other_parameters.length_elasticity == 1.0;

    match collider.kind {
        ColliderType::Sphere => {
            let hardness = 1.0f32;
            let collider_position = collider.world_position();
            let point_position = point.working_position;
            let other_position = other.working_position;
            let combined_radius = point.world_radius + collider.world_radius;

            let (closest, t_value) =
                closest_point_on_segment(collider_position, point_position, other_position);
            let mut diff = closest - collider_position;
            let mut distance = diff.length();
            let mut magnitude = combined_radius - distance;
            if magnitude <= 0.0 {
                return Vec3::ZERO;
            }
            let mut vector = normalize_fallback(diff) * magnitude;
            let p_value = (2.0 - t_value * 2.0).clamp(0.0, 1.0);
            vector *= hardness * p_value;

            diff = point_position - collider_position;
            distance = diff.length();
            magnitude = combined_radius - distance;
            if magnitude > 0.0 {
                let vector2 = normalize_fallback(diff) * magnitude * hardness;
                let mag1 = vector.length();
                let mag2 = vector2.length();
                let mixed = normalize_fallback(vector + vector2) * mag1.max(mag2);
                vector = mixed;
            }

            if !fully_elastic {
                return vector;
            }
            Vec3::ZERO
        }
        ColliderType::Capsule => {
            let hardness = 1.0f32;
            let collider_position = collider.world_position();
            let up = collider.world_axis();
            let half_height = collider.world_height * 0.5;
            let capsule_a = collider_position - up * half_height;
            let capsule_b = collider_position + up * half_height;
            let point_position = point.working_position;
            let other_position = other.working_position;
            let combined_radius = point.world_radius + collider.world_radius;

            let (closest_on_capsule, closest_on_bone, t_value_bone) =
                closest_points_on_two_segments(capsule_a, capsule_b, point_position, other_position);
            let mut diff = closest_on_bone - closest_on_capsule;
            let mut distance = diff.length();
            let mut magnitude = combined_radius - distance;
            if magnitude <= 0.0 {
                return Vec3::ZERO;
            }
            let mut vector = normalize_fallback(diff) * magnitude;
            let p_value = (2.0 - t_value_bone * 2.0).clamp(0.0, 1.0);
            vector *= hardness * p_value;

            let closest_to_point = closest_point_on_segment_out(point_position, capsule_a, capsule_b);
            diff = point_position - closest_to_point;
            distance = diff.length();
            magnitude = combined_radius - distance;
            if magnitude > 0.0 {
                let vector2 = normalize_fallback(diff) * magnitude * hardness;
                let mag1 = vector.length();
                let mag2 = vector2.length();
                vector = normalize_fallback(vector + vector2) * mag1.max(mag2);
            }

            if !fully_elastic {
                return vector;
            }
            Vec3::ZERO
        }
        ColliderType::Plane => {
            let collider_position = collider.world_position();
            let plane_normal = {
                let n = collider.local_to_world.y_axis.truncate();
                let normalized = n.normalize_or_zero();
                if normalized.length_squared() > 0.0 {
                    normalized
                } else {
                    Vec3::Y
                }
            };
            let signed_distance = (point.working_position - collider_position).dot(plane_normal);
            let penetration = point.world_radius - signed_distance;
            if penetration <= 0.0 {
                return Vec3::ZERO;
            }
            let vector = plane_normal * penetration;
            if !fully_elastic {
                return vector;
            }
            Vec3::ZERO
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::jiggle::collider::{CapsuleAxis, Collider};

    fn params() -> PointParameters {
        PointParameters {
            root_elasticity: 1.0,
            angle_elasticity: 0.64,
            angle_limited: false,
            angle_limit: 0.0,
            angle_limit_soften: 0.0,
            length_elasticity: 1.0,
            elasticity_soften: 0.0,
            gravity_multiplier: 1.0,
            blend: 1.0,
            air_drag: 0.0,
            drag: 0.0,
            ignore_root_motion: 0.0,
            collision_radius: 0.0,
        }
    }

    /// 根元 (0, 2, 0) から下へ 3 点。0.5 間隔。
    fn chain() -> SimTree {
        let mut points = Vec::new();
        for index in 0..4u16 {
            let y = 2.0 - 0.5 * index as f32;
            let position = Vec3::new(0.0, y, 0.0);
            points.push(SimPoint {
                last_position: position,
                position,
                working_position: position,
                pose: position,
                parent_pose: if index == 0 {
                    position
                } else {
                    Vec3::new(0.0, y + 0.5, 0.0)
                },
                desired_length_to_parent: if index == 0 { 0.0 } else { 0.5 },
                world_radius: if index == 0 { 0.0 } else { 0.05 },
                distance_from_root: 0.5 * index as f32,
                parent_index: index as i32 - 1,
                children: Vec::new(),
                has_transform: true,
                animated: true,
            });
        }
        SimTree::new(1, points, vec![params(); 4])
    }

    fn config() -> SimConfig {
        SimConfig {
            gravity: Vec3::new(0.0, -9.81, 0.0),
            substeps: 1,
            fixed_delta: 1.0 / 90.0,
            wind_velocity: Vec3::ZERO,
            wind_gust: 0.0,
            time_stamp: 0.0,
        }
    }

    #[test]
    fn 静止した鎖はほぼ動かない() {
        let mut tree = chain();
        let mut cfg = config();
        cfg.gravity = Vec3::ZERO;
        for step in 0..30 {
            cfg.time_stamp = step as f64 / 90.0;
            tree.step(&cfg, &[]);
        }
        for point in &tree.points {
            assert!(point.position.is_finite());
            assert!((point.position - point.pose).length() < 0.05, "{:?}", point.position);
        }
    }

    #[test]
    fn 重力で垂れ下がるが長さは保たれる() {
        let mut tree = chain();
        let mut cfg = config();
        for step in 0..90 {
            cfg.time_stamp = step as f64 / 90.0;
            tree.step(&cfg, &[]);
        }
        for index in 1..tree.points.len() {
            let length = (tree.points[index].position - tree.points[index - 1].position).length();
            assert!((length - 0.5).abs() < 0.1, "index {index}: {length}");
        }
    }

    #[test]
    fn 球の外へ押し出される() {
        let mut tree = chain();
        let mut cfg = config();
        for step in 0..60 {
            cfg.time_stamp = step as f64 / 90.0;
            // 鎖の真下に球を置く。
            let mut sphere = Collider::new(ColliderType::Sphere, 0.3, 0.0, CapsuleAxis::Y);
            sphere.read(glam::Mat4::from_translation(Vec3::new(0.0, 0.2, 0.0)));
            tree.step(&cfg, &[sphere]);
        }
        for (index, point) in tree.points.iter().enumerate() {
            let distance = (point.position - Vec3::new(0.0, 0.2, 0.0)).length();
            assert!(distance >= 0.3, "index {index}: {distance}");
        }
    }

    #[test]
    fn 平面の上に留まる() {
        let mut tree = chain();
        let mut cfg = config();
        for step in 0..120 {
            cfg.time_stamp = step as f64 / 90.0;
            let mut plane = Collider::new(ColliderType::Plane, 0.0, 0.0, CapsuleAxis::Y);
            plane.read(glam::Mat4::from_translation(Vec3::new(0.0, 0.0, 0.0)));
            tree.step(&cfg, &[plane]);
        }
        for point in &tree.points {
            assert!(point.position.y >= -0.06, "{:?}", point.position);
        }
    }

    #[test]
    fn 壊れた値は姿勢へ戻る() {
        let mut tree = chain();
        tree.points[2].position = Vec3::new(f32::NAN, 0.0, 0.0);
        tree.points[3].position = Vec3::new(1e30, 1e30, 1e30);
        tree.sanitize();

        assert!(tree.points[2].position.is_finite());
        assert!((tree.points[3].position - tree.points[3].pose).length() < 1e-3);
    }

    #[test]
    fn 出力姿勢は単位四元数を返す() {
        let mut tree = chain();
        let mut cfg = config();
        for step in 0..10 {
            cfg.time_stamp = step as f64 / 90.0;
            tree.step(&cfg, &[]);
        }
        let rotations = vec![Quat::IDENTITY; tree.len()];
        let out = tree.apply_pose(&rotations);

        assert_eq!(out.len(), tree.len());
        for pose in &out {
            assert!((pose.rotation.length() - 1.0).abs() < 1e-4, "{}", pose.rotation.length());
            assert!(pose.position.is_finite());
        }
    }

    #[test]
    fn 子の一覧は親から組み立てられる() {
        let tree = chain();
        assert_eq!(tree.child(0, 0), Some(1));
        assert_eq!(tree.child(1, 0), Some(2));
        assert_eq!(tree.child(2, 0), Some(3));
        assert_eq!(tree.child(3, 0), None);
    }

    #[test]
    fn 同じ入力なら同じ結果になる() {
        let run = || {
            let mut tree = chain();
            let mut cfg = config();
            for step in 0..20 {
                cfg.time_stamp = step as f64 / 90.0;
                tree.step(&cfg, &[]);
            }
            tree.points.iter().map(|p| p.position).collect::<Vec<_>>()
        };
        let first = run();
        let second = run();
        assert_eq!(first, second);
    }
}
