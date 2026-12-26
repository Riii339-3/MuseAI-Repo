//! 上流の数学ヘルパー（`BasisIKMath` / `BasisQuaternionExt` / `BasisTwistSolveCore` 相当）。
//!
//! `Basis/Packages/com.basis.eeriemovement/Core/BasisLimbSolveCores.cs` と
//! 同 `Structs/…` の実装を写したもの。**MIT License, Copyright (c) 2026 Raliv and Gator Dragon Games**
//! （`THIRD_PARTY_NOTICES.md`）。
//!
//! 角度は呼び出し側の単位に合わせる（関数名に `_deg` が付くものは度、`_rad` はラジアン）。

use glam::{Mat3, Quat, Vec3};

/// 上流 `BasisIKMath.epsilon`。
pub const EPSILON: f32 = 1e-5;
/// 上流 `BasisIKMath.sqrEpsilon`。
pub const SQR_EPSILON: f32 = 1e-8;
/// 上流 `BasisIKMath.MaxReachSoftFraction`。
pub const MAX_REACH_SOFT_FRACTION: f32 = 0.1;

/// 上流 `BasisIKMath.Saturate`（0〜1 に丸める。NaN は 0 になる）。
pub fn saturate(value: f32) -> f32 {
    if value < 0.0 {
        0.0
    } else if value > 1.0 {
        1.0
    } else {
        value
    }
}

/// 上流 `BasisArmSolveCore.Smoothstep`（`a`→`b` の間をなめらかに 0→1）。
pub fn smoothstep(a: f32, b: f32, value: f32) -> f32 {
    let t = if b > a {
        ((value - a) / (b - a)).clamp(0.0, 1.0)
    } else if value >= b {
        1.0
    } else {
        0.0
    };
    t * t * (3.0 - 2.0 * t)
}

/// 上流 `BasisIKMath.SoftCap`（上限の手前 `soft_span` からなめらかに頭打ちにする）。
pub fn soft_cap(distance: f32, cap: f32, soft_span: f32) -> f32 {
    if !(soft_span > EPSILON) {
        return if distance < cap { distance } else { cap };
    }
    let start = cap - soft_span;
    if distance <= start {
        return distance;
    }
    cap - soft_span * (-(distance - start) / soft_span).exp()
}

/// 上流 `BasisIKMath.SignedAngleRad`。
pub fn signed_angle_rad(from: Vec3, to: Vec3, axis: Vec3) -> f32 {
    let denom = (from.length_squared() * to.length_squared()).sqrt();
    if !(denom > EPSILON) {
        return 0.0;
    }
    let cos = (from.dot(to) / denom).clamp(-1.0, 1.0);
    let angle = cos.acos();
    if axis.dot(from.cross(to)) < 0.0 {
        -angle
    } else {
        angle
    }
}

/// Unity `Vector3.SignedAngle`（度）。
pub fn signed_angle_deg(from: Vec3, to: Vec3, axis: Vec3) -> f32 {
    signed_angle_rad(from, to, axis).to_degrees()
}

/// 上流 `BasisIKMath.AngleDeg`。
pub fn angle_deg(from: Vec3, to: Vec3) -> f32 {
    let denom = (from.length_squared() * to.length_squared()).sqrt();
    if denom < EPSILON {
        return 0.0;
    }
    (from.dot(to) / denom).clamp(-1.0, 1.0).acos().to_degrees()
}

/// 上流 `BasisIKMath.TriangleAngle`（3 辺から角を求める。ラジアン）。
pub fn triangle_angle(opposite: f32, side1: f32, side2: f32) -> f32 {
    if side1 <= EPSILON || side2 <= EPSILON {
        return 0.0;
    }
    let cos =
        ((side1 * side1 + side2 * side2 - opposite * opposite) / (2.0 * side1 * side2)).clamp(-1.0, 1.0);
    cos.acos()
}

/// 上流 `BasisIKMath.TwistAngleRad`（軸まわりのねじれ角。ラジアン）。
pub fn twist_angle_rad(q: Quat, axis: Vec3) -> f32 {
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

/// 上流 `BasisTwistSolveCore.ExtractTwist`（軸まわりの成分だけを取り出して正規化）。
pub fn extract_twist(q: Quat, axis: Vec3) -> Quat {
    let raw = Vec3::new(q.x, q.y, q.z);
    let projected = axis * raw.dot(axis);
    let mut twist = Quat::from_xyzw(projected.x, projected.y, projected.z, q.w);
    let mag_sq = twist.length_squared();
    if mag_sq < SQR_EPSILON {
        return Quat::IDENTITY;
    }
    twist = Quat::from_xyzw(
        twist.x / mag_sq.sqrt(),
        twist.y / mag_sq.sqrt(),
        twist.z / mag_sq.sqrt(),
        twist.w / mag_sq.sqrt(),
    );
    twist
}

/// 上流 `BasisTwistSolveCore.SignedTwistAngleDeg`。
pub fn signed_twist_angle_deg(q: Quat, axis: Vec3) -> f32 {
    let twist = extract_twist(q, axis);
    let mut s = twist.x * axis.x + twist.y * axis.y + twist.z * axis.z;
    let mut w = twist.w;
    if w < 0.0 {
        w = -w;
        s = -s;
    }
    2.0 * s.atan2(w).to_degrees()
}

/// 上流 `BasisTwistSolveCore.BindOrIdentity`（ほぼゼロの四元数を単位に置き換える）。
pub fn bind_or_identity(q: Quat) -> Quat {
    let mag_sq = q.length_squared();
    if mag_sq < SQR_EPSILON {
        return Quat::IDENTITY;
    }
    let inv = 1.0 / mag_sq.sqrt();
    Quat::from_xyzw(q.x * inv, q.y * inv, q.z * inv, q.w * inv)
}

/// 上流 `BasisTwistSolveCore.SegmentPositionFraction`。
pub fn segment_position_fraction(parent: Vec3, child: Vec3, point: Vec3) -> f32 {
    let segment = child - parent;
    let len_sq = segment.length_squared();
    if len_sq < SQR_EPSILON {
        return 0.0;
    }
    ((point - parent).dot(segment) / len_sq).clamp(0.0, 1.0)
}

/// Unity `Vector3.ProjectOnPlane`（法線は正規化済みを前提にする）。
pub fn project_on_plane(vector: Vec3, normal: Vec3) -> Vec3 {
    vector - normal * vector.dot(normal)
}

/// `Mathf.InverseLerp`。
pub fn inverse_lerp(a: f32, b: f32, value: f32) -> f32 {
    if (b - a).abs() <= f32::EPSILON {
        return 0.0;
    }
    ((value - a) / (b - a)).clamp(0.0, 1.0)
}

/// Unity `Quaternion.FromToRotation`（最短回転。逆平行は直交軸まわり 180 度）。
///
/// 上流は `BasisQuaternionExt.FromToRotation` を呼ぶが、その定義ファイルを特定できていないため、
/// Unity の同名 API と同じ定義で実装している（証跡 E1。`docs/phase0/06-u17-ik-physics.md` §9）。
pub fn from_to_rotation(from: Vec3, to: Vec3) -> Quat {
    let from = from.normalize_or_zero();
    let to = to.normalize_or_zero();
    if from.length_squared() <= SQR_EPSILON || to.length_squared() <= SQR_EPSILON {
        return Quat::IDENTITY;
    }
    let dot = from.dot(to).clamp(-1.0, 1.0);
    if dot >= 1.0 - 1e-6 {
        return Quat::IDENTITY;
    }
    if dot <= -1.0 + 1e-6 {
        let mut axis = if from.x.abs() < 0.9 {
            from.cross(Vec3::X)
        } else {
            from.cross(Vec3::Y)
        };
        if axis.length_squared() <= SQR_EPSILON {
            axis = Vec3::Y;
        }
        return Quat::from_axis_angle(axis.normalize(), std::f32::consts::PI);
    }
    let axis = from.cross(to);
    if axis.length_squared() <= SQR_EPSILON {
        return Quat::IDENTITY;
    }
    Quat::from_axis_angle(axis.normalize(), dot.acos())
}

/// 上流 `SafeFromToRotation`（どちらかがゼロ長なら単位回転）。
pub fn safe_from_to_rotation(from: Vec3, to: Vec3) -> Quat {
    if from.length_squared() > SQR_EPSILON && to.length_squared() > SQR_EPSILON {
        from_to_rotation(from, to)
    } else {
        Quat::IDENTITY
    }
}

/// Unity `Vector3.Slerp`（向きを球面で補間し、長さは線形に混ぜる）。
pub fn vector_slerp(from: Vec3, to: Vec3, t: f32) -> Vec3 {
    let from_len = from.length();
    let to_len = to.length();
    let start = from.normalize_or_zero();
    let end = to.normalize_or_zero();
    if start.length_squared() <= SQR_EPSILON || end.length_squared() <= SQR_EPSILON {
        return from.lerp(to, t);
    }
    let dot = start.dot(end).clamp(-1.0, 1.0);
    let theta = dot.acos() * t;
    let mut perpendicular = end - start * dot;
    if perpendicular.length_squared() > SQR_EPSILON {
        perpendicular = perpendicular.normalize();
    }
    let direction = start * theta.cos() + perpendicular * theta.sin();
    direction * (from_len * (1.0 - t) + to_len * t)
}

/// Unity `Quaternion.LookRotation`（+Z を `forward`、+Y を `up` に寄せる）。
///
/// 上流は Unity の左手系で動くが、本移植は右手系（glam）で一貫させる。
/// 式の形は同じで、入力側を右手系に揃えれば同じ構造になる（E4 検証時に左右の鏡像性を確認する）。
pub fn look_rotation(forward: Vec3, up: Vec3) -> Quat {
    let z = forward.normalize_or_zero();
    if z.length_squared() <= SQR_EPSILON {
        return Quat::IDENTITY;
    }
    let mut x = up.cross(z);
    if x.length_squared() <= SQR_EPSILON {
        // `up` が forward と平行。適当な直交軸を使う。
        let fallback = if z.x.abs() < 0.9 { Vec3::X } else { Vec3::Y };
        x = fallback.cross(z);
        if x.length_squared() <= SQR_EPSILON {
            return Quat::IDENTITY;
        }
    }
    let x = x.normalize();
    let y = z.cross(x);
    Quat::from_mat3(&Mat3::from_cols(x, y, z))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn smoothstep_covers_its_interval() {
        assert!(smoothstep(0.0, 1.0, -1.0) == 0.0);
        assert!(smoothstep(0.0, 1.0, 2.0) == 1.0);
        assert!((smoothstep(0.0, 1.0, 0.5) - 0.5).abs() < 1e-6);
        // `b <= a` のときは閾値としてだけ働く。
        assert!(smoothstep(1.0, 1.0, 0.5) == 0.0);
        assert!(smoothstep(1.0, 1.0, 1.0) == 1.0);
    }

    #[test]
    fn soft_cap_is_identity_below_the_span() {
        // 上限の手前までは素通し。
        assert!((soft_cap(0.5, 1.0, 0.2) - 0.5).abs() < 1e-6);
        // 柔らかさ 0 なら普通のクランプ。
        assert!((soft_cap(5.0, 1.0, 0.0) - 1.0).abs() < 1e-6);
        // 柔らかい領域では上限に漸近する（上限は越えない）。
        let near = soft_cap(0.95, 1.0, 0.1);
        assert!(near > 0.9 && near < 1.0, "{near}");
        let far = soft_cap(10.0, 1.0, 0.1);
        assert!(far <= 1.0 && far > 0.999, "{far}");
    }

    #[test]
    fn from_to_rotation_maps_one_vector_to_the_other() {
        let from = Vec3::new(0.0, 1.0, 0.0);
        let to = Vec3::new(1.0, 0.0, 0.0);
        let rotated = from_to_rotation(from, to) * from;
        assert!((rotated - to).length() < 1e-5, "{rotated:?}");
    }

    #[test]
    fn from_to_rotation_handles_opposite_vectors() {
        let from = Vec3::new(0.0, 1.0, 0.0);
        let rotated = from_to_rotation(from, -from) * from;
        assert!((rotated - (-from)).length() < 1e-5, "{rotated:?}");
    }

    #[test]
    fn look_rotation_points_z_forward() {
        let rotation = look_rotation(Vec3::Z, Vec3::Y);
        let forward = rotation * Vec3::Z;
        assert!((forward - Vec3::Z).length() < 1e-5, "{forward:?}");
        let up = rotation * Vec3::Y;
        assert!(up.y > 0.9, "{up:?}");
    }

    #[test]
    fn signed_angle_follows_the_axis() {
        let from = Vec3::X;
        let to = Vec3::Y;
        let positive = signed_angle_rad(from, to, Vec3::Z);
        let negative = signed_angle_rad(from, to, -Vec3::Z);
        assert!((positive - std::f32::consts::FRAC_PI_2).abs() < 1e-5, "{positive}");
        assert!((negative + std::f32::consts::FRAC_PI_2).abs() < 1e-5, "{negative}");
    }

    #[test]
    fn triangle_angle_matches_a_right_triangle() {
        // 3-4-5 の直角三角形。斜辺 5 の対角は 90 度。
        let angle = triangle_angle(5.0, 3.0, 4.0).to_degrees();
        assert!((angle - 90.0).abs() < 1e-3, "{angle}");
    }

    #[test]
    fn twist_angle_reads_the_component_around_the_axis() {
        // 軸まわり 0.5 ラジアンの回転は、同じ軸に対して 0.5 を返す。
        let q = Quat::from_axis_angle(Vec3::Y, 0.5);
        assert!((twist_angle_rad(q, Vec3::Y) - 0.5).abs() < 1e-4);
        assert!(twist_angle_rad(q, Vec3::X).abs() < 1e-4);
    }

    #[test]
    fn segment_fraction_is_clamped() {
        let a = Vec3::ZERO;
        let b = Vec3::new(0.0, 2.0, 0.0);
        assert!((segment_position_fraction(a, b, Vec3::new(0.0, 1.0, 0.0)) - 0.5).abs() < 1e-6);
        assert!((segment_position_fraction(a, b, Vec3::new(0.0, 5.0, 0.0)) - 1.0).abs() < 1e-6);
    }
}
