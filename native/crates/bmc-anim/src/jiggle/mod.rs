//! 揺れ物理（U-17 / P2-4）。`com.gator-dragon-games.jigglephysics` の移植。
//!
//! 移植元: `BasisVR/Basis` @ `881ebff4e6dd` の
//! `Basis/Packages/com.gator-dragon-games.jigglephysics/Scripts/`。
//! **MIT License, Copyright (c) naelstrof**（上流 `BasisVR/UnityJigglePhysics` も MIT）。
//! 全文は `THIRD_PARTY_NOTICES.md` を参照。
//!
//! 移植した範囲:
//!
//! * [`params`] — 距離に応じたパラメータ（`JigglePointParameters` / `JiggleTreeInputParameters`）
//! * [`collider`] — 球・カプセル・平面（`JiggleCollider`）
//! * [`sim`] — 積分と拘束（`JiggleJobSimulate`）。掴みと広域マップは移植していない

pub mod collider;
pub mod params;
pub mod sim;

pub use collider::{CapsuleAxis, Collider, ColliderType};
pub use params::{Curve, CurveKey, CurvedFloat, PointParameters, TreeInputParameters};
pub use sim::{PoseOut, SimConfig, SimPoint, SimTree};
