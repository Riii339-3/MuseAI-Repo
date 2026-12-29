package io.github.riiimc.basismc.avatar;

import io.github.riiimc.basismc.bee.Json;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Map;

/**
 * GLB（glTF 2.0 のバイナリ形式）の読み取り。Minecraft にもローダーにも依存しない。
 *
 * <p>対象は BEE の <b>Generic（GLTF）Section</b> の中身（{@code docs/phase0/02-bee-compat.md}）。
 * 読めるのは次だけ: ヘッダとチャンク、JSON ルート、単一の埋め込みバッファ（{@code buffers[0]}、URI 無し）、
 * float の {@code VEC2/VEC3/VEC4} と、符号なし整数のインデックス。外部 URI・圧縮（Draco 等）・
 * 疎アクセサ・他のバッファは拒否する（{@link #ERR_UNSUPPORTED}）。
 *
 * <p><b>安全性</b>: すべての添字・長さを境界検査する。例外は投げず、コードで返す。
 * 失敗時の文言は {@link io.github.riiimc.basismc.bee.BeeLayout#MESSAGE} と同じ 1 文に統一する。
 */
public final class GlbModel {

    /** "glTF" のマジック（リトルエンディアン）。 */
    public static final int MAGIC = 0x46546C67;
    /** 対応するバージョン。 */
    public static final int VERSION = 2;
    private static final int CHUNK_JSON = 0x4E4F534A;
    private static final int CHUNK_BIN = 0x004E4942;

    /** 読み込みの上限（防御）。 */
    public static final int MAX_BYTES = 256 * 1024 * 1024;
    /** アクセサ 1 本の要素数の上限。 */
    public static final int MAX_ELEMENTS = 16 * 1024 * 1024;

    public static final int OK = 0;
    public static final int ERR_SHORT = -1;
    public static final int ERR_MAGIC = -2;
    public static final int ERR_VERSION = -3;
    public static final int ERR_CHUNK = -4;
    public static final int ERR_JSON = -5;
    public static final int ERR_UNSUPPORTED = -6;
    public static final int ERR_RANGE = -7;

    /** 読み取り結果。 */
    public record Result(int code, GlbModel model) {
        public boolean ok() {
            return code == OK;
        }

        public String message() {
            return code == OK ? null : io.github.riiimc.basismc.bee.BeeLayout.MESSAGE;
        }
    }

    private static final int COMPONENT_UNSIGNED_SHORT = 5123;
    private static final int COMPONENT_UNSIGNED_INT = 5125;
    private static final int COMPONENT_FLOAT = 5126;

    private final Map<?, ?> root;
    private final ByteBuffer bin;

    private GlbModel(Map<?, ?> root, ByteBuffer bin) {
        this.root = root;
        this.bin = bin;
    }

    /** GLB を読む。 */
    public static Result parse(byte[] glb) {
        if (glb == null || glb.length < 12 + 8) {
            return new Result(ERR_SHORT, null);
        }
        if (glb.length > MAX_BYTES) {
            return new Result(ERR_RANGE, null);
        }
        ByteBuffer all = ByteBuffer.wrap(glb).order(ByteOrder.LITTLE_ENDIAN);
        if (all.getInt(0) != MAGIC) {
            return new Result(ERR_MAGIC, null);
        }
        if (all.getInt(4) != VERSION) {
            return new Result(ERR_VERSION, null);
        }
        long declared = Integer.toUnsignedLong(all.getInt(8));
        if (declared > glb.length || declared < 12 + 8) {
            return new Result(ERR_RANGE, null);
        }
        // 宣言長を超える後続バイトは GLB の外側のコンテナ（サイドカー）。GLB としては無視する。
        // BEE の Section は GLB の後ろに追加データを持ち得る（bee-format.md §1 の AssetBundleEndByte と同じ考え方）。
        if (declared < glb.length) {
            glb = java.util.Arrays.copyOf(glb, (int) declared);
            all = ByteBuffer.wrap(glb).order(ByteOrder.LITTLE_ENDIAN);
        }

        int pos = 12;
        byte[] jsonBytes = null;
        ByteBuffer binChunk = null;
        while (pos < glb.length) {
            if (glb.length - pos < 8) {
                return new Result(ERR_CHUNK, null);
            }
            long length = Integer.toUnsignedLong(all.getInt(pos));
            int type = all.getInt(pos + 4);
            int start = pos + 8;
            if (length % 4 != 0 || length > glb.length - start) {
                return new Result(ERR_CHUNK, null);
            }
            int end = start + (int) length;
            if (type == CHUNK_JSON && jsonBytes == null) {
                jsonBytes = java.util.Arrays.copyOfRange(glb, start, end);
            } else if (type == CHUNK_BIN && binChunk == null) {
                binChunk = ByteBuffer.wrap(glb, start, (int) length).slice().order(ByteOrder.LITTLE_ENDIAN);
            } else if (type != CHUNK_JSON && type != CHUNK_BIN) {
                // 未知のチャンクは仕様どおり読み飛ばす
            } else {
                return new Result(ERR_CHUNK, null);
            }
            pos = end;
        }
        if (jsonBytes == null) {
            return new Result(ERR_CHUNK, null);
        }

        Json.Result json = Json.parse(jsonBytes, Json.MAX_INPUT_BYTES);
        if (!json.ok() || !(json.value() instanceof Map<?, ?> map)) {
            return new Result(ERR_JSON, null);
        }
        GlbModel model = new GlbModel(map, binChunk == null ? ByteBuffer.allocate(0) : binChunk);
        if (!model.hasOnlyEmbeddedBuffer()) {
            return new Result(ERR_UNSUPPORTED, null);
        }
        return new Result(OK, model);
    }

    private boolean hasOnlyEmbeddedBuffer() {
        List<?> buffers = list("buffers");
        if (buffers.size() > 1) {
            return false;
        }
        if (buffers.size() == 1) {
            if (!(buffers.get(0) instanceof Map<?, ?> buffer) || buffer.containsKey("uri")) {
                return false;
            }
            if (number(buffer.get("byteLength"), -1) > bin.capacity()) {
                return false;
            }
        }
        return true;
    }

    /** メッシュの数。 */
    public int meshCount() {
        return list("meshes").size();
    }

    /** スキンの数。 */
    public int skinCount() {
        return list("skins").size();
    }

    /** ノードの数。 */
    public int nodeCount() {
        return list("nodes").size();
    }

    /** 画像の数（画像データは取り出さない）。 */
    public int imageCount() {
        return list("images").size();
    }

    /** アクセサの数。 */
    public int accessorCount() {
        return list("accessors").size();
    }

    /** JSON ルート（読み取り専用の参照）。 */
    public Map<?, ?> root() {
        return root;
    }

    /**
     * アクセサの float 配列を読む（VEC2 / VEC3 / VEC4 のみ、componentType 5126）。
     *
     * @return 読めなければ null
     */
    public float[] readFloats(int accessorIndex) {
        Accessor accessor = accessor(accessorIndex);
        if (accessor == null || accessor.componentType != COMPONENT_FLOAT) {
            return null;
        }
        int components = switch (accessor.type) {
            case "VEC2" -> 2;
            case "VEC3" -> 3;
            case "VEC4" -> 4;
            default -> 0;
        };
        if (components == 0 || accessor.count > MAX_ELEMENTS / components) {
            return null;
        }
        float[] out = new float[accessor.count * components];
        for (int i = 0; i < accessor.count; i++) {
            for (int c = 0; c < components; c++) {
                int at = accessor.offset(i) + c * 4;
                if (at < 0 || at + 4 > bin.limit()) {
                    return null;
                }
                out[i * components + c] = bin.getFloat(at);
            }
        }
        return out;
    }

    /**
     * スカラーのインデックス配列を読む（unsigned short / unsigned int）。
     *
     * @return 読めなければ null
     */
    public int[] readIndices(int accessorIndex) {
        Accessor accessor = accessor(accessorIndex);
        if (accessor == null || !"SCALAR".equals(accessor.type) || accessor.count > MAX_ELEMENTS) {
            return null;
        }
        int size;
        if (accessor.componentType == COMPONENT_UNSIGNED_SHORT) {
            size = 2;
        } else if (accessor.componentType == COMPONENT_UNSIGNED_INT) {
            size = 4;
        } else {
            return null;
        }
        int[] out = new int[accessor.count];
        for (int i = 0; i < accessor.count; i++) {
            int at = accessor.offset(i);
            if (at < 0 || at + size > bin.limit()) {
                return null;
            }
            out[i] = size == 2
                    ? Short.toUnsignedInt(bin.getShort(at))
                    : bin.getInt(at);
        }
        return out;
    }

    private record Accessor(int view, int byteOffset, int componentType, int count, String type,
            int viewOffset, int stride) {

        int offset(int element) {
            return viewOffset + byteOffset + element * stride;
        }
    }

    private Accessor accessor(int index) {
        List<?> accessors = list("accessors");
        if (index < 0 || index >= accessors.size() || !(accessors.get(index) instanceof Map<?, ?> a)) {
            return null;
        }
        Object viewValue = a.get("bufferView");
        if (viewValue == null) {
            return null; // 疎アクセサ等は非対応
        }
        int view = number(viewValue, -1);
        List<?> views = list("bufferViews");
        if (view < 0 || view >= views.size() || !(views.get(view) instanceof Map<?, ?> v)) {
            return null;
        }
        if (number(v.get("buffer"), 0) != 0) {
            return null;
        }
        int viewOffset = number(v.get("byteOffset"), 0);
        int viewLength = number(v.get("byteLength"), -1);
        int componentType = number(a.get("componentType"), -1);
        int count = number(a.get("count"), -1);
        String type = a.get("type") instanceof String t ? t : "";
        int byteOffset = number(a.get("byteOffset"), 0);
        if (viewLength < 0 || viewOffset < 0 || count < 0 || byteOffset < 0) {
            return null;
        }
        int elementBytes = elementBytes(componentType, type);
        if (elementBytes <= 0) {
            return null;
        }
        int stride = number(v.get("byteStride"), elementBytes);
        if (stride < elementBytes) {
            return null;
        }
        // 最後の要素が view の範囲内に収まることを確かめる
        long last = (long) byteOffset + (count == 0 ? 0 : (long) (count - 1) * stride) + elementBytes;
        if (count > 0 && last > viewLength) {
            return null;
        }
        if ((long) viewOffset + viewLength > bin.limit()) {
            return null;
        }
        return new Accessor(view, byteOffset, componentType, count, type, viewOffset, stride);
    }

    private static int elementBytes(int componentType, String type) {
        int components = switch (type) {
            case "SCALAR" -> 1;
            case "VEC2" -> 2;
            case "VEC3" -> 3;
            case "VEC4" -> 4;
            default -> 0;
        };
        int size = switch (componentType) {
            case COMPONENT_UNSIGNED_SHORT -> 2;
            case COMPONENT_UNSIGNED_INT, COMPONENT_FLOAT -> 4;
            default -> 0;
        };
        return components == 0 || size == 0 ? 0 : components * size;
    }

    /** float アクセサの成分数（VEC2=2, VEC3=3, VEC4=4）。float でなければ 0。 */
    public int floatComponents(int accessorIndex) {
        Accessor accessor = accessor(accessorIndex);
        if (accessor == null || accessor.componentType != COMPONENT_FLOAT) {
            return 0;
        }
        return switch (accessor.type) {
            case "VEC2" -> 2;
            case "VEC3" -> 3;
            case "VEC4" -> 4;
            default -> 0;
        };
    }

    /** アクセサの要素数。読めなければ -1。 */
    public int elementCount(int accessorIndex) {
        Accessor accessor = accessor(accessorIndex);
        return accessor == null ? -1 : accessor.count;
    }

    /** 1 つのプリミティブから描画に必要な配列を取り出した結果。 */
    public record Primitive(int code, float[] positions, float[] normals, float[] uvs, int[] indices) {
        public boolean ok() {
            return code == OK;
        }

        /** 頂点数（`positions` の長さ / 3）。 */
        public int vertexCount() {
            return positions == null ? 0 : positions.length / 3;
        }
    }

    /** プリミティブ 1 個のエラー（`Primitive.code`）。 */
    public static final int ERR_NO_PRIMITIVE = -8;
    public static final int ERR_NO_POSITION = -9;
    public static final int ERR_ATTRIBUTE = -10;
    public static final int ERR_INDEX = -11;
    public static final int ERR_MODE = -12;

    /**
     * メッシュ `mesh` のプリミティブ `primitive` を読む（三角形のみ）。
     *
     * <p>POSITION（VEC3 float）は必須。NORMAL（VEC3 float）と TEXCOORD_0（VEC2 float）は任意だが、
     * あれば頂点数と一致しなければならない。インデックスは無ければ 0..n-1 の連番。
     * 範囲外・負のインデックス・3 の倍数でない個数は {@link #ERR_INDEX}。
     */
    public Primitive primitive(int mesh, int primitive) {
        List<?> meshes = list("meshes");
        if (mesh < 0 || mesh >= meshes.size() || !(meshes.get(mesh) instanceof Map<?, ?> meshMap)) {
            return new Primitive(ERR_NO_PRIMITIVE, null, null, null, null);
        }
        Object primsValue = meshMap.get("primitives");
        if (!(primsValue instanceof List<?> prims) || primitive < 0 || primitive >= prims.size()
                || !(prims.get(primitive) instanceof Map<?, ?> prim)) {
            return new Primitive(ERR_NO_PRIMITIVE, null, null, null, null);
        }
        if (number(prim.get("mode"), 4) != 4) {
            return new Primitive(ERR_MODE, null, null, null, null);
        }
        if (!(prim.get("attributes") instanceof Map<?, ?> attributes)) {
            return new Primitive(ERR_NO_POSITION, null, null, null, null);
        }
        int positionAccessor = number(attributes.get("POSITION"), -1);
        if (positionAccessor < 0 || floatComponents(positionAccessor) != 3) {
            return new Primitive(ERR_NO_POSITION, null, null, null, null);
        }
        float[] positions = readFloats(positionAccessor);
        if (positions == null) {
            return new Primitive(ERR_ATTRIBUTE, null, null, null, null);
        }
        int vertices = positions.length / 3;

        float[] normals = null;
        Object normalValue = attributes.get("NORMAL");
        if (normalValue != null) {
            int accessor = number(normalValue, -1);
            if (accessor < 0 || floatComponents(accessor) != 3 || elementCount(accessor) != vertices) {
                return new Primitive(ERR_ATTRIBUTE, null, null, null, null);
            }
            normals = readFloats(accessor);
            if (normals == null) {
                return new Primitive(ERR_ATTRIBUTE, null, null, null, null);
            }
        }

        float[] uvs = null;
        Object uvValue = attributes.get("TEXCOORD_0");
        if (uvValue != null) {
            int accessor = number(uvValue, -1);
            if (accessor < 0 || floatComponents(accessor) != 2 || elementCount(accessor) != vertices) {
                return new Primitive(ERR_ATTRIBUTE, null, null, null, null);
            }
            uvs = readFloats(accessor);
            if (uvs == null) {
                return new Primitive(ERR_ATTRIBUTE, null, null, null, null);
            }
        }

        int[] indices;
        Object indexValue = prim.get("indices");
        if (indexValue == null) {
            if (vertices % 3 != 0) {
                return new Primitive(ERR_INDEX, null, null, null, null);
            }
            indices = new int[vertices];
            for (int i = 0; i < vertices; i++) {
                indices[i] = i;
            }
        } else {
            int accessor = number(indexValue, -1);
            indices = accessor < 0 ? null : readIndices(accessor);
            if (indices == null) {
                return new Primitive(ERR_INDEX, null, null, null, null);
            }
        }
        if (indices.length % 3 != 0) {
            return new Primitive(ERR_INDEX, null, null, null, null);
        }
        for (int index : indices) {
            if (index < 0 || index >= vertices) {
                return new Primitive(ERR_INDEX, null, null, null, null);
            }
        }
        return new Primitive(OK, positions, normals, uvs, indices);
    }

    private List<?> list(String key) {
        Object value = root.get(key);
        return value instanceof List<?> list ? list : List.of();
    }

    private static int number(Object value, int fallback) {
        if (value instanceof Number n) {
            double d = n.doubleValue();
            if (d < 0 || d > Integer.MAX_VALUE) {
                return -1;
            }
            return (int) d;
        }
        return fallback;
    }
}
