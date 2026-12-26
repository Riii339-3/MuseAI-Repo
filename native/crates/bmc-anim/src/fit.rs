//! 体格フィット（U-17 / P2-3b）。`BasisBodyFitCores` の移植。
//!
//! # 移植元
//!
//! * `BasisVR/Basis` @ `881ebff4e6dd`
//!   * `Basis/Packages/com.basis.eeriemovement/Fitting/BasisBodyFitCores.cs`
//!     （`BasisBodyFitCore` / `BasisBodyEvidenceCore` / `BasisScaleFitCore`）
//!   * `Fitting/BasisBodyFitStatus.cs`、`Fitting/BasisScaleFitStatus.cs`、`Structs/BasisFittingStructs.cs`
//!
//! **MIT License**（`THIRD_PARTY_NOTICES.md`）。
//!
//! # 上流との関係
//!
//! 上流の `BasisBodyFitCore.Solve` は**腕だけ**を解く（脚と胴の縮尺は別経路）。
//! 本移植も同じで、[`body_fit_solve`] は `arm_status` しか埋めない。
//!
//! 対数空間で縮尺を解く [`scale_fit_solve`] は、目・腕スパン・腰高の 3 つを
//! 帯（feasible band）と重み付き対数平均でまとめる。`Mathf.Log` は自然対数。

/// 既定の最大偏差。
pub const DEFAULT_MAX_DEVIATION: f32 = 0.1;
/// 最大偏差の上限。
pub const MAX_DEVIATION_CEILING: f32 = 0.1;
/// これ以下の長さは「測れていない」。
pub const MIN_SEGMENT_METERS: f32 = 0.05;
/// 比率の下限。
pub const MIN_RATIO: f32 = 0.5;
/// 比率の上限。
pub const MAX_RATIO: f32 = 2.0;
/// 腰高の下限（目高に対する比）。
pub const MIN_HIP_FRACTION: f32 = 0.35;
/// 腰高の上限（目高に対する比）。
pub const MAX_HIP_FRACTION: f32 = 0.75;

/// 体格フィットの状態（上流 `BasisBodyFitStatus`）。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum BodyFitStatus {
    /// 合わせた。
    Fitted,
    /// 機能が切られている（既定）。
    #[default]
    Disabled,
    /// プレイヤーの目高が未計測。
    PlayerEyeHeightMissing,
    /// アバターの目高が読めない。
    AvatarEyeHeightMissing,
    /// プレイヤーの腕スパンが未計測。
    PlayerArmSpanMissing,
    /// アバターの腕スパンが読めない。
    AvatarArmSpanMissing,
    /// 肩幅と腕スパンが同じで腕が残らない。
    ArmLengthDegenerate,
    /// 比率が常識的な帯の外（較正ミスの疑い）。
    ArmRatioOutOfBand,
    /// 腰トラッカーが無い。
    HipsTrackerMissing,
    /// 腰トラッカーの高さが腰ではない。
    HipHeightImplausible,
    /// アバターの腰高が読めない。
    AvatarHipHeightMissing,
    /// アバターの腿から足首までが測れない。
    AvatarLegSpanDegenerate,
    /// アバターの腰から肩までが測れない。
    AvatarSpineSpanDegenerate,
    /// 腰高の比率が常識的な帯の外。
    HipRatioOutOfBand,
}

impl BodyFitStatus {
    /// 利用者向けの説明（上流 `Describe` の日本語版）。
    pub fn describe(self) -> &'static str {
        match self {
            BodyFitStatus::Fitted => "体格を合わせました",
            BodyFitStatus::Disabled => "切っています",
            BodyFitStatus::PlayerEyeHeightMissing => "目の高さがまだ測れていません（0.05 m 超が必要）",
            BodyFitStatus::AvatarEyeHeightMissing => "アバターの目の高さが読めません（0.05 m 超が必要）",
            BodyFitStatus::PlayerArmSpanMissing => {
                "身長が未計測なので腕スパンが分かりません。較正してください"
            }
            BodyFitStatus::AvatarArmSpanMissing => {
                "アバターの腕スパンが読めません。手の骨が欠けている可能性があります"
            }
            BodyFitStatus::ArmLengthDegenerate => "肩幅と腕スパンが同じで、縮尺できる腕が残りません",
            BodyFitStatus::ArmRatioOutOfBand => {
                "アバターとの腕の差が常識的な帯（0.5x〜2.0x）を超えています。較正フレームが怪しいです"
            }
            BodyFitStatus::HipsTrackerMissing => "腰トラッカーが無いので脚と胴の比が分かりません",
            BodyFitStatus::HipHeightImplausible => {
                "腰トラッカーが腰の高さにありません（目高の 35%〜75% を想定）"
            }
            BodyFitStatus::AvatarHipHeightMissing => "アバターの腰の骨の高さが読めません",
            BodyFitStatus::AvatarLegSpanDegenerate => {
                "アバターに縮尺できる腿から足首までの長さがありません"
            }
            BodyFitStatus::AvatarSpineSpanDegenerate => {
                "アバターに縮尺できる腰から肩までの長さがありません"
            }
            BodyFitStatus::HipRatioOutOfBand => {
                "アバターとの腰高の差が常識的な帯（0.5x〜2.0x）を超えています。較正フレームが怪しいです"
            }
        }
    }
}

/// 計測値（上流 `BasisBodyFitMeasurements`）。
#[derive(Debug, Clone, Copy, PartialEq, Default)]
pub struct BodyFitMeasurements {
    pub player_eye_height: f32,
    pub player_arm_span: f32,
    pub avatar_eye_height: f32,
    pub avatar_arm_span: f32,
    pub avatar_shoulder_width: f32,
    pub uniform_scale: f32,
}

/// フィット結果（上流 `BasisBodyFitResult`）。
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct BodyFitResult {
    pub arm_scale: f32,
    pub leg_scale: f32,
    pub torso_scale: f32,
    pub arm_status: BodyFitStatus,
    pub body_status: BodyFitStatus,
}

impl Default for BodyFitResult {
    fn default() -> Self {
        Self::IDENTITY
    }
}

impl BodyFitResult {
    /// 何も変えない結果。
    pub const IDENTITY: Self = Self {
        arm_scale: 1.0,
        leg_scale: 1.0,
        torso_scale: 1.0,
        arm_status: BodyFitStatus::Disabled,
        body_status: BodyFitStatus::Disabled,
    };

    /// 腕を合わせられたか。
    pub fn has_arm_fit(&self) -> bool {
        self.arm_status == BodyFitStatus::Fitted
    }

    /// 体を合わせられたか。
    pub fn has_body_fit(&self) -> bool {
        self.body_status == BodyFitStatus::Fitted
    }

    /// 全て 1 か。
    pub fn is_identity(&self) -> bool {
        approximately(self.arm_scale, 1.0)
            && approximately(self.leg_scale, 1.0)
            && approximately(self.torso_scale, 1.0)
    }
}

/// 上流 `Mathf.Approximately`（`1e-6` の相対許容）。
fn approximately(a: f32, b: f32) -> bool {
    (a - b).abs() <= 1e-6 * a.abs().max(b.abs()).max(1.0)
}

/// 上流 `BasisBodyFitCore.ArmSpanSlack`。
pub fn arm_span_slack(measurements: &BodyFitMeasurements, max_deviation: f32) -> f32 {
    let deviation = max_deviation.clamp(0.0, MAX_DEVIATION_CEILING);
    let arm_only = measurements.avatar_arm_span - measurements.avatar_shoulder_width.max(0.0);
    if arm_only > 0.0 {
        deviation * arm_only
    } else {
        0.0
    }
}

/// 上流 `BasisBodyFitCore.Solve`（腕のみ）。
pub fn body_fit_solve(measurements: &BodyFitMeasurements, max_deviation: f32) -> BodyFitResult {
    let mut result = BodyFitResult::IDENTITY;
    let deviation = max_deviation.clamp(0.0, MAX_DEVIATION_CEILING);
    if deviation <= 0.0 {
        return result;
    }

    if !plausible(measurements.player_eye_height) {
        result.arm_status = BodyFitStatus::PlayerEyeHeightMissing;
        return result;
    }
    if !plausible(measurements.avatar_eye_height) {
        result.arm_status = BodyFitStatus::AvatarEyeHeightMissing;
        return result;
    }

    let uniform_scale = measurements.uniform_scale;
    let to_avatar_space = if uniform_scale > 0.0 && uniform_scale.is_finite() {
        uniform_scale
    } else {
        measurements.avatar_eye_height / measurements.player_eye_height
    };

    solve_arms(measurements, to_avatar_space, deviation, &mut result);
    result
}

fn solve_arms(
    measurements: &BodyFitMeasurements,
    to_avatar_space: f32,
    deviation: f32,
    result: &mut BodyFitResult,
) {
    if !plausible(measurements.player_arm_span) {
        result.arm_status = BodyFitStatus::PlayerArmSpanMissing;
        return;
    }
    if !plausible(measurements.avatar_arm_span) {
        result.arm_status = BodyFitStatus::AvatarArmSpanMissing;
        return;
    }

    let shoulder_width = measurements.avatar_shoulder_width.max(0.0);
    let avatar_arm = (measurements.avatar_arm_span - shoulder_width) * 0.5;
    let player_arm = (measurements.player_arm_span * to_avatar_space - shoulder_width) * 0.5;

    if !plausible(avatar_arm) || !plausible(player_arm) {
        result.arm_status = BodyFitStatus::ArmLengthDegenerate;
        return;
    }

    let ratio = player_arm / avatar_arm;
    if !(MIN_RATIO..=MAX_RATIO).contains(&ratio) {
        result.arm_status = BodyFitStatus::ArmRatioOutOfBand;
        return;
    }

    result.arm_scale = ratio.clamp(1.0 - deviation, 1.0 + deviation);
    result.arm_status = BodyFitStatus::Fitted;
}

fn plausible(value: f32) -> bool {
    value > MIN_SEGMENT_METERS && value.is_finite()
}

// ---------------------------------------------------------------- 証拠の蓄積

/// 証拠の上限数（上流 `Capacity`）。
pub const EVIDENCE_CAPACITY: usize = 8;
/// 上位から何番目を使うか（外れ値の捨て数）。
pub const EVIDENCE_OUTLIER_REJECTION: usize = 2;
/// 信頼度が付き始めるサンプル数。
pub const MIN_SAMPLES_FOR_CONFIDENCE: u32 = 24;
/// 信頼度が満点になるサンプル数。
pub const SAMPLES_FOR_FULL_CONFIDENCE: u32 = 120;
/// 目の高さが落ち着いたとみなす速度（m/s）。
pub const MAX_EYE_SETTLE_SPEED: f32 = 0.35;
/// 腕スパンが落ち着いたとみなす速度（m/s）。
pub const MAX_SPAN_SETTLE_SPEED: f32 = 0.8;
/// 別人判定の落ち込み率。
pub const DIFFERENT_PERSON_DROP: f32 = 0.12;
/// 別人判定の連続フレーム数。
pub const DIFFERENT_PERSON_STREAK: u32 = 900;

/// 1 つの証拠列（上流 `BasisBodyEvidenceTrack`）。
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct EvidenceTrack {
    /// 降順の上位値。
    pub top: [f32; EVIDENCE_CAPACITY],
    /// `top` の有効長。
    pub top_len: usize,
    /// 採用サンプル数。
    pub sample_count: u32,
    /// 直前の値。
    pub previous: f32,
    /// 直前の値があるか。
    pub has_previous: bool,
    /// 落ち込みが続いた回数。
    pub low_streak: u32,
}

impl Default for EvidenceTrack {
    fn default() -> Self {
        Self {
            top: [0.0; EVIDENCE_CAPACITY],
            top_len: 0,
            sample_count: 0,
            previous: 0.0,
            has_previous: false,
            low_streak: 0,
        }
    }
}

/// 証拠の 1 サンプル。
#[derive(Debug, Clone, Copy, PartialEq, Default)]
pub struct EvidenceSample {
    pub head_y: f32,
    pub hand_span: f32,
    pub injected_vertical_offset: f32,
    pub delta_seconds: f32,
    pub head_valid: bool,
    pub hands_valid: bool,
}

/// 証拠の状態（上流 `BasisBodyEvidenceState`）。
#[derive(Debug, Clone, Copy, PartialEq, Default)]
pub struct EvidenceState {
    pub eye: EvidenceTrack,
    pub arm_span: EvidenceTrack,
}

impl EvidenceState {
    /// 上流 `Reset`。
    pub fn reset(&mut self) {
        *self = Self::default();
    }
}

/// 上流 `BasisBodyEvidenceCore.Fold`。
pub fn evidence_fold(
    state: &mut EvidenceState,
    sample: &EvidenceSample,
    has_floor: bool,
    floor_y: f32,
    min_plausible: f32,
    max_plausible: f32,
) {
    if sample.head_valid {
        let eye = if has_floor {
            sample.head_y - floor_y
        } else {
            sample.head_y - sample.injected_vertical_offset
        };
        fold_one(
            &mut state.eye,
            eye,
            sample.delta_seconds,
            MAX_EYE_SETTLE_SPEED,
            min_plausible,
            max_plausible,
        );
    }
    if sample.hands_valid {
        fold_one(
            &mut state.arm_span,
            sample.hand_span,
            sample.delta_seconds,
            MAX_SPAN_SETTLE_SPEED,
            min_plausible,
            max_plausible,
        );
    }
}

fn fold_one(
    track: &mut EvidenceTrack,
    value: f32,
    delta_seconds: f32,
    max_speed: f32,
    min_plausible: f32,
    max_plausible: f32,
) {
    if !value.is_finite() || value <= 0.0 || value > max_plausible {
        track.has_previous = false;
        return;
    }

    let mut settled = true;
    if track.has_previous && delta_seconds > 0.0 {
        settled = (value - track.previous).abs() / delta_seconds <= max_speed;
    }
    track.previous = value;
    track.has_previous = true;

    if !settled {
        return;
    }

    track.sample_count = track.sample_count.saturating_add(1);

    if let Some((on_record, _)) = evidence_estimate(track) {
        if value < on_record * (1.0 - DIFFERENT_PERSON_DROP) {
            track.low_streak = track.low_streak.saturating_add(1);
        } else {
            track.low_streak = 0;
        }
    }

    if value < min_plausible {
        return;
    }
    insert_descending(&mut track.top, &mut track.top_len, value);
}

/// 上流 `InsertDescending`（降順を保って 1 つ挿す）。
fn insert_descending(top: &mut [f32; EVIDENCE_CAPACITY], len: &mut usize, value: f32) {
    let length = *len;
    let mut index = length;
    for (i, entry) in top.iter().take(length).enumerate() {
        if value > *entry {
            index = i;
            break;
        }
    }
    if index >= EVIDENCE_CAPACITY {
        return;
    }

    let new_len = if length < EVIDENCE_CAPACITY {
        length + 1
    } else {
        length
    };
    let mut i = new_len - 1;
    while i > index {
        top[i] = top[i - 1];
        i -= 1;
    }
    top[index] = value;
    *len = new_len;
}

/// 上流 `LooksLikeADifferentPerson`。
pub fn looks_like_a_different_person(track: &EvidenceTrack) -> bool {
    track.low_streak >= DIFFERENT_PERSON_STREAK
}

/// 上流 `TryGetEstimate`。
pub fn evidence_estimate(track: &EvidenceTrack) -> Option<(f32, f32)> {
    let length = track.top_len;
    if length == 0 || track.sample_count < MIN_SAMPLES_FOR_CONFIDENCE {
        return None;
    }

    let index = if EVIDENCE_OUTLIER_REJECTION < length {
        EVIDENCE_OUTLIER_REJECTION
    } else {
        length - 1
    };
    let estimate = track.top[index];

    let by_samples = inverse_lerp(
        MIN_SAMPLES_FOR_CONFIDENCE as f32,
        SAMPLES_FOR_FULL_CONFIDENCE as f32,
        track.sample_count as f32,
    )
    .clamp(0.0, 1.0);
    let by_depth = (length as f32 / EVIDENCE_CAPACITY as f32).clamp(0.0, 1.0);
    let confidence = by_samples.min(by_depth).clamp(0.0, 1.0);

    if estimate > 0.0 {
        Some((estimate, confidence))
    } else {
        None
    }
}

fn inverse_lerp(a: f32, b: f32, value: f32) -> f32 {
    if (b - a).abs() <= f32::EPSILON {
        0.0
    } else {
        (value - a) / (b - a)
    }
}

// ---------------------------------------------------------------- 縮尺の解

/// 縮尺フィットの最小計測値。
pub const MIN_MEASURE_METERS: f32 = 0.05;
/// 比率の下限。
pub const SCALE_MIN_RATIO: f32 = 0.1;
/// 比率の上限。
pub const SCALE_MAX_RATIO: f32 = 10.0;
/// 目のずれの既定許容。
pub const DEFAULT_MAX_EYE_DEVIATION: f32 = 0.05;
/// 目の重み。
pub const EYE_WEIGHT: f32 = 1.0;
/// 腕スパンの重み。
pub const ARM_SPAN_WEIGHT: f32 = 0.7;
/// 腰高の重み。
pub const HIP_WEIGHT: f32 = 0.4;

/// 縮尺フィットの状態（上流 `BasisScaleFitStatus`）。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum ScaleFitStatus {
    /// データが無い。
    #[default]
    NoData,
    /// 目に一致した。
    EyeExact,
    /// 帯に収めた。
    Adjusted,
    /// 妥協した。
    Compromised,
}

/// 1 つの計測（上流 `BasisScaleFitSample`）。
#[derive(Debug, Clone, Copy, PartialEq, Default)]
pub struct ScaleFitSample {
    /// プレイヤーの値。
    pub player: f32,
    /// アバターの値。
    pub avatar: f32,
    /// 許容幅。
    pub slack: f32,
    /// 重み。
    pub weight: f32,
}

/// 縮尺フィットの入力（上流 `BasisScaleFitInput`）。
#[derive(Debug, Clone, Copy, PartialEq, Default)]
pub struct ScaleFitInput {
    pub eye: ScaleFitSample,
    pub arm_span: ScaleFitSample,
    pub hip_height: ScaleFitSample,
    pub max_eye_deviation: f32,
}

/// 縮尺フィットの結果（上流 `BasisScaleFitResult`）。
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct ScaleFitResult {
    pub scale: f32,
    pub status: ScaleFitStatus,
    pub used_count: u8,
    pub eye_residual: f32,
    pub arm_residual: f32,
    pub hip_residual: f32,
}

impl Default for ScaleFitResult {
    fn default() -> Self {
        Self::INVALID
    }
}

impl ScaleFitResult {
    /// 無効な結果。
    pub const INVALID: Self = Self {
        scale: 0.0,
        status: ScaleFitStatus::NoData,
        used_count: 0,
        eye_residual: 1.0,
        arm_residual: 1.0,
        hip_residual: 1.0,
    };

    /// 使える結果か。
    pub fn is_valid(&self) -> bool {
        self.status != ScaleFitStatus::NoData && self.scale > 0.0
    }
}

/// 上流 `BasisScaleFitCore.Solve`。
pub fn scale_fit_solve(input: &ScaleFitInput) -> ScaleFitResult {
    let mut result = ScaleFitResult::INVALID;

    let eye_ratio = ratio_of(&input.eye);
    let arm_ratio = ratio_of(&input.arm_span);
    let hip_ratio = ratio_of(&input.hip_height);
    let used = eye_ratio.is_some() as u8 + arm_ratio.is_some() as u8 + hip_ratio.is_some() as u8;
    if used == 0 {
        return result;
    }
    result.used_count = used;

    let mut lo = f32::NEG_INFINITY;
    let mut hi = f32::INFINITY;
    if arm_ratio.is_some() {
        accumulate_band(&input.arm_span, &mut lo, &mut hi);
    }
    if hip_ratio.is_some() {
        accumulate_band(&input.hip_height, &mut lo, &mut hi);
    }
    let feasible = lo <= hi;

    let log_scale = if let Some(eye_ratio) = eye_ratio {
        let log_eye = eye_ratio.ln();
        let mut log_scale = if feasible {
            let clamped = log_eye.clamp(lo, hi);
            result.status = if clamped == log_eye {
                ScaleFitStatus::EyeExact
            } else {
                ScaleFitStatus::Adjusted
            };
            clamped
        } else {
            result.status = ScaleFitStatus::Compromised;
            weighted_log_mean(input, Some(eye_ratio), arm_ratio, hip_ratio)
        };

        let max_deviation = if input.max_eye_deviation > 0.0 {
            input.max_eye_deviation
        } else {
            DEFAULT_MAX_EYE_DEVIATION
        };
        let log_budget = (1.0 + max_deviation).ln();
        let clamped = log_scale.clamp(log_eye - log_budget, log_eye + log_budget);
        if clamped != log_scale {
            log_scale = clamped;
            result.status = ScaleFitStatus::Compromised;
        }
        log_scale
    } else if feasible && lo.is_finite() && hi.is_finite() {
        result.status = ScaleFitStatus::Adjusted;
        (lo + hi) * 0.5
    } else {
        result.status = if feasible {
            ScaleFitStatus::Adjusted
        } else {
            ScaleFitStatus::Compromised
        };
        weighted_log_mean(input, None, arm_ratio, hip_ratio)
    };

    let scale = log_scale.exp();
    if !scale.is_finite() || scale <= 0.0 {
        return ScaleFitResult::INVALID;
    }

    result.scale = scale;
    result.eye_residual = eye_ratio.map(|r| r / scale).unwrap_or(1.0);
    result.arm_residual = arm_ratio.map(|r| r / scale).unwrap_or(1.0);
    result.hip_residual = hip_ratio.map(|r| r / scale).unwrap_or(1.0);
    result
}

fn accumulate_band(sample: &ScaleFitSample, lo: &mut f32, hi: &mut f32) {
    let slack = sample.slack.max(0.0);
    let mut low_target = sample.avatar - slack;
    if low_target < MIN_MEASURE_METERS {
        low_target = MIN_MEASURE_METERS;
    }
    let low = (low_target / sample.player).ln();
    let high = ((sample.avatar + slack) / sample.player).ln();
    if low > *lo {
        *lo = low;
    }
    if high < *hi {
        *hi = high;
    }
}

fn weighted_log_mean(
    input: &ScaleFitInput,
    eye_ratio: Option<f32>,
    arm_ratio: Option<f32>,
    hip_ratio: Option<f32>,
) -> f32 {
    let mut sum = 0.0;
    let mut weights = 0.0;
    if let Some(eye_ratio) = eye_ratio {
        let w = input.eye.weight.max(0.0);
        sum += w * eye_ratio.ln();
        weights += w;
    }
    if let Some(arm_ratio) = arm_ratio {
        let w = input.arm_span.weight.max(0.0);
        sum += w * arm_ratio.ln();
        weights += w;
    }
    if let Some(hip_ratio) = hip_ratio {
        let w = input.hip_height.weight.max(0.0);
        sum += w * hip_ratio.ln();
        weights += w;
    }
    if weights > 0.0 {
        sum / weights
    } else {
        0.0
    }
}

fn ratio_of(sample: &ScaleFitSample) -> Option<f32> {
    if !usable(sample.player) || !usable(sample.avatar) || sample.weight <= 0.0 {
        return None;
    }
    let ratio = sample.avatar / sample.player;
    if !ratio.is_finite() || !(SCALE_MIN_RATIO..=SCALE_MAX_RATIO).contains(&ratio) {
        return None;
    }
    Some(ratio)
}

fn usable(value: f32) -> bool {
    value > MIN_MEASURE_METERS && value.is_finite()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn measurements() -> BodyFitMeasurements {
        BodyFitMeasurements {
            player_eye_height: 1.7,
            player_arm_span: 1.75,
            avatar_eye_height: 1.6,
            avatar_arm_span: 1.6,
            avatar_shoulder_width: 0.4,
            uniform_scale: 0.0,
        }
    }

    #[test]
    fn 腕の縮尺を合わせる() {
        let result = body_fit_solve(&measurements(), 0.1);
        assert_eq!(result.arm_status, BodyFitStatus::Fitted);
        assert!(result.has_arm_fit());
        // player 1.75 * (1.6/1.7) = 1.647; (1.647-0.4)/2 / ((1.6-0.4)/2) = 0.6235/0.6
        assert!((result.arm_scale - 1.0).abs() <= 0.1 + 1e-6, "{}", result.arm_scale);
        assert_eq!(result.body_status, BodyFitStatus::Disabled);
    }

    #[test]
    fn 目高が測れていなければ腕を解かない() {
        let mut m = measurements();
        m.player_eye_height = 0.01;
        let result = body_fit_solve(&m, 0.1);
        assert_eq!(result.arm_status, BodyFitStatus::PlayerEyeHeightMissing);
        assert!(result.is_identity());
    }

    #[test]
    fn 偏差が_0_なら何もしない() {
        let result = body_fit_solve(&measurements(), 0.0);
        assert_eq!(result, BodyFitResult::IDENTITY);
        assert!(result.is_identity());
    }

    #[test]
    fn 腕スパンが読めなければ状態を返す() {
        let mut m = measurements();
        m.avatar_arm_span = 0.0;
        assert_eq!(
            body_fit_solve(&m, 0.1).arm_status,
            BodyFitStatus::AvatarArmSpanMissing
        );

        let mut m = measurements();
        m.player_arm_span = f32::NAN;
        assert_eq!(
            body_fit_solve(&m, 0.1).arm_status,
            BodyFitStatus::PlayerArmSpanMissing
        );
    }

    #[test]
    fn 肩幅が腕スパンと同じなら退化() {
        let mut m = measurements();
        m.avatar_arm_span = 1.6;
        m.avatar_shoulder_width = 1.6;
        assert_eq!(
            body_fit_solve(&m, 0.1).arm_status,
            BodyFitStatus::ArmLengthDegenerate
        );
    }

    #[test]
    fn 比率が帯を外れたら状態を返す() {
        let mut m = measurements();
        m.player_arm_span = 10.0;
        assert_eq!(
            body_fit_solve(&m, 0.1).arm_status,
            BodyFitStatus::ArmRatioOutOfBand
        );
    }

    #[test]
    fn 腕スパンの余裕は腕の長さに比例する() {
        let m = BodyFitMeasurements {
            avatar_arm_span: 1.6,
            avatar_shoulder_width: 0.4,
            ..Default::default()
        };
        assert!((arm_span_slack(&m, 0.1) - 0.12).abs() < 1e-6);
        // 上限 0.1 で切られる。
        assert!((arm_span_slack(&m, 0.5) - 0.12).abs() < 1e-6);
    }

    #[test]
    fn 証拠は降順に積まれる() {
        let mut top = [0.0; EVIDENCE_CAPACITY];
        let mut len = 0;
        for value in [1.0, 3.0, 2.0, 5.0] {
            insert_descending(&mut top, &mut len, value);
        }
        assert_eq!(len, 4);
        assert_eq!(&top[..4], &[5.0, 3.0, 2.0, 1.0]);

        for value in [0.5, 6.0, 7.0, 8.0, 9.0, 10.0] {
            insert_descending(&mut top, &mut len, value);
        }
        assert_eq!(len, EVIDENCE_CAPACITY);
        assert_eq!(top, [10.0, 9.0, 8.0, 7.0, 6.0, 5.0, 3.0, 2.0]);
    }

    #[test]
    fn 証拠は_24_サンプルから信頼できる() {
        let mut track = EvidenceTrack::default();
        for _ in 0..23 {
            fold_one(&mut track, 1.7, 1.0 / 90.0, MAX_EYE_SETTLE_SPEED, 1.0, 2.5);
        }
        assert!(evidence_estimate(&track).is_none());

        for _ in 0..10 {
            fold_one(&mut track, 1.7, 1.0 / 90.0, MAX_EYE_SETTLE_SPEED, 1.0, 2.5);
        }
        let (estimate, confidence) = evidence_estimate(&track).expect("estimaxte");
        assert!((estimate - 1.7).abs() < 1e-6);
        assert!(confidence > 0.0 && confidence <= 1.0);
    }

    #[test]
    fn 動きの速い値は採用しない() {
        let mut track = EvidenceTrack::default();
        // 1 フレームで 1 m 動く（0.35 m/s を超える）。
        fold_one(&mut track, 1.0, 1.0 / 90.0, MAX_EYE_SETTLE_SPEED, 0.5, 2.5);
        fold_one(&mut track, 2.0, 1.0 / 90.0, MAX_EYE_SETTLE_SPEED, 0.5, 2.5);
        assert_eq!(track.sample_count, 1);
        assert_eq!(track.top_len, 1);
    }

    #[test]
    fn 縮尺は目の比に一致する() {
        let input = ScaleFitInput {
            eye: ScaleFitSample {
                player: 1.7,
                avatar: 1.6,
                slack: 0.02,
                weight: EYE_WEIGHT,
            },
            arm_span: ScaleFitSample {
                player: 1.75,
                avatar: 1.65,
                slack: 0.05,
                weight: ARM_SPAN_WEIGHT,
            },
            hip_height: ScaleFitSample::default(),
            max_eye_deviation: DEFAULT_MAX_EYE_DEVIATION,
        };
        let result = scale_fit_solve(&input);
        assert!(result.is_valid());
        assert_eq!(result.used_count, 2);
        assert!((result.scale - 1.6 / 1.7).abs() < 1e-3, "{}", result.scale);
        assert!(result.eye_residual > 0.0);
    }

    #[test]
    fn 目が無ければ帯の中点を返す() {
        let input = ScaleFitInput {
            eye: ScaleFitSample::default(),
            arm_span: ScaleFitSample {
                player: 1.0,
                avatar: 1.2,
                slack: 0.1,
                weight: ARM_SPAN_WEIGHT,
            },
            hip_height: ScaleFitSample::default(),
            max_eye_deviation: 0.0,
        };
        let result = scale_fit_solve(&input);
        assert_eq!(result.used_count, 1);
        assert_eq!(result.status, ScaleFitStatus::Adjusted);
        let lo = (1.1f32).ln();
        let hi = (1.3f32).ln();
        assert!((result.scale - ((lo + hi) * 0.5).exp()).abs() < 1e-4);
    }

    #[test]
    fn 計測が無ければ無効() {
        let result = scale_fit_solve(&ScaleFitInput::default());
        assert_eq!(result, ScaleFitResult::INVALID);
        assert!(!result.is_valid());
    }

    #[test]
    fn 目のずれは予算で切られる() {
        let input = ScaleFitInput {
            eye: ScaleFitSample {
                player: 1.0,
                avatar: 1.0,
                slack: 0.0,
                weight: EYE_WEIGHT,
            },
            arm_span: ScaleFitSample {
                player: 1.0,
                avatar: 2.0,
                slack: 0.0,
                weight: ARM_SPAN_WEIGHT,
            },
            hip_height: ScaleFitSample::default(),
            max_eye_deviation: 0.05,
        };
        let result = scale_fit_solve(&input);
        assert!(result.is_valid());
        // 帯は log(2) 以上なので目（比 1）が優先され、ずれは 5% 以内。
        assert!(result.scale >= 1.0 / 1.05 - 1e-4 && result.scale <= 1.05 + 1e-4, "{}", result.scale);
    }
}
