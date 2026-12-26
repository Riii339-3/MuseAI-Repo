//! アニメーション（IK・揺れ）の C ABI / JNI アダプタ（U-17 / P2-5）。
//!
//! # なぜ「バッファ」なのか
//!
//! `docs/architecture/02-jni.md` の方針:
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
