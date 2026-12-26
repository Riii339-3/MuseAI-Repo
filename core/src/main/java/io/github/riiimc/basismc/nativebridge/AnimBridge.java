package io.github.riiimc.basismc.nativebridge;

/**
 * IK のアダプタ（U-17 / P2-5）。Rust の {@code bmc-anim} を Java から使う。
 *
 * <p>設計（{@code docs/architecture/02-jni.md}）:
 * <ul>
 *   <li>境界は C ABI。JNI は入口だけ。</li>
 *   <li>エラーは<b>コード</b>で受け取り、文言はここで決める。</li>
 *   <li>バッファは {@link Session} が 1 回だけ確保して使い回す（毎フレームの確保を避ける）。</li>
 * </ul>
 *
 * <p>いま繋いであるのは<b>脚の 2 ボーン IK</b> だけ。脊椎・腕・揺れは同じ形で足す
 * （{@code docs/phase0/06-u17-ik-physics.md} §8 の P2-5）。
 *
 * <p><b>毎フレーム 1 要素ずつ転送している</b>のは暫定。一括転送（{@code ByteBuffer}）は
 * JNI 関数テーブルが必要なので次の段階に回している。
 */
public final class AnimBridge {

    /** 成功。 */
    public static final int OK = 0;

    /** ポインタが null。 */
    public static final int ERR_NULL = -1;

    /** 長さが合わない。 */
    public static final int ERR_LENGTH = -2;

    /** 入力が非有限（NaN / Inf）。 */
    public static final int ERR_INPUT = -3;

    /** 脚 IK の入力の要素数。Rust 側の {@code LEG_INPUT_FLOATS} と一致させる。 */
    public static final int LEG_INPUT_FLOATS = 59;

    /** 脚 IK の出力の要素数。Rust 側の {@code LEG_OUTPUT_FLOATS} と一致させる。 */
    public static final int LEG_OUTPUT_FLOATS = 51;

    private AnimBridge() {
    }

    /** ネイティブが使えるか（{@link NativeBridge#tryLoad()} 済みか）。 */
    public static boolean isAvailable() {
        return NativeBridge.isLoaded();
    }

    /** エラーコードの説明。パスや例外の詳細は含めない。 */
    public static String statusMessage(int code) {
        return switch (code) {
            case OK -> "成功。";
            case ERR_NULL -> "バッファがありません。";
            case ERR_LENGTH -> "バッファの長さが合いません。";
            case ERR_INPUT -> "入力に数値でない値が含まれています。";
            default -> "ネイティブが不明なコードを返しました。";
        };
    }

    /** 脚 IK の入力。並びは Rust の {@code encode_leg_input} と同じ。 */
    public static final class LegInput {
        static final int OFF_ROOT = 0;
        static final int OFF_MID = 3;
        static final int OFF_TIP = 6;
        static final int OFF_ROOT_ROT = 9;
        static final int OFF_MID_ROT = 13;
        static final int OFF_TARGET = 17;
        static final int OFF_TARGET_ROT = 20;
        static final int OFF_HINT = 24;
        static final int OFF_HINT_WEIGHT = 27;
        static final int OFF_REACH_SOFTNESS = 28;
        static final int OFF_TARGET_OFFSET = 29;
        static final int OFF_BEND_NORMAL = 33;
        static final int OFF_ANTERIOR_NORMAL = 36;
        static final int OFF_HINT_ROT = 39;
        static final int OFF_HINT_IS_TRACKER = 43;
        static final int OFF_HAS_HINT_ROT = 44;
        static final int OFF_FOOT_ROT = 45;
        static final int OFF_UP = 49;
        static final int OFF_HIPS_FORWARD = 52;
        static final int OFF_HIPS_RIGHT = 55;
        static final int OFF_HAS_BODY_FRAME = 58;

        final float[] v = new float[LEG_INPUT_FLOATS];

        public LegInput root(float x, float y, float z) {
            return vec3(OFF_ROOT, x, y, z);
        }

        public LegInput mid(float x, float y, float z) {
            return vec3(OFF_MID, x, y, z);
        }

        public LegInput tip(float x, float y, float z) {
            return vec3(OFF_TIP, x, y, z);
        }

        public LegInput rootRotation(float x, float y, float z, float w) {
            return quat(OFF_ROOT_ROT, x, y, z, w);
        }

        public LegInput midRotation(float x, float y, float z, float w) {
            return quat(OFF_MID_ROT, x, y, z, w);
        }

        public LegInput target(float x, float y, float z) {
            return vec3(OFF_TARGET, x, y, z);
        }

        public LegInput targetRotation(float x, float y, float z, float w) {
            return quat(OFF_TARGET_ROT, x, y, z, w);
        }

        public LegInput hint(float x, float y, float z) {
            return vec3(OFF_HINT, x, y, z);
        }

        public LegInput hintWeight(float weight) {
            v[OFF_HINT_WEIGHT] = weight;
            return this;
        }

        public LegInput reachSoftness(float softness) {
            v[OFF_REACH_SOFTNESS] = softness;
            return this;
        }

        public LegInput targetOffset(float x, float y, float z, float w) {
            return quat(OFF_TARGET_OFFSET, x, y, z, w);
        }

        public LegInput bendNormal(float x, float y, float z) {
            return vec3(OFF_BEND_NORMAL, x, y, z);
        }

        public LegInput anteriorNormal(float x, float y, float z) {
            return vec3(OFF_ANTERIOR_NORMAL, x, y, z);
        }

        public LegInput hintRotation(float x, float y, float z, float w) {
            return quat(OFF_HINT_ROT, x, y, z, w);
        }

        public LegInput hintIsTracker(boolean value) {
            v[OFF_HINT_IS_TRACKER] = value ? 1f : 0f;
            return this;
        }

        public LegInput hasHintRotation(boolean value) {
            v[OFF_HAS_HINT_ROT] = value ? 1f : 0f;
            return this;
        }

        public LegInput footRotation(float x, float y, float z, float w) {
            return quat(OFF_FOOT_ROT, x, y, z, w);
        }

        public LegInput up(float x, float y, float z) {
            return vec3(OFF_UP, x, y, z);
        }

        public LegInput hipsForward(float x, float y, float z) {
            return vec3(OFF_HIPS_FORWARD, x, y, z);
        }

        public LegInput hipsRight(float x, float y, float z) {
            return vec3(OFF_HIPS_RIGHT, x, y, z);
        }

        public LegInput hasBodyFrame(boolean value) {
            v[OFF_HAS_BODY_FRAME] = value ? 1f : 0f;
            return this;
        }

        private LegInput vec3(int offset, float x, float y, float z) {
            v[offset] = x;
            v[offset + 1] = y;
            v[offset + 2] = z;
            return this;
        }

        private LegInput quat(int offset, float x, float y, float z, float w) {
            v[offset] = x;
            v[offset + 1] = y;
            v[offset + 2] = z;
            v[offset + 3] = w;
            return this;
        }
    }

    /** 脚 IK の出力。並びは Rust の {@code encode_leg_output} と同じ。 */
    public static final class LegOutput {
        final float[] v = new float[LEG_OUTPUT_FLOATS];

        public float[] hintPosition() {
            return vec3(0);
        }

        public float[] poleDir() {
            return vec3(3);
        }

        public float[] kneeSolved() {
            return vec3(28);
        }

        public float[] footSolved() {
            return vec3(31);
        }

        public float[] tipRotation() {
            return quat(22);
        }

        public float[] rootRotationSolved() {
            return quat(34);
        }

        public float[] midRotationSolved() {
            return quat(38);
        }

        public boolean hintApplied() {
            return v[26] != 0f;
        }

        public float shinRollDeg() {
            return v[27];
        }

        public float upperLength() {
            return v[46];
        }

        public float lowerLength() {
            return v[47];
        }

        public float reachRatio() {
            return v[48];
        }

        public float kneeAngleDeg() {
            return v[49];
        }

        /** 曲げ軸をどこから取ったか（0..3）。 */
        public int axisSource() {
            return Math.round(v[50]);
        }

        /** 全要素が有限か（壊れた出力を検出するため）。 */
        public boolean isFinite() {
            for (float value : v) {
                if (!Float.isFinite(value)) {
                    return false;
                }
            }
            return true;
        }

        private float[] vec3(int offset) {
            return new float[] {v[offset], v[offset + 1], v[offset + 2]};
        }

        private float[] quat(int offset) {
            return new float[] {v[offset], v[offset + 1], v[offset + 2], v[offset + 3]};
        }
    }

    /**
     * バッファを 1 組だけ持つ作業セッション。{@code try-with-resources} で閉じる。
     *
     * <p>スレッド安全ではない（1 スレッド 1 セッション）。
     */
    public static final class Session implements AutoCloseable {
        private final long inputPointer;
        private final long outputPointer;
        private boolean closed;

        public Session() {
            long in = NativeBridge.bmcAnimBufferNew(LEG_INPUT_FLOATS);
            long out = NativeBridge.bmcAnimBufferNew(LEG_OUTPUT_FLOATS);
            if (in == 0L || out == 0L) {
                if (in != 0L) {
                    NativeBridge.bmcAnimBufferFree(in, LEG_INPUT_FLOATS);
                }
                if (out != 0L) {
                    NativeBridge.bmcAnimBufferFree(out, LEG_OUTPUT_FLOATS);
                }
                throw new IllegalStateException("ネイティブのバッファを確保できませんでした。");
            }
            this.inputPointer = in;
            this.outputPointer = out;
        }

        /** 脚 IK を 1 回解く。戻り値は {@link AnimBridge#OK} などのコード。 */
        public int solveLeg(LegInput input, LegOutput output) {
            if (closed) {
                throw new IllegalStateException("セッションは閉じています。");
            }
            for (int i = 0; i < LEG_INPUT_FLOATS; i++) {
                NativeBridge.bmcAnimBufferSet(inputPointer, LEG_INPUT_FLOATS, i, input.v[i]);
            }
            int code = NativeBridge.bmcAnimLegSolve(
                    inputPointer, LEG_INPUT_FLOATS, outputPointer, LEG_OUTPUT_FLOATS);
            if (code != OK) {
                return code;
            }
            for (int i = 0; i < LEG_OUTPUT_FLOATS; i++) {
                output.v[i] = NativeBridge.bmcAnimBufferGet(outputPointer, LEG_OUTPUT_FLOATS, i);
            }
            return code;
        }

        public boolean isClosed() {
            return closed;
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            NativeBridge.bmcAnimBufferFree(inputPointer, LEG_INPUT_FLOATS);
            NativeBridge.bmcAnimBufferFree(outputPointer, LEG_OUTPUT_FLOATS);
        }
    }
}
