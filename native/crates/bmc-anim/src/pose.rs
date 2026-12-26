//! 骨格とポーズ（U-17 / P2-1）。
//!
//! Basis 側は Unity の `Transform` 階層（`BasisPoseSkeleton` / `BasisPoseStream`）で骨格を持つが、
//! Minecraft 側にはその階層が無い。そこで **親インデックス + レスト姿勢の配列**として表し、
//! 毎フレームのポーズは「ローカル姿勢の配列」→「ワールド姿勢の配列」に変換する。
//!
//! * 親は必ず自分より前のインデックスにある（前から順に 1 回走査すれば FK が終わる）
//! * ルートは 1 本だけ（IK は「股 → 頭」のような単一チェーンを前提にする）
//! * 上限は [`MAX_BONES`]。上流の `FixedList512Bytes` に合わせた固定上限で、
//!   超過はパニックではなくエラーで返す
//!
//! 角度はすべてラジアン。

use glam::{Quat, Vec3};

/// 骨格の最大ボーン数。
///
/// 上流の `FixedList512Bytes<Vector3>`（1 要素 12 バイト → 42 要素）に合わせた上限。
/// 脊椎・チェーンはこの範囲に収まる前提で、超過は [`SkeletonError::TooManyBones`] で返す。
pub const MAX_BONES: usize = 512;

/// 骨格・ポーズの不整合。
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum SkeletonError {
    /// ボーンが 1 本も無い。
    EmptySkeleton,
    /// [`MAX_BONES`] を超えた。
    TooManyBones { bones: usize },
    /// 親が自分以降のインデックスにある（前から走査できない）。
    ParentAfterChild { bone: usize, parent: usize },
    /// 親のインデックスが範囲外。
    NoParentBone { bone: usize },
    /// ルートが 1 本でない。
    MultipleRoots { roots: usize },
    /// 骨格とポーズの要素数が違う。
    PoseCountMismatch { bones: usize, pose: usize },
    /// ボーン番号が範囲外。
    BoneOutOfRange { bone: usize, bones: usize },
}

impl std::fmt::Display for SkeletonError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::EmptySkeleton => write!(f, "骨格にボーンが無い"),
            Self::TooManyBones { bones } => {
                write!(f, "ボーンが多すぎる（{bones} > 上限 {MAX_BONES}）")
            }
            Self::ParentAfterChild { bone, parent } => write!(
                f,
                "親が自分より後ろにある（bone={bone}, parent={parent}）"
            ),
            Self::NoParentBone { bone } => {
                write!(f, "親のインデックスが範囲外（bone={bone}）")
            }
            Self::MultipleRoots { roots } => write!(f, "ルートが 1 本でない（{roots} 本）"),
            Self::PoseCountMismatch { bones, pose } => {
                write!(f, "骨格 {bones} 本に対しポーズ {pose} 個")
            }
            Self::BoneOutOfRange { bone, bones } => {
                write!(f, "ボーン番号が範囲外（{bone} >= {bones}）")
            }
        }
    }
}

impl std::error::Error for SkeletonError {}

/// 1 本のボーン。レスト姿勢は**親からのローカル変換**で持つ。
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Bone {
    /// 親のインデックス。ルートは `None`。
    pub parent: Option<u16>,
    /// レスト時の親からの平行移動。
    pub rest_translation: Vec3,
    /// レスト時の親からの回転。
    pub rest_rotation: Quat,
}

impl Bone {
    /// ルートのボーン。
    pub fn root(rest_translation: Vec3, rest_rotation: Quat) -> Self {
        Self {
            parent: None,
            rest_translation,
            rest_rotation,
        }
    }

    /// 子のボーン。`parent` は自分より小さいインデックスであること（[`Skeleton::new`] が検査する）。
    pub fn child(parent: u16, rest_translation: Vec3, rest_rotation: Quat) -> Self {
        Self {
            parent: Some(parent),
            rest_translation,
            rest_rotation,
        }
    }
}

/// 骨格（不変。ボーンの親子関係とレスト姿勢）。
#[derive(Debug, Clone, PartialEq)]
pub struct Skeleton {
    bones: Vec<Bone>,
}

impl Skeleton {
    /// 骨格を作る。親が前にあること・ルートが 1 本であることを検査する。
    pub fn new(bones: Vec<Bone>) -> Result<Self, SkeletonError> {
        if bones.is_empty() {
            return Err(SkeletonError::EmptySkeleton);
        }
        if bones.len() > MAX_BONES {
            return Err(SkeletonError::TooManyBones { bones: bones.len() });
        }

        let mut roots = 0usize;
        for (index, bone) in bones.iter().enumerate() {
            match bone.parent {
                None => roots += 1,
                Some(parent) => {
                    let parent = parent as usize;
                    if parent >= bones.len() {
                        return Err(SkeletonError::NoParentBone { bone: index });
                    }
                    if parent >= index {
                        return Err(SkeletonError::ParentAfterChild {
                            bone: index,
                            parent,
                        });
                    }
                }
            }
        }

        if roots != 1 {
            return Err(SkeletonError::MultipleRoots { roots });
        }

        Ok(Self { bones })
    }

    /// ボーン数。
    pub fn len(&self) -> usize {
        self.bones.len()
    }

    /// ボーンが 1 本も無いか（[`Skeleton::new`] が空を拒むので常に `false`）。
    pub fn is_empty(&self) -> bool {
        self.bones.is_empty()
    }

    /// 全ボーン。
    pub fn bones(&self) -> &[Bone] {
        &self.bones
    }

    /// 1 本のボーン。
    pub fn bone(&self, index: usize) -> Option<&Bone> {
        self.bones.get(index)
    }

    /// ルートのインデックス（[`Skeleton::new`] がルート 1 本を保証する）。
    pub fn root_index(&self) -> usize {
        self.bones
            .iter()
            .position(|bone| bone.parent.is_none())
            .unwrap_or(0)
    }

    /// レスト姿勢（ローカル）。
    pub fn rest_pose(&self) -> LocalPose {
        LocalPose {
            translations: self.bones.iter().map(|b| b.rest_translation).collect(),
            rotations: self.bones.iter().map(|b| b.rest_rotation).collect(),
        }
    }
}

/// ローカル姿勢（親からの変換の配列）。
#[derive(Debug, Clone, PartialEq)]
pub struct LocalPose {
    translations: Vec<Vec3>,
    rotations: Vec<Quat>,
}

impl LocalPose {
    /// 骨格のレスト姿勢。
    pub fn rest(skeleton: &Skeleton) -> Self {
        skeleton.rest_pose()
    }

    /// 明示的に作る（要素数は骨格と一致していること）。
    pub fn new(translations: Vec<Vec3>, rotations: Vec<Quat>) -> Result<Self, SkeletonError> {
        if translations.len() != rotations.len() {
            return Err(SkeletonError::PoseCountMismatch {
                bones: translations.len(),
                pose: rotations.len(),
            });
        }
        Ok(Self {
            translations,
            rotations,
        })
    }

    /// ボーン数。
    pub fn len(&self) -> usize {
        self.translations.len()
    }

    /// ボーンが 1 本も無いか。
    pub fn is_empty(&self) -> bool {
        self.translations.is_empty()
    }

    /// 1 本分の姿勢を書き換える。
    pub fn set(
        &mut self,
        bone: usize,
        translation: Vec3,
        rotation: Quat,
    ) -> Result<(), SkeletonError> {
        let bones = self.translations.len();
        if bone >= bones {
            return Err(SkeletonError::BoneOutOfRange { bone, bones });
        }
        self.translations[bone] = translation;
        self.rotations[bone] = rotation;
        Ok(())
    }

    /// 平行移動。
    pub fn translation(&self, bone: usize) -> Option<Vec3> {
        self.translations.get(bone).copied()
    }

    /// 回転。
    pub fn rotation(&self, bone: usize) -> Option<Quat> {
        self.rotations.get(bone).copied()
    }

    /// ワールド姿勢へ変換する（前から 1 回走査する FK）。
    pub fn to_world(&self, skeleton: &Skeleton) -> Result<WorldPose, SkeletonError> {
        let bones = skeleton.len();
        if self.translations.len() != bones {
            return Err(SkeletonError::PoseCountMismatch {
                bones,
                pose: self.translations.len(),
            });
        }

        let mut positions = Vec::with_capacity(bones);
        let mut rotations = Vec::with_capacity(bones);

        for index in 0..bones {
            let local_rotation = self.rotations[index];
            match skeleton.bones()[index].parent {
                None => {
                    positions.push(self.translations[index]);
                    rotations.push(local_rotation);
                }
                Some(parent) => {
                    let parent = parent as usize;
                    // `Skeleton::new` が parent < index を保証しているので、ここは常に成功する。
                    let (Some(parent_position), Some(parent_rotation)) =
                        (positions.get(parent).copied(), rotations.get(parent).copied())
                    else {
                        return Err(SkeletonError::ParentAfterChild {
                            bone: index,
                            parent,
                        });
                    };
                    positions.push(parent_position + parent_rotation * self.translations[index]);
                    rotations.push(parent_rotation * local_rotation);
                }
            }
        }

        Ok(WorldPose {
            positions,
            rotations,
        })
    }
}

/// ワールド姿勢（ワールド座標の位置と回転の配列）。
#[derive(Debug, Clone, PartialEq)]
pub struct WorldPose {
    /// 各ボーンのワールド位置。
    pub positions: Vec<Vec3>,
    /// 各ボーンのワールド回転。
    pub rotations: Vec<Quat>,
}

impl WorldPose {
    /// ボーン数。
    pub fn len(&self) -> usize {
        self.positions.len()
    }

    /// ボーンが 1 本も無いか。
    pub fn is_empty(&self) -> bool {
        self.positions.is_empty()
    }

    /// ワールド位置。
    pub fn position(&self, bone: usize) -> Option<Vec3> {
        self.positions.get(bone).copied()
    }

    /// ワールド回転。
    pub fn rotation(&self, bone: usize) -> Option<Quat> {
        self.rotations.get(bone).copied()
    }
}

/// 固定刻みの時間管理。
///
/// シミュレーション（IK と揺れ物理）は**フレーム時間に依存させない**。描画フレームの経過時間を
/// 積み、決められた刻みの回数だけ進める。1 フレームで進める回数には上限があり、
/// 重いフレームで「追いつこうとして更に重くなる」スパイラルを避ける。
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct FixedStep {
    hz: u32,
    step: f32,
    accumulator: f32,
    max_steps: u32,
}

impl FixedStep {
    /// 既定の刻み（90Hz）。VR の代表的なリフレッシュレートに合わせた設計案。
    pub const DEFAULT_HZ: u32 = 90;

    /// 1 フレームで進める既定の上限回数。
    pub const DEFAULT_MAX_STEPS: u32 = 4;

    /// 刻みを作る。`hz` が 0 のときは 1Hz に丸める（発散させない）。
    pub fn new(hz: u32) -> Self {
        let hz = hz.max(1);
        Self {
            hz,
            step: 1.0 / hz as f32,
            accumulator: 0.0,
            max_steps: Self::DEFAULT_MAX_STEPS,
        }
    }

    /// 90Hz の刻み。
    pub fn standard() -> Self {
        Self::new(Self::DEFAULT_HZ)
    }

    /// 1 フレームで進める回数の上限を変える。
    pub fn with_max_steps(mut self, max_steps: u32) -> Self {
        self.max_steps = max_steps.max(1);
        self
    }

    /// 刻み（秒）。
    pub fn step_seconds(&self) -> f32 {
        self.step
    }

    /// 刻みの周波数。
    pub fn hz(&self) -> u32 {
        self.hz
    }

    /// 次に進める回数。経過時間 `dt` を積み、刻みを超えた分だけ返す。
    ///
    /// `dt` が有限で正でなければ 0 を返す。`dt` が上限を超える場合は上限までに切り詰める
    /// （処理落ちの後にシミュレーションが暴走しないようにする）。
    pub fn advance(&mut self, dt: f32) -> u32 {
        if !dt.is_finite() || dt <= 0.0 {
            return 0;
        }

        let cap = self.step * self.max_steps as f32;
        self.accumulator += dt.min(cap);

        let threshold = self.step * (1.0 - 1e-6);
        let mut steps = 0;
        while self.accumulator >= threshold && steps < self.max_steps {
            self.accumulator -= self.step;
            steps += 1;
        }
        if self.accumulator < 0.0 {
            self.accumulator = 0.0;
        }
        steps
    }

    /// 積み残しを捨てる（テレポート・ワールド切替時）。
    pub fn reset(&mut self) {
        self.accumulator = 0.0;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn chain(len: usize) -> Skeleton {
        let mut bones = vec![Bone::root(Vec3::ZERO, Quat::IDENTITY)];
        for index in 1..len {
            bones.push(Bone::child(
                (index - 1) as u16,
                Vec3::new(0.0, 1.0, 0.0),
                Quat::IDENTITY,
            ));
        }
        Skeleton::new(bones).expect("骨格を作れる")
    }

    #[test]
    fn empty_skeleton_is_rejected() {
        assert_eq!(
            Skeleton::new(Vec::new()).unwrap_err(),
            SkeletonError::EmptySkeleton
        );
    }

    #[test]
    fn parent_after_child_is_rejected() {
        let bones = vec![
            Bone::child(1, Vec3::ZERO, Quat::IDENTITY),
            Bone::root(Vec3::ZERO, Quat::IDENTITY),
        ];
        assert_eq!(
            Skeleton::new(bones).unwrap_err(),
            SkeletonError::ParentAfterChild { bone: 0, parent: 1 }
        );
    }

    #[test]
    fn multiple_roots_are_rejected() {
        let bones = vec![
            Bone::root(Vec3::ZERO, Quat::IDENTITY),
            Bone::root(Vec3::ZERO, Quat::IDENTITY),
        ];
        assert_eq!(
            Skeleton::new(bones).unwrap_err(),
            SkeletonError::MultipleRoots { roots: 2 }
        );
    }

    #[test]
    fn too_many_bones_are_rejected() {
        let mut bones = vec![Bone::root(Vec3::ZERO, Quat::IDENTITY)];
        for index in 1..=MAX_BONES {
            bones.push(Bone::child(
                (index - 1) as u16,
                Vec3::ZERO,
                Quat::IDENTITY,
            ));
        }
        assert!(matches!(
            Skeleton::new(bones),
            Err(SkeletonError::TooManyBones { .. })
        ));
    }

    #[test]
    fn rest_pose_fk_accumulates() {
        let skeleton = chain(3);
        let world = skeleton
            .rest_pose()
            .to_world(&skeleton)
            .expect("FK できる");

        assert!((world.positions[0] - Vec3::ZERO).length() < 1e-6);
        assert!((world.positions[1] - Vec3::new(0.0, 1.0, 0.0)).length() < 1e-6);
        assert!((world.positions[2] - Vec3::new(0.0, 2.0, 0.0)).length() < 1e-6);
    }

    #[test]
    fn parent_rotation_moves_child() {
        let skeleton = chain(2);
        let mut pose = skeleton.rest_pose();
        // ルートを Z 軸 90 度回すと、子の (0,1,0) は (-1,0,0) に来る。
        pose.set(
            0,
            Vec3::ZERO,
            Quat::from_rotation_z(std::f32::consts::FRAC_PI_2),
        )
        .expect("書き換えられる");

        let world = pose.to_world(&skeleton).expect("FK できる");
        let child = world.position(1).expect("子がある");
        assert!((child - Vec3::new(-1.0, 0.0, 0.0)).length() < 1e-5, "{child:?}");
    }

    #[test]
    fn pose_count_mismatch_is_rejected() {
        let skeleton = chain(3);
        let pose = LocalPose::new(vec![Vec3::ZERO; 2], vec![Quat::IDENTITY; 2]).expect("作れる");
        assert_eq!(
            pose.to_world(&skeleton).unwrap_err(),
            SkeletonError::PoseCountMismatch { bones: 3, pose: 2 }
        );
    }

    #[test]
    fn same_input_gives_identical_output() {
        let skeleton = chain(6);
        let simulate = || {
            let mut pose = skeleton.rest_pose();
            for step in 0..1000u32 {
                let angle = step as f32 * 0.01;
                pose.set(0, Vec3::ZERO, Quat::from_rotation_y(angle))
                    .expect("書き換えられる");
                let world = pose.to_world(&skeleton).expect("FK できる");
                std::hint::black_box(world);
            }
            pose.to_world(&skeleton).expect("FK できる")
        };

        let first = simulate();
        let second = simulate();

        // ビット単位で一致すること（浮動小数の順序を変えない限り崩れない）。
        let bits = |pose: &WorldPose| -> Vec<u32> {
            pose.positions
                .iter()
                .flat_map(|v| [v.x.to_bits(), v.y.to_bits(), v.z.to_bits()])
                .chain(pose.rotations.iter().flat_map(|q| {
                    [q.x.to_bits(), q.y.to_bits(), q.z.to_bits(), q.w.to_bits()]
                }))
                .collect()
        };
        assert_eq!(bits(&first), bits(&second));
    }

    #[test]
    fn fixed_step_runs_ninety_times_per_second() {
        let mut step = FixedStep::standard();
        let mut total = 0;
        for _ in 0..90 {
            total += step.advance(1.0 / 90.0);
        }
        assert_eq!(total, 90);
    }

    #[test]
    fn fixed_step_clamps_huge_delta() {
        let mut step = FixedStep::standard();
        assert_eq!(step.advance(10.0), FixedStep::DEFAULT_MAX_STEPS);
        // 切り詰めた後も、積み残しが残って連鎖的に増えないこと。
        assert_eq!(step.advance(0.0), 0);
    }

    #[test]
    fn fixed_step_ignores_invalid_delta() {
        let mut step = FixedStep::standard();
        assert_eq!(step.advance(f32::NAN), 0);
        assert_eq!(step.advance(f32::INFINITY), 0);
        assert_eq!(step.advance(-1.0), 0);
    }

    #[test]
    fn zero_hz_is_clamped() {
        let step = FixedStep::new(0);
        assert_eq!(step.hz(), 1);
        assert!((step.step_seconds() - 1.0).abs() < 1e-6);
    }
}
