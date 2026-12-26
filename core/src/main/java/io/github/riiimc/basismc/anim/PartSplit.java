package io.github.riiimc.basismc.anim;

/**
 * バニラの部位を縦に 2 分割する計算（U-17 / P2-5 / Phase 2.7）。Minecraft に依存しない。
 *
 * <p>バニラの `PlayerModel` は 6 部位しか持たず、2 ボーン IK に必要な「上腕と前腕」「腿とすね」が無い。
 * ここでは <b>ピボット・立方体・テクスチャ座標</b>の関係だけを計算し、実際の
 * `ModelPart` の組み替えは各バージョンのクライアント層が行う（バージョン差をここへ持ち込まない）。
 *
 * <p>前提はバニラの立方体と同じく、<b>原点が部位のピボット</b>、立方体は `offset` から `size` の箱。
 * 分割は Y 軸方向（バニラの手足と同じ向き）。
 */
public final class PartSplit {

    /** 分割位置の下限（0 に近すぎると潰れる）。 */
    public static final float MIN_FRACTION = 0.05f;
    /** 分割位置の上限。 */
    public static final float MAX_FRACTION = 0.95f;

    private PartSplit() {
    }

    /**
     * 分割後の子部位。
     *
     * @param pivotX  ピボット（親のローカル）
     * @param sizeY   立方体の高さ
     * @param uvU     テクスチャの U 原点（親と同じ）
     * @param uvV     テクスチャの V 原点（親と同じ。側面は {@code sideVShift} を足す）
     * @param sideVShift 側面の V をずらす量（下半分だけ 0 でない）
     */
    public record ChildPart(float pivotX, float pivotY, float pivotZ,
                            float offsetX, float offsetY, float offsetZ,
                            float sizeX, float sizeY, float sizeZ,
                            float uvU, float uvV, float sideVShift) {
    }

    /**
     * 縦に分割する。`fraction` は<b>上側の割合</b>（0.5 なら真ん中）。
     *
     * @return `[上, 下]` の 2 要素
     */
    public static ChildPart[] splitVertical(float pivotX, float pivotY, float pivotZ,
            float offsetX, float offsetY, float offsetZ,
            float sizeX, float sizeY, float sizeZ,
            float uvU, float uvV, float fraction) {
        if (!(fraction >= MIN_FRACTION && fraction <= MAX_FRACTION)) {
            throw new IllegalArgumentException("分割位置が範囲外です。");
        }
        if (!(sizeY > 0f)) {
            throw new IllegalArgumentException("高さが 0 以下です。");
        }
        float upperHeight = sizeY * fraction;
        float lowerHeight = sizeY - upperHeight;

        ChildPart upper = new ChildPart(pivotX, pivotY, pivotZ,
                offsetX, offsetY, offsetZ,
                sizeX, upperHeight, sizeZ,
                uvU, uvV, 0f);
        ChildPart lower = new ChildPart(pivotX, pivotY + upperHeight, pivotZ,
                offsetX, offsetY, offsetZ,
                sizeX, lowerHeight, sizeZ,
                uvU, uvV, upperHeight);
        return new ChildPart[] {upper, lower};
    }

    /**
     * 側面のテクスチャ V 原点。バニラの自動 UV は立方体の上端（`v`）から
     * `sizeZ` だけ下がった位置から側面が始まるので、分割した下半分は上側の高さだけ足す。
     */
    public static float sideUvV(ChildPart part, float sizeZ) {
        return part.uvV() + sizeZ + part.sideVShift();
    }
}
