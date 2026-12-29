package io.github.riiimc.basismc.avatar;

/**
 * 描画用のメッシュ（Minecraft 非依存・読み込み時に 1 回だけ作る不変データ）。
 *
 * <p>glTF（右手系・Y 上）から Minecraft のモデル空間（Y 下・ピクセル基準の親の座標）へ変換する。
 * 変換は <b>x→−x, y→OFFSET_Y−y, z→−z</b>（行列式 −1）。よって:
 * <ul>
 *   <li>三角形の巻き方向を反転する（表裏が逆転しないように）</li>
 *   <li>法線も同じ符号で変換する（埋め込み法線が無ければ面法線を頂点ごとに平均）</li>
 * </ul>
 * 向き（どちら側が正面か）は目視で確かめる。ここでは規則を固定し、単体テストで守る。
 *
 * <p>配列は常に揃える: `positions`・`normals` は 3 成分/頂点、`uvs` は 2 成分/頂点（無ければ 0）。
 * `indices` は三角形 3 個ずつ（変換後の巻き方向）。
 */
public record RenderMesh(float[] positions, float[] normals, float[] uvs, int[] indices) {

    /** モデル空間の Y オフセット（足元を 0 にするための、renderer の平行移動と合わせた値）。 */
    public static final float OFFSET_Y = 1.5f;

    /** 1 体あたりの上限（毎フレームの頂点書き込み量を抑える）。 */
    public static final int MAX_VERTICES = 262_144;
    public static final int MAX_TRIANGLES = 262_144;

    public static final int OK = 0;
    public static final int ERR_NO_PRIMITIVE = -1;
    public static final int ERR_TOO_LARGE = -2;

    /** 変換結果。`mesh` は `code == OK` のときだけある。 */
    public record Result(int code, RenderMesh mesh) {
        public boolean ok() {
            return code == OK;
        }
    }

    /** 読み込み済みのプリミティブから描画用メッシュを作る。 */
    public static Result fromPrimitive(GlbModel.Primitive primitive) {
        if (primitive == null || !primitive.ok()) {
            return new Result(primitive == null ? ERR_NO_PRIMITIVE : primitive.code(), null);
        }
        int vertices = primitive.vertexCount();
        int triangles = primitive.indices().length / 3;
        if (vertices > MAX_VERTICES || triangles > MAX_TRIANGLES) {
            return new Result(ERR_TOO_LARGE, null);
        }
        float[] src = primitive.positions();
        float[] pos = new float[vertices * 3];
        for (int i = 0; i < vertices; i++) {
            pos[3 * i] = -src[3 * i];
            pos[3 * i + 1] = OFFSET_Y - src[3 * i + 1];
            pos[3 * i + 2] = -src[3 * i + 2];
        }

        // 巻き方向を反転: (a, b, c) → (a, c, b)
        int[] srcIdx = primitive.indices();
        int[] idx = new int[srcIdx.length];
        for (int t = 0; t < triangles; t++) {
            idx[3 * t] = srcIdx[3 * t];
            idx[3 * t + 1] = srcIdx[3 * t + 2];
            idx[3 * t + 2] = srcIdx[3 * t + 1];
        }

        float[] nrm = new float[vertices * 3];
        if (primitive.normals() != null) {
            float[] given = primitive.normals();
            for (int i = 0; i < vertices; i++) {
                nrm[3 * i] = -given[3 * i];
                nrm[3 * i + 1] = -given[3 * i + 1];
                nrm[3 * i + 2] = -given[3 * i + 2];
            }
            normalizeInPlace(nrm, vertices);
        } else {
            accumulateFaceNormals(pos, idx, nrm);
            normalizeInPlace(nrm, vertices);
        }

        float[] uvs = primitive.uvs() != null ? primitive.uvs() : new float[vertices * 2];
        return new Result(OK, new RenderMesh(pos, nrm, uvs, idx));
    }

    /** 頂点数。 */
    public int vertexCount() {
        return positions.length / 3;
    }

    /** 三角形数。 */
    public int triangleCount() {
        return indices.length / 3;
    }

    private static void accumulateFaceNormals(float[] pos, int[] idx, float[] nrm) {
        for (int t = 0; t < idx.length; t += 3) {
            int a = idx[t] * 3;
            int b = idx[t + 1] * 3;
            int c = idx[t + 2] * 3;
            float e1x = pos[b] - pos[a];
            float e1y = pos[b + 1] - pos[a + 1];
            float e1z = pos[b + 2] - pos[a + 2];
            float e2x = pos[c] - pos[a];
            float e2y = pos[c + 1] - pos[a + 1];
            float e2z = pos[c + 2] - pos[a + 2];
            // 面積で重みづけした法線（外積は正規化しない）
            float nx = e1y * e2z - e1z * e2y;
            float ny = e1z * e2x - e1x * e2z;
            float nz = e1x * e2y - e1y * e2x;
            for (int corner : new int[] {a, b, c}) {
                nrm[corner] += nx;
                nrm[corner + 1] += ny;
                nrm[corner + 2] += nz;
            }
        }
    }

    private static void normalizeInPlace(float[] nrm, int vertices) {
        for (int i = 0; i < vertices; i++) {
            int o = 3 * i;
            float len = (float) Math.sqrt(nrm[o] * nrm[o] + nrm[o + 1] * nrm[o + 1] + nrm[o + 2] * nrm[o + 2]);
            if (len > 1e-12f) {
                nrm[o] /= len;
                nrm[o + 1] /= len;
                nrm[o + 2] /= len;
            } else {
                nrm[o] = 0f;
                nrm[o + 1] = 1f;
                nrm[o + 2] = 0f;
            }
        }
    }
}
