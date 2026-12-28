package io.github.riiimc.basismc.avatar;

import io.github.riiimc.basismc.anim.AnimSkeleton;
import io.github.riiimc.basismc.anim.BoneSlot;
import io.github.riiimc.basismc.anim.SkeletonBinding;
import io.github.riiimc.basismc.bee.BeeLayout;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * アバターの骨格記述（Phase 3 / P3-2〜P3-4）。Minecraft に依存しない。
 *
 * <p>親 index が必ず自分より小さい（＝トポロジカル順）ことを要求する。これで
 * 「親を先に処理する」前提が崩れない。`AnimSkeleton`（最大 64 本）へそのまま詰め替えられる。
 * 例外は投げず、失敗はコードで返す。
 */
public final class AvatarRig {

    /** 骨の本数の上限（`AnimSkeleton` と同じ）。 */
    public static final int MAX_BONES = AnimSkeleton.MAX_BONES;

    public static final int OK = 0;
    /** 本数が 0 か上限超え。 */
    public static final int ERR_COUNT = -1;
    /** 親 index が範囲外、または自分以上（循環）。 */
    public static final int ERR_PARENT = -2;
    /** 名前が空。 */
    public static final int ERR_NAME = -3;
    /** 名前が重複。 */
    public static final int ERR_DUPLICATE = -4;

    /** 1 本の骨（レスト姿勢は位置 3・回転 4）。 */
    public record Bone(String name, int parent, float px, float py, float pz,
            float qx, float qy, float qz, float qw) {
    }

    /** 構築結果。 */
    public record Result(int code, AvatarRig rig) {
        public boolean ok() {
            return code == OK;
        }

        public String message() {
            return code == OK ? null : BeeLayout.MESSAGE;
        }
    }

    private final List<Bone> bones;
    private final Map<String, Integer> indices;

    private AvatarRig(List<Bone> bones, Map<String, Integer> indices) {
        this.bones = bones;
        this.indices = indices;
    }

    /** 検証して作る（親 index < 自分、名前が一意、本数 1..64）。 */
    public static Result of(List<Bone> source) {
        if (source == null || source.isEmpty() || source.size() > MAX_BONES) {
            return new Result(ERR_COUNT, null);
        }
        List<Bone> copy = new ArrayList<>(source.size());
        Map<String, Integer> indices = new LinkedHashMap<>();
        for (int i = 0; i < source.size(); i++) {
            Bone bone = source.get(i);
            if (bone == null || bone.name() == null || bone.name().isBlank()) {
                return new Result(ERR_NAME, null);
            }
            if (bone.parent() < -1 || bone.parent() >= i) {
                // 親が自分以上 = 循環、または順序が壊れている。
                return new Result(ERR_PARENT, null);
            }
            if (indices.putIfAbsent(bone.name(), i) != null) {
                return new Result(ERR_DUPLICATE, null);
            }
            copy.add(bone);
        }
        return new Result(OK, new AvatarRig(List.copyOf(copy), Map.copyOf(indices)));
    }

    /** 本数。 */
    public int boneCount() {
        return bones.size();
    }

    /** 骨。 */
    public Bone bone(int index) {
        return bones.get(index);
    }

    /** 名前から index（無ければ `-1`）。 */
    public int indexOf(String name) {
        Integer index = indices.get(name);
        return index == null ? -1 : index;
    }

    /** 名前 → 役割 の対応表から `SkeletonBinding` を作る（未対応は `-1` のまま）。 */
    public SkeletonBinding bind(Map<BoneSlot, String> mapping) {
        SkeletonBinding binding = new SkeletonBinding();
        if (mapping == null) {
            return binding;
        }
        for (Map.Entry<BoneSlot, String> entry : mapping.entrySet()) {
            int index = indexOf(entry.getValue());
            binding.bind(entry.getKey(), index);
        }
        return binding;
    }

    /** レスト姿勢を `AnimSkeleton` へ書く（毎フレームの初期値）。 */
    public void writeRest(AnimSkeleton skeleton) {
        for (int i = 0; i < bones.size(); i++) {
            Bone bone = bones.get(i);
            skeleton.setBone(i, bone.px(), bone.py(), bone.pz(),
                    bone.qx(), bone.qy(), bone.qz(), bone.qw());
        }
    }
}
