//! 揺れ物理のコライダ（U-17 / P2-4）。`JiggleCollider.cs` の移植。
//!
//! **MIT License, Copyright (c) naelstrof**（`THIRD_PARTY_NOTICES.md`）。
//!
//! 球・カプセル・平面の 3 種類。上流は `Transform` の行列からワールド半径・高さ・軸を作る。
//! ここでは [`glam::Mat4`] を受け取る（`read`）。

use glam::{Mat4, Vec3};

/// コライダの種類（上流 `JiggleColliderType`）。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum ColliderType {
    /// 球。
    #[default]
    Sphere,
    /// カプセル。
    Capsule,
    /// 平面。
    Plane,
}

/// カプセルの軸（上流 `CapsuleAxis`）。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum CapsuleAxis {
    /// X 軸。
    X,
    /// Y 軸。
    #[default]
    Y,
    /// Z 軸。
    Z,
}

/// コライダ（上流 `JiggleCollider`）。
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Collider {
    /// 有効か。
    pub enabled: bool,
    /// 種類。
    pub kind: ColliderType,
    /// ローカルの半径。
    pub radius: f32,
    /// ワールドの半径（`read` が更新する）。
    pub world_radius: f32,
    /// ローカルの高さ（カプセル）。
    pub height: f32,
    /// ワールドの高さ（`read` が更新する）。
    pub world_height: f32,
    /// カプセルの軸。
    pub capsule_axis: CapsuleAxis,
    /// ローカルのずらし量。
    pub local_offset: Vec3,
    /// ローカル→ワールドの行列（`read` が更新する）。
    pub local_to_world: Mat4,
}

impl Default for Collider {
    fn default() -> Self {
        Self {
            enabled: true,
            kind: ColliderType::Sphere,
            radius: 0.0,
            world_radius: 0.0,
            height: 0.0,
            world_height: 0.0,
            capsule_axis: CapsuleAxis::Y,
            local_offset: Vec3::ZERO,
            local_to_world: Mat4::IDENTITY,
        }
    }
}

impl Collider {
    /// 種類と寸法を指定して作る。
    pub fn new(kind: ColliderType, radius: f32, height: f32, capsule_axis: CapsuleAxis) -> Self {
        Self {
            kind,
            radius,
            height,
            capsule_axis,
            ..Self::default()
        }
    }

    /// 行列を読み込み、ワールド半径・高さ・位置を更新する（上流 `Read`）。
    ///
    /// ずらし量は**回転と拡大を掛けてから**足す（上流と同じ）。
    pub fn read(&mut self, matrix: Mat4) {
        let average_scale = (matrix.x_axis.truncate().length()
            + matrix.y_axis.truncate().length()
            + matrix.z_axis.truncate().length())
            / 3.0;

        self.world_radius = self.radius.max(0.0) * average_scale;
        self.world_height = self.height.max(0.0) * average_scale;

        let world_offset = matrix.x_axis.truncate() * self.local_offset.x
            + matrix.y_axis.truncate() * self.local_offset.y
            + matrix.z_axis.truncate() * self.local_offset.z;

        let mut updated = matrix;
        updated.w_axis += world_offset.extend(0.0);
        self.local_to_world = updated;
    }

    /// ワールド位置（上流 `localToWorldMatrix.c3.xyz`）。
    pub fn world_position(&self) -> Vec3 {
        self.local_to_world.w_axis.truncate()
    }

    /// カプセルのワールド軸（上流 `GetWorldAxis`）。退化時は +Y。
    pub fn world_axis(&self) -> Vec3 {
        let column = match self.capsule_axis {
            CapsuleAxis::X => self.local_to_world.x_axis.truncate(),
            CapsuleAxis::Y => self.local_to_world.y_axis.truncate(),
            CapsuleAxis::Z => self.local_to_world.z_axis.truncate(),
        };
        let normalized = column.normalize_or_zero();
        if normalized.length_squared() > 0.0 {
            normalized
        } else {
            Vec3::Y
        }
    }

    /// カプセルの両端（上流のギズモ描画と同じ計算）。
    pub fn capsule_ends(&self) -> (Vec3, Vec3) {
        let axis = self.world_axis();
        let half = self.world_height * 0.5;
        let center = self.world_position();
        (center + axis * half, center - axis * half)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn 拡大率からワールド半径を出す() {
        let mut collider = Collider::new(ColliderType::Sphere, 0.5, 0.0, CapsuleAxis::Y);
        collider.read(Mat4::from_scale(Vec3::splat(2.0)));
        assert!((collider.world_radius - 1.0).abs() < 1e-6);
    }

    #[test]
    fn 負の半径はゼロに丸める() {
        let mut collider = Collider::new(ColliderType::Sphere, -1.0, 0.0, CapsuleAxis::Y);
        collider.read(Mat4::IDENTITY);
        assert!(collider.world_radius.abs() < 1e-6);
    }

    #[test]
    fn ずらし量は行列の回転を経て足される() {
        let mut collider = Collider::new(ColliderType::Sphere, 0.1, 0.0, CapsuleAxis::Y);
        collider.local_offset = Vec3::new(0.0, 1.0, 0.0);
        collider.read(Mat4::IDENTITY);
        assert!((collider.world_position() - Vec3::Y).length() < 1e-6);
    }

    #[test]
    fn カプセルの軸は指定した列から取る() {
        let mut collider = Collider::new(ColliderType::Capsule, 0.1, 1.0, CapsuleAxis::Z);
        collider.read(Mat4::IDENTITY);
        assert!((collider.world_axis() - Vec3::Z).length() < 1e-6);

        collider.capsule_axis = CapsuleAxis::X;
        assert!((collider.world_axis() - Vec3::X).length() < 1e-6);
    }

    #[test]
    fn 退化した行列では軸が上方向になる() {
        let mut collider = Collider::new(ColliderType::Capsule, 0.1, 1.0, CapsuleAxis::Y);
        collider.read(Mat4::ZERO);
        assert!((collider.world_axis() - Vec3::Y).length() < 1e-6);
        assert!(collider.world_radius.abs() < 1e-6);
    }

    #[test]
    fn カプセルの両端は高さの半分だけ離れる() {
        let mut collider = Collider::new(ColliderType::Capsule, 0.1, 2.0, CapsuleAxis::Y);
        collider.read(Mat4::IDENTITY);
        let (top, bottom) = collider.capsule_ends();
        assert!((top - Vec3::Y).length() < 1e-6, "{top:?}");
        assert!((bottom + Vec3::Y).length() < 1e-6, "{bottom:?}");
    }
}
