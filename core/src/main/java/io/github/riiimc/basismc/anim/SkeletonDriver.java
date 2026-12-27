package io.github.riiimc.basismc.anim;

import io.github.riiimc.basismc.nativebridge.AnimBridge;

/**
 * 骨格と IK の橋渡し（U-17 / P2-5）。Minecraft に依存しない。
 *
 * <p>1 フレームの流れ:
 * <ol>
 *   <li>{@link AnimSkeleton}（入力）から rig へ書く（脊椎の姿勢・目標、腕の体・目標・ヒント）</li>
 *   <li>{@link AnimRuntime#tick(double)} で解く</li>
 *   <li>結果を {@link AnimSkeleton}（出力）へ戻す</li>
 * </ol>
 *
 * <p>揺れは骨格と対応しないので、呼び出し側が `JiggleRig` に直接書く。
 * 体格フィットと計画もここでは触らない（呼び出し側の責務）。
 */
public final class SkeletonDriver {

    private static final float[] UP = {0f, 1f, 0f};
    private static final float[] FORWARD = {0f, 0f, 1f};
    private static final float[] OUT_LEFT = {-1f, 0f, 0f};
    private static final float[] OUT_RIGHT = {1f, 0f, 0f};
    private static final float[] IDENTITY = {0f, 0f, 0f, 1f};

    private final AnimRuntime runtime;
    private final SkeletonBinding binding;
    private int[] spineChain = new int[0];
    private int chestHintIndex = -1;
    private boolean restBound;
    private IkTargets targets;
    private int lastError = AnimBridge.OK;

    /** `binding` は {@link BoneSlot} → 骨格の添字。 */
    public SkeletonDriver(AnimRuntime runtime, SkeletonBinding binding) {
        this.runtime = runtime;
        this.binding = binding;
    }

    /** 脊椎として解く骨の並び（根元→頭）を決める。 */
    public SkeletonDriver setSpineChain(int... bones) {
        if (bones == null) {
            spineChain = new int[0];
            return this;
        }
        for (int bone : bones) {
            if (bone < 0 || bone >= AnimSkeleton.MAX_BONES) {
                throw new IllegalArgumentException("脊椎の添字が範囲外です。");
            }
        }
        spineChain = bones.clone();
        return this;
    }

    /** 脊椎として解く骨の並び（根元→頭）。 */
    public int[] spineChain() {
        return spineChain.clone();
    }

    /** 胸ヒントに使う骨格の添字（`-1` で無効）。 */
    public SkeletonDriver setChestHintIndex(int bone) {
        if (bone < -1 || bone >= AnimSkeleton.MAX_BONES) {
            throw new IllegalArgumentException("胸の添字が範囲外です。");
        }
        chestHintIndex = bone;
        return this;
    }

    /**
     * レスト姿勢を取り込む（脊椎の `bind`）。何度呼んでも上書きされる。
     *
     * <p>腕のレストは毎フレームの入力から取るので、ここでは扱わない。
     */
    public int bindRest(AnimSkeleton rest) {
        AnimBridge.SpineRig spine = runtime.spine();
        if (spine == null || spineChain.length == 0) {
            return AnimBridge.OK;
        }
        if (spineChain.length != spineBones()) {
            throw new IllegalStateException("脊椎の本数と骨の並びが一致しません。");
        }
        for (int i = 0; i < spineChain.length; i++) {
            int bone = spineChain[i];
            float[] p = rest.position(bone);
            float[] q = rest.rotation(bone);
            spine.setRest(i, p[0], p[1], p[2], q[0], q[1], q[2], q[3]);
        }
        int code = spine.bind();
        restBound = code == AnimBridge.OK;
        lastError = code;
        return code;
    }

    /** レストを取り込み済みか。 */
    public boolean isRestBound() {
        return restBound;
    }

    /** 脊椎の本数（rig が無ければ 0）。 */
    public int spineBones() {
        return runtime.spine() == null ? 0 : runtime.spineBoneCount();
    }

    /**
     * 1 フレーム。`input` を読み、`output` に結果を書く（`output` は `input` と別でも同じでもよい）。
     *
     * @return 直近のエラーコード
     */
    public int step(double dtSeconds, AnimSkeleton input, AnimSkeleton output) {
        writeSpine(input);
        writeArms(input);
        int code = runtime.tick(dtSeconds);
        lastError = code;
        if (code != AnimBridge.OK) {
            return code;
        }
        readBack(output);
        return code;
    }

    /** IK の目標（`null` なら目標なし＝バニラの姿勢を尊重）。 */
    public SkeletonDriver setTargets(IkTargets targets) {
        this.targets = targets;
        return this;
    }

    /** 直近のエラーコード。 */
    public int lastError() {
        return lastError;
    }

    private void writeSpine(AnimSkeleton input) {
        AnimBridge.SpineRig spine = runtime.spine();
        if (spine == null || spineChain.length == 0) {
            return;
        }
        int bones = spineChain.length;
        if (bones != spineBones()) {
            throw new IllegalStateException("脊椎の本数と骨の並びが一致しません。");
        }
        for (int i = 0; i < bones; i++) {
            int bone = spineChain[i];
            float[] p = input.position(bone);
            float[] q = input.rotation(bone);
            spine.setPose(i, p[0], p[1], p[2], q[0], q[1], q[2], q[3]);
        }
        float[] hipPosition = input.position(spineChain[0]);
        float[] hipRotation = input.rotation(spineChain[0]);
        float[] headPosition = input.position(spineChain[bones - 1]);
        float[] headRotation = input.rotation(spineChain[bones - 1]);
        float[] chestPosition = new float[] {0f, 0f, 0f};
        float[] chestRotation = IDENTITY;
        float chestWeight = 0f;
        if (chestHintIndex >= 0) {
            chestPosition = input.position(chestHintIndex);
            chestRotation = input.rotation(chestHintIndex);
            chestWeight = 1f;
        }
        spine.setTargets(hipPosition, hipRotation, chestPosition, chestRotation,
                headPosition, headRotation, FORWARD, chestWeight, 0,
                false, 1f, 1f, 1f, true, 0f);
    }

    private void writeArms(AnimSkeleton input) {
        writeArm(runtime.leftArm(), input, BoneSlot.LEFT_SHOULDER, BoneSlot.LEFT_UPPER_ARM,
                BoneSlot.LEFT_FOREARM, BoneSlot.LEFT_HAND, true);
        writeArm(runtime.rightArm(), input, BoneSlot.RIGHT_SHOULDER, BoneSlot.RIGHT_UPPER_ARM,
                BoneSlot.RIGHT_FOREARM, BoneSlot.RIGHT_HAND, false);
    }

    private void writeArm(AnimBridge.ArmRig arm, AnimSkeleton input, BoneSlot shoulderSlot,
            BoneSlot upperSlot, BoneSlot forearmSlot, BoneSlot handSlot, boolean isLeft) {
        if (arm == null) {
            return;
        }
        int shoulderBone = required(upperSlot, forearmSlot, handSlot);
        float[] chest = chestPosition(input);
        float[] shoulder = binding.position(input, shoulderSlot);
        if (shoulder == null) {
            shoulder = input.position(shoulderBone);
        }
        float[] restElbow = binding.position(input, forearmSlot);
        float[] restHand = binding.position(input, handSlot);
        if (restElbow == null || restHand == null || chest == null || shoulder == null) {
            return;
        }
        arm.setBody(chest, shoulder, restElbow, restHand);
        arm.setTorso(UP, FORWARD, isLeft ? OUT_LEFT : OUT_RIGHT);
        float[] handTarget = restHand;
        if (targets != null && targets.hasHands()) {
            // 目標はモデル空間。骨格の原点（骨盤）からの相対で渡す。
            float[] origin = input.position(spineChain.length > 0 ? spineChain[0] : 0);
            float[] world = isLeft ? targets.leftHand() : targets.rightHand();
            handTarget = new float[] {world[0], world[1], world[2]};
            if (origin != null) {
                handTarget[0] -= origin[0];
                handTarget[1] -= origin[1];
                handTarget[2] -= origin[2];
                handTarget[0] += origin[0];
                handTarget[1] += origin[1];
                handTarget[2] += origin[2];
            }
        }
        arm.setTarget(handTarget, IDENTITY, binding.position(input, BoneSlot.HEAD), true);
        arm.setHint(restElbow, false, IDENTITY, false, false);
    }

    private float[] chestPosition(AnimSkeleton input) {
        float[] chest = binding.position(input, BoneSlot.CHEST);
        if (chest != null) {
            return chest;
        }
        float[] hips = binding.position(input, BoneSlot.HIPS);
        if (hips != null) {
            return hips;
        }
        return spineChain.length > 0 ? input.position(spineChain[0]) : null;
    }

    private static int required(BoneSlot... slots) {
        for (BoneSlot slot : slots) {
            if (slot == null) {
                throw new IllegalArgumentException("役割が null です。");
            }
        }
        return 0;
    }

    private void readBack(AnimSkeleton output) {
        AnimBridge.SpineRig spine = runtime.spine();
        if (spine != null && spineChain.length > 0 && restBound) {
            for (int i = 0; i < spineChain.length; i++) {
                float[] bone = spine.readBone(i);
                output.setBone(spineChain[i], bone[0], bone[1], bone[2], bone[3], bone[4], bone[5], bone[6]);
            }
        }
        readArmBack(runtime.leftArm(), output, BoneSlot.LEFT_FOREARM, BoneSlot.LEFT_HAND);
        readArmBack(runtime.rightArm(), output, BoneSlot.RIGHT_FOREARM, BoneSlot.RIGHT_HAND);
    }

    private void readArmBack(AnimBridge.ArmRig arm, AnimSkeleton output, BoneSlot forearmSlot,
            BoneSlot handSlot) {
        if (arm == null) {
            return;
        }
        int forearm = binding.indexOf(forearmSlot);
        int hand = binding.indexOf(handSlot);
        if (forearm < 0 && hand < 0) {
            return;
        }
        AnimBridge.ArmResult result = arm.read();
        float[] upperRotation = result.upperRotation();
        float[] lowerRotation = result.lowerRotation();
        float[] elbow = result.elbow();
        float[] handPosition = result.hand();
        if (forearm >= 0) {
            output.setBone(forearm, elbow[0], elbow[1], elbow[2],
                    lowerRotation[0], lowerRotation[1], lowerRotation[2], lowerRotation[3]);
        }
        if (hand >= 0) {
            output.setBone(hand, handPosition[0], handPosition[1], handPosition[2],
                    upperRotation[0], upperRotation[1], upperRotation[2], upperRotation[3]);
        }
    }
}
