package io.github.riiimc.basismc.nativebridge;

/**
 * IK のアダプタ（U-17 / P2-5）。Rust の {@code bmc-anim} を Java から使う。
 *
 * <p>設計（{@code docs/architecture/02-java-native-bridge.md}）:
 * <ul>
 *   <li>境界は C ABI。JNI は入口だけ。</li>
 *   <li>エラーは<b>コード</b>で受け取り、文言はここで決める。</li>
 *   <li>バッファは {@link Session} が 1 回だけ確保して使い回す（毎フレームの確保を避ける）。</li>
 * </ul>
 *
 * <p>Java 側に用意してあるセッション（Java 側で呼べる範囲）: 脚 IK（{@link Session}）、
 * 揺れ（{@link JiggleRig}）、脊椎（{@link SpineRig}）、腕（{@link ArmRig}）、
 * フレーム計画（{@link PlanRig}）、体格フィット（{@link FitRig}）。
 * 詳細は {@code docs/architecture/02-java-native-bridge.md} §10。
 *
 * <p>バッファの入出力は {@link BulkView}（ネイティブが確保したバッファを Java の
 * {@code FloatBuffer} として見る）で一括に行い、1 要素ごとの JNI 呼び出しは使わない。
 * ダイレクトバッファが使えない環境では自動でスカラー経路へ落ちる。
 */
public final class AnimBridge {

    /** ポインタ → 一括ビュー（バッファはリグごとに 1 度だけ確保される）。 */
    private static final java.util.Map<Long, BulkView> VIEWS = new java.util.HashMap<>();

    private static long viewKey(long pointer, int length) {
        return pointer * 31L + length;
    }

    /** 入出力の 1 要素書き。ダイレクトバッファが使えれば JNI を叩かない。 */
    private static void writeRaw(long pointer, int length, int index, float value) {
        BulkView view = VIEWS.get(viewKey(pointer, length));
        if (view == null) {
            view = BulkView.of(pointer, length);
            VIEWS.put(viewKey(pointer, length), view);
        }
        view.put(index, value);
    }

    /** 出力の 1 要素読み（一括転送へ移すまでの共通経路）。 */
    private static float readRaw(long pointer, int length, int index) {
        BulkView view = VIEWS.get(viewKey(pointer, length));
        if (view == null) {
            view = BulkView.of(pointer, length);
            VIEWS.put(viewKey(pointer, length), view);
        }
        return view.get(index);
    }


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

    /** 状態が揃っていない（{@code reserve} / {@code bind} 前）。 */
    public static final int ERR_STATE = -6;

    /** ハンドルが無効（未作成・解放済み）。 */
    public static final int ERR_HANDLE = -5;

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
            case ERR_HANDLE -> "セッションがありません。";
            case ERR_STATE -> "セッションの準備ができていません。";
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
                writeRaw(inputPointer, LEG_INPUT_FLOATS, i, input.v[i]);
            }
            NativeBridge.countJniCall();
            int code = NativeBridge.bmcAnimLegSolve(
                    inputPointer, LEG_INPUT_FLOATS, outputPointer, LEG_OUTPUT_FLOATS);
            if (code != OK) {
                return code;
            }
            for (int i = 0; i < LEG_OUTPUT_FLOATS; i++) {
                output.v[i] = readRaw(outputPointer, LEG_OUTPUT_FLOATS, i);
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

    /**
     * 揺れ 1 本分（{@code bmc_anim::jiggle::sim::SimTree}）のセッション。
     *
     * <p>積分の状態（前フレーム位置・作業位置）は Native 側が持つ。Java は毎フレーム
     * <b>アニメーション位置と目標</b>だけを書き、{@link #step()} を呼んで結果を読む。
     *
     * <p>点の区画は 1 点 25 要素、パラメータは 13、コライダは 21、設定は 10、出力は 8。
     * 並びは Rust の {@code JiggleSession} が唯一の定義。
     */
    public static final class JiggleRig implements AutoCloseable {

        /** 球。 */
        public static final int KIND_SPHERE = 0;
        /** カプセル。 */
        public static final int KIND_CAPSULE = 1;
        /** 平面。 */
        public static final int KIND_PLANE = 2;

        static final int POINT_FLOATS = 25;
        static final int PARAM_FLOATS = 13;
        static final int COLLIDER_FLOATS = 21;
        static final int CONFIG_FLOATS = 10;
        static final int OUTPUT_FLOATS = 8;

        private static final int BUFFER_POINTS = 0;
        private static final int BUFFER_PARAMS = 1;
        private static final int BUFFER_COLLIDERS = 2;
        private static final int BUFFER_CONFIG = 3;
        private static final int BUFFER_OUTPUT = 4;

        private final long handle;
        private final int points;
        private final int colliders;
        private final long pointsPointer;
        private final long paramsPointer;
        private final long collidersPointer;
        private final long configPointer;
        private final long outputPointer;
        private boolean closed;

        public JiggleRig(int points, int colliders) {
            if (points < 2) {
                throw new IllegalArgumentException("点は 2 つ以上必要です。");
            }
            if (colliders < 0) {
                throw new IllegalArgumentException("コライダ数が負です。");
            }
            long created = NativeBridge.bmcAnimSessionNew();
            if (created == 0L) {
                throw new IllegalStateException("セッションを作れませんでした。");
            }
            this.handle = created;
            this.points = points;
            this.colliders = colliders;
            int code = NativeBridge.bmcAnimJiggleReserve(handle, points, colliders);
            if (code != OK) {
                NativeBridge.bmcAnimSessionFree(handle);
                throw new IllegalStateException(statusMessage(code));
            }
            this.pointsPointer = buffer(BUFFER_POINTS, points * POINT_FLOATS);
            this.paramsPointer = buffer(BUFFER_PARAMS, points * PARAM_FLOATS);
            this.collidersPointer = buffer(BUFFER_COLLIDERS, colliders * COLLIDER_FLOATS);
            this.configPointer = buffer(BUFFER_CONFIG, CONFIG_FLOATS);
            this.outputPointer = buffer(BUFFER_OUTPUT, points * OUTPUT_FLOATS);
        }

        private long buffer(int which, int expected) {
            long pointer = NativeBridge.bmcAnimSessionBuffer(handle, which);
            int length = NativeBridge.bmcAnimSessionBufferLength(handle, which);
            if (pointer == 0L || length != expected) {
                NativeBridge.bmcAnimSessionFree(handle);
                throw new IllegalStateException("バッファの長さが想定と違います。");
            }
            return pointer;
        }

        /** 点のアニメーション位置と親を書く（毎フレーム）。 */
        public void setPoint(int index, float poseX, float poseY, float poseZ,
                float parentPoseX, float parentPoseY, float parentPoseZ,
                float lengthToParent, float radius, float distanceFromRoot, int parentIndex,
                boolean hasTransform, float rotationX, float rotationY, float rotationZ, float rotationW) {
            checkIndex(index, points, "点");
            int base = index * POINT_FLOATS;
            // 位置の 3 区画（前・現在・作業）は初回だけ意味を持つ。毎フレーム pose と同期させる。
            for (int slot = 0; slot < 3; slot++) {
                writeRaw(pointsPointer, points * POINT_FLOATS, base + slot * 3, poseX);
                writeRaw(pointsPointer, points * POINT_FLOATS, base + slot * 3 + 1, poseY);
                writeRaw(pointsPointer, points * POINT_FLOATS, base + slot * 3 + 2, poseZ);
            }
            writeRaw(pointsPointer, points * POINT_FLOATS, base + 9, poseX);
            writeRaw(pointsPointer, points * POINT_FLOATS, base + 10, poseY);
            writeRaw(pointsPointer, points * POINT_FLOATS, base + 11, poseZ);
            writeRaw(pointsPointer, points * POINT_FLOATS, base + 12, parentPoseX);
            writeRaw(pointsPointer, points * POINT_FLOATS, base + 13, parentPoseY);
            writeRaw(pointsPointer, points * POINT_FLOATS, base + 14, parentPoseZ);
            writeRaw(pointsPointer, points * POINT_FLOATS, base + 15, lengthToParent);
            writeRaw(pointsPointer, points * POINT_FLOATS, base + 16, radius);
            writeRaw(pointsPointer, points * POINT_FLOATS, base + 17, distanceFromRoot);
            writeRaw(pointsPointer, points * POINT_FLOATS, base + 18, parentIndex);
            writeRaw(pointsPointer, points * POINT_FLOATS, base + 19, hasTransform ? 1f : 0f);
            writeRaw(pointsPointer, points * POINT_FLOATS, base + 20, 1f);
            writeRaw(pointsPointer, points * POINT_FLOATS, base + 21, rotationX);
            writeRaw(pointsPointer, points * POINT_FLOATS, base + 22, rotationY);
            writeRaw(pointsPointer, points * POINT_FLOATS, base + 23, rotationZ);
            writeRaw(pointsPointer, points * POINT_FLOATS, base + 24, rotationW);
        }

        /** 点のパラメータを書く。 */
        public void setParameters(int index, float rootElasticity, float angleElasticity,
                boolean angleLimited, float angleLimit, float angleLimitSoften,
                float lengthElasticity, float elasticitySoften, float gravityMultiplier,
                float blend, float airDrag, float drag, float ignoreRootMotion, float collisionRadius) {
            checkIndex(index, points, "点");
            int base = index * PARAM_FLOATS;
            int len = points * PARAM_FLOATS;
            writeRaw(paramsPointer, len, base, rootElasticity);
            writeRaw(paramsPointer, len, base + 1, angleElasticity);
            writeRaw(paramsPointer, len, base + 2, angleLimited ? 1f : 0f);
            writeRaw(paramsPointer, len, base + 3, angleLimit);
            writeRaw(paramsPointer, len, base + 4, angleLimitSoften);
            writeRaw(paramsPointer, len, base + 5, lengthElasticity);
            writeRaw(paramsPointer, len, base + 6, elasticitySoften);
            writeRaw(paramsPointer, len, base + 7, gravityMultiplier);
            writeRaw(paramsPointer, len, base + 8, blend);
            writeRaw(paramsPointer, len, base + 9, airDrag);
            writeRaw(paramsPointer, len, base + 10, drag);
            writeRaw(paramsPointer, len, base + 11, ignoreRootMotion);
            writeRaw(paramsPointer, len, base + 12, collisionRadius);
        }

        /**
         * コライダを書く。{@code matrix} は列優先の 16 要素（glam の {@code Mat4} と同じ並び）。
         */
        public void setCollider(int index, int kind, float radius, float height, int axis,
                float[] matrix, boolean enabled) {
            checkIndex(index, colliders, "コライダ");
            if (matrix == null || matrix.length != 16) {
                throw new IllegalArgumentException("行列は 16 要素です。");
            }
            int base = index * COLLIDER_FLOATS;
            int len = colliders * COLLIDER_FLOATS;
            writeRaw(collidersPointer, len, base, kind);
            writeRaw(collidersPointer, len, base + 1, radius);
            writeRaw(collidersPointer, len, base + 2, height);
            writeRaw(collidersPointer, len, base + 3, axis);
            for (int i = 0; i < 16; i++) {
                writeRaw(collidersPointer, len, base + 4 + i, matrix[i]);
            }
            writeRaw(collidersPointer, len, base + 20, enabled ? 1f : 0f);
        }

        /** 重力・substeps・刻み・風・時刻を書く（毎フレーム）。 */
        public void setConfig(float gravityX, float gravityY, float gravityZ, int substeps,
                float fixedDelta, float windX, float windY, float windZ, float windGust,
                double timeStamp) {
            writeRaw(configPointer, CONFIG_FLOATS, 0, gravityX);
            writeRaw(configPointer, CONFIG_FLOATS, 1, gravityY);
            writeRaw(configPointer, CONFIG_FLOATS, 2, gravityZ);
            writeRaw(configPointer, CONFIG_FLOATS, 3, substeps);
            writeRaw(configPointer, CONFIG_FLOATS, 4, fixedDelta);
            writeRaw(configPointer, CONFIG_FLOATS, 5, windX);
            writeRaw(configPointer, CONFIG_FLOATS, 6, windY);
            writeRaw(configPointer, CONFIG_FLOATS, 7, windZ);
            writeRaw(configPointer, CONFIG_FLOATS, 8, windGust);
            writeRaw(configPointer, CONFIG_FLOATS, 9, (float) timeStamp);
        }

        /** 点とパラメータから木を組み直す（点・パラメータを書き終えたら 1 回）。 */
        public int bind() {
            checkOpen();
            return NativeBridge.bmcAnimJiggleBind(handle);
        }

        /** 1 フレーム進める。 */
        public int step() {
            checkOpen();
            NativeBridge.countJniCall();
            return NativeBridge.bmcAnimJiggleStep(handle);
        }

        /** 点の出力（位置 3 + 回転 4 + 仮想点 1）。 */
        public float[] readPose(int index) {
            checkOpen();
            checkIndex(index, points, "点");
            int base = index * OUTPUT_FLOATS;
            float[] out = new float[OUTPUT_FLOATS];
            for (int i = 0; i < OUTPUT_FLOATS; i++) {
                out[i] = NativeBridge.bmcAnimBufferGet(outputPointer, points * OUTPUT_FLOATS, base + i);
            }
            return out;
        }

        /** 開いているか。 */
        public boolean isClosed() {
            return closed;
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            NativeBridge.bmcAnimSessionFree(handle);
        }

        private void checkOpen() {
            if (closed) {
                throw new IllegalStateException("セッションは閉じています。");
            }
        }

        private static void checkIndex(int index, int count, String what) {
            if (index < 0 || index >= count) {
                throw new IndexOutOfBoundsException(what + "の添字が範囲外です。");
            }
        }
    }

    /**
     * 脊椎 1 本分のセッション（{@code bmc_anim::spine::SpineState}）。
     *
     * <p>入力バッファは {@code [レスト 7N][現在 7N][目標 32]}、出力は {@code [位置 3N][回転 4N]}。
     * レストは {@link #bind()} の前に 1 回書き、以後は現在姿勢と目標を毎フレーム書いて
     * {@link #solve()} を呼ぶ。
     */
    public static final class SpineRig implements AutoCloseable {

        /** 1 ボーンあたりの入力要素数（位置 3 + 回転 4）。 */
        static final int BONE_FLOATS = 7;
        /** 目標ブロックの要素数。 */
        static final int TARGET_FLOATS = 32;

        private static final int BUFFER_IN = 10;
        private static final int BUFFER_OUT = 11;

        private final long handle;
        private final int bones;
        private final long inputPointer;
        private final long outputPointer;
        private final int inputLength;
        /** 入力の一括転送（使えなければ `null` でスカラー経路に落ちる）。 */
        private java.nio.FloatBuffer inputView;
        private boolean closed;

        public SpineRig(int bones) {
            if (bones < 2) {
                throw new IllegalArgumentException("ボーンは 2 本以上必要です。");
            }
            long created = NativeBridge.bmcAnimSessionNew();
            if (created == 0L) {
                throw new IllegalStateException("セッションを作れませんでした。");
            }
            this.handle = created;
            this.bones = bones;
            int code = NativeBridge.bmcAnimSpineReserve(handle, bones);
            if (code != OK) {
                NativeBridge.bmcAnimSessionFree(handle);
                throw new IllegalStateException(statusMessage(code));
            }
            this.inputLength = NativeBridge.bmcAnimSessionBufferLength(handle, BUFFER_IN);
            this.inputPointer = NativeBridge.bmcAnimSessionBuffer(handle, BUFFER_IN);
            this.outputPointer = NativeBridge.bmcAnimSessionBuffer(handle, BUFFER_OUT);
            if (inputPointer == 0L || outputPointer == 0L
                    || inputLength != bones * BONE_FLOATS * 2 + TARGET_FLOATS) {
                NativeBridge.bmcAnimSessionFree(handle);
                throw new IllegalStateException("バッファの長さが想定と違います。");
            }
            // 一括転送: ダイレクトバッファを 1 度だけ取り、以後は JNI を叩かずに書く。
            java.nio.ByteBuffer direct = NativeBridge.direct(inputPointer, inputLength);
            this.inputView = direct == null ? null : direct.asFloatBuffer();
        }

        private void put(int index, float value) {
            if (inputView != null) {
                inputView.put(index, value);
                return;
            }
            writeRaw(inputPointer, inputLength, index, value);
        }

        private void putBoneAt(int sectionOffset, int index, float x, float y, float z,
                float qx, float qy, float qz, float qw) {
            int position = sectionOffset + index * 3;
            int rotation = sectionOffset + bones * 3 + index * 4;
            put(position, x);
            put(position + 1, y);
            put(position + 2, z);
            put(rotation, qx);
            put(rotation + 1, qy);
            put(rotation + 2, qz);
            put(rotation + 3, qw);
        }

        /**
         * レスト姿勢を書く（{@link #bind()} の前に全ボーン分）。
         *
         * <p>区画は {@code [位置 3N][回転 4N]}（ボーンごとの交互配置ではない）。
         */
        public void setRest(int index, float x, float y, float z, float qx, float qy, float qz, float qw) {
            checkIndex(index, bones, "ボーン");
            putBoneAt(0, index, x, y, z, qx, qy, qz, qw);
        }

        /** 現在の姿勢を書く（毎フレーム）。区画はレストと同じく {@code [位置 3N][回転 4N]}。 */
        public void setPose(int index, float x, float y, float z, float qx, float qy, float qz, float qw) {
            checkIndex(index, bones, "ボーン");
            putBoneAt(bones * BONE_FLOATS, index, x, y, z, qx, qy, qz, qw);
        }

        /** 目標を書く（毎フレーム）。位置と回転（4 要素）は {@code float[3]} / {@code float[4]}。 */
        public void setTargets(float[] hipPosition, float[] hipRotation, float[] chestPosition,
                float[] chestRotation, float[] headPosition, float[] headRotation,
                float[] chestForward, float chestHintWeight, int chestIndex,
                boolean clampHipDistance, float hipPositionFollow, float hipRotationFollow,
                float headFollow, boolean evenCurve, float neckLook) {
            int base = bones * BONE_FLOATS * 2;
            putVec3(base, hipPosition);
            putQuat(base + 3, hipRotation);
            putVec3(base + 7, chestPosition);
            putQuat(base + 10, chestRotation);
            putVec3(base + 14, headPosition);
            putQuat(base + 17, headRotation);
            putVec3(base + 21, chestForward);
            put(base + 24, chestHintWeight);
            put(base + 25, chestIndex);
            put(base + 26, clampHipDistance ? 1f : 0f);
            put(base + 27, hipPositionFollow);
            put(base + 28, hipRotationFollow);
            put(base + 29, headFollow);
            put(base + 30, evenCurve ? 1f : 0f);
            put(base + 31, neckLook);
        }

        private void putVec3(int base, float[] value) {
            if (value == null || value.length < 3) {
                throw new IllegalArgumentException("3 要素のベクトルが必要です。");
            }
            put(base, value[0]);
            put(base + 1, value[1]);
            put(base + 2, value[2]);
        }

        private void putQuat(int base, float[] value) {
            if (value == null || value.length < 4) {
                throw new IllegalArgumentException("4 要素の四元数が必要です。");
            }
            put(base, value[0]);
            put(base + 1, value[1]);
            put(base + 2, value[2]);
            put(base + 3, value[3]);
        }

        /** レスト姿勢を取り込む。 */
        public int bind() {
            checkOpen();
            return NativeBridge.bmcAnimSpineBind(handle);
        }

        /** 1 フレーム解く。 */
        public int solve() {
            checkOpen();
            NativeBridge.countJniCall();
            return NativeBridge.bmcAnimSpineSolve(handle);
        }

        /** ボーンの出力（位置 3 + 回転 4）。区画は {@code [位置 3N][回転 4N]}。 */
        public float[] readBone(int index) {
            checkOpen();
            checkIndex(index, bones, "ボーン");
            int length = bones * BONE_FLOATS;
            float[] out = new float[BONE_FLOATS];
            for (int i = 0; i < 3; i++) {
                out[i] = NativeBridge.bmcAnimBufferGet(outputPointer, length, index * 3 + i);
            }
            for (int i = 0; i < 4; i++) {
                out[3 + i] = NativeBridge.bmcAnimBufferGet(outputPointer, length, bones * 3 + index * 4 + i);
            }
            return out;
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
            inputView = null;
            NativeBridge.bmcAnimSessionFree(handle);
        }

        private void checkOpen() {
            if (closed) {
                throw new IllegalStateException("セッションは閉じています。");
            }
        }

        private static void checkIndex(int index, int count, String what) {
            if (index < 0 || index >= count) {
                throw new IndexOutOfBoundsException(what + "の添字が範囲外です。");
            }
        }
    }

    /**
     * 腕 1 本分のセッション（{@code bmc_anim::arm} の `Solve` → `Pose`）。
     *
     * <p>平滑化（スワイブル・ポール・ねじれ）の状態は Native 側が持ち、左右で 1 本ずつ用意する。
     * 入力 63 要素・出力 25 要素の固定長。並びは Rust の {@code ArmSession} が唯一の定義。
     */
    public static final class ArmRig implements AutoCloseable {

        /** 入力の要素数。 */
        public static final int INPUT_FLOATS = 63;
        /** 出力の要素数。 */
        public static final int OUTPUT_FLOATS = 25;

        private static final int BUFFER_IN = 20;
        private static final int BUFFER_OUT = 21;

        private static final int OFF_CHEST = 0;
        private static final int OFF_SHOULDER = 3;
        private static final int OFF_REST_ELBOW = 6;
        private static final int OFF_REST_HAND = 9;
        private static final int OFF_TARGET = 12;
        private static final int OFF_HEAD = 15;
        private static final int OFF_HINT = 18;
        private static final int OFF_TORSO_UP = 21;
        private static final int OFF_TORSO_FORWARD = 24;
        private static final int OFF_TORSO_OUT = 27;
        private static final int OFF_TARGET_ROTATION = 30;
        private static final int OFF_REST_HAND_ROTATION = 34;
        private static final int OFF_REST_MID_ROTATION = 38;
        private static final int OFF_HINT_ROTATION = 42;
        private static final int OFF_HAS_HEAD = 46;
        private static final int OFF_HAS_TRACKER_HINT = 47;
        private static final int OFF_HAS_HINT_ROTATION = 48;
        private static final int OFF_HINT_ROTATION_ONLY = 49;
        private static final int OFF_IS_LEFT = 50;
        private static final int OFF_DT = 51;
        private static final int OFF_SMOOTH_TIME = 52;
        private static final int OFF_MAX_RATE = 53;
        private static final int OFF_REACH_SOFTNESS = 54;
        private static final int OFF_REST_UPPER_ROTATION = 55;
        private static final int OFF_REST_LOWER_ROTATION = 59;

        private final long handle;
        private final long inputPointer;
        /** 入出力の一括アクセス（使えなければ自動でスカラー経路）。 */
        private BulkView inView;
        private BulkView outView;
        private final long outputPointer;
        private boolean closed;

        public ArmRig(boolean isLeft) {
            long created = NativeBridge.bmcAnimSessionNew();
            if (created == 0L) {
                throw new IllegalStateException("セッションを作れませんでした。");
            }
            this.handle = created;
            int code = NativeBridge.bmcAnimArmNew(handle, isLeft ? 1 : 0);
            if (code != OK) {
                NativeBridge.bmcAnimSessionFree(handle);
                throw new IllegalStateException(statusMessage(code));
            }
            this.inputPointer = NativeBridge.bmcAnimSessionBuffer(handle, BUFFER_IN);
            this.outputPointer = NativeBridge.bmcAnimSessionBuffer(handle, BUFFER_OUT);
            if (inputPointer == 0L || outputPointer == 0L
                    || NativeBridge.bmcAnimSessionBufferLength(handle, BUFFER_IN) != INPUT_FLOATS
                    || NativeBridge.bmcAnimSessionBufferLength(handle, BUFFER_OUT) != OUTPUT_FLOATS) {
                NativeBridge.bmcAnimSessionFree(handle);
                throw new IllegalStateException("バッファの長さが想定と違います。");
            }
            setBoolean(OFF_IS_LEFT, isLeft);
            setTiming(1f / 90f, 0.08f, 720f, 0f);
            setVec3(OFF_TORSO_UP, 0f, 1f, 0f);
            setVec3(OFF_TORSO_FORWARD, 0f, 0f, 1f);
            setVec3(OFF_TORSO_OUT, isLeft ? -1f : 1f, 0f, 0f);
            setQuat(OFF_TARGET_ROTATION, 0f, 0f, 0f, 1f);
            setQuat(OFF_REST_HAND_ROTATION, 0f, 0f, 0f, 1f);
            setQuat(OFF_REST_MID_ROTATION, 0f, 0f, 0f, 1f);
            setQuat(OFF_HINT_ROTATION, 0f, 0f, 0f, 1f);
            setQuat(OFF_REST_UPPER_ROTATION, 0f, 0f, 0f, 1f);
            setQuat(OFF_REST_LOWER_ROTATION, 0f, 0f, 0f, 1f);
        }

        private void put(int index, float value) {
            if (inView == null) {
                inView = BulkView.of(inputPointer, INPUT_FLOATS);
            }
            inView.put(index, value);
        }

        private float readOutput(int index) {
            if (outView == null) {
                outView = BulkView.of(outputPointer, OUTPUT_FLOATS);
            }
            return outView.get(index);
        }

        private void setBoolean(int offset, boolean value) {
            put(offset, value ? 1f : 0f);
        }

        private void setVec3(int offset, float x, float y, float z) {
            put(offset, x);
            put(offset + 1, y);
            put(offset + 2, z);
        }

        private void setQuat(int offset, float x, float y, float z, float w) {
            put(offset, x);
            put(offset + 1, y);
            put(offset + 2, z);
            put(offset + 3, w);
        }

        /** 体の基準位置（胸・肩・レストの肘と手）。 */
        public ArmRig setBody(float[] chest, float[] shoulder, float[] restElbow, float[] restHand) {
            requireLength(chest, 3);
            requireLength(shoulder, 3);
            requireLength(restElbow, 3);
            requireLength(restHand, 3);
            setVec3(OFF_CHEST, chest[0], chest[1], chest[2]);
            setVec3(OFF_SHOULDER, shoulder[0], shoulder[1], shoulder[2]);
            setVec3(OFF_REST_ELBOW, restElbow[0], restElbow[1], restElbow[2]);
            setVec3(OFF_REST_HAND, restHand[0], restHand[1], restHand[2]);
            return this;
        }

        /** 体の座標系（上・前・外）。 */
        public ArmRig setTorso(float[] up, float[] forward, float[] out) {
            requireLength(up, 3);
            requireLength(forward, 3);
            requireLength(out, 3);
            setVec3(OFF_TORSO_UP, up[0], up[1], up[2]);
            setVec3(OFF_TORSO_FORWARD, forward[0], forward[1], forward[2]);
            setVec3(OFF_TORSO_OUT, out[0], out[1], out[2]);
            return this;
        }

        /** 手の目標（位置と回転）と頭。 */
        public ArmRig setTarget(float[] position, float[] rotation, float[] head, boolean hasHead) {
            requireLength(position, 3);
            requireLength(rotation, 4);
            setVec3(OFF_TARGET, position[0], position[1], position[2]);
            setQuat(OFF_TARGET_ROTATION, rotation[0], rotation[1], rotation[2], rotation[3]);
            if (head != null) {
                requireLength(head, 3);
                setVec3(OFF_HEAD, head[0], head[1], head[2]);
            }
            setBoolean(OFF_HAS_HEAD, hasHead);
            return this;
        }

        /** 肘ヒント。 */
        public ArmRig setHint(float[] position, boolean trackerHint, float[] rotation,
                boolean hasHintRotation, boolean rotationOnly) {
            requireLength(position, 3);
            setVec3(OFF_HINT, position[0], position[1], position[2]);
            setBoolean(OFF_HAS_TRACKER_HINT, trackerHint);
            if (rotation != null) {
                requireLength(rotation, 4);
                setQuat(OFF_HINT_ROTATION, rotation[0], rotation[1], rotation[2], rotation[3]);
            }
            setBoolean(OFF_HAS_HINT_ROTATION, hasHintRotation);
            setBoolean(OFF_HINT_ROTATION_ONLY, rotationOnly);
            return this;
        }

        /** レストの回転（手・前腕・上腕・前腕の 4 本）。 */
        public ArmRig setRestRotations(float[] hand, float[] mid, float[] upper, float[] lower) {
            requireLength(hand, 4);
            requireLength(mid, 4);
            requireLength(upper, 4);
            requireLength(lower, 4);
            setQuat(OFF_REST_HAND_ROTATION, hand[0], hand[1], hand[2], hand[3]);
            setQuat(OFF_REST_MID_ROTATION, mid[0], mid[1], mid[2], mid[3]);
            setQuat(OFF_REST_UPPER_ROTATION, upper[0], upper[1], upper[2], upper[3]);
            setQuat(OFF_REST_LOWER_ROTATION, lower[0], lower[1], lower[2], lower[3]);
            return this;
        }

        /** 時間まわり。 */
        public ArmRig setTiming(float dt, float smoothTime, float maxRateDeg, float reachSoftness) {
            put(OFF_DT, dt);
            put(OFF_SMOOTH_TIME, smoothTime);
            put(OFF_MAX_RATE, maxRateDeg);
            put(OFF_REACH_SOFTNESS, reachSoftness);
            return this;
        }

        /** 1 フレーム解く。 */
        public int solve() {
            checkOpen();
            NativeBridge.countJniCall();
            return NativeBridge.bmcAnimArmSolve(handle);
        }

        /** 結果をまとめて読む。 */
        public ArmResult read() {
            checkOpen();
            float[] v = new float[OUTPUT_FLOATS];
            for (int i = 0; i < OUTPUT_FLOATS; i++) {
                v[i] = readOutput(i);
            }
            return new ArmResult(v);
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
            if (inView != null) {
                inView.release();
                inView = null;
            }
            if (outView != null) {
                outView.release();
                outView = null;
            }
            NativeBridge.bmcAnimSessionFree(handle);
        }

        private void checkOpen() {
            if (closed) {
                throw new IllegalStateException("セッションは閉じています。");
            }
        }

        private static void requireLength(float[] value, int length) {
            if (value == null || value.length < length) {
                throw new IllegalArgumentException(length + " 要素の配列が必要です。");
            }
        }
    }

    /** 腕の結果（Basis の `BasisArmSolveResult` + ポーズ）。 */
    public static final class ArmResult {
        private final float[] v;

        ArmResult(float[] v) {
            this.v = v;
        }

        public boolean valid() {
            return v[0] != 0f;
        }

        public float[] elbow() {
            return new float[] {v[1], v[2], v[3]};
        }

        public float[] hand() {
            return new float[] {v[4], v[5], v[6]};
        }

        public float[] hinge() {
            return new float[] {v[7], v[8], v[9]};
        }

        public float reachRatio() {
            return v[10];
        }

        public float elbowDeg() {
            return v[11];
        }

        public float humeralDeg() {
            return v[12];
        }

        public float pronationDeg() {
            return v[13];
        }

        public float wristFlexDeg() {
            return v[14];
        }

        public float wristDevDeg() {
            return v[15];
        }

        public float[] upperRotation() {
            return new float[] {v[16], v[17], v[18], v[19]};
        }

        public float[] lowerRotation() {
            return new float[] {v[20], v[21], v[22], v[23]};
        }

        public float forearmRollDeg() {
            return v[24];
        }

        /** 全要素が有限か。 */
        public boolean isFinite() {
            for (float value : v) {
                if (!Float.isFinite(value)) {
                    return false;
                }
            }
            return true;
        }
    }

    /**
     * フレーム計画（{@code bmc_anim::plan}）のセッション。
     *
     * <p>「このフレームで何を解くか」（脚をトラッカーにするかシミュレーションにするか、
     * 肩を解くか、伏せているか…）を Native 側で決める。ハンドルの束縛は 1 回だけ渡し、
     * 以後はフレーム事実だけを書いて {@link #frame()} を呼ぶ。
     *
     * <p>入力は {@code [ハンドル 33][事実 35]}、出力は 70 要素。
     * 並びは Rust の {@code PlanSession} / {@code flatten_plan} が唯一の定義。
     */
    public static final class PlanRig implements AutoCloseable {

        /** ハンドル束縛の要素数。 */
        public static final int HANDLE_FLOATS = 33;
        /** フレーム事実の要素数。 */
        public static final int FACT_FLOATS = 35;
        /** 出力の要素数。 */
        public static final int OUTPUT_FLOATS = 70;

        private static final int BUFFER_IN = 30;
        private static final int BUFFER_OUT = 31;

        private final long handle;
        private final long inputPointer;
        private final long outputPointer;
        private boolean closed;

        public PlanRig() {
            long created = NativeBridge.bmcAnimSessionNew();
            if (created == 0L) {
                throw new IllegalStateException("セッションを作れませんでした。");
            }
            this.handle = created;
            int code = NativeBridge.bmcAnimPlanNew(handle);
            if (code != OK) {
                NativeBridge.bmcAnimSessionFree(handle);
                throw new IllegalStateException(statusMessage(code));
            }
            this.inputPointer = NativeBridge.bmcAnimSessionBuffer(handle, BUFFER_IN);
            this.outputPointer = NativeBridge.bmcAnimSessionBuffer(handle, BUFFER_OUT);
            if (inputPointer == 0L || outputPointer == 0L
                    || NativeBridge.bmcAnimSessionBufferLength(handle, BUFFER_IN) != HANDLE_FLOATS + FACT_FLOATS
                    || NativeBridge.bmcAnimSessionBufferLength(handle, BUFFER_OUT) != OUTPUT_FLOATS) {
                NativeBridge.bmcAnimSessionFree(handle);
                throw new IllegalStateException("バッファの長さが想定と違います。");
            }
        }

        /** ハンドル束縛を書く（{@link #bind()} の前に 1 回）。 */
        public PlanRig setHandles(float[] values) {
            requireLength(values, HANDLE_FLOATS);
            for (int i = 0; i < HANDLE_FLOATS; i++) {
                writeRaw(inputPointer, HANDLE_FLOATS + FACT_FLOATS, i, values[i]);
            }
            return this;
        }

        /** フレーム事実を書く（毎フレーム）。 */
        public PlanRig setFacts(float[] values) {
            requireLength(values, FACT_FLOATS);
            for (int i = 0; i < FACT_FLOATS; i++) {
                NativeBridge.bmcAnimBufferSet(inputPointer, HANDLE_FLOATS + FACT_FLOATS,
                        HANDLE_FLOATS + i, values[i]);
            }
            return this;
        }

        /** ハンドル束縛を取り込む。 */
        public int bind() {
            checkOpen();
            return NativeBridge.bmcAnimPlanBind(handle);
        }

        /** フレーム計画を更新する。 */
        public int frame() {
            checkOpen();
            NativeBridge.countJniCall();
            return NativeBridge.bmcAnimPlanFrame(handle);
        }

        /** 計画を読む。 */
        public PlanView read() {
            checkOpen();
            float[] v = new float[OUTPUT_FLOATS];
            for (int i = 0; i < OUTPUT_FLOATS; i++) {
                v[i] = readRaw(outputPointer, OUTPUT_FLOATS, i);
            }
            return new PlanView(v);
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
            NativeBridge.bmcAnimSessionFree(handle);
        }

        private void checkOpen() {
            if (closed) {
                throw new IllegalStateException("セッションは閉じています。");
            }
        }

        private static void requireLength(float[] value, int length) {
            if (value == null || value.length < length) {
                throw new IllegalArgumentException(length + " 要素の配列が必要です。");
            }
        }
    }

    /** 計画の読み取りビュー。添字は Rust の {@code flatten_plan} と同じ。 */
    public static final class PlanView {
        private static final int BASE_LEFT_ARM = 18;
        private static final int BASE_RIGHT_ARM = 27;
        private static final int BASE_LEFT_LEG = 36;
        private static final int BASE_RIGHT_LEG = 44;
        private static final int BASE_FLAGS = 52;
        private static final int OFF_LEFT_SHOULDER_WEIGHT = 60;
        private static final int OFF_RIGHT_SHOULDER_WEIGHT = 61;
        private static final int OFF_LEFT_SHOULDER_MODE = 62;
        private static final int OFF_RIGHT_SHOULDER_MODE = 63;
        private static final int OFF_TOES = 64;

        private final float[] v;

        PlanView(float[] v) {
            this.v = v;
        }

        public boolean hasHips() {
            return v[0] != 0f;
        }

        public boolean hasSpineChain() {
            return v[6] != 0f;
        }

        public int chestIndex() {
            return Math.round(v[7]);
        }

        public boolean hasLegFrame() {
            return v[9] != 0f;
        }

        public int boundSlots() {
            return Math.round(v[17]);
        }

        public float leftArmWeight() {
            return v[BASE_LEFT_ARM + 3];
        }

        public boolean rightArmSolve() {
            return v[BASE_RIGHT_ARM + 4] != 0f;
        }

        /** 脚の目標（0 = なし / 1 = トラッカー / 2 = シミュレーション）。 */
        public int leftLegTarget() {
            return Math.round(v[BASE_LEFT_LEG + 3]);
        }

        public int rightLegTarget() {
            return Math.round(v[BASE_RIGHT_LEG + 3]);
        }

        public float leftLegWeight() {
            return v[BASE_LEFT_LEG + 4];
        }

        public float rightLegWeight() {
            return v[BASE_RIGHT_LEG + 4];
        }

        public boolean leftLegPreserveTip() {
            return v[BASE_LEFT_LEG + 6] != 0f;
        }

        public boolean hipsTracked() {
            return v[BASE_FLAGS] != 0f;
        }

        public boolean chestChain() {
            return v[BASE_FLAGS + 3] != 0f;
        }

        public boolean crouchOffset() {
            return v[BASE_FLAGS + 5] != 0f;
        }

        public boolean headPinnedHips() {
            return v[BASE_FLAGS + 7] != 0f;
        }

        public float leftShoulderWeight() {
            return v[OFF_LEFT_SHOULDER_WEIGHT];
        }

        /** 肩の解き方（0 = なし / 1 = トラッカー / 2 = ソルバ）。 */
        public int leftShoulderMode() {
            return Math.round(v[OFF_LEFT_SHOULDER_MODE]);
        }

        public int rightShoulderMode() {
            return Math.round(v[OFF_RIGHT_SHOULDER_MODE]);
        }

        public boolean leftToeDriven() {
            return v[OFF_TOES + 2] != 0f;
        }

        public boolean rightToeSurface() {
            return v[OFF_TOES + 5] != 0f;
        }

        /** 全要素が有限か。 */
        public boolean isFinite() {
            for (float value : v) {
                if (!Float.isFinite(value)) {
                    return false;
                }
            }
            return true;
        }
    }

    /**
     * 体格フィット（{@code bmc_anim::fit}）のセッション。
     *
     * <p>状態を持たないので、必要な値を毎回書いて解く。
     * 入力は {@code [計測 6][最大偏差 1]} と縮尺用の 13 要素、出力は 5 と 6 要素。
     */
    public static final class FitRig implements AutoCloseable {

        /** 体格フィットの計測の要素数（目高・腕スパン・相手の目高・腕スパン・肩幅・均一縮尺）。 */
        public static final int MEASUREMENT_FLOATS = 6;
        /** 体格フィットの結果の要素数。 */
        public static final int BODY_OUTPUT_FLOATS = 5;
        /** 縮尺フィットの入力の要素数（3 サンプル × 4 + 目の許容）。 */
        public static final int SCALE_INPUT_FLOATS = 13;
        /** 縮尺フィットの出力の要素数。 */
        public static final int SCALE_OUTPUT_FLOATS = 6;

        /** 体格の状態: 合わせた。 */
        public static final int STATUS_FITTED = 0;
        /** 体格の状態: 切っている。 */
        public static final int STATUS_DISABLED = 1;

        /** 縮尺の状態: データ無し。 */
        public static final int SCALE_NO_DATA = 0;
        /** 縮尺の状態: 目に一致。 */
        public static final int SCALE_EYE_EXACT = 1;
        /** 縮尺の状態: 帯に収めた。 */
        public static final int SCALE_ADJUSTED = 2;
        /** 縮尺の状態: 妥協した。 */
        public static final int SCALE_COMPROMISED = 3;

        private static final int BUFFER_IN = 40;
        private static final int BUFFER_OUT = 41;
        private static final int BUFFER_SCALE_IN = 42;
        private static final int BUFFER_SCALE_OUT = 43;

        private final long handle;
        private final long inputPointer;
        private final long outputPointer;
        private final long scaleInputPointer;
        private final long scaleOutputPointer;
        private boolean closed;

        public FitRig() {
            long created = NativeBridge.bmcAnimSessionNew();
            if (created == 0L) {
                throw new IllegalStateException("セッションを作れませんでした。");
            }
            this.handle = created;
            int code = NativeBridge.bmcAnimFitNew(handle);
            if (code != OK) {
                NativeBridge.bmcAnimSessionFree(handle);
                throw new IllegalStateException(statusMessage(code));
            }
            this.inputPointer = NativeBridge.bmcAnimSessionBuffer(handle, BUFFER_IN);
            this.outputPointer = NativeBridge.bmcAnimSessionBuffer(handle, BUFFER_OUT);
            this.scaleInputPointer = NativeBridge.bmcAnimSessionBuffer(handle, BUFFER_SCALE_IN);
            this.scaleOutputPointer = NativeBridge.bmcAnimSessionBuffer(handle, BUFFER_SCALE_OUT);
            if (inputPointer == 0L || outputPointer == 0L
                    || scaleInputPointer == 0L || scaleOutputPointer == 0L
                    || NativeBridge.bmcAnimSessionBufferLength(handle, BUFFER_IN) != MEASUREMENT_FLOATS + 1
                    || NativeBridge.bmcAnimSessionBufferLength(handle, BUFFER_OUT) != BODY_OUTPUT_FLOATS
                    || NativeBridge.bmcAnimSessionBufferLength(handle, BUFFER_SCALE_IN) != SCALE_INPUT_FLOATS
                    || NativeBridge.bmcAnimSessionBufferLength(handle, BUFFER_SCALE_OUT) != SCALE_OUTPUT_FLOATS) {
                NativeBridge.bmcAnimSessionFree(handle);
                throw new IllegalStateException("バッファの長さが想定と違います。");
            }
        }

        private void writeMeasurements(float[] measurements, float maxDeviation) {
            requireLength(measurements, MEASUREMENT_FLOATS);
            for (int i = 0; i < MEASUREMENT_FLOATS; i++) {
                writeRaw(inputPointer, MEASUREMENT_FLOATS + 1, i, measurements[i]);
            }
            writeRaw(inputPointer, MEASUREMENT_FLOATS + 1, MEASUREMENT_FLOATS, maxDeviation);
        }

        /** 腕の縮尺を解く。戻り値はコード、結果は {@link #readBody()}。 */
        public int solveBody(float[] measurements, float maxDeviation) {
            checkOpen();
            writeMeasurements(measurements, maxDeviation);
            NativeBridge.countJniCall();
            return NativeBridge.bmcAnimFitBody(handle);
        }

        /** 腕スパンの余裕（メートル）。 */
        public float armSpanSlack(float[] measurements, float maxDeviation) {
            checkOpen();
            writeMeasurements(measurements, maxDeviation);
            int code = NativeBridge.bmcAnimFitSlack(handle);
            if (code != OK) {
                throw new IllegalStateException(statusMessage(code));
            }
            return NativeBridge.bmcAnimBufferGet(outputPointer, BODY_OUTPUT_FLOATS, 0);
        }

        /** 縮尺を解く。戻り値はコード、結果は {@link #readScale()}。 */
        public int solveScale(float[] input) {
            checkOpen();
            requireLength(input, SCALE_INPUT_FLOATS);
            for (int i = 0; i < SCALE_INPUT_FLOATS; i++) {
                writeRaw(scaleInputPointer, SCALE_INPUT_FLOATS, i, input[i]);
            }
            NativeBridge.countJniCall();
            return NativeBridge.bmcAnimFitScale(handle);
        }

        /** 体格フィットの結果。 */
        public float[] readBody() {
            checkOpen();
            float[] out = new float[BODY_OUTPUT_FLOATS];
            for (int i = 0; i < BODY_OUTPUT_FLOATS; i++) {
                out[i] = readRaw(outputPointer, BODY_OUTPUT_FLOATS, i);
            }
            return out;
        }

        /** 縮尺フィットの結果（縮尺・状態・使用数・残差 3）。 */
        public float[] readScale() {
            checkOpen();
            float[] out = new float[SCALE_OUTPUT_FLOATS];
            for (int i = 0; i < SCALE_OUTPUT_FLOATS; i++) {
                out[i] = readRaw(scaleOutputPointer, SCALE_OUTPUT_FLOATS, i);
            }
            return out;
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
            NativeBridge.bmcAnimSessionFree(handle);
        }

        private void checkOpen() {
            if (closed) {
                throw new IllegalStateException("セッションは閉じています。");
            }
        }

        private static void requireLength(float[] value, int length) {
            if (value == null || value.length < length) {
                throw new IllegalArgumentException(length + " 要素の配列が必要です。");
            }
        }
    }
}
