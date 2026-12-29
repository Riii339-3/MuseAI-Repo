//! アニメーション（IK・揺れ）の C ABI / JNI アダプタ（U-17 / P2-5）。
//!
//! # なぜ「バッファ」なのか
//!
//! `docs/architecture/02-java-native-bridge.md` の方針:
//!
//! * 境界は **C ABI**、JNI はその入口。
//! * 渡すのは**値（数値・コピー）だけ**。オブジェクトを Native 側に保持させない。
//! * Native のエラーは**コード**で返し、文言は Java 側で決める。
//!
//! JNI の配列（`jfloatArray`）を使うには JNI 関数テーブルを触る必要があり、
//! それは `jni` クレート相当の下請けを要求する。ここでは**スカラーだけの JNI 署名**で
//! 済ませるため、Native 側に確保した `f32` バッファを `long`（実アドレス）で持ち、
//! 1 要素ずつ読み書きする。
//!
//! **毎フレームこの経路を叩くと JNI 呼び出しが増える。** 一括転送（`ByteBuffer`）は
//! JNI 関数テーブルが要るので次の段階に回す（`docs/phase0/06-u17-ik-physics.md` §8）。
//!
//! # レイアウト
//!
//! 入力も出力も**固定長の `f32` 配列**。並びは [`encode_leg_input`] / [`decode_leg_output`] の
//! 順序が唯一の定義で、Java 側の `AnimBridge` が同じ順序を持つ。
//! 真偽値は `0.0` / `1.0`、`axis_source` は `0..=3` の数値で運ぶ。

use bmc_anim::leg::{self, LegSolveInput, LegSolveResult};
use glam::{Quat, Vec3};

/// 脚 IK の入力の要素数。
pub const LEG_INPUT_FLOATS: usize = 59;
/// 脚 IK の出力の要素数。
pub const LEG_OUTPUT_FLOATS: usize = 51;

/// 成功。
pub const OK: i32 = 0;
/// ポインタが null。
pub const ERR_NULL: i32 = -1;
/// 長さが合わない。
pub const ERR_LENGTH: i32 = -2;
/// 入力が非有限（NaN / Inf）。
pub const ERR_INPUT: i32 = -3;

/// 入力バッファを書き出し用に確保する（`len` 要素）。解放は [`buffer_free`]。
///
/// 戻り値は実アドレス。`0` は確保失敗。
pub fn buffer_new(len: usize) -> *mut f32 {
    if len == 0 || len > (1 << 20) {
        return std::ptr::null_mut();
    }
    let mut data = vec![0.0f32; len];
    let ptr = data.as_mut_ptr();
    std::mem::forget(data);
    ptr
}

/// [`buffer_new`] で確保したバッファを解放する。
///
/// # Safety
///
/// `ptr` は [`buffer_new`] が返した値で、`len` はそのときに渡した値でなければならない。
pub unsafe fn buffer_free(ptr: *mut f32, len: usize) {
    if ptr.is_null() || len == 0 || len > (1 << 20) {
        return;
    }
    drop(Vec::from_raw_parts(ptr, len, len));
}

/// 脚 IK を解く。`input` は [`LEG_INPUT_FLOATS`]、`output` は [`LEG_OUTPUT_FLOATS`] 要素。
pub fn leg_solve(input: &[f32], output: &mut [f32]) -> i32 {
    if input.len() != LEG_INPUT_FLOATS || output.len() != LEG_OUTPUT_FLOATS {
        return ERR_LENGTH;
    }
    let Some(solve_input) = decode_leg_input(input) else {
        return ERR_INPUT;
    };
    let result = leg::solve(&solve_input);
    encode_leg_output(&result, output);
    OK
}

/// 入力配列の読み取りカーソル。
struct Reader<'a> {
    values: &'a [f32],
    pos: usize,
}

impl<'a> Reader<'a> {
    fn new(values: &'a [f32]) -> Self {
        Self { values, pos: 0 }
    }

    fn scalar(&mut self) -> f32 {
        let value = self.values[self.pos];
        self.pos += 1;
        value
    }

    fn boolean(&mut self) -> bool {
        self.scalar() != 0.0
    }

    fn vec3(&mut self) -> Vec3 {
        let x = self.scalar();
        let y = self.scalar();
        let z = self.scalar();
        Vec3::new(x, y, z)
    }

    fn quat(&mut self) -> Quat {
        let x = self.scalar();
        let y = self.scalar();
        let z = self.scalar();
        let w = self.scalar();
        Quat::from_xyzw(x, y, z, w)
    }
}

/// 出力配列の書き込みカーソル。
struct Cursor<'a> {
    out: &'a mut [f32],
    pos: usize,
}

impl<'a> Cursor<'a> {
    fn new(out: &'a mut [f32]) -> Self {
        Self { out, pos: 0 }
    }

    fn scalar(&mut self, value: f32) {
        self.out[self.pos] = value;
        self.pos += 1;
    }

    fn boolean(&mut self, value: bool) {
        self.scalar(if value { 1.0 } else { 0.0 });
    }

    fn vec3(&mut self, v: Vec3) {
        self.scalar(v.x);
        self.scalar(v.y);
        self.scalar(v.z);
    }

    fn quat(&mut self, q: Quat) {
        self.scalar(q.x);
        self.scalar(q.y);
        self.scalar(q.z);
        self.scalar(q.w);
    }
}

/// 入力配列 → [`LegSolveInput`]。非有限値を含むなら `None`。
pub fn decode_leg_input(values: &[f32]) -> Option<LegSolveInput> {
    if values.len() != LEG_INPUT_FLOATS || values.iter().any(|v| !v.is_finite()) {
        return None;
    }
    let mut reader = Reader::new(values);
    Some(LegSolveInput {
        root: reader.vec3(),
        mid: reader.vec3(),
        tip: reader.vec3(),
        root_rotation: reader.quat(),
        mid_rotation: reader.quat(),
        target_position: reader.vec3(),
        target_rotation: reader.quat(),
        hint_position: reader.vec3(),
        hint_weight: reader.scalar(),
        reach_softness: reader.scalar(),
        target_offset: reader.quat(),
        bend_normal: reader.vec3(),
        anterior_normal: reader.vec3(),
        hint_rotation: reader.quat(),
        hint_is_tracker: reader.boolean(),
        has_hint_rotation: reader.boolean(),
        foot_rotation: reader.quat(),
        up: reader.vec3(),
        hips_forward: reader.vec3(),
        hips_right: reader.vec3(),
        has_body_frame: reader.boolean(),
    })
}

/// [`LegSolveInput`] → 入力配列。
pub fn encode_leg_input(input: &LegSolveInput, out: &mut [f32]) -> i32 {
    if out.len() != LEG_INPUT_FLOATS {
        return ERR_LENGTH;
    }
    let mut c = Cursor::new(out);
    c.vec3(input.root);
    c.vec3(input.mid);
    c.vec3(input.tip);
    c.quat(input.root_rotation);
    c.quat(input.mid_rotation);
    c.vec3(input.target_position);
    c.quat(input.target_rotation);
    c.vec3(input.hint_position);
    c.scalar(input.hint_weight);
    c.scalar(input.reach_softness);
    c.quat(input.target_offset);
    c.vec3(input.bend_normal);
    c.vec3(input.anterior_normal);
    c.quat(input.hint_rotation);
    c.boolean(input.hint_is_tracker);
    c.boolean(input.has_hint_rotation);
    c.quat(input.foot_rotation);
    c.vec3(input.up);
    c.vec3(input.hips_forward);
    c.vec3(input.hips_right);
    c.boolean(input.has_body_frame);
    OK
}

/// [`LegSolveResult`] → 出力配列。
pub fn encode_leg_output(result: &LegSolveResult, out: &mut [f32]) -> i32 {
    if out.len() != LEG_OUTPUT_FLOATS {
        return ERR_LENGTH;
    }
    let mut c = Cursor::new(out);
    c.vec3(result.hint_position);
    c.vec3(result.pole_dir);
    c.quat(result.mid_delta);
    c.quat(result.root_delta);
    c.quat(result.hint_delta);
    c.quat(result.mid_post_roll);
    c.quat(result.tip_rotation);
    c.boolean(result.hint_applied);
    c.scalar(result.shin_roll_deg);
    c.vec3(result.knee_solved);
    c.vec3(result.foot_solved);
    c.quat(result.root_rotation_solved);
    c.quat(result.mid_rotation_solved);
    c.quat(result.thigh_untwist);
    c.scalar(result.upper_length);
    c.scalar(result.lower_length);
    c.scalar(result.reach_ratio);
    c.scalar(result.knee_angle_deg);
    c.scalar(result.axis_source as f32);
    OK
}

// ---------------------------------------------------------------- C ABI

/// C ABI: バッファ確保。
#[no_mangle]
pub extern "C" fn bmc_anim_buffer_new(len: u32) -> *mut f32 {
    buffer_new(len as usize)
}

/// C ABI: バッファ解放。
///
/// # Safety
///
/// `ptr` は [`bmc_anim_buffer_new`] の戻り値で、`len` はそのときの値。
#[no_mangle]
pub unsafe extern "C" fn bmc_anim_buffer_free(ptr: *mut f32, len: u32) {
    buffer_free(ptr, len as usize)
}

/// C ABI: 脚 IK。
///
/// # Safety
///
/// `input` は `input_len` 要素、`output` は `output_len` 要素の書き込み可能な領域。
#[no_mangle]
pub unsafe extern "C" fn bmc_anim_leg_solve(
    input: *const f32,
    input_len: usize,
    output: *mut f32,
    output_len: usize,
) -> i32 {
    if input.is_null() || output.is_null() {
        return ERR_NULL;
    }
    if input_len != LEG_INPUT_FLOATS || output_len != LEG_OUTPUT_FLOATS {
        return ERR_LENGTH;
    }
    // SAFETY: 呼び出し側は `input_len`/`output_len` 要素の領域を渡す契約。
    unsafe {
        let input = std::slice::from_raw_parts(input, input_len);
        let output = std::slice::from_raw_parts_mut(output, output_len);
        leg_solve(input, output)
    }
}

// ---------------------------------------------------------------- JNI
//
// JNI のスカラー引数・戻り値は素の ABI（jint = i32, jlong = i64, jfloat = f32）。
// オブジェクト型（配列・文字列）を触らないので、JNI 関数テーブルは不要。

/// JNI: `NativeBridge#bmcAnimBufferNew(int)`。
#[no_mangle]
pub extern "system" fn Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimBufferNew(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    len: i32,
) -> i64 {
    if len <= 0 {
        return 0;
    }
    buffer_new(len as usize) as i64
}

/// JNI: `NativeBridge#bmcAnimBufferFree(long, int)`。
#[no_mangle]
pub extern "system" fn Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimBufferFree(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    ptr: i64,
    len: i32,
) {
    if ptr == 0 || len <= 0 {
        return;
    }
    // SAFETY: Java 側は `bmcAnimBufferNew` の戻り値と、そのときの長さだけを渡す契約。
    unsafe { buffer_free(ptr as *mut f32, len as usize) }
}

/// JNI: `NativeBridge#bmcAnimBufferSet(long, int, int, float)`。
#[no_mangle]
pub extern "system" fn Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimBufferSet(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    ptr: i64,
    len: i32,
    index: i32,
    value: f32,
) -> i32 {
    if ptr == 0 {
        return ERR_NULL;
    }
    if len <= 0 || index < 0 || index >= len {
        return ERR_LENGTH;
    }
    // SAFETY: バッファは `len` 要素。`index` は範囲内。
    unsafe {
        let base = ptr as *mut f32;
        *base.add(index as usize) = value;
    }
    OK
}

/// JNI: `NativeBridge#bmcAnimBufferGet(long, int, int)`。
#[no_mangle]
pub extern "system" fn Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimBufferGet(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    ptr: i64,
    len: i32,
    index: i32,
) -> f32 {
    if ptr == 0 || len <= 0 || index < 0 || index >= len {
        return f32::NAN;
    }
    // SAFETY: バッファは `len` 要素。`index` は範囲内。
    unsafe {
        let base = ptr as *const f32;
        *base.add(index as usize)
    }
}

/// JNI: `NativeBridge#bmcAnimLegSolve(long, int, long, int)`。
#[no_mangle]
pub extern "system" fn Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimLegSolve(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    input_ptr: i64,
    input_len: i32,
    output_ptr: i64,
    output_len: i32,
) -> i32 {
    if input_ptr == 0 || output_ptr == 0 {
        return ERR_NULL;
    }
    if input_len != LEG_INPUT_FLOATS as i32 || output_len != LEG_OUTPUT_FLOATS as i32 {
        return ERR_LENGTH;
    }
    // SAFETY: 呼び出し側は確保済みバッファの実アドレスと長さを渡す契約。
    unsafe {
        bmc_anim_leg_solve(
            input_ptr as *const f32,
            input_len as usize,
            output_ptr as *mut f32,
            output_len as usize,
        )
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample_input() -> LegSolveInput {
        LegSolveInput {
            root: Vec3::new(0.0, 0.9, 0.0),
            mid: Vec3::new(0.0, 0.5, 0.05),
            tip: Vec3::new(0.0, 0.1, 0.0),
            root_rotation: Quat::IDENTITY,
            mid_rotation: Quat::IDENTITY,
            target_position: Vec3::new(0.0, 0.0, 0.1),
            target_rotation: Quat::IDENTITY,
            hint_position: Vec3::new(0.0, 0.5, 1.0),
            hint_weight: 1.0,
            reach_softness: 0.1,
            target_offset: Quat::IDENTITY,
            bend_normal: Vec3::new(0.0, 0.0, 1.0),
            anterior_normal: Vec3::new(0.0, 0.0, 1.0),
            hint_rotation: Quat::IDENTITY,
            hint_is_tracker: false,
            has_hint_rotation: false,
            foot_rotation: Quat::IDENTITY,
            up: Vec3::Y,
            hips_forward: Vec3::Z,
            hips_right: Vec3::X,
            has_body_frame: true,
        }
    }

    #[test]
    fn 入力は往復しても変わらない() {
        let input = sample_input();
        let mut buffer: Vec<f32> = vec![0.0; LEG_INPUT_FLOATS];
        assert_eq!(encode_leg_input(&input, &mut buffer), OK);
        let decoded = decode_leg_input(&buffer).expect("decode");
        assert_eq!(decoded, input);
    }

    #[test]
    fn 出力は往復しても変わらない() {
        let input = sample_input();
        let result = leg::solve(&input);
        let mut buffer: Vec<f32> = vec![0.0; LEG_OUTPUT_FLOATS];
        assert_eq!(encode_leg_output(&result, &mut buffer), OK);
        assert!(buffer.iter().all(|v| v.is_finite()));
        assert_eq!(buffer[0], result.hint_position.x);
        assert_eq!(buffer[LEG_OUTPUT_FLOATS - 1], result.axis_source as f32);
    }

    #[test]
    fn 脚_ik_はバッファ越しに解ける() {
        let input = sample_input();
        let mut encoded = vec![0.0; LEG_INPUT_FLOATS];
        encode_leg_input(&input, &mut encoded);
        let mut out = vec![0.0; LEG_OUTPUT_FLOATS];

        assert_eq!(leg_solve(&encoded, &mut out), OK);
        assert!(out.iter().all(|v| v.is_finite()));
        // 足首（31..34）は目標の近くへ寄る。
        let foot = Vec3::new(out[31], out[32], out[33]);
        let target = sample_input().target_position;
        assert!((foot - target).length() < 0.35, "{foot:?}");
    }

    #[test]
    fn 長さが違えばエラーコード() {
        let input = vec![0.0; 3];
        let mut out = vec![0.0; LEG_OUTPUT_FLOATS];
        assert_eq!(leg_solve(&input, &mut out), ERR_LENGTH);
        let input = vec![0.0; LEG_INPUT_FLOATS];
        let mut out = vec![0.0; 1];
        assert_eq!(leg_solve(&input, &mut out), ERR_LENGTH);
    }

    #[test]
    fn 非有限の入力はエラーコード() {
        let mut input = vec![0.0; LEG_INPUT_FLOATS];
        input[0] = f32::NAN;
        let mut out = vec![0.0; LEG_OUTPUT_FLOATS];
        assert_eq!(leg_solve(&input, &mut out), ERR_INPUT);
    }

    #[test]
    fn バッファは確保して読み書きして解放できる() {
        let ptr = buffer_new(8);
        assert!(!ptr.is_null());
        unsafe {
            for i in 0..8 {
                *ptr.add(i) = i as f32;
            }
            assert_eq!(*ptr.add(7), 7.0);
            buffer_free(ptr, 8);
        }
        assert!(buffer_new(0).is_null());
    }

    #[test]
    fn c_abi_の_null_はエラーコード() {
        let mut out = vec![0.0; LEG_OUTPUT_FLOATS];
        let input = vec![0.0; LEG_INPUT_FLOATS];
        unsafe {
            assert_eq!(
                bmc_anim_leg_solve(std::ptr::null(), LEG_INPUT_FLOATS, out.as_mut_ptr(), LEG_OUTPUT_FLOATS),
                ERR_NULL
            );
            assert_eq!(
                bmc_anim_leg_solve(
                    input.as_ptr(),
                    LEG_INPUT_FLOATS,
                    std::ptr::null_mut(),
                    LEG_OUTPUT_FLOATS
                ),
                ERR_NULL
            );
        }
    }

    #[test]
    fn jni_経由でも同じ結果になる() {
        let input = sample_input();
        let mut encoded: Vec<f32> = vec![0.0; LEG_INPUT_FLOATS];
        encode_leg_input(&input, &mut encoded);
        let mut out: Vec<f32> = vec![0.0; LEG_OUTPUT_FLOATS];

        let code = Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimLegSolve(
            std::ptr::null_mut(),
            std::ptr::null_mut(),
            encoded.as_mut_ptr() as i64,
            LEG_INPUT_FLOATS as i32,
            out.as_mut_ptr() as i64,
            LEG_OUTPUT_FLOATS as i32,
        );
        assert_eq!(code, OK);
        assert!(out.iter().all(|v| v.is_finite()));
    }

    #[test]
    fn jni_のバッファ操作は範囲外を弾く() {
        let ptr = buffer_new(4);
        assert!(!ptr.is_null());
        let ptr_long = ptr as i64;
        assert_eq!(
            Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimBufferSet(
                std::ptr::null_mut(),
                std::ptr::null_mut(),
                ptr_long,
                4,
                1,
                2.5
            ),
            OK
        );
        assert_eq!(
            Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimBufferGet(
                std::ptr::null_mut(),
                std::ptr::null_mut(),
                ptr_long,
                4,
                1
            ),
            2.5
        );
        assert_eq!(
            Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimBufferSet(
                std::ptr::null_mut(),
                std::ptr::null_mut(),
                ptr_long,
                4,
                4,
                1.0
            ),
            ERR_LENGTH
        );
        assert!(Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimBufferGet(
            std::ptr::null_mut(),
            std::ptr::null_mut(),
            ptr_long,
            4,
            9
        )
        .is_nan());
        unsafe { buffer_free(ptr, 4) }
    }
}

// ---------------------------------------------------------------- セッション（揺れ）

use bmc_anim::jiggle::collider::{CapsuleAxis, Collider, ColliderType};
use bmc_anim::jiggle::params::PointParameters;
use bmc_anim::jiggle::sim::{SimConfig, SimPoint, SimTree};
use std::collections::HashMap;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Mutex, OnceLock};

/// ハンドルが無い（未作成・解放済み）。
pub const ERR_HANDLE: i32 = -5;
/// 状態が揃っていない（`reserve` / `bind` 前）。
pub const ERR_STATE: i32 = -6;

/// 1 点あたりの入力要素数（位置 5 組 + 長さ・半径・距離・親・真偽 2 + 回転 4）。
pub const JIGGLE_POINT_FLOATS: usize = 25;
/// 1 点あたりのパラメータ要素数。
pub const JIGGLE_PARAM_FLOATS: usize = 13;
/// 1 コライダあたりの要素数。
pub const JIGGLE_COLLIDER_FLOATS: usize = 21;
/// 設定の要素数。
pub const JIGGLE_CONFIG_FLOATS: usize = 10;
/// 1 点あたりの出力要素数（位置 3 + 回転 4 + 仮想点 1）。
pub const JIGGLE_OUTPUT_FLOATS: usize = 8;

/// 点の入力バッファ。
pub const BUFFER_POINTS: i32 = 0;
/// パラメータの入力バッファ。
pub const BUFFER_PARAMS: i32 = 1;
/// コライダの入力バッファ。
pub const BUFFER_COLLIDERS: i32 = 2;
/// 設定の入力バッファ。
pub const BUFFER_CONFIG: i32 = 3;
/// 出力バッファ。
pub const BUFFER_OUTPUT: i32 = 4;

/// コライダの種類（Java 側の `JiggleRig.KIND_*` と一致させる）。
pub const KIND_SPHERE: i32 = 0;
/// カプセル。
pub const KIND_CAPSULE: i32 = 1;
/// 平面。
pub const KIND_PLANE: i32 = 2;

/// 揺れ 1 本分のセッション。
pub struct JiggleSession {
    point_count: usize,
    collider_count: usize,
    tree: Option<SimTree>,
    points: Vec<f32>,
    parameters: Vec<f32>,
    colliders: Vec<f32>,
    config: Vec<f32>,
    output: Vec<f32>,
}

impl JiggleSession {
    /// バッファを確保する。`points >= 2`、`colliders >= 0`。
    pub fn reserve(point_count: usize, collider_count: usize) -> Result<Self, i32> {
        if point_count < 2 || point_count > 4096 || collider_count > 1024 {
            return Err(ERR_LENGTH);
        }
        Ok(Self {
            point_count,
            collider_count,
            tree: None,
            points: vec![0.0; point_count * JIGGLE_POINT_FLOATS],
            parameters: vec![0.0; point_count * JIGGLE_PARAM_FLOATS],
            colliders: vec![0.0; collider_count * JIGGLE_COLLIDER_FLOATS],
            config: vec![0.0; JIGGLE_CONFIG_FLOATS],
            output: vec![0.0; point_count * JIGGLE_OUTPUT_FLOATS],
        })
    }

    /// 入力バッファへのポインタ。
    pub fn buffer(&mut self, which: i32) -> Option<(*mut f32, usize)> {
        match which {
            BUFFER_POINTS => Some((self.points.as_mut_ptr(), self.points.len())),
            BUFFER_PARAMS => Some((self.parameters.as_mut_ptr(), self.parameters.len())),
            BUFFER_COLLIDERS => Some((self.colliders.as_mut_ptr(), self.colliders.len())),
            BUFFER_CONFIG => Some((self.config.as_mut_ptr(), self.config.len())),
            BUFFER_OUTPUT => Some((self.output.as_mut_ptr(), self.output.len())),
            _ => None,
        }
    }

    /// 点とパラメータの入力から木を作る。
    pub fn bind(&mut self) -> i32 {
        let mut points = Vec::with_capacity(self.point_count);
        for index in 0..self.point_count {
            let block = &self.points[index * JIGGLE_POINT_FLOATS..(index + 1) * JIGGLE_POINT_FLOATS];
            let mut reader = Reader::new(block);
            let point = SimPoint {
                last_position: reader.vec3(),
                position: reader.vec3(),
                working_position: reader.vec3(),
                pose: reader.vec3(),
                parent_pose: reader.vec3(),
                desired_length_to_parent: reader.scalar(),
                world_radius: reader.scalar(),
                distance_from_root: reader.scalar(),
                parent_index: reader.scalar() as i32,
                children: Vec::new(),
                has_transform: reader.boolean(),
                animated: reader.boolean(),
            };
            let _ = reader.quat();
            points.push(point);
        }
        let mut parameters = Vec::with_capacity(self.point_count);
        for index in 0..self.point_count {
            let block =
                &self.parameters[index * JIGGLE_PARAM_FLOATS..(index + 1) * JIGGLE_PARAM_FLOATS];
            let mut reader = Reader::new(block);
            parameters.push(PointParameters {
                root_elasticity: reader.scalar(),
                angle_elasticity: reader.scalar(),
                angle_limited: reader.boolean(),
                angle_limit: reader.scalar(),
                angle_limit_soften: reader.scalar(),
                length_elasticity: reader.scalar(),
                elasticity_soften: reader.scalar(),
                gravity_multiplier: reader.scalar(),
                blend: reader.scalar(),
                air_drag: reader.scalar(),
                drag: reader.scalar(),
                ignore_root_motion: reader.scalar(),
                collision_radius: reader.scalar(),
            });
        }
        let tree = SimTree::new(0, points, parameters);
        self.tree = Some(tree);
        OK
    }

    /// 1 フレーム進める。位置は `output` に書く。
    pub fn step(&mut self) -> i32 {
        let Some(tree) = self.tree.as_mut() else {
            return ERR_STATE;
        };
        if self.points.iter().any(|v| !v.is_finite())
            || self.config.iter().any(|v| !v.is_finite())
            || self.colliders.iter().any(|v| !v.is_finite())
        {
            return ERR_INPUT;
        }

        // アニメーション位置と入力回転を取り込む。
        let mut rotations = Vec::with_capacity(self.point_count);
        for index in 0..self.point_count {
            let block = &self.points[index * JIGGLE_POINT_FLOATS..(index + 1) * JIGGLE_POINT_FLOATS];
            let mut reader = Reader::new(block);
            // 前位置・現在位置・作業位置は Native 側の状態。bind 時の値をそのまま使う。
            let _ = reader.vec3();
            let _ = reader.vec3();
            let _ = reader.vec3();
            let pose = reader.vec3();
            let parent_pose = reader.vec3();
            rotations.push(reader.quat());
            let Some(point) = tree.points.get_mut(index) else {
                return ERR_LENGTH;
            };
            point.pose = pose;
            point.parent_pose = parent_pose;
        }

        let mut colliders = Vec::with_capacity(self.collider_count);
        for index in 0..self.collider_count {
            let block = &self.colliders
                [index * JIGGLE_COLLIDER_FLOATS..(index + 1) * JIGGLE_COLLIDER_FLOATS];
            let mut reader = Reader::new(block);
            let kind = match reader.scalar() as i32 {
                KIND_SPHERE => ColliderType::Sphere,
                KIND_CAPSULE => ColliderType::Capsule,
                KIND_PLANE => ColliderType::Plane,
                _ => return ERR_INPUT,
            };
            let radius = reader.scalar();
            let height = reader.scalar();
            let axis = match reader.scalar() as i32 {
                0 => CapsuleAxis::X,
                1 => CapsuleAxis::Y,
                _ => CapsuleAxis::Z,
            };
            let mut matrix = [0.0f32; 16];
            for value in &mut matrix {
                *value = reader.scalar();
            }
            let enabled = reader.boolean();
            let mut collider = Collider::new(kind, radius, height, axis);
            collider.enabled = enabled;
            collider.read(glam::Mat4::from_cols_array(&matrix));
            colliders.push(collider);
        }

        let config = SimConfig {
            gravity: Vec3::new(self.config[0], self.config[1], self.config[2]),
            substeps: self.config[3].max(1.0) as u32,
            fixed_delta: self.config[4].max(1e-5),
            wind_velocity: Vec3::new(self.config[5], self.config[6], self.config[7]),
            wind_gust: self.config[8],
            time_stamp: self.config[9] as f64,
        };

        tree.step(&config, &colliders);
        let poses = tree.apply_pose(&rotations);

        for (index, pose) in poses.iter().enumerate() {
            let base = index * JIGGLE_OUTPUT_FLOATS;
            if base + JIGGLE_OUTPUT_FLOATS > self.output.len() {
                break;
            }
            self.output[base] = pose.position.x;
            self.output[base + 1] = pose.position.y;
            self.output[base + 2] = pose.position.z;
            self.output[base + 3] = pose.rotation.x;
            self.output[base + 4] = pose.rotation.y;
            self.output[base + 5] = pose.rotation.z;
            self.output[base + 6] = pose.rotation.w;
            self.output[base + 7] = if pose.is_virtual { 1.0 } else { 0.0 };
        }
        OK
    }
}

/// 1 つのセッションが持つサブシステムの束。
#[derive(Default)]
pub struct AnimSession {
    /// 揺れ 1 本。
    pub jiggle: Option<JiggleSession>,
    /// 脊椎 1 本。
    pub spine: Option<SpineSession>,
    /// 腕 1 本。
    pub arm: Option<ArmSession>,
    /// フレーム計画。
    pub plan: Option<PlanSession>,
    /// 体格フィット。
    pub fit: Option<FitSession>,
}

fn registry() -> &'static Mutex<HashMap<u64, AnimSession>> {
    static REGISTRY: OnceLock<Mutex<HashMap<u64, AnimSession>>> = OnceLock::new();
    REGISTRY.get_or_init(|| Mutex::new(HashMap::new()))
}

static NEXT_SESSION: AtomicU64 = AtomicU64::new(1);

/// 新しいセッションを作りハンドルを返す（`0` は失敗）。
pub fn session_new() -> u64 {
    let handle = NEXT_SESSION.fetch_add(1, Ordering::Relaxed);
    if let Ok(mut map) = registry().lock() {
        map.insert(handle, AnimSession::default());
        handle
    } else {
        0
    }
}

/// セッションを破棄する。
pub fn session_free(handle: u64) -> i32 {
    match registry().lock() {
        Ok(mut map) => {
            if map.remove(&handle).is_some() {
                OK
            } else {
                ERR_HANDLE
            }
        }
        Err(_) => ERR_HANDLE,
    }
}

/// セッションの揺れバッファを確保し直す。
pub fn jiggle_reserve(handle: u64, point_count: usize, collider_count: usize) -> i32 {
    let Ok(mut map) = registry().lock() else {
        return ERR_HANDLE;
    };
    let Some(session) = map.get_mut(&handle) else {
        return ERR_HANDLE;
    };
    match JiggleSession::reserve(point_count, collider_count) {
        Ok(fresh) => {
            session.jiggle = Some(fresh);
            OK
        }
        Err(code) => code,
    }
}

/// バッファのポインタと長さ。
pub fn session_buffer(handle: u64, which: i32) -> Option<(*mut f32, usize)> {
    let mut map = registry().lock().ok()?;
    let session = map.get_mut(&handle)?;
    match which {
        BUFFER_SPINE_IN => session.spine.as_mut()?.buffer(SPINE_BUFFER_IN),
        BUFFER_SPINE_OUT => session.spine.as_mut()?.buffer(SPINE_BUFFER_OUT),
        BUFFER_ARM_IN => session.arm.as_mut()?.buffer(ARM_BUFFER_IN),
        BUFFER_ARM_OUT => session.arm.as_mut()?.buffer(ARM_BUFFER_OUT),
        BUFFER_PLAN_IN => session.plan.as_mut()?.buffer(PLAN_BUFFER_IN),
        BUFFER_PLAN_OUT => session.plan.as_mut()?.buffer(PLAN_BUFFER_OUT),
        BUFFER_FIT_IN => session.fit.as_mut()?.buffer(FIT_BUFFER_IN),
        BUFFER_FIT_OUT => session.fit.as_mut()?.buffer(FIT_BUFFER_OUT),
        BUFFER_SCALE_IN => session.fit.as_mut()?.buffer(SCALE_BUFFER_IN),
        BUFFER_SCALE_OUT => session.fit.as_mut()?.buffer(SCALE_BUFFER_OUT),
        _ => session.jiggle.as_mut()?.buffer(which),
    }
}

/// 木を組み直す。
pub fn jiggle_bind(handle: u64) -> i32 {
    let Ok(mut map) = registry().lock() else {
        return ERR_HANDLE;
    };
    let Some(session) = map.get_mut(&handle) else {
        return ERR_HANDLE;
    };
    let Some(jiggle) = session.jiggle.as_mut() else {
        return ERR_STATE;
    };
    jiggle.bind()
}

/// 揺れを 1 フレーム進める。
pub fn jiggle_step(handle: u64) -> i32 {
    let Ok(mut map) = registry().lock() else {
        return ERR_HANDLE;
    };
    let Some(session) = map.get_mut(&handle) else {
        return ERR_HANDLE;
    };
    let Some(jiggle) = session.jiggle.as_mut() else {
        return ERR_STATE;
    };
    jiggle.step()
}

// ---- C ABI（セッション）----

/// C ABI: セッション作成。
#[no_mangle]
pub extern "C" fn bmc_anim_session_new() -> u64 {
    session_new()
}

/// C ABI: セッション破棄。
#[no_mangle]
pub extern "C" fn bmc_anim_session_free(handle: u64) -> i32 {
    session_free(handle)
}

/// C ABI: 揺れのバッファ確保。
#[no_mangle]
pub extern "C" fn bmc_anim_jiggle_reserve(
    handle: u64,
    point_count: u32,
    collider_count: u32,
) -> i32 {
    jiggle_reserve(handle, point_count as usize, collider_count as usize)
}

/// C ABI: 木の組み直し。
#[no_mangle]
pub extern "C" fn bmc_anim_jiggle_bind(handle: u64) -> i32 {
    jiggle_bind(handle)
}

/// C ABI: 1 フレーム進める。
#[no_mangle]
pub extern "C" fn bmc_anim_jiggle_step(handle: u64) -> i32 {
    jiggle_step(handle)
}

/// C ABI: バッファのポインタ（`0` は無効）。
#[no_mangle]
pub extern "C" fn bmc_anim_session_buffer(handle: u64, which: i32) -> *mut f32 {
    session_buffer(handle, which)
        .map(|(ptr, _)| ptr)
        .unwrap_or(std::ptr::null_mut())
}

/// C ABI: バッファの長さ（`0` は無効）。
#[no_mangle]
pub extern "C" fn bmc_anim_session_buffer_len(handle: u64, which: i32) -> u32 {
    session_buffer(handle, which)
        .map(|(_, len)| len as u32)
        .unwrap_or(0)
}

// ---- ダイレクトバッファ（案 A: JNI 関数テーブルを `jni` クレート経由で使う）----
//
// Java 側は `ByteBuffer` を 1 回受け取り、以後は `putFloat`/`getFloat` で書く・読む。
// 1 要素ごとに JNI を叩かないので、求解あたりの呼び出し回数は 1 桁に収まる。

/// `addr` のバッファを Java のダイレクト `ByteBuffer` として返す。
///
/// 戻り値は `java.nio.ByteBuffer`（失敗時は `null`）。
///
/// # Safety
/// `addr` は JNI 側で確保した有効なバッファで、`floats * 4` バイト以上あること。
/// バッファを解放したあとに使ってはならない。
#[no_mangle]
pub extern "system" fn Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimDirectBuffer<'local>(
    mut env: jni::JNIEnv<'local>,
    _class: jni::objects::JClass<'local>,
    addr: i64,
    floats: i32,
) -> jni::sys::jobject {
    if addr <= 0 || floats <= 0 {
        return std::ptr::null_mut();
    }
    let len = (floats as usize).saturating_mul(std::mem::size_of::<f32>());
    // SAFETY: 呼び出し側が「有効なネイティブバッファ」を渡す契約（Java 側の KDoc / テストで担保）。
    match unsafe { env.new_direct_byte_buffer(addr as usize as *mut u8, len) } {
        Ok(buffer) => buffer.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

// ---- 一括転送（§7 の呼び出し回数を減らす）----
//
// Java 側はバッファの実アドレスを持っている。1 要素ずつ JNI を叩くと 1 求解で 100 回を超えるので、
// 「配列まるごと 1 回」で書く・読む口を用意する。`offset` は f32 の要素数で数える。

/// `values`（`len` 要素）を `addr + offset` へまとめて書く。
///
/// # Safety
/// `addr` は有効なバッファの先頭で、`offset + len` がその長さを超えないこと。
#[no_mangle]
pub unsafe extern "C" fn bmc_anim_write_floats(
    addr: i64,
    offset: i32,
    values: *const f32,
    len: i32,
) -> i32 {
    if addr <= 0 || values.is_null() || offset < 0 || len < 0 {
        return -1;
    }
    if len == 0 {
        return 0;
    }
    let dst = (addr as *mut f32).add(offset as usize);
    std::ptr::copy_nonoverlapping(values, dst, len as usize);
    0
}

/// `addr + offset` から `len` 要素を `out` へまとめて読む。
///
/// # Safety
/// `addr` は有効なバッファの先頭で、`offset + len` がその長さを超えないこと。
#[no_mangle]
pub unsafe extern "C" fn bmc_anim_read_floats(
    addr: i64,
    offset: i32,
    out: *mut f32,
    len: i32,
) -> i32 {
    if addr <= 0 || out.is_null() || offset < 0 || len < 0 {
        return -1;
    }
    if len == 0 {
        return 0;
    }
    let src = (addr as *const f32).add(offset as usize);
    std::ptr::copy_nonoverlapping(src, out, len as usize);
    0
}

// ---- JNI（セッション）----

/// JNI: `NativeBridge#bmcAnimSessionNew()`。
#[no_mangle]
pub extern "system" fn Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimSessionNew(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
) -> i64 {
    session_new() as i64
}

/// JNI: `NativeBridge#bmcAnimSessionFree(long)`。
#[no_mangle]
pub extern "system" fn Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimSessionFree(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
) -> i32 {
    if handle <= 0 {
        return ERR_HANDLE;
    }
    session_free(handle as u64)
}

/// JNI: `NativeBridge#bmcAnimSessionBuffer(long, int)`。
#[no_mangle]
pub extern "system" fn Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimSessionBuffer(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
    which: i32,
) -> i64 {
    if handle <= 0 {
        return 0;
    }
    session_buffer(handle as u64, which)
        .map(|(ptr, _)| ptr as i64)
        .unwrap_or(0)
}

/// JNI: `NativeBridge#bmcAnimSessionBufferLength(long, int)`。
#[no_mangle]
pub extern "system" fn Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimSessionBufferLength(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
    which: i32,
) -> i32 {
    if handle <= 0 {
        return 0;
    }
    session_buffer(handle as u64, which)
        .map(|(_, len)| len as i32)
        .unwrap_or(0)
}

/// JNI: `NativeBridge#bmcAnimJiggleReserve(long, int, int)`。
#[no_mangle]
pub extern "system" fn Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimJiggleReserve(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
    points: i32,
    colliders: i32,
) -> i32 {
    if handle <= 0 {
        return ERR_HANDLE;
    }
    if points <= 0 || colliders < 0 {
        return ERR_LENGTH;
    }
    jiggle_reserve(handle as u64, points as usize, colliders as usize)
}

/// JNI: `NativeBridge#bmcAnimJiggleBind(long)`。
#[no_mangle]
pub extern "system" fn Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimJiggleBind(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
) -> i32 {
    if handle <= 0 {
        return ERR_HANDLE;
    }
    jiggle_bind(handle as u64)
}

/// JNI: `NativeBridge#bmcAnimJiggleStep(long)`。
#[no_mangle]
pub extern "system" fn Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimJiggleStep(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
) -> i32 {
    if handle <= 0 {
        return ERR_HANDLE;
    }
    jiggle_step(handle as u64)
}

#[cfg(test)]
mod jiggle_tests {
    use super::*;

    /// テスト用の点（入力区画に書く値）。
    #[derive(Clone, Copy)]
    struct PointIn {
        position: Vec3,
        pose: Vec3,
        parent_pose: Vec3,
        length: f32,
        radius: f32,
        distance_from_root: f32,
        parent_index: i32,
    }

    fn write_points(handle: u64, points: &[PointIn]) {
        let (ptr, len) = session_buffer(handle, BUFFER_POINTS).expect("points");
        assert_eq!(len, points.len() * JIGGLE_POINT_FLOATS);
        // SAFETY: セッションが保持する Vec の先頭。他のスレッドは触らない。
        let block = unsafe { std::slice::from_raw_parts_mut(ptr, len) };
        for (index, point) in points.iter().enumerate() {
            let base = index * JIGGLE_POINT_FLOATS;
            for (slot, position) in [
                point.position,
                point.position,
                point.position,
                point.pose,
                point.parent_pose,
            ]
            .iter()
            .enumerate()
            {
                block[base + slot * 3] = position.x;
                block[base + slot * 3 + 1] = position.y;
                block[base + slot * 3 + 2] = position.z;
            }
            block[base + 15] = point.length;
            block[base + 16] = point.radius;
            block[base + 17] = point.distance_from_root;
            block[base + 18] = point.parent_index as f32;
            block[base + 19] = 1.0;
            block[base + 20] = 1.0;
            block[base + 21] = 0.0;
            block[base + 22] = 0.0;
            block[base + 23] = 0.0;
            block[base + 24] = 1.0;
        }
    }

    fn write_parameters(handle: u64, count: usize) {
        let (ptr, len) = session_buffer(handle, BUFFER_PARAMS).expect("params");
        assert_eq!(len, count * JIGGLE_PARAM_FLOATS);
        let block = unsafe { std::slice::from_raw_parts_mut(ptr, len) };
        for index in 0..count {
            let base = index * JIGGLE_PARAM_FLOATS;
            block[base] = 1.0;
            block[base + 1] = 0.64;
            block[base + 5] = 1.0;
            block[base + 7] = 1.0;
            block[base + 8] = 1.0;
        }
    }

    fn write_config(handle: u64, gravity: Vec3, substeps: f32, dt: f32) {
        let (ptr, len) = session_buffer(handle, BUFFER_CONFIG).expect("config");
        assert_eq!(len, JIGGLE_CONFIG_FLOATS);
        let block = unsafe { std::slice::from_raw_parts_mut(ptr, len) };
        block[0] = gravity.x;
        block[1] = gravity.y;
        block[2] = gravity.z;
        block[3] = substeps;
        block[4] = dt;
    }

    fn read_output(handle: u64, count: usize) -> Vec<[f32; JIGGLE_OUTPUT_FLOATS]> {
        let (ptr, len) = session_buffer(handle, BUFFER_OUTPUT).expect("output");
        assert_eq!(len, count * JIGGLE_OUTPUT_FLOATS);
        let block = unsafe { std::slice::from_raw_parts(ptr, len) };
        block
            .chunks_exact(JIGGLE_OUTPUT_FLOATS)
            .map(|chunk| {
                let mut out = [0.0; JIGGLE_OUTPUT_FLOATS];
                out.copy_from_slice(chunk);
                out
            })
            .collect()
    }

    fn chain() -> Vec<PointIn> {
        (0..4)
            .map(|index| {
                let y = 2.0 - 0.5 * index as f32;
                PointIn {
                    position: Vec3::new(0.0, y, 0.0),
                    pose: Vec3::new(0.0, y, 0.0),
                    parent_pose: Vec3::new(0.0, y + 0.5, 0.0),
                    length: if index == 0 { 0.0 } else { 0.5 },
                    radius: if index == 0 { 0.0 } else { 0.05 },
                    distance_from_root: 0.5 * index as f32,
                    parent_index: index as i32 - 1,
                }
            })
            .collect()
    }

    #[test]
    fn セッションは確保して破棄できる() {
        let handle = session_new();
        assert!(handle > 0);
        assert_eq!(session_free(handle), OK);
        assert_eq!(session_free(handle), ERR_HANDLE);
        // ハンドルは全体で増えるので、他のテストが並行に確保していても「より大きい」だけを見る。
        assert!(session_new() > handle);
    }

    #[test]
    fn 確保前は状態エラー() {
        let handle = session_new();
        assert_eq!(jiggle_step(handle), ERR_STATE);
        assert_eq!(jiggle_bind(handle), ERR_STATE);
        assert!(session_buffer(handle, BUFFER_POINTS).is_none());
        session_free(handle);
    }

    #[test]
    fn 未知のハンドルは弾く() {
        assert_eq!(jiggle_step(12345), ERR_HANDLE);
        assert_eq!(jiggle_bind(12345), ERR_HANDLE);
        assert!(session_buffer(12345, BUFFER_POINTS).is_none());
        assert_eq!(jiggle_reserve(12345, 4, 0), ERR_HANDLE);
    }

    #[test]
    fn 重力で垂れるが長さは保たれる() {
        let handle = session_new();
        assert_eq!(jiggle_reserve(handle, 4, 0), OK);
        write_points(handle, &chain());
        write_parameters(handle, 4);
        write_config(handle, Vec3::new(0.0, -9.81, 0.0), 1.0, 1.0 / 90.0);
        assert_eq!(jiggle_bind(handle), OK);

        for frame in 0..90 {
            write_config(handle, Vec3::new(0.0, -9.81, 0.0), 1.0, 1.0 / 90.0);
            let (ptr, len) = session_buffer(handle, BUFFER_CONFIG).expect("config");
            let config = unsafe { std::slice::from_raw_parts_mut(ptr, len) };
            config[9] = frame as f32 / 90.0;
            assert_eq!(jiggle_step(handle), OK);
        }

        let out = read_output(handle, 4);
        for pose in &out {
            for value in pose {
                assert!(value.is_finite());
            }
        }
        for index in 1..4 {
            let a = Vec3::new(out[index][0], out[index][1], out[index][2]);
            let b = Vec3::new(out[index - 1][0], out[index - 1][1], out[index - 1][2]);
            let length = (a - b).length();
            assert!((length - 0.5).abs() < 0.1, "index {index}: {length}");
        }
        session_free(handle);
    }

    #[test]
    fn 非有限の入力はエラーコード() {
        let handle = session_new();
        assert_eq!(jiggle_reserve(handle, 4, 0), OK);
        write_points(handle, &chain());
        write_parameters(handle, 4);
        write_config(handle, Vec3::ZERO, 1.0, 1.0 / 90.0);
        assert_eq!(jiggle_bind(handle), OK);
        {
            let (ptr, len) = session_buffer(handle, BUFFER_POINTS).expect("points");
            let block = unsafe { std::slice::from_raw_parts_mut(ptr, len) };
            block[0] = f32::NAN;
        }
        assert_eq!(jiggle_step(handle), ERR_INPUT);
        session_free(handle);
    }

    #[test]
    fn 点が少なすぎる確保は弾く() {
        let handle = session_new();
        assert_eq!(jiggle_reserve(handle, 1, 0), ERR_LENGTH);
        assert_eq!(jiggle_reserve(handle, 20000, 0), ERR_LENGTH);
        session_free(handle);
    }

    #[test]
    fn 球コライダで押し出される() {
        let handle = session_new();
        assert_eq!(jiggle_reserve(handle, 4, 1), OK);
        write_points(handle, &chain());
        write_parameters(handle, 4);
        write_config(handle, Vec3::ZERO, 1.0, 1.0 / 90.0);
        {
            let (ptr, len) = session_buffer(handle, BUFFER_COLLIDERS).expect("colliders");
            assert_eq!(len, JIGGLE_COLLIDER_FLOATS);
            let block = unsafe { std::slice::from_raw_parts_mut(ptr, len) };
            block[0] = KIND_SPHERE as f32;
            block[1] = 0.3; // radius
            block[2] = 0.0; // height
            block[3] = 1.0; // axis Y
            // 行列（列優先）: 平行移動 (0, 1.5, 0)
            let matrix = glam::Mat4::from_translation(Vec3::new(0.0, 1.5, 0.0));
            let columns = matrix.to_cols_array();
            block[4..20].copy_from_slice(&columns[..]);
            block[20] = 1.0; // enabled
        }
        assert_eq!(jiggle_bind(handle), OK);
        for _ in 0..60 {
            assert_eq!(jiggle_step(handle), OK);
        }
        let out = read_output(handle, 4);
        for pose in &out {
            assert!(pose.iter().all(|v| v.is_finite()));
        }
        // 球の中心に近すぎる点は無い（半径 0.3 の外）。
        for (index, pose) in out.iter().enumerate() {
            let position = Vec3::new(pose[0], pose[1], pose[2]);
            if index >= 2 {
                let distance = (position - Vec3::new(0.0, 1.5, 0.0)).length();
                assert!(distance >= 0.25, "index {index}: {distance}");
            }
        }
        session_free(handle);
    }
}
// ---------------------------------------------------------------- 脊椎（セッション）

use bmc_anim::spine::{SpineState, SpineTargets, MAX_SPINE_BONES};

/// 脊椎の入力バッファ。
pub const BUFFER_SPINE_IN: i32 = 10;
/// 脊椎の出力バッファ。
pub const BUFFER_SPINE_OUT: i32 = 11;
/// セッション内部で使う識別子（入力）。
const SPINE_BUFFER_IN: i32 = 0;
/// セッション内部で使う識別子（出力）。
const SPINE_BUFFER_OUT: i32 = 1;

/// 脊椎の目標ブロックの要素数。
pub const SPINE_TARGET_FLOATS: usize = 32;

/// 脊椎 1 本分のセッション。
pub struct SpineSession {
    bones: usize,
    state: Option<SpineState>,
    /// `[レスト 7N][現在 7N][目標 32]`。
    input: Vec<f32>,
    /// `[位置 3N][回転 4N]`。
    output: Vec<f32>,
}

impl SpineSession {
    /// バッファを確保する。
    pub fn reserve(bones: usize) -> Result<Self, i32> {
        if bones < 2 || bones > MAX_SPINE_BONES {
            return Err(ERR_LENGTH);
        }
        Ok(Self {
            bones,
            state: None,
            input: vec![0.0; bones * 7 * 2 + SPINE_TARGET_FLOATS],
            output: vec![0.0; bones * 7],
        })
    }

    /// バッファへのポインタと長さ。
    pub fn buffer(&mut self, which: i32) -> Option<(*mut f32, usize)> {
        match which {
            SPINE_BUFFER_IN => Some((self.input.as_mut_ptr(), self.input.len())),
            SPINE_BUFFER_OUT => Some((self.output.as_mut_ptr(), self.output.len())),
            _ => None,
        }
    }

    /// レスト姿勢から状態を作る。
    pub fn bind(&mut self) -> i32 {
        let mut positions = Vec::with_capacity(self.bones);
        let mut rotations = Vec::with_capacity(self.bones);
        let mut reader = Reader::new(&self.input[..self.bones * 7]);
        for _ in 0..self.bones {
            positions.push(reader.vec3());
        }
        for _ in 0..self.bones {
            rotations.push(reader.quat());
        }
        if self.input[..self.bones * 7].iter().any(|v| !v.is_finite()) {
            return ERR_INPUT;
        }
        match SpineState::from_rest(positions, rotations) {
            Ok(state) => {
                self.state = Some(state);
                OK
            }
            Err(error) => spine_error_code(&error),
        }
    }

    /// 1 フレーム解く。
    pub fn solve(&mut self) -> i32 {
        let Some(state) = self.state.as_mut() else {
            return ERR_STATE;
        };
        let offset = self.bones * 7;
        let current = &self.input[offset..offset + self.bones * 7];
        let targets_block = &self.input[offset + self.bones * 7..];
        if current.iter().any(|v| !v.is_finite())
            || targets_block[..24].iter().any(|v| !v.is_finite())
        {
            return ERR_INPUT;
        }

        let mut positions = Vec::with_capacity(self.bones);
        let mut rotations = Vec::with_capacity(self.bones);
        let mut reader = Reader::new(current);
        for _ in 0..self.bones {
            positions.push(reader.vec3());
        }
        for _ in 0..self.bones {
            rotations.push(reader.quat());
        }
        if state.set_working_pose(&positions, &rotations).is_err() {
            return ERR_LENGTH;
        }

        let mut reader = Reader::new(targets_block);
        let targets = SpineTargets {
            hip_target_position: reader.vec3(),
            hip_target_rotation: reader.quat(),
            chest_target_position: reader.vec3(),
            chest_target_rotation: reader.quat(),
            head_target_position: reader.vec3(),
            head_target_rotation: reader.quat(),
            chest_forward: reader.vec3(),
            chest_hint_weight: reader.scalar(),
            chest_index: reader.scalar().max(0.0) as usize,
            clamp_hip_distance: reader.boolean(),
            hip_position_follow: reader.scalar(),
            hip_rotation_follow: reader.scalar(),
            head_follow: reader.scalar(),
            even_curve: reader.boolean(),
            neck_look: reader.scalar(),
        };

        state.solve(&targets);

        let mut cursor = Cursor::new(&mut self.output);
        for position in &state.positions {
            cursor.vec3(*position);
        }
        for rotation in &state.rotations {
            cursor.quat(*rotation);
        }
        OK
    }
}

fn spine_error_code(error: &bmc_anim::spine::SpineError) -> i32 {
    use bmc_anim::spine::SpineError;
    match error {
        SpineError::TooFewBones { .. } | SpineError::TooManyBones { .. } => ERR_LENGTH,
        SpineError::LengthMismatch => ERR_LENGTH,
        SpineError::ZeroLength => ERR_INPUT,
    }
}

/// セッションの脊椎バッファを確保し直す。
pub fn spine_reserve(handle: u64, bones: usize) -> i32 {
    let Ok(mut map) = registry().lock() else {
        return ERR_HANDLE;
    };
    let Some(session) = map.get_mut(&handle) else {
        return ERR_HANDLE;
    };
    match SpineSession::reserve(bones) {
        Ok(fresh) => {
            session.spine = Some(fresh);
            OK
        }
        Err(code) => code,
    }
}

/// レスト姿勢を取り込む。
pub fn spine_bind(handle: u64) -> i32 {
    let Ok(mut map) = registry().lock() else {
        return ERR_HANDLE;
    };
    let Some(session) = map.get_mut(&handle) else {
        return ERR_HANDLE;
    };
    let Some(spine) = session.spine.as_mut() else {
        return ERR_STATE;
    };
    spine.bind()
}

/// 1 フレーム解く。
pub fn spine_solve(handle: u64) -> i32 {
    let Ok(mut map) = registry().lock() else {
        return ERR_HANDLE;
    };
    let Some(session) = map.get_mut(&handle) else {
        return ERR_HANDLE;
    };
    let Some(spine) = session.spine.as_mut() else {
        return ERR_STATE;
    };
    spine.solve()
}

/// C ABI: 脊椎のバッファ確保。
#[no_mangle]
pub extern "C" fn bmc_anim_spine_reserve(handle: u64, bones: u32) -> i32 {
    spine_reserve(handle, bones as usize)
}

/// C ABI: レスト姿勢の取り込み。
#[no_mangle]
pub extern "C" fn bmc_anim_spine_bind(handle: u64) -> i32 {
    spine_bind(handle)
}

/// C ABI: 1 フレーム解く。
#[no_mangle]
pub extern "C" fn bmc_anim_spine_solve(handle: u64) -> i32 {
    spine_solve(handle)
}

/// JNI: `NativeBridge#bmcAnimSpineReserve(long, int)`。
#[no_mangle]
pub extern "system" fn Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimSpineReserve(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
    bones: i32,
) -> i32 {
    if handle <= 0 {
        return ERR_HANDLE;
    }
    if bones <= 0 {
        return ERR_LENGTH;
    }
    spine_reserve(handle as u64, bones as usize)
}

/// JNI: `NativeBridge#bmcAnimSpineBind(long)`。
#[no_mangle]
pub extern "system" fn Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimSpineBind(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
) -> i32 {
    if handle <= 0 {
        return ERR_HANDLE;
    }
    spine_bind(handle as u64)
}

/// JNI: `NativeBridge#bmcAnimSpineSolve(long)`。
#[no_mangle]
pub extern "system" fn Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimSpineSolve(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
) -> i32 {
    if handle <= 0 {
        return ERR_HANDLE;
    }
    spine_solve(handle as u64)
}

#[cfg(test)]
mod spine_tests {
    use super::*;

    fn write_rest(handle: u64, bones: usize) {
        let offset = bones * 7;
        let (ptr, len) = session_buffer(handle, BUFFER_SPINE_IN).expect("spine in");
        assert_eq!(len, offset * 2 + SPINE_TARGET_FLOATS);
        // SAFETY: セッションが保持する Vec。
        let block = unsafe { std::slice::from_raw_parts_mut(ptr, len) };
        for index in 0..bones {
            let y = 1.0 + 0.15 * index as f32;
            block[index * 3] = 0.0;
            block[index * 3 + 1] = y;
            block[index * 3 + 2] = 0.0;
            let base = bones * 3 + index * 4;
            block[base] = 0.0;
            block[base + 1] = 0.0;
            block[base + 2] = 0.0;
            block[base + 3] = 1.0;
            // 現在姿勢はレストと同じ。
            block[offset + index * 3] = 0.0;
            block[offset + index * 3 + 1] = y;
            block[offset + index * 3 + 2] = 0.0;
            let cur_base = offset + bones * 3 + index * 4;
            block[cur_base] = 0.0;
            block[cur_base + 1] = 0.0;
            block[cur_base + 2] = 0.0;
            block[cur_base + 3] = 1.0;
        }
    }

    fn write_targets(handle: u64, bones: usize, head_x: f32) {
        let offset = bones * 7;
        let (ptr, len) = session_buffer(handle, BUFFER_SPINE_IN).expect("spine in");
        // SAFETY: セッションが保持する Vec。
        let block = unsafe { std::slice::from_raw_parts_mut(ptr, len) };
        let base = offset + bones * 7;
        for slot in 0..SPINE_TARGET_FLOATS {
            block[base + slot] = 0.0;
        }
        // 股関節
        block[base + 1] = 1.0;
        block[base + 6] = 1.0;
        // 頭
        block[base + 14] = head_x;
        block[base + 15] = 1.0 + 0.15 * (bones - 1) as f32;
        block[base + 20] = 1.0;
        // 胸の前方向
        block[base + 23] = 1.0;
        // 追従の強さ
        block[base + 27] = 1.0;
        block[base + 28] = 1.0;
        block[base + 29] = 1.0;
        block[base + 30] = 1.0;
    }

    #[test]
    fn 骨の数が範囲外なら弾く() {
        let handle = session_new();
        assert_eq!(spine_reserve(handle, 1), ERR_LENGTH);
        assert_eq!(spine_reserve(handle, 64), ERR_LENGTH);
        assert_eq!(spine_solve(handle), ERR_STATE);
        session_free(handle);
    }

    #[test]
    fn 解くと出力が書かれる() {
        let handle = session_new();
        assert_eq!(spine_reserve(handle, 4), OK);
        write_rest(handle, 4);
        assert_eq!(spine_bind(handle), OK);

        for frame in 0..20 {
            write_rest(handle, 4);
            write_targets(handle, 4, 0.1 * frame as f32);
            assert_eq!(spine_solve(handle), OK);
        }

        let (ptr, len) = session_buffer(handle, BUFFER_SPINE_OUT).expect("spine out");
        assert_eq!(len, 4 * 7);
        let out = unsafe { std::slice::from_raw_parts(ptr, len) };
        assert!(out.iter().all(|v| v.is_finite()));
        // 頭（最後のボーン）は目標側へ寄っている。
        let head_x = out[3 * 3];
        assert!(head_x > 0.0, "head_x={head_x}");
        session_free(handle);
    }

    #[test]
    fn 非有限の入力はエラーコード() {
        let handle = session_new();
        assert_eq!(spine_reserve(handle, 4), OK);
        write_rest(handle, 4);
        assert_eq!(spine_bind(handle), OK);
        write_targets(handle, 4, 0.0);
        {
            // 現在姿勢の区画（レストの後ろ）に非有限値を入れる。
            let offset = 4 * 7;
            let (ptr, len) = session_buffer(handle, BUFFER_SPINE_IN).expect("spine in");
            let block = unsafe { std::slice::from_raw_parts_mut(ptr, len) };
            block[offset + 1] = f32::NAN;
        }
        assert_eq!(spine_solve(handle), ERR_INPUT);
        session_free(handle);
    }
}
// ---------------------------------------------------------------- 腕（セッション）

use bmc_anim::arm::{self as arm_solve, ArmSolveInput, ArmState};

/// 腕の入力バッファ。
pub const BUFFER_ARM_IN: i32 = 20;
/// 腕の出力バッファ。
pub const BUFFER_ARM_OUT: i32 = 21;
const ARM_BUFFER_IN: i32 = 0;
const ARM_BUFFER_OUT: i32 = 1;

/// 腕の入力の要素数（`ArmSolveInput` 55 + レスト回転 8）。
pub const ARM_INPUT_FLOATS: usize = 63;
/// 腕の出力の要素数（`ArmSolveResult` 16 + ポーズ 9）。
pub const ARM_OUTPUT_FLOATS: usize = 25;

/// 腕 1 本分のセッション（平滑化の状態を持つ）。
pub struct ArmSession {
    input: Vec<f32>,
    output: Vec<f32>,
    state: ArmState,
}

impl ArmSession {
    /// 左右を指定して作る（左右は入力の `is_left` が持つ。状態は腕ごとに 1 本ずつ持つ）。
    pub fn new(is_left: bool) -> Self {
        Self {
            input: vec![0.0; ARM_INPUT_FLOATS],
            output: vec![0.0; ARM_OUTPUT_FLOATS],
            state: {
                let _ = is_left;
                ArmState::default()
            },
        }
    }

    /// バッファへのポインタと長さ。
    pub fn buffer(&mut self, which: i32) -> Option<(*mut f32, usize)> {
        match which {
            ARM_BUFFER_IN => Some((self.input.as_mut_ptr(), self.input.len())),
            ARM_BUFFER_OUT => Some((self.output.as_mut_ptr(), self.output.len())),
            _ => None,
        }
    }

    /// 1 フレーム解く（`Solve` → `Pose`）。
    pub fn solve(&mut self) -> i32 {
        if self.input.iter().any(|v| !v.is_finite()) {
            return ERR_INPUT;
        }
        let mut reader = Reader::new(&self.input);
        let input = ArmSolveInput {
            chest: reader.vec3(),
            shoulder: reader.vec3(),
            rest_elbow: reader.vec3(),
            rest_hand: reader.vec3(),
            target_position: reader.vec3(),
            head_position: reader.vec3(),
            hint_position: reader.vec3(),
            torso_up: reader.vec3(),
            torso_forward: reader.vec3(),
            torso_out: reader.vec3(),
            target_rotation: reader.quat(),
            rest_hand_rotation: reader.quat(),
            rest_mid_rotation: reader.quat(),
            hint_rotation: reader.quat(),
            has_head: reader.boolean(),
            has_tracker_hint: reader.boolean(),
            has_hint_rotation: reader.boolean(),
            hint_rotation_only: reader.boolean(),
            is_left: reader.boolean(),
            dt: reader.scalar(),
            smooth_time: reader.scalar(),
            max_rate_deg: reader.scalar(),
            reach_softness: reader.scalar(),
        };
        let rest_upper_rot = reader.quat();
        let rest_lower_rot = reader.quat();

        let result = arm_solve::solve(&input, &mut self.state);
        let (upper_rot, lower_rot, forearm_roll_deg) =
            arm_solve::pose(&input, &result, rest_upper_rot, rest_lower_rot, &mut self.state);

        let mut cursor = Cursor::new(&mut self.output);
        cursor.boolean(result.valid);
        cursor.vec3(result.elbow);
        cursor.vec3(result.hand);
        cursor.vec3(result.hinge);
        cursor.scalar(result.reach_ratio);
        cursor.scalar(result.elbow_deg);
        cursor.scalar(result.humeral_deg);
        cursor.scalar(result.pronation_deg);
        cursor.scalar(result.wrist_flex_deg);
        cursor.scalar(result.wrist_dev_deg);
        cursor.quat(upper_rot);
        cursor.quat(lower_rot);
        cursor.scalar(forearm_roll_deg);
        OK
    }
}

/// 腕のセッションを（再）作る。
pub fn arm_new(handle: u64, is_left: bool) -> i32 {
    let Ok(mut map) = registry().lock() else {
        return ERR_HANDLE;
    };
    let Some(session) = map.get_mut(&handle) else {
        return ERR_HANDLE;
    };
    session.arm = Some(ArmSession::new(is_left));
    OK
}

/// 腕を 1 フレーム解く。
pub fn arm_solve_step(handle: u64) -> i32 {
    let Ok(mut map) = registry().lock() else {
        return ERR_HANDLE;
    };
    let Some(session) = map.get_mut(&handle) else {
        return ERR_HANDLE;
    };
    let Some(arm) = session.arm.as_mut() else {
        return ERR_STATE;
    };
    arm.solve()
}

/// C ABI: 腕セッションの作成。
#[no_mangle]
pub extern "C" fn bmc_anim_arm_new(handle: u64, is_left: u32) -> i32 {
    arm_new(handle, is_left != 0)
}

/// C ABI: 腕を 1 フレーム解く。
#[no_mangle]
pub extern "C" fn bmc_anim_arm_solve(handle: u64) -> i32 {
    arm_solve_step(handle)
}

/// JNI: `NativeBridge#bmcAnimArmNew(long, int)`。
#[no_mangle]
pub extern "system" fn Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimArmNew(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
    is_left: i32,
) -> i32 {
    if handle <= 0 {
        return ERR_HANDLE;
    }
    arm_new(handle as u64, is_left != 0)
}

/// JNI: `NativeBridge#bmcAnimArmSolve(long)`。
#[no_mangle]
pub extern "system" fn Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimArmSolve(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
) -> i32 {
    if handle <= 0 {
        return ERR_HANDLE;
    }
    arm_solve_step(handle as u64)
}

#[cfg(test)]
mod arm_tests {
    use super::*;

    fn put_vec3(block: &mut [f32], offset: usize, value: [f32; 3]) {
        block[offset] = value[0];
        block[offset + 1] = value[1];
        block[offset + 2] = value[2];
    }

    fn write_input(handle: u64, target_x: f32) {
        let (ptr, len) = session_buffer(handle, BUFFER_ARM_IN).expect("arm in");
        assert_eq!(len, ARM_INPUT_FLOATS);
        // SAFETY: セッションが保持する Vec。
        let block = unsafe { std::slice::from_raw_parts_mut(ptr, len) };
        block.fill(0.0);
        put_vec3(block, 0, [0.0, 1.4, 0.0]); // chest
        put_vec3(block, 3, [0.2, 1.5, 0.0]); // shoulder
        put_vec3(block, 6, [0.5, 1.2, 0.2]); // rest_elbow
        put_vec3(block, 9, [0.8, 0.9, 0.3]); // rest_hand
        put_vec3(block, 12, [0.2 + target_x, 0.9, 0.4]); // target
        put_vec3(block, 15, [0.0, 1.7, 0.0]); // head
        put_vec3(block, 18, [0.6, 1.0, 0.6]); // hint
        put_vec3(block, 21, [0.0, 1.0, 0.0]); // up
        put_vec3(block, 24, [0.0, 0.0, 1.0]); // forward
        put_vec3(block, 27, [1.0, 0.0, 0.0]); // out
        // 回転はすべて単位四元数。
        for base in [30, 34, 38, 42, 55, 59] {
            block[base + 3] = 1.0;
        }
        block[51] = 1.0 / 90.0; // dt
        block[52] = 0.08; // smooth_time
        block[53] = 720.0; // max_rate_deg
        block[54] = 0.0; // reach_softness
    }

    fn read_output(handle: u64) -> Vec<f32> {
        let (ptr, len) = session_buffer(handle, BUFFER_ARM_OUT).expect("arm out");
        assert_eq!(len, ARM_OUTPUT_FLOATS);
        unsafe { std::slice::from_raw_parts(ptr, len) }.to_vec()
    }

    #[test]
    fn 作成前は状態エラー() {
        let handle = session_new();
        assert_eq!(arm_solve_step(handle), ERR_STATE);
        assert!(session_buffer(handle, BUFFER_ARM_IN).is_none());
        assert_eq!(arm_new(handle, false), OK);
        assert!(session_buffer(handle, BUFFER_ARM_IN).is_some());
        session_free(handle);
    }

    #[test]
    fn 腕を解くと出力が埋まる() {
        let handle = session_new();
        assert_eq!(arm_new(handle, false), OK);
        write_input(handle, 0.0);
        for _ in 0..30 {
            assert_eq!(arm_solve_step(handle), OK);
        }
        let out = read_output(handle);
        assert!(out.iter().all(|v| v.is_finite()));
        // valid
        assert!(out[0] != 0.0);
        let reach = out[10];
        assert!(reach >= 0.0 && reach <= 1.5, "reach={reach}");
        // 上腕と前腕の四元数は単位長
        for base in [16, 20] {
            let length = (out[base] * out[base]
                + out[base + 1] * out[base + 1]
                + out[base + 2] * out[base + 2]
                + out[base + 3] * out[base + 3])
                .sqrt();
            assert!((length - 1.0).abs() < 1e-3, "|q|={length}");
        }
        session_free(handle);
    }

    #[test]
    fn 同じ入力なら状態は落ち着く() {
        let handle = session_new();
        assert_eq!(arm_new(handle, true), OK);
        write_input(handle, 0.0);
        for _ in 0..60 {
            assert_eq!(arm_solve_step(handle), OK);
        }
        let first = read_output(handle);
        for _ in 0..60 {
            assert_eq!(arm_solve_step(handle), OK);
        }
        let second = read_output(handle);
        for (a, b) in first.iter().zip(second.iter()) {
            assert!((a - b).abs() < 1e-2, "{a} vs {b}");
        }
        session_free(handle);
    }

    #[test]
    fn 非有限の入力はエラーコード() {
        let handle = session_new();
        assert_eq!(arm_new(handle, false), OK);
        write_input(handle, 0.0);
        {
            let (ptr, len) = session_buffer(handle, BUFFER_ARM_IN).expect("arm in");
            let block = unsafe { std::slice::from_raw_parts_mut(ptr, len) };
            block[0] = f32::INFINITY;
        }
        assert_eq!(arm_solve_step(handle), ERR_INPUT);
        session_free(handle);
    }
}
// ---------------------------------------------------------------- フレーム計画（セッション）

use bmc_anim::plan::{self as plan_core, FrameFacts, Handles, LimbSource, Plan, ShoulderMode};

/// フレーム計画の入力バッファ。
pub const BUFFER_PLAN_IN: i32 = 30;
/// フレーム計画の出力バッファ。
pub const BUFFER_PLAN_OUT: i32 = 31;
const PLAN_BUFFER_IN: i32 = 0;
const PLAN_BUFFER_OUT: i32 = 1;

/// ハンドル束縛の要素数。
pub const PLAN_HANDLE_FLOATS: usize = 33;
/// フレーム事実の要素数。
pub const PLAN_FACT_FLOATS: usize = 35;
/// 計画の出力要素数。
pub const PLAN_OUTPUT_FLOATS: usize = 70;

/// 腕の計画の出力要素数。
const ARM_PLAN_FLOATS: usize = 9;
/// 脚の計画の出力要素数。
const LEG_PLAN_FLOATS: usize = 8;

/// フレーム計画のセッション。
pub struct PlanSession {
    /// `[ハンドル 33][事実 35]`。
    input: Vec<f32>,
    /// 計画の平坦化。
    output: Vec<f32>,
    plan: Option<Plan>,
}

impl PlanSession {
    /// 作る。
    pub fn new() -> Self {
        Self {
            input: vec![0.0; PLAN_HANDLE_FLOATS + PLAN_FACT_FLOATS],
            output: vec![0.0; PLAN_OUTPUT_FLOATS],
            plan: None,
        }
    }

    /// バッファへのポインタと長さ。
    pub fn buffer(&mut self, which: i32) -> Option<(*mut f32, usize)> {
        match which {
            PLAN_BUFFER_IN => Some((self.input.as_mut_ptr(), self.input.len())),
            PLAN_BUFFER_OUT => Some((self.output.as_mut_ptr(), self.output.len())),
            _ => None,
        }
    }

    /// ハンドル束縛から計画を作る。
    pub fn bind(&mut self) -> i32 {
        if self.input[..PLAN_HANDLE_FLOATS].iter().any(|v| !v.is_finite()) {
            return ERR_INPUT;
        }
        let mut reader = Reader::new(&self.input[..PLAN_HANDLE_FLOATS]);
        let handles = Handles {
            hips: reader.boolean(),
            spine: reader.boolean(),
            chest: reader.boolean(),
            upper_chest: reader.boolean(),
            neck: reader.boolean(),
            head: reader.boolean(),
            spine_chain_len: reader.scalar().max(0.0) as usize,
            spine_chain_bound: reader.boolean(),
            chain_chest_index: reader.scalar() as i32,
            left_upper_arm: reader.boolean(),
            right_upper_arm: reader.boolean(),
            left_shoulder: reader.boolean(),
            right_shoulder: reader.boolean(),
            left_toe: reader.boolean(),
            right_toe: reader.boolean(),
            left_upper_leg: reader.boolean(),
            left_lower_leg: reader.boolean(),
            left_foot: reader.boolean(),
            right_upper_leg: reader.boolean(),
            right_lower_leg: reader.boolean(),
            right_foot: reader.boolean(),
            left_lower_arm: reader.boolean(),
            left_hand: reader.boolean(),
            right_lower_arm: reader.boolean(),
            right_hand: reader.boolean(),
            left_upper_arm_twist: reader.boolean(),
            left_lower_arm_twist: reader.boolean(),
            right_upper_arm_twist: reader.boolean(),
            right_lower_arm_twist: reader.boolean(),
            arm_state: reader.boolean(),
            leg_state: reader.boolean(),
            leg_diagnostics: reader.boolean(),
            bound_slots: reader.scalar() as u32,
        };
        self.plan = Some(plan_core::bind(&handles));
        OK
    }

    /// フレーム事実から計画を更新し、平坦化して書く。
    pub fn frame(&mut self) -> i32 {
        let Some(plan) = self.plan.as_mut() else {
            return ERR_STATE;
        };
        let facts_block = &self.input[PLAN_HANDLE_FLOATS..];
        if facts_block.iter().any(|v| !v.is_finite()) {
            return ERR_INPUT;
        }
        let mut reader = Reader::new(facts_block);
        let facts = FrameFacts {
            hips_tracked: reader.boolean(),
            chest_tracked: reader.boolean(),
            chest_follows_body: reader.boolean(),
            prone: reader.boolean(),
            seated: reader.boolean(),
            foot_sim_ready: reader.boolean(),
            foot_ik_setting: reader.boolean(),
            upright: reader.boolean(),
            moving: reader.boolean(),
            delta_time: reader.scalar(),
            left_leg_tracked: reader.boolean(),
            right_leg_tracked: reader.boolean(),
            left_knee_tracked: reader.boolean(),
            right_knee_tracked: reader.boolean(),
            left_knee_roll: reader.boolean(),
            right_knee_roll: reader.boolean(),
            left_sim_foot_rotation: reader.boolean(),
            right_sim_foot_rotation: reader.boolean(),
            left_foot_sim: reader.scalar(),
            right_foot_sim: reader.scalar(),
            left_shoulder_tracked: reader.boolean(),
            right_shoulder_tracked: reader.boolean(),
            left_shoulder_weight: reader.scalar(),
            right_shoulder_weight: reader.scalar(),
            left_toe_tracked: reader.boolean(),
            right_toe_tracked: reader.boolean(),
            left_toe_bend: reader.boolean(),
            right_toe_bend: reader.boolean(),
            left_hand_weight: reader.scalar(),
            right_hand_weight: reader.scalar(),
            left_elbow_tracked: reader.boolean(),
            right_elbow_tracked: reader.boolean(),
            left_elbow_roll: reader.boolean(),
            right_elbow_roll: reader.boolean(),
            shoulder_solve_enabled: reader.boolean(),
        };

        plan_core::frame(plan, &facts);
        flatten_plan(plan, &mut self.output);
        OK
    }
}

fn flatten_arm_plan(cursor: &mut Cursor<'_>, arm: &bmc_anim::plan::ArmPlan) {
    cursor.boolean(arm.has);
    cursor.boolean(arm.has_upper_twist);
    cursor.boolean(arm.has_lower_twist);
    cursor.scalar(arm.weight);
    cursor.boolean(arm.solve);
    cursor.boolean(arm.tracker_hint);
    cursor.boolean(arm.hint_roll);
    cursor.boolean(arm.upper_twist);
    cursor.boolean(arm.lower_twist);
}

fn flatten_leg_plan(cursor: &mut Cursor<'_>, leg: &bmc_anim::plan::LegPlan) {
    cursor.boolean(leg.has);
    cursor.boolean(leg.tracked);
    cursor.boolean(leg.knee_tracked);
    cursor.scalar(match leg.target {
        LimbSource::None => 0.0,
        LimbSource::Tracker => 1.0,
        LimbSource::Sim => 2.0,
    });
    cursor.scalar(leg.weight);
    cursor.boolean(leg.solve);
    cursor.boolean(leg.preserve_tip);
    cursor.boolean(leg.hint_roll);
}

fn flatten_plan(plan: &Plan, out: &mut [f32]) {
    debug_assert_eq!(out.len(), PLAN_OUTPUT_FLOATS);
    let mut c = Cursor::new(out);
    c.boolean(plan.has_hips);
    c.boolean(plan.has_spine);
    c.boolean(plan.has_chest);
    c.boolean(plan.has_upper_chest);
    c.boolean(plan.has_neck);
    c.boolean(plan.has_head);
    c.boolean(plan.has_spine_chain);
    c.scalar(plan.chest_idx as f32);
    c.boolean(plan.has_body_right);
    c.boolean(plan.has_leg_frame);
    c.boolean(plan.has_left_shoulder);
    c.boolean(plan.has_right_shoulder);
    c.boolean(plan.has_left_toe);
    c.boolean(plan.has_right_toe);
    c.boolean(plan.has_arm_state);
    c.boolean(plan.has_leg_state);
    c.boolean(plan.has_leg_diagnostics);
    c.scalar(plan.bound_slots as f32);
    flatten_arm_plan(&mut c, &plan.left_arm);
    flatten_arm_plan(&mut c, &plan.right_arm);
    flatten_leg_plan(&mut c, &plan.left_leg);
    flatten_leg_plan(&mut c, &plan.right_leg);
    c.boolean(plan.hips_tracked);
    c.boolean(plan.chest_tracked);
    c.boolean(plan.prone);
    c.boolean(plan.chest_chain);
    c.boolean(plan.head_chain);
    c.boolean(plan.crouch_offset);
    c.boolean(plan.gait_pelvis);
    c.boolean(plan.head_pinned_hips);
    c.scalar(plan.left_shoulder_weight);
    c.scalar(plan.right_shoulder_weight);
    c.scalar(match plan.left_shoulder {
        ShoulderMode::None => 0.0,
        ShoulderMode::Tracker => 1.0,
        ShoulderMode::Solve => 2.0,
    });
    c.scalar(match plan.right_shoulder {
        ShoulderMode::None => 0.0,
        ShoulderMode::Tracker => 1.0,
        ShoulderMode::Solve => 2.0,
    });
    c.boolean(plan.left_toe_tracked);
    c.boolean(plan.right_toe_tracked);
    c.boolean(plan.left_toe_driven);
    c.boolean(plan.right_toe_driven);
    c.boolean(plan.left_toe_surface);
    c.boolean(plan.right_toe_surface);
}

/// 計画のセッションを（再）作る。
pub fn plan_new(handle: u64) -> i32 {
    let Ok(mut map) = registry().lock() else {
        return ERR_HANDLE;
    };
    let Some(session) = map.get_mut(&handle) else {
        return ERR_HANDLE;
    };
    session.plan = Some(PlanSession::new());
    OK
}

/// ハンドル束縛から計画を作る。
pub fn plan_bind(handle: u64) -> i32 {
    let Ok(mut map) = registry().lock() else {
        return ERR_HANDLE;
    };
    let Some(session) = map.get_mut(&handle) else {
        return ERR_HANDLE;
    };
    let Some(plan) = session.plan.as_mut() else {
        return ERR_STATE;
    };
    plan.bind()
}

/// フレーム事実から計画を更新する。
pub fn plan_frame(handle: u64) -> i32 {
    let Ok(mut map) = registry().lock() else {
        return ERR_HANDLE;
    };
    let Some(session) = map.get_mut(&handle) else {
        return ERR_HANDLE;
    };
    let Some(plan) = session.plan.as_mut() else {
        return ERR_STATE;
    };
    plan.frame()
}

/// C ABI: 計画セッションの作成。
#[no_mangle]
pub extern "C" fn bmc_anim_plan_new(handle: u64) -> i32 {
    plan_new(handle)
}

/// C ABI: ハンドル束縛の取り込み。
#[no_mangle]
pub extern "C" fn bmc_anim_plan_bind(handle: u64) -> i32 {
    plan_bind(handle)
}

/// C ABI: フレーム計画の更新。
#[no_mangle]
pub extern "C" fn bmc_anim_plan_frame(handle: u64) -> i32 {
    plan_frame(handle)
}

/// JNI: `NativeBridge#bmcAnimPlanNew(long)`。
#[no_mangle]
pub extern "system" fn Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimPlanNew(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
) -> i32 {
    if handle <= 0 {
        return ERR_HANDLE;
    }
    plan_new(handle as u64)
}

/// JNI: `NativeBridge#bmcAnimPlanBind(long)`。
#[no_mangle]
pub extern "system" fn Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimPlanBind(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
) -> i32 {
    if handle <= 0 {
        return ERR_HANDLE;
    }
    plan_bind(handle as u64)
}

/// JNI: `NativeBridge#bmcAnimPlanFrame(long)`。
#[no_mangle]
pub extern "system" fn Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimPlanFrame(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
) -> i32 {
    if handle <= 0 {
        return ERR_HANDLE;
    }
    plan_frame(handle as u64)
}

#[cfg(test)]
mod plan_tests {
    use super::*;

    fn full_handles() -> Vec<f32> {
        let mut values = vec![0.0; PLAN_HANDLE_FLOATS];
        // 主要なハンドルを全部束縛する。
        for index in [
            0, 1, 2, 3, 4, 5, // hips..head
            7, // spine_chain_bound
            9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, // arms/shoulders/toes/legs
            21, 22, 23, 24, // lower arms / hands
            25, 26, 27, 28, // twists
            29, 30, 31, // state
        ] {
            values[index] = 1.0;
        }
        values[6] = 4.0; // spine_chain_len
        values[8] = 2.0; // chain_chest_index
        values[32] = 3.0; // bound_slots
        values
    }

    fn write_handles(handle: u64) {
        let (ptr, len) = session_buffer(handle, BUFFER_PLAN_IN).expect("plan in");
        let block = unsafe { std::slice::from_raw_parts_mut(ptr, len) };
        block[..PLAN_HANDLE_FLOATS].copy_from_slice(&full_handles());
    }

    fn write_facts(handle: u64, hips_tracked: bool, left_leg_tracked: bool) {
        let (ptr, len) = session_buffer(handle, BUFFER_PLAN_IN).expect("plan in");
        let block = unsafe { std::slice::from_raw_parts_mut(ptr, len) };
        let base = PLAN_HANDLE_FLOATS;
        for slot in 0..PLAN_FACT_FLOATS {
            block[base + slot] = 0.0;
        }
        block[base] = if hips_tracked { 1.0 } else { 0.0 };
        block[base + 5] = 1.0; // foot_sim_ready
        block[base + 6] = 1.0; // foot_ik_setting
        block[base + 7] = 1.0; // upright
        block[base + 9] = 1.0 / 90.0; // delta_time
        block[base + 10] = if left_leg_tracked { 1.0 } else { 0.0 };
        block[base + 16] = 1.0; // left_sim_foot_rotation
        block[base + 17] = 1.0; // right_sim_foot_rotation
        block[base + 18] = 1.0; // left_foot_sim
        block[base + 19] = 1.0; // right_foot_sim
        block[base + 20] = 1.0; // left_shoulder_tracked
        block[base + 21] = 1.0; // right_shoulder_tracked
        block[base + 22] = 0.5; // left weight
        block[base + 23] = 0.25; // right weight
        block[base + 28] = 1.0; // left_hand_weight
        block[base + 30] = 1.0; // left_elbow_tracked
        block[base + 32] = 1.0; // left_elbow_roll
        block[base + 34] = 1.0; // shoulder_solve_enabled
    }

    fn read_plan(handle: u64) -> Vec<f32> {
        let (ptr, len) = session_buffer(handle, BUFFER_PLAN_OUT).expect("plan out");
        assert_eq!(len, PLAN_OUTPUT_FLOATS);
        unsafe { std::slice::from_raw_parts(ptr, len) }.to_vec()
    }

    #[test]
    fn 束縛前は状態エラー() {
        let handle = session_new();
        assert_eq!(plan_bind(handle), ERR_STATE);
        assert_eq!(plan_new(handle), OK);
        assert!(session_buffer(handle, BUFFER_PLAN_IN).is_some());
        session_free(handle);
    }

    #[test]
    fn 束縛とフレームで計画が埋まる() {
        let handle = session_new();
        assert_eq!(plan_new(handle), OK);
        write_handles(handle);
        assert_eq!(plan_bind(handle), OK);

        write_facts(handle, true, true);
        assert_eq!(plan_frame(handle), OK);
        let plan = read_plan(handle);
        assert_eq!(plan.len(), PLAN_OUTPUT_FLOATS);
        assert!(plan.iter().all(|v| v.is_finite()));
        assert_eq!(plan[0], 1.0); // has_hips
        assert_eq!(plan[6], 1.0); // has_spine_chain
        assert_eq!(plan[7], 2.0); // chest_idx
        // 脚: 左はトラッカー（1）、右はシミュレーション（2）
        assert_eq!(plan[18 + 9 + 9 + 3], 1.0);
        assert_eq!(plan[18 + 9 + 9 + 8 + 3], 2.0);
        // 肩: 追跡ありなので Tracker（1）
        assert_eq!(plan[18 + 9 + 9 + 8 + 8 + 8 + 2], 1.0);
        session_free(handle);
    }

    #[test]
    fn 非有限の事実はエラーコード() {
        let handle = session_new();
        assert_eq!(plan_new(handle), OK);
        write_handles(handle);
        assert_eq!(plan_bind(handle), OK);
        write_facts(handle, true, false);
        {
            let (ptr, len) = session_buffer(handle, BUFFER_PLAN_IN).expect("plan in");
            let block = unsafe { std::slice::from_raw_parts_mut(ptr, len) };
            block[PLAN_HANDLE_FLOATS + 9] = f32::NAN;
        }
        assert_eq!(plan_frame(handle), ERR_INPUT);
        session_free(handle);
    }
}
// ---------------------------------------------------------------- 体格フィット（セッション）

use bmc_anim::fit::{
    self as fit_core, BodyFitMeasurements, ScaleFitInput, ScaleFitResult, ScaleFitSample,
};

/// 体格フィットの計測の入力バッファ（計測 6 + 偏差 1）。
pub const BUFFER_FIT_IN: i32 = 40;
/// 体格フィットの結果の出力バッファ（5）。
pub const BUFFER_FIT_OUT: i32 = 41;
/// 縮尺フィットの入力バッファ（13）。
pub const BUFFER_SCALE_IN: i32 = 42;
/// 縮尺フィットの出力バッファ（6）。
pub const BUFFER_SCALE_OUT: i32 = 43;

const FIT_BUFFER_IN: i32 = 0;
const FIT_BUFFER_OUT: i32 = 1;
const SCALE_BUFFER_IN: i32 = 2;
const SCALE_BUFFER_OUT: i32 = 3;

/// 体格フィットの計測の要素数。
pub const FIT_INPUT_FLOATS: usize = 7;
/// 体格フィットの結果の要素数。
pub const FIT_OUTPUT_FLOATS: usize = 5;
/// 縮尺フィットの入力の要素数。
pub const SCALE_INPUT_FLOATS: usize = 13;
/// 縮尺フィットの出力の要素数。
pub const SCALE_OUTPUT_FLOATS: usize = 6;

/// 体格フィットのセッション（状態を持たないが、バッファを共有するために束ねる）。
pub struct FitSession {
    input: Vec<f32>,
    output: Vec<f32>,
    scale_input: Vec<f32>,
    scale_output: Vec<f32>,
}

impl Default for FitSession {
    fn default() -> Self {
        Self {
            input: vec![0.0; FIT_INPUT_FLOATS],
            output: vec![0.0; FIT_OUTPUT_FLOATS],
            scale_input: vec![0.0; SCALE_INPUT_FLOATS],
            scale_output: vec![0.0; SCALE_OUTPUT_FLOATS],
        }
    }
}

impl FitSession {
    /// バッファへのポインタと長さ。
    pub fn buffer(&mut self, which: i32) -> Option<(*mut f32, usize)> {
        match which {
            FIT_BUFFER_IN => Some((self.input.as_mut_ptr(), self.input.len())),
            FIT_BUFFER_OUT => Some((self.output.as_mut_ptr(), self.output.len())),
            SCALE_BUFFER_IN => Some((self.scale_input.as_mut_ptr(), self.scale_input.len())),
            SCALE_BUFFER_OUT => Some((self.scale_output.as_mut_ptr(), self.scale_output.len())),
            _ => None,
        }
    }

    /// 体格（腕）フィットを解く。
    pub fn solve_body(&mut self) -> i32 {
        if self.input.iter().any(|v| !v.is_finite()) {
            return ERR_INPUT;
        }
        let measurements = BodyFitMeasurements {
            player_eye_height: self.input[0],
            player_arm_span: self.input[1],
            avatar_eye_height: self.input[2],
            avatar_arm_span: self.input[3],
            avatar_shoulder_width: self.input[4],
            uniform_scale: self.input[5],
        };
        let result = fit_core::body_fit_solve(&measurements, self.input[6]);
        let mut cursor = Cursor::new(&mut self.output);
        cursor.scalar(result.arm_scale);
        cursor.scalar(result.leg_scale);
        cursor.scalar(result.torso_scale);
        cursor.scalar(status_code(result.arm_status));
        cursor.scalar(status_code(result.body_status));
        OK
    }

    /// 腕スパンの余裕を出す（出力の先頭 1 要素）。
    pub fn solve_slack(&mut self) -> i32 {
        if self.input[..6].iter().any(|v| !v.is_finite()) || !self.input[6].is_finite() {
            return ERR_INPUT;
        }
        let measurements = BodyFitMeasurements {
            player_eye_height: self.input[0],
            player_arm_span: self.input[1],
            avatar_eye_height: self.input[2],
            avatar_arm_span: self.input[3],
            avatar_shoulder_width: self.input[4],
            uniform_scale: self.input[5],
        };
        self.output[0] = fit_core::arm_span_slack(&measurements, self.input[6]);
        OK
    }

    /// 縮尺を解く（対数空間の帯 + 重み付き対数平均）。
    pub fn solve_scale(&mut self) -> i32 {
        if self.scale_input.iter().any(|v| !v.is_finite()) {
            return ERR_INPUT;
        }
        let mut reader = Reader::new(&self.scale_input);
        let input = ScaleFitInput {
            eye: ScaleFitSample {
                player: reader.scalar(),
                avatar: reader.scalar(),
                slack: reader.scalar(),
                weight: reader.scalar(),
            },
            arm_span: ScaleFitSample {
                player: reader.scalar(),
                avatar: reader.scalar(),
                slack: reader.scalar(),
                weight: reader.scalar(),
            },
            hip_height: ScaleFitSample {
                player: reader.scalar(),
                avatar: reader.scalar(),
                slack: reader.scalar(),
                weight: reader.scalar(),
            },
            max_eye_deviation: reader.scalar(),
        };
        let result: ScaleFitResult = fit_core::scale_fit_solve(&input);
        let mut cursor = Cursor::new(&mut self.scale_output);
        cursor.scalar(result.scale);
        cursor.scalar(match result.status {
            fit_core::ScaleFitStatus::NoData => 0.0,
            fit_core::ScaleFitStatus::EyeExact => 1.0,
            fit_core::ScaleFitStatus::Adjusted => 2.0,
            fit_core::ScaleFitStatus::Compromised => 3.0,
        });
        cursor.scalar(result.used_count as f32);
        cursor.scalar(result.eye_residual);
        cursor.scalar(result.arm_residual);
        cursor.scalar(result.hip_residual);
        OK
    }
}

fn status_code(status: bmc_anim::fit::BodyFitStatus) -> f32 {
    status as u8 as f32
}

/// 体格フィットのセッションを（再）作る。
pub fn fit_new(handle: u64) -> i32 {
    let Ok(mut map) = registry().lock() else {
        return ERR_HANDLE;
    };
    let Some(session) = map.get_mut(&handle) else {
        return ERR_HANDLE;
    };
    session.fit = Some(FitSession::default());
    OK
}

fn with_fit<F>(handle: u64, f: F) -> i32
where
    F: FnOnce(&mut FitSession) -> i32,
{
    let Ok(mut map) = registry().lock() else {
        return ERR_HANDLE;
    };
    let Some(session) = map.get_mut(&handle) else {
        return ERR_HANDLE;
    };
    let Some(fit) = session.fit.as_mut() else {
        return ERR_STATE;
    };
    f(fit)
}

/// 体格（腕）フィット。
pub fn fit_body(handle: u64) -> i32 {
    with_fit(handle, |fit| fit.solve_body())
}

/// 腕スパンの余裕。
pub fn fit_slack(handle: u64) -> i32 {
    with_fit(handle, |fit| fit.solve_slack())
}

/// 縮尺フィット。
pub fn fit_scale(handle: u64) -> i32 {
    with_fit(handle, |fit| fit.solve_scale())
}

/// C ABI: 体格フィットのセッション作成。
#[no_mangle]
pub extern "C" fn bmc_anim_fit_new(handle: u64) -> i32 {
    fit_new(handle)
}

/// C ABI: 体格（腕）フィット。
#[no_mangle]
pub extern "C" fn bmc_anim_fit_body(handle: u64) -> i32 {
    fit_body(handle)
}

/// C ABI: 腕スパンの余裕。
#[no_mangle]
pub extern "C" fn bmc_anim_fit_slack(handle: u64) -> i32 {
    fit_slack(handle)
}

/// C ABI: 縮尺フィット。
#[no_mangle]
pub extern "C" fn bmc_anim_fit_scale(handle: u64) -> i32 {
    fit_scale(handle)
}

/// JNI: `NativeBridge#bmcAnimFitNew(long)`。
#[no_mangle]
pub extern "system" fn Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimFitNew(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
) -> i32 {
    if handle <= 0 {
        return ERR_HANDLE;
    }
    fit_new(handle as u64)
}

/// JNI: `NativeBridge#bmcAnimFitBody(long)`。
#[no_mangle]
pub extern "system" fn Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimFitBody(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
) -> i32 {
    if handle <= 0 {
        return ERR_HANDLE;
    }
    fit_body(handle as u64)
}

/// JNI: `NativeBridge#bmcAnimFitSlack(long)`。
#[no_mangle]
pub extern "system" fn Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimFitSlack(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
) -> i32 {
    if handle <= 0 {
        return ERR_HANDLE;
    }
    fit_slack(handle as u64)
}

/// JNI: `NativeBridge#bmcAnimFitScale(long)`。
#[no_mangle]
pub extern "system" fn Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAnimFitScale(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
) -> i32 {
    if handle <= 0 {
        return ERR_HANDLE;
    }
    fit_scale(handle as u64)
}

#[cfg(test)]
mod fit_tests {
    use super::*;

    fn write_input(handle: u64, values: [f32; FIT_INPUT_FLOATS]) {
        let (ptr, len) = session_buffer(handle, BUFFER_FIT_IN).expect("fit in");
        assert_eq!(len, FIT_INPUT_FLOATS);
        let block = unsafe { std::slice::from_raw_parts_mut(ptr, len) };
        block.copy_from_slice(&values);
    }

    fn read_output(handle: u64, buffer: i32, len: usize) -> Vec<f32> {
        let (ptr, got) = session_buffer(handle, buffer).expect("fit out");
        assert_eq!(got, len);
        unsafe { std::slice::from_raw_parts(ptr, got) }.to_vec()
    }

    #[test]
    fn 作成前は状態エラー() {
        let handle = session_new();
        assert_eq!(fit_body(handle), ERR_STATE);
        assert_eq!(fit_new(handle), OK);
        assert!(session_buffer(handle, BUFFER_FIT_IN).is_some());
        session_free(handle);
    }

    #[test]
    fn 体格フィットは腕の縮尺を返す() {
        let handle = session_new();
        assert_eq!(fit_new(handle), OK);
        // プレイヤー 1.7 / 1.75、アバター 1.6 / 1.6、肩幅 0.4、uniform 0、偏差 0.1
        write_input(handle, [1.7, 1.75, 1.6, 1.6, 0.4, 0.0, 0.1]);
        assert_eq!(fit_body(handle), OK);
        let out = read_output(handle, BUFFER_FIT_OUT, FIT_OUTPUT_FLOATS);
        assert!(out.iter().all(|v| v.is_finite()));
        // arm_status = Fitted(0)、leg/torso は 1、body_status は Disabled(1)
        assert_eq!(out[3], 0.0);
        assert_eq!(out[4], 1.0);
        assert!((out[1] - 1.0).abs() < 1e-6);
        assert!((out[2] - 1.0).abs() < 1e-6);

        // 偏差 0 なら Disabled
        write_input(handle, [1.7, 1.75, 1.6, 1.6, 0.4, 0.0, 0.0]);
        assert_eq!(fit_body(handle), OK);
        let out = read_output(handle, BUFFER_FIT_OUT, FIT_OUTPUT_FLOATS);
        assert_eq!(out[3], 1.0);
        assert!((out[0] - 1.0).abs() < 1e-6);
        session_free(handle);
    }

    #[test]
    fn 腕スパンの余裕と縮尺() {
        let handle = session_new();
        assert_eq!(fit_new(handle), OK);
        write_input(handle, [1.7, 1.75, 1.6, 1.6, 0.4, 0.0, 0.1]);
        assert_eq!(fit_slack(handle), OK);
        let out = read_output(handle, BUFFER_FIT_OUT, FIT_OUTPUT_FLOATS);
        assert!((out[0] - 0.12).abs() < 1e-5, "{}", out[0]);

        // 縮尺: 目 1.7→1.6、腕 1.75→1.65、腰なし
        let scale_input: [f32; SCALE_INPUT_FLOATS] = [
            1.7, 1.6, 0.02, 1.0, // eye
            1.75, 1.65, 0.05, 0.7, // arm span
            0.0, 0.0, 0.0, 0.0, // hip
            0.05,
        ];
        {
            let (ptr, len) = session_buffer(handle, BUFFER_SCALE_IN).expect("scale in");
            let block = unsafe { std::slice::from_raw_parts_mut(ptr, len) };
            block.copy_from_slice(&scale_input);
        }
        assert_eq!(fit_scale(handle), OK);
        let out = read_output(handle, BUFFER_SCALE_OUT, SCALE_OUTPUT_FLOATS);
        assert!(out.iter().all(|v| v.is_finite()));
        assert!((out[0] - 1.6 / 1.7).abs() < 1e-3, "{}", out[0]);
        assert_eq!(out[2], 2.0); // used_count
        session_free(handle);
    }

    #[test]
    fn 非有限の入力はエラーコード() {
        let handle = session_new();
        assert_eq!(fit_new(handle), OK);
        write_input(handle, [f32::NAN, 1.0, 1.0, 1.0, 1.0, 1.0, 0.1]);
        assert_eq!(fit_body(handle), ERR_INPUT);
        assert_eq!(fit_slack(handle), ERR_INPUT);
        session_free(handle);
    }
}

#[cfg(test)]
mod bulk_tests {
    use super::*;

    #[test]
    fn writes_and_reads_a_slice_in_one_call() {
        let mut buffer = vec![0.0f32; 8];
        let addr = buffer.as_mut_ptr() as i64;
        let values = [1.5f32, -2.0, 3.25];
        // SAFETY: バッファは 8 要素、offset 2 + len 3 は範囲内。
        let code = unsafe { bmc_anim_write_floats(addr, 2, values.as_ptr(), 3) };
        assert_eq!(code, 0);
        assert_eq!(&buffer[2..5], &values);
        // 範囲外は書かない。
        assert_eq!(buffer[0], 0.0);
        assert_eq!(buffer[5], 0.0);

        let mut out = [0.0f32; 3];
        // SAFETY: 同じ範囲を読む。
        let code = unsafe { bmc_anim_read_floats(addr, 2, out.as_mut_ptr(), 3) };
        assert_eq!(code, 0);
        assert_eq!(out, values);
    }

    #[test]
    fn rejects_bad_arguments() {
        let mut buffer = vec![0.0f32; 4];
        let addr = buffer.as_mut_ptr() as i64;
        let values = [1.0f32];
        assert_eq!(unsafe { bmc_anim_write_floats(0, 0, values.as_ptr(), 1) }, -1);
        assert_eq!(unsafe { bmc_anim_write_floats(addr, -1, values.as_ptr(), 1) }, -1);
        assert_eq!(unsafe { bmc_anim_write_floats(addr, 0, std::ptr::null(), 1) }, -1);
        let mut out = [0.0f32; 1];
        assert_eq!(unsafe { bmc_anim_read_floats(addr, 0, std::ptr::null_mut(), 1) }, -1);
        assert_eq!(unsafe { bmc_anim_read_floats(0, 0, out.as_mut_ptr(), 1) }, -1);
        // 長さ 0 は成功（何もしない）。
        assert_eq!(unsafe { bmc_anim_write_floats(addr, 0, values.as_ptr(), 0) }, 0);
    }
}
