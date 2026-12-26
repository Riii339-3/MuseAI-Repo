//! 揺れ物理のパラメータ（U-17 / P2-4）。`JigglePointParameters.cs` の移植。
//!
//! **MIT License, Copyright (c) naelstrof**（`Basis/Packages/com.gator-dragon-games.jigglephysics/LICENSE`、
//! 上流 `BasisVR/UnityJigglePhysics` も MIT）。`THIRD_PARTY_NOTICES.md` 参照。
//!
//! 上流は Unity の `AnimationCurve` で根元からの距離に応じてパラメータを変える。
//! ここでは Unity の滑らかな曲線と同じ **3 次エルミート補間**を実装して置き換える
//! （区間の両端の値と接線で決まる。`AnimationCurve` の既定と同じ式）。

/// 曲線のキー。Unity の `Keyframe` に対応する。
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct CurveKey {
    /// 時刻（0〜1 を想定）。
    pub time: f32,
    /// 値。
    pub value: f32,
    /// 左側の接線。
    pub in_tangent: f32,
    /// 右側の接線。
    pub out_tangent: f32,
}

impl CurveKey {
    /// 接線を指定して作る。
    pub fn new(time: f32, value: f32, in_tangent: f32, out_tangent: f32) -> Self {
        Self {
            time,
            value,
            in_tangent,
            out_tangent,
        }
    }

    /// 接線 0（なだらか）のキー。
    pub fn flat(time: f32, value: f32) -> Self {
        Self::new(time, value, 0.0, 0.0)
    }
}

/// 距離に応じた係数（上流 `AnimationCurve` の代わり）。
#[derive(Debug, Clone, PartialEq, Default)]
pub struct Curve {
    keys: Vec<CurveKey>,
}

impl Curve {
    /// 常に同じ値を返す曲線（上流 `kUnitCurve` 相当）。
    pub fn constant(value: f32) -> Self {
        Self {
            keys: vec![CurveKey::flat(0.0, value), CurveKey::flat(1.0, value)],
        }
    }

    /// キーから作る（時刻順に整列する）。
    pub fn new(mut keys: Vec<CurveKey>) -> Self {
        keys.sort_by(|a, b| a.time.total_cmp(&b.time));
        Self { keys }
    }

    /// キー。
    pub fn keys(&self) -> &[CurveKey] {
        &self.keys
    }

    /// 時刻 `t` の値を返す（両端の外側は端の値で一定）。
    pub fn evaluate(&self, t: f32) -> f32 {
        match self.keys.len() {
            0 => 0.0,
            1 => self.keys[0].value,
            _ => {
                let first = self.keys[0];
                if t <= first.time {
                    return first.value;
                }
                let last = self.keys[self.keys.len() - 1];
                if t >= last.time {
                    return last.value;
                }
                for pair in self.keys.windows(2) {
                    let (a, b) = (pair[0], pair[1]);
                    if t <= b.time {
                        let span = b.time - a.time;
                        if span <= f32::EPSILON {
                            return b.value;
                        }
                        let u = (t - a.time) / span;
                        // 3 次エルミート（Unity の滑らかな曲線と同じ式）。
                        let u2 = u * u;
                        let u3 = u2 * u;
                        return (2.0 * u3 - 3.0 * u2 + 1.0) * a.value
                            + (u3 - 2.0 * u2 + u) * span * a.out_tangent
                            + (-2.0 * u3 + 3.0 * u2) * b.value
                            + (u3 - u2) * span * b.in_tangent;
                    }
                }
                last.value
            }
        }
    }
}

/// 曲線つきの係数（上流 `JiggleTreeCurvedFloat`）。
#[derive(Debug, Clone, PartialEq)]
pub struct CurvedFloat {
    /// 基本の倍率。
    pub value: f32,
    /// 曲線を使うか。
    pub curve_enabled: bool,
    /// 曲線。
    pub curve: Curve,
}

impl CurvedFloat {
    /// 曲線なしで作る（上流のコンストラクタ）。
    pub fn new(value: f32) -> Self {
        Self {
            value,
            curve_enabled: false,
            curve: Curve::constant(1.0),
        }
    }

    /// 曲線つきで作る。
    pub fn with_curve(value: f32, curve: Curve) -> Self {
        Self {
            value,
            curve_enabled: true,
            curve,
        }
    }

    /// 時刻 `t`（0〜1 を想定）の値。
    pub fn evaluate(&self, t: f32) -> f32 {
        if self.curve_enabled {
            self.value * self.curve.evaluate(t)
        } else {
            self.value
        }
    }

    /// 0〜1 に丸める（上流 `Ensure01`）。
    pub fn ensure01(&mut self) {
        self.value = self.value.clamp(0.0, 1.0);
    }

    /// 負を 0 に丸める（上流 `EnsureNonNegative`）。
    pub fn ensure_non_negative(&mut self) {
        if self.value < 0.0 {
            self.value = 0.0;
        }
    }
}

/// 1 点分のパラメータ（上流 `JigglePointParameters`）。
#[derive(Debug, Clone, Copy, PartialEq, Default)]
pub struct PointParameters {
    /// 根元の弾性。
    pub root_elasticity: f32,
    /// 角度の弾性。
    pub angle_elasticity: f32,
    /// 角度制限を使うか。
    pub angle_limited: bool,
    /// 角度制限。
    pub angle_limit: f32,
    /// 角度制限の柔らかさ。
    pub angle_limit_soften: f32,
    /// 長さの弾性。
    pub length_elasticity: f32,
    /// 弾性の柔らかさ。
    pub elasticity_soften: f32,
    /// 重力の倍率。
    pub gravity_multiplier: f32,
    /// ブレンド率。
    pub blend: f32,
    /// 空気抵抗。
    pub air_drag: f32,
    /// 抵抗。
    pub drag: f32,
    /// 根元の動きを無視する量。
    pub ignore_root_motion: f32,
    /// 当たり判定の半径。
    pub collision_radius: f32,
}

impl PointParameters {
    /// 有限かどうかを確かめる（上流 `GetIsValid`）。
    ///
    /// 上流と同じく、**どの値が悪いか**を返す（作業ログにそのまま出せるように）。
    pub fn get_is_valid(&self) -> Result<(), &'static str> {
        let values = [
            (self.root_elasticity, "rootElasticity"),
            (self.angle_elasticity, "angleElasticity"),
            (self.angle_limit, "angleLimit"),
            (self.angle_limit_soften, "angleLimitSoften"),
            (self.length_elasticity, "lengthElasticity"),
            (self.elasticity_soften, "elasticitySoften"),
            (self.gravity_multiplier, "gravityMultiplier"),
            (self.blend, "blend"),
            (self.air_drag, "airDrag"),
            (self.drag, "drag"),
            (self.ignore_root_motion, "ignoreRootMotion"),
            (self.collision_radius, "collisionRadius"),
        ];
        for (value, name) in values {
            if !value.is_finite() {
                return Err(name);
            }
        }
        Ok(())
    }
}

/// 木（チェーン）ごとの入力パラメータ（上流 `JiggleTreeInputParameters`）。
#[derive(Debug, Clone, PartialEq)]
pub struct TreeInputParameters {
    /// 詳細設定を使うか。
    pub advanced_toggle: bool,
    /// 当たり判定を使うか。
    pub collision_toggle: bool,
    /// 角度制限を使うか。
    pub angle_limit_toggle: bool,
    /// 硬さ（0〜1）。
    pub stiffness: CurvedFloat,
    /// 柔らかさ（0〜1）。
    pub soften: f32,
    /// 角度制限（0〜1）。
    pub angle_limit: CurvedFloat,
    /// 角度制限の柔らかさ（0〜1）。
    pub angle_limit_soften: f32,
    /// 根元の伸び（0〜1）。
    pub root_stretch: f32,
    /// 根元の動きを無視する量（0〜1）。
    pub ignore_root_motion: f32,
    /// 伸び（0〜1）。
    pub stretch: CurvedFloat,
    /// 抵抗（0〜1）。
    pub drag: CurvedFloat,
    /// 空気抵抗（0〜1）。
    pub air_drag: CurvedFloat,
    /// 重力（任意）。
    pub gravity: CurvedFloat,
    /// 当たり判定の半径（0 以上）。
    pub collision_radius: CurvedFloat,
    /// ブレンド率（0〜1）。
    pub blend: f32,
    /// ブレンドを使うか。
    pub use_blend: bool,
}

impl Default for TreeInputParameters {
    /// 上流 `JiggleTreeInputParameters.Default`。
    fn default() -> Self {
        Self {
            advanced_toggle: false,
            collision_toggle: false,
            angle_limit_toggle: false,
            stiffness: CurvedFloat::new(0.8),
            soften: 0.0,
            angle_limit: CurvedFloat::new(0.5),
            angle_limit_soften: 0.0,
            root_stretch: 0.0,
            ignore_root_motion: 0.0,
            stretch: CurvedFloat::new(0.1),
            drag: CurvedFloat::new(0.1),
            air_drag: CurvedFloat::new(0.0),
            gravity: CurvedFloat::new(1.0),
            collision_radius: CurvedFloat::new(0.1),
            blend: 1.0,
            use_blend: false,
        }
    }
}

impl TreeInputParameters {
    /// 根元からの正規化距離 `t` に対する 1 点分のパラメータ（上流 `ToJigglePointParameters`）。
    pub fn to_point_parameters(&self, normalized_distance_from_root: f32) -> PointParameters {
        let t = normalized_distance_from_root.clamp(0.0, 1.0);
        let advanced = self.advanced_toggle;

        let stiff = self.stiffness.evaluate(t);
        let drag_value = self.drag.evaluate(t);
        let air_value = self.air_drag.evaluate(t);
        let gravity_value = self.gravity.evaluate(t);

        let stretch_value = if advanced { self.stretch.evaluate(t) } else { 0.0 };
        let angle_limit_value = if self.angle_limit_toggle {
            self.angle_limit.evaluate(t)
        } else {
            0.0
        };
        let collision_value = if self.collision_toggle && advanced {
            self.collision_radius.evaluate(t)
        } else {
            0.0
        };

        let stiff_sq = stiff * stiff;
        let one_minus_stretch = 1.0 - stretch_value;
        let length_elasticity = if advanced {
            one_minus_stretch * one_minus_stretch
        } else {
            1.0
        };
        let soften_sq = if advanced { self.soften * self.soften } else { 0.0 };

        PointParameters {
            root_elasticity: if advanced { 1.0 - self.root_stretch } else { 1.0 },
            angle_elasticity: stiff_sq,
            angle_limited: self.angle_limit_toggle,
            angle_limit: angle_limit_value,
            angle_limit_soften: self.angle_limit_soften,
            length_elasticity,
            elasticity_soften: soften_sq,
            gravity_multiplier: gravity_value,
            blend: if self.use_blend { self.blend.clamp(0.0, 1.0) } else { 1.0 },
            drag: drag_value,
            air_drag: air_value,
            ignore_root_motion: if advanced { self.ignore_root_motion } else { 0.0 },
            collision_radius: collision_value,
        }
    }

    /// 編集時の丸め（上流 `OnValidate`）。
    pub fn on_validate(&mut self) {
        self.collision_radius.ensure_non_negative();
        self.stiffness.ensure01();
        self.angle_limit.ensure01();
        self.drag.ensure01();
        self.air_drag.ensure01();
        self.stretch.ensure01();
        self.root_stretch = self.root_stretch.clamp(0.0, 1.0);
        self.ignore_root_motion = self.ignore_root_motion.clamp(0.0, 1.0);
        self.soften = self.soften.clamp(0.0, 1.0);
        self.angle_limit_soften = self.angle_limit_soften.clamp(0.0, 1.0);
        self.blend = self.blend.clamp(0.0, 1.0);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn 曲線は両端で一定になる() {
        let curve = Curve::new(vec![CurveKey::flat(0.0, 1.0), CurveKey::flat(1.0, 2.0)]);
        assert!((curve.evaluate(-1.0) - 1.0).abs() < 1e-6);
        assert!((curve.evaluate(2.0) - 2.0).abs() < 1e-6);
    }

    #[test]
    fn 曲線はなめらかに補間する() {
        // 接線 0 の 2 キーは S 字（中間で 0.5）。
        let curve = Curve::new(vec![CurveKey::flat(0.0, 0.0), CurveKey::flat(1.0, 1.0)]);
        assert!((curve.evaluate(0.5) - 0.5).abs() < 1e-6);
        assert!(curve.evaluate(0.25) < 0.5);
        assert!(curve.evaluate(0.75) > 0.5);
    }

    #[test]
    fn 一定の曲線は値によらず同じ() {
        let curve = Curve::constant(1.0);
        for t in [0.0, 0.3, 0.7, 1.0] {
            assert!((curve.evaluate(t) - 1.0).abs() < 1e-6);
        }
    }

    #[test]
    fn 曲線つき係数は倍率を掛ける() {
        let mut curved = CurvedFloat::new(0.5);
        assert!((curved.evaluate(0.5) - 0.5).abs() < 1e-6);

        curved = CurvedFloat::with_curve(
            0.5,
            Curve::new(vec![CurveKey::flat(0.0, 1.0), CurveKey::flat(1.0, 2.0)]),
        );
        assert!((curved.evaluate(0.0) - 0.5).abs() < 1e-6);
        assert!((curved.evaluate(1.0) - 1.0).abs() < 1e-6);
    }

    #[test]
    fn 既定のパラメータは有効() {
        let params = TreeInputParameters::default().to_point_parameters(0.5);
        assert!(params.get_is_valid().is_ok(), "{:?}", params.get_is_valid());
        assert!((params.blend - 1.0).abs() < 1e-6);
        assert!((params.root_elasticity - 1.0).abs() < 1e-6);
        assert!((params.length_elasticity - 1.0).abs() < 1e-6);
        assert!((params.collision_radius).abs() < 1e-6);
    }

    #[test]
    fn 詳細設定を切ると根元と伸びが既定になる() {
        let mut input = TreeInputParameters::default();
        input.advanced_toggle = false;
        input.root_stretch = 0.5;
        input.stretch = CurvedFloat::new(0.4);
        let params = input.to_point_parameters(0.5);

        assert!((params.root_elasticity - 1.0).abs() < 1e-6);
        assert!((params.length_elasticity - 1.0).abs() < 1e-6);
    }

    #[test]
    fn 詳細設定を入れると値が反映される() {
        let mut input = TreeInputParameters::default();
        input.advanced_toggle = true;
        input.root_stretch = 0.25;
        input.stretch = CurvedFloat::new(0.5);
        input.soften = 0.5;
        let params = input.to_point_parameters(0.5);

        assert!((params.root_elasticity - 0.75).abs() < 1e-6);
        assert!((params.length_elasticity - 0.25).abs() < 1e-6);
        assert!((params.elasticity_soften - 0.25).abs() < 1e-6);
    }

    #[test]
    fn 当たり判定は詳細設定とトグルの両方が要る() {
        let mut input = TreeInputParameters::default();
        input.collision_toggle = true;
        input.advanced_toggle = false;
        assert!((input.to_point_parameters(0.5).collision_radius).abs() < 1e-6);

        input.advanced_toggle = true;
        assert!((input.to_point_parameters(0.5).collision_radius - 0.1).abs() < 1e-6);
    }

    #[test]
    fn 非有限の値は弾く() {
        let mut params = PointParameters::default();
        assert!(params.get_is_valid().is_ok());
        params.air_drag = f32::NAN;
        assert_eq!(params.get_is_valid(), Err("airDrag"));

        params.air_drag = 0.0;
        params.gravity_multiplier = f32::INFINITY;
        assert_eq!(params.get_is_valid(), Err("gravityMultiplier"));
    }

    #[test]
    fn 編集時の丸めは範囲を守る() {
        let mut input = TreeInputParameters::default();
        input.stiffness = CurvedFloat::new(2.0);
        input.collision_radius = CurvedFloat::new(-1.0);
        input.blend = 5.0;
        input.root_stretch = -2.0;
        input.on_validate();

        assert!((input.stiffness.value - 1.0).abs() < 1e-6);
        assert!((input.collision_radius.value).abs() < 1e-6);
        assert!((input.blend - 1.0).abs() < 1e-6);
        assert!((input.root_stretch).abs() < 1e-6);
    }
}
