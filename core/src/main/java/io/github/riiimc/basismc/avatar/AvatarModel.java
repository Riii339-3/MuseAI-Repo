package io.github.riiimc.basismc.avatar;

import io.github.riiimc.basismc.bee.BeeLayout;
import java.util.ArrayList;
import java.util.List;

/**
 * アバターの見た目の記述（Phase 3 / P3-2）。Minecraft に依存しない。
 *
 * <p>BEE のメッシュは Unity 前提（任意の多角形）だが、BasisMC はまず<b>箱の集合</b>として扱う。
 * 1 個の箱は「どの骨に付くか」「骨ローカルの位置と大きさ」「テクスチャ座標の原点」「どのテクスチャか」を持つ。
 * 例外は投げず、失敗はコードで返す。
 */
public final class AvatarModel {

    /** 箱の数の上限。 */
    public static final int MAX_BOXES = 4096;
    /** テクスチャの数の上限。 */
    public static final int MAX_TEXTURES = 64;

    public static final int OK = 0;
    /** 骨が範囲外。 */
    public static final int ERR_BONE = -1;
    /** 大きさが 0 以下、または座標が有限でない。 */
    public static final int ERR_BOX = -2;
    /** テクスチャ index が範囲外。 */
    public static final int ERR_TEXTURE = -3;
    /** 件数が多すぎる。 */
    public static final int ERR_COUNT = -4;

    /**
     * 1 個の箱（骨ローカル）。
     *
     * @param bone   付く骨の index
     * @param uvU    テクスチャの U 原点
     * @param uvV    テクスチャの V 原点
     * @param texture テクスチャ index
     */
    public record Box(int bone, float x, float y, float z, float sizeX, float sizeY, float sizeZ,
            int uvU, int uvV, int texture) {
    }

    /** テクスチャ参照（名前と寸法だけ。中身はノード側が読む）。 */
    public record TextureRef(String name, int width, int height) {
    }

    /** 構築結果。 */
    public record Result(int code, AvatarModel model) {
        public boolean ok() {
            return code == OK;
        }

        public String message() {
            return code == OK ? null : BeeLayout.MESSAGE;
        }
    }

    private final AvatarRig rig;
    private final List<Box> boxes;
    private final List<TextureRef> textures;

    private AvatarModel(AvatarRig rig, List<Box> boxes, List<TextureRef> textures) {
        this.rig = rig;
        this.boxes = boxes;
        this.textures = textures;
    }

    /** 検証して作る。 */
    public static Result of(AvatarRig rig, List<Box> boxes, List<TextureRef> textures) {
        if (rig == null) {
            return new Result(ERR_BONE, null);
        }
        List<TextureRef> textureCopy = textures == null ? List.of() : new ArrayList<>(textures);
        if (textureCopy.size() > MAX_TEXTURES) {
            return new Result(ERR_COUNT, null);
        }
        for (TextureRef texture : textureCopy) {
            if (texture == null || texture.name() == null || texture.name().isBlank()
                    || texture.width() <= 0 || texture.height() <= 0) {
                return new Result(ERR_TEXTURE, null);
            }
        }
        List<Box> boxCopy = boxes == null ? List.of() : new ArrayList<>(boxes);
        if (boxCopy.size() > MAX_BOXES) {
            return new Result(ERR_COUNT, null);
        }
        for (Box box : boxCopy) {
            if (box == null) {
                return new Result(ERR_BOX, null);
            }
            if (box.bone() < 0 || box.bone() >= rig.boneCount()) {
                return new Result(ERR_BONE, null);
            }
            if (box.texture() < -1 || box.texture() >= Math.max(1, textureCopy.size())) {
                return new Result(ERR_TEXTURE, null);
            }
            if (!(box.sizeX() > 0f) || !(box.sizeY() > 0f) || !(box.sizeZ() > 0f)
                    || !Float.isFinite(box.x()) || !Float.isFinite(box.y()) || !Float.isFinite(box.z())) {
                return new Result(ERR_BOX, null);
            }
        }
        return new Result(OK, new AvatarModel(rig, List.copyOf(boxCopy), List.copyOf(textureCopy)));
    }

    /** 骨格。 */
    public AvatarRig rig() {
        return rig;
    }

    /** 箱の一覧。 */
    public List<Box> boxes() {
        return boxes;
    }

    /** テクスチャ参照の一覧。 */
    public List<TextureRef> textures() {
        return textures;
    }

    /** 骨ごとの箱の数（描画側の前計算用）。 */
    public int[] boxesPerBone() {
        int[] counts = new int[rig.boneCount()];
        for (Box box : boxes) {
            counts[box.bone()]++;
        }
        return counts;
    }
}
