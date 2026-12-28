package io.github.riiimc.basismc.glb;

import io.github.riiimc.basismc.bee.BeeLayout;
import io.github.riiimc.basismc.bee.Json;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * バイナリ glTF（GLB）の読み取り（Phase 3 / 3.7 の前提）。Minecraft に依存しない。
 *
 * <p>BEE の Generic(GLTF) Section や Minecraft Section（GLB＋メタデータ）の中身を取り出すための
 * 最小限のパーサ。対応範囲は次の通り。
 * <ul>
 *   <li>三角形プリミティブ（`mode=4`）。位置・法線・UV（`TEXCOORD_0`）・インデックス</li>
 *   <li>ノード階層の静的変換（行列または TRS）。シーンから辿れるノードに現れるメッシュを変換する</li>
 *   <li>マテリアルの基本色（`baseColorFactor`）と埋め込みテクスチャ画像（バイト列のまま返す）</li>
 * </ul>
 * スキニング（`skin` / `JOINTS_0` / `WEIGHTS_0`）とモーフターゲット、アニメーションは扱わない
 * （バインドポーズのまま静的に描く第一歩）。外部バッファ（`uri`）やスパースアクセスも扱わない。
 *
 * <p>例外は投げない。失敗はコードで返し、利用者向け文言は {@link BeeLayout#MESSAGE} に固定する。
 */
public final class GlbParser {

    /** 扱える総頂点数の上限（防御）。 */
    public static final int MAX_VERTICES = 4_000_000;
    /** 扱える総三角形数の上限（防御）。 */
    public static final int MAX_TRIANGLES = 8_000_000;
    /** 扱えるメッシュ（プリミティブ）の数の上限（防御）。 */
    public static final int MAX_MESHES = 1024;

    public static final int OK = 0;
    /** 形式不正（マジック・バージョン・切り詰めなど）。 */
    public static final int ERR_FORMAT = -1;
    /** JSON チャンクを読めない。 */
    public static final int ERR_JSON = -2;
    /** 対応していない内容（外部バッファ・メッシュ無し・全プリミティブ対象外など）。 */
    public static final int ERR_UNSUPPORTED = -3;
    /** 上限超過。 */
    public static final int ERR_TOO_LARGE = -4;

    private static final int CHUNK_JSON = 0x4E4F534A; // "JSON"
    private static final int CHUNK_BIN = 0x004E4942;  // "BIN\0"

    /** 変換済みメッシュ 1 件。配列は防御的にコピーする。 */
    public record Mesh(String name, float[] positions, float[] normals, float[] uvs, int[] indices,
            float baseColorR, float baseColorG, float baseColorB, float baseColorA,
            byte[] imageBytes, boolean doubleSided) {

        public Mesh {
            name = name == null ? "" : name;
            positions = positions == null ? new float[0] : positions.clone();
            normals = normals == null ? new float[0] : normals.clone();
            uvs = uvs == null ? new float[0] : uvs.clone();
            indices = indices == null ? new int[0] : indices.clone();
            imageBytes = imageBytes == null ? null : imageBytes.clone();
        }

        /** 三角形の数。 */
        public int triangleCount() {
            return indices.length / 3;
        }

        @Override
        public float[] positions() {
            return positions.clone();
        }

        @Override
        public float[] normals() {
            return normals.clone();
        }

        @Override
        public float[] uvs() {
            return uvs.clone();
        }

        @Override
        public int[] indices() {
            return indices.clone();
        }

        @Override
        public byte[] imageBytes() {
            return imageBytes == null ? null : imageBytes.clone();
        }
    }

    /** 解析結果のモデル（メッシュの列）。 */
    public record Model(List<Mesh> meshes) {
        public Model {
            meshes = meshes == null ? List.of() : List.copyOf(meshes);
        }

        /** 総三角形数。 */
        public int triangleCount() {
            int total = 0;
            for (Mesh mesh : meshes) {
                total += mesh.triangleCount();
            }
            return total;
        }
    }

    /** 解析結果（失敗時は `model` は `null`）。 */
    public record Result(int code, Model model) {
        public boolean ok() {
            return code == OK;
        }

        public String message() {
            return code == OK ? null : BeeLayout.MESSAGE;
        }
    }

    private GlbParser() {
    }

    /** GLB バイト列を解析する。 */
    public static Result parse(byte[] glb) {
        try {
            return parseInternal(glb);
        } catch (RuntimeException e) {
            // 壊れた入力で例外を漏らさない（防御の最終線）。
            return new Result(ERR_FORMAT, null);
        }
    }

    private static Result parseInternal(byte[] glb) {
        if (glb == null || glb.length < 20) {
            return new Result(ERR_FORMAT, null);
        }
        if (glb[0] != 'g' || glb[1] != 'l' || glb[2] != 'T' || glb[3] != 'F') {
            return new Result(ERR_FORMAT, null);
        }
        long version = readU32(glb, 4);
        long declaredLength = readU32(glb, 8);
        if (version != 2L || declaredLength > glb.length) {
            return new Result(ERR_FORMAT, null);
        }

        byte[] jsonBytes = null;
        byte[] bin = null;
        int offset = 12;
        boolean firstChunk = true;
        while (offset + 8 <= glb.length) {
            long chunkLength = readU32(glb, offset);
            long chunkType = readU32(glb, offset + 4);
            if (chunkLength > glb.length - (offset + 8)) {
                return new Result(ERR_FORMAT, null);
            }
            int start = offset + 8;
            int length = (int) chunkLength;
            if (firstChunk && chunkType != CHUNK_JSON) {
                return new Result(ERR_FORMAT, null);
            }
            if (chunkType == CHUNK_JSON && jsonBytes == null) {
                jsonBytes = Arrays.copyOfRange(glb, start, start + length);
            } else if (chunkType == CHUNK_BIN && bin == null) {
                bin = Arrays.copyOfRange(glb, start, start + length);
            }
            firstChunk = false;
            offset = start + length;
        }
        if (jsonBytes == null) {
            return new Result(ERR_FORMAT, null);
        }

        Json.Result json = Json.parse(new String(jsonBytes, StandardCharsets.UTF_8));
        if (!json.ok() || !(json.value() instanceof Map<?, ?> root)) {
            return new Result(ERR_JSON, null);
        }
        Map<String, Object> doc = asMap(root);

        List<Object> meshesJson = asList(doc.get("meshes"));
        List<Object> nodesJson = asList(doc.get("nodes"));
        List<Object> accessorsJson = asList(doc.get("accessors"));
        List<Object> bufferViewsJson = asList(doc.get("bufferViews"));
        List<Object> materialsJson = asList(doc.get("materials"));
        List<Object> texturesJson = asList(doc.get("textures"));
        List<Object> imagesJson = asList(doc.get("images"));
        if (meshesJson == null || accessorsJson == null || bufferViewsJson == null) {
            return new Result(ERR_UNSUPPORTED, null);
        }

        // ノードごとのワールド変換。シーンが辿れない場合は恒等変換として扱う。
        float[][] nodeWorld = new float[nodesJson == null ? 0 : nodesJson.size()][];
        collectNodeWorld(doc, nodesJson, nodeWorld);

        List<Mesh> meshes = new ArrayList<>();
        long totalVertices = 0L;
        long totalTriangles = 0L;
        for (int nodeIndex = 0; nodeIndex < nodeWorld.length; nodeIndex++) {
            if (nodeWorld[nodeIndex] == null) {
                continue;
            }
            int meshIndex = valueAsInt(asMap(nodesJson.get(nodeIndex)), "mesh", -1);
            if (meshIndex < 0 || meshIndex >= meshesJson.size()) {
                continue;
            }
            Mesh mesh = buildMesh(meshIndex, asMap(meshesJson.get(meshIndex)), doc, bin,
                    accessorsJson, bufferViewsJson, materialsJson, texturesJson, imagesJson,
                    nodeWorld[nodeIndex]);
            if (mesh == null) {
                continue;
            }
            totalVertices += mesh.positions().length / 3L;
            totalTriangles += mesh.triangleCount();
            if (totalVertices > MAX_VERTICES || totalTriangles > MAX_TRIANGLES
                    || meshes.size() >= MAX_MESHES) {
                return new Result(ERR_TOO_LARGE, null);
            }
            meshes.add(mesh);
        }
        // シーン／ノードを経由しないメッシュは恒等変換で取り込む（単一メッシュの GLB など）。
        if (meshes.isEmpty()) {
            for (int meshIndex = 0; meshIndex < meshesJson.size(); meshIndex++) {
                Mesh mesh = buildMesh(meshIndex, asMap(meshesJson.get(meshIndex)), doc, bin,
                        accessorsJson, bufferViewsJson, materialsJson, texturesJson, imagesJson,
                        identity());
                if (mesh != null) {
                    meshes.add(mesh);
                }
            }
        }
        if (meshes.isEmpty()) {
            return new Result(ERR_UNSUPPORTED, null);
        }
        return new Result(OK, new Model(meshes));
    }

    /** メッシュ定義から変換済みプリミティブを作る。対象外・壊れたプリミティブは `null`。 */
    private static Mesh buildMesh(int meshIndex, Map<String, Object> meshJson,
            Map<String, Object> doc, byte[] bin, List<Object> accessorsJson,
            List<Object> bufferViewsJson, List<Object> materialsJson, List<Object> texturesJson,
            List<Object> imagesJson, float[] world) {
        List<Object> primitives = asList(meshJson.get("primitives"));
        if (primitives == null || primitives.isEmpty()) {
            return null;
        }
        for (Object primitiveObj : primitives) {
            Map<String, Object> primitive = asMap(primitiveObj);
            if (primitive == null) {
                continue;
            }
            int mode = valueAsInt(primitive, "mode", 4);
            if (mode != 4) {
                continue;
            }
            Map<String, Object> attributes = asMap(primitive.get("attributes"));
            if (attributes == null) {
                continue;
            }
            int positionAccessor = valueAsInt(attributes, "POSITION", -1);
            if (positionAccessor < 0) {
                continue;
            }
            float[] positions = readAccessorFloats(positionAccessor, 3, bin,
                    accessorsJson, bufferViewsJson);
            if (positions == null) {
                continue;
            }
            int vertexCount = positions.length / 3;
            if (vertexCount <= 0 || vertexCount > MAX_VERTICES) {
                continue;
            }

            float[] normals = null;
            int normalAccessor = valueAsInt(attributes, "NORMAL", -1);
            if (normalAccessor >= 0) {
                normals = readAccessorFloats(normalAccessor, 3, bin,
                        accessorsJson, bufferViewsJson);
                if (normals != null && normals.length != positions.length) {
                    normals = null;
                }
            }

            float[] uvs = new float[vertexCount * 2];
            int uvAccessor = valueAsInt(attributes, "TEXCOORD_0", -1);
            if (uvAccessor >= 0) {
                float[] read = readAccessorFloats(uvAccessor, 2, bin,
                        accessorsJson, bufferViewsJson);
                if (read != null && read.length == uvs.length) {
                    uvs = read;
                }
            }

            int[] indices;
            Object indicesObj = primitive.get("indices");
            if (indicesObj instanceof Double number) {
                indices = readAccessorIndices((int) Math.round(number), bin,
                        accessorsJson, bufferViewsJson);
                if (indices == null) {
                    continue;
                }
            } else {
                indices = new int[vertexCount];
                for (int i = 0; i < vertexCount; i++) {
                    indices[i] = i;
                }
            }
            if (indices.length % 3 != 0) {
                continue;
            }
            boolean badIndex = false;
            for (int index : indices) {
                if (index < 0 || index >= vertexCount) {
                    badIndex = true;
                    break;
                }
            }
            if (badIndex) {
                continue;
            }

            transformPositions(positions, world);
            if (normals == null) {
                normals = computeVertexNormals(positions, indices);
            } else {
                transformNormals(normals, world);
            }

            float[] color = {1f, 1f, 1f, 1f};
            byte[] imageBytes = null;
            boolean doubleSided = false;
            int materialIndex = valueAsInt(primitive, "material", -1);
            if (materialsJson != null && materialIndex >= 0
                    && materialIndex < materialsJson.size()) {
                Map<String, Object> material = asMap(materialsJson.get(materialIndex));
                if (material != null) {
                    doubleSided = Boolean.TRUE.equals(material.get("doubleSided"));
                    Map<String, Object> pbr = asMap(material.get("pbrMetallicRoughness"));
                    if (pbr != null) {
                        List<Object> factor = asList(pbr.get("baseColorFactor"));
                        if (factor != null) {
                            for (int i = 0; i < Math.min(4, factor.size()); i++) {
                                color[i] = (float) doubleValue(factor.get(i), color[i]);
                            }
                        }
                        Map<String, Object> baseColorTexture = asMap(pbr.get("baseColorTexture"));
                        if (baseColorTexture != null) {
                            imageBytes = readMaterialImage(baseColorTexture, bin,
                                    texturesJson, imagesJson, bufferViewsJson);
                        }
                    }
                }
            }

            String name = stringValue(meshJson.get("name"), "mesh" + meshIndex);
            return new Mesh(name, positions, normals, uvs, indices,
                    color[0], color[1], color[2], color[3], imageBytes, doubleSided);
        }
        return null;
    }

    private static byte[] readMaterialImage(Map<String, Object> baseColorTexture, byte[] bin,
            List<Object> texturesJson, List<Object> imagesJson, List<Object> bufferViewsJson) {
        if (bin == null || texturesJson == null || imagesJson == null) {
            return null;
        }
        int textureIndex = valueAsInt(baseColorTexture, "index", -1);
        if (textureIndex < 0 || textureIndex >= texturesJson.size()) {
            return null;
        }
        Map<String, Object> texture = asMap(texturesJson.get(textureIndex));
        if (texture == null) {
            return null;
        }
        int imageIndex = valueAsInt(texture, "source", -1);
        if (imageIndex < 0 || imageIndex >= imagesJson.size()) {
            return null;
        }
        Map<String, Object> image = asMap(imagesJson.get(imageIndex));
        if (image == null) {
            return null;
        }
        int bufferViewIndex = valueAsInt(image, "bufferView", -1);
        if (bufferViewIndex < 0 || bufferViewsJson == null
                || bufferViewIndex >= bufferViewsJson.size()) {
            return null;
        }
        Map<String, Object> view = asMap(bufferViewsJson.get(bufferViewIndex));
        if (view == null || valueAsInt(view, "buffer", -1) != 0) {
            return null;
        }
        long offset = longValue(view, "byteOffset", 0L);
        long length = longValue(view, "byteLength", -1L);
        if (offset < 0L || length <= 0L || offset > bin.length || length > bin.length - offset) {
            return null;
        }
        return Arrays.copyOfRange(bin, (int) offset, (int) (offset + length));
    }

    // ------------------------------------------------------------------
    // アクセサ読み取り
    // ------------------------------------------------------------------

    /** アクセサを float 列として読む。読めなければ `null`。 */
    private static float[] readAccessorFloats(int accessorIndex, int expectedComponents,
            byte[] bin, List<Object> accessorsJson, List<Object> bufferViewsJson) {
        int[] meta = accessorMeta(accessorIndex, bin, accessorsJson, bufferViewsJson,
                expectedComponents);
        if (meta == null) {
            return null;
        }
        int componentType = meta[0];
        int count = meta[4];
        int start = meta[5];
        int stride = meta[6];
        int components = meta[7];
        float[] out = new float[count * components];
        boolean normalized = meta[8] == 1;
        for (int i = 0; i < count; i++) {
            int at = start + i * stride;
            for (int c = 0; c < components; c++) {
                out[i * components + c] = readComponent(
                        bin, at + c * componentSize(componentType), componentType, normalized);
            }
        }
        return out;
    }

    /** インデックスアクセサを読む。読めなければ `null`。 */
    private static int[] readAccessorIndices(int accessorIndex, byte[] bin,
            List<Object> accessorsJson, List<Object> bufferViewsJson) {
        int[] meta = accessorMeta(accessorIndex, bin, accessorsJson, bufferViewsJson, 1);
        if (meta == null) {
            return null;
        }
        int componentType = meta[0];
        if (componentType != 5121 && componentType != 5123 && componentType != 5125) {
            return null;
        }
        int count = meta[4];
        int start = meta[5];
        int stride = meta[6];
        int[] out = new int[count];
        for (int i = 0; i < count; i++) {
            out[i] = (int) readComponent(bin, start + i * stride, componentType, false);
        }
        return out;
    }

    /**
     * アクセサの配置を解決する。
     * 戻り値は `[componentType, ?, ?, ?, count, startOffset, stride, components, normalized]`。
     * 読めなければ `null`。
     */
    private static int[] accessorMeta(int accessorIndex, byte[] bin,
            List<Object> accessorsJson, List<Object> bufferViewsJson, int expectedComponents) {
        if (bin == null || accessorIndex < 0 || accessorIndex >= accessorsJson.size()) {
            return null;
        }
        Map<String, Object> accessor = asMap(accessorsJson.get(accessorIndex));
        if (accessor == null || accessor.containsKey("sparse")) {
            return null;
        }
        int bufferViewIndex = valueAsInt(accessor, "bufferView", -1);
        if (bufferViewIndex < 0 || bufferViewIndex >= bufferViewsJson.size()) {
            return null;
        }
        Map<String, Object> view = asMap(bufferViewsJson.get(bufferViewIndex));
        if (view == null || valueAsInt(view, "buffer", -1) != 0) {
            return null;
        }
        int componentType = valueAsInt(accessor, "componentType", -1);
        int componentSize = componentSize(componentType);
        if (componentSize <= 0) {
            return null;
        }
        int components = switch (stringValue(accessor.get("type"), "")) {
            case "SCALAR" -> 1;
            case "VEC2" -> 2;
            case "VEC3" -> 3;
            case "VEC4" -> 4;
            default -> -1;
        };
        if (components != expectedComponents) {
            return null;
        }
        long countLong = longValue(accessor, "count", -1L);
        if (countLong <= 0L || countLong > MAX_VERTICES) {
            return null;
        }
        int count = (int) countLong;
        long viewOffset = longValue(view, "byteOffset", 0L);
        long viewLength = longValue(view, "byteLength", -1L);
        long accessorOffset = longValue(accessor, "byteOffset", 0L);
        int elementSize = componentSize * components;
        long strideLong = longValue(view, "byteStride", elementSize);
        if (viewOffset < 0L || viewLength < 0L || accessorOffset < 0L
                || strideLong < elementSize || strideLong > 252L) {
            return null;
        }
        long start = viewOffset + accessorOffset;
        long end = start + strideLong * (count - 1L) + elementSize;
        if (viewLength < accessorOffset + strideLong * (count - 1L) + elementSize
                || viewOffset > bin.length || viewLength > bin.length - viewOffset
                || end > bin.length) {
            return null;
        }
        boolean normalized = Boolean.TRUE.equals(accessor.get("normalized"));
        return new int[] {componentType, 0, 0, 0, count, (int) start, (int) strideLong,
                components, normalized ? 1 : 0};
    }

    private static int componentSize(int componentType) {
        return switch (componentType) {
            case 5120, 5121 -> 1;   // BYTE, UNSIGNED_BYTE
            case 5122, 5123 -> 2;   // SHORT, UNSIGNED_SHORT
            case 5125, 5126 -> 4;   // UNSIGNED_INT, FLOAT
            default -> -1;
        };
    }

    private static float readComponent(byte[] bytes, int at, int componentType,
            boolean normalized) {
        return switch (componentType) {
            case 5126 -> Float.intBitsToFloat(readS32(bytes, at));
            case 5125 -> (float) readU32(bytes, at);
            case 5123 -> normalized
                    ? readU16(bytes, at) / 65535f : readU16(bytes, at);
            case 5121 -> normalized
                    ? (bytes[at] & 0xFF) / 255f : (bytes[at] & 0xFF);
            case 5122 -> {
                short value = readS16(bytes, at);
                yield normalized ? Math.max(value / 32767f, -1f) : value;
            }
            case 5120 -> {
                int value = bytes[at];
                yield normalized ? Math.max(value / 127f, -1f) : value;
            }
            default -> 0f;
        };
    }

    // ------------------------------------------------------------------
    // ノード変換
    // ------------------------------------------------------------------

    private static void collectNodeWorld(Map<String, Object> doc, List<Object> nodesJson,
            float[][] nodeWorld) {
        if (nodesJson == null || nodesJson.isEmpty()) {
            return;
        }
        List<Object> scenes = asList(doc.get("scenes"));
        List<Object> roots = null;
        if (scenes != null && !scenes.isEmpty()) {
            int sceneIndex = valueAsInt(doc, "scene", 0);
            if (sceneIndex >= 0 && sceneIndex < scenes.size()) {
                Map<String, Object> scene = asMap(scenes.get(sceneIndex));
                roots = scene == null ? null : asList(scene.get("nodes"));
            }
        }
        if (roots == null || roots.isEmpty()) {
            // シーンが無い場合は、誰の子でもないノードを起点に辿る。
            boolean[] isChild = new boolean[nodesJson.size()];
            for (Object nodeObj : nodesJson) {
                List<Object> children = asList(asMap(nodeObj) == null ? null
                        : asMap(nodeObj).get("children"));
                if (children != null) {
                    for (Object child : children) {
                        int childIndex = (int) Math.round(doubleValue(child, -1.0));
                        if (childIndex >= 0 && childIndex < isChild.length) {
                            isChild[childIndex] = true;
                        }
                    }
                }
            }
            for (int i = 0; i < nodesJson.size(); i++) {
                if (!isChild[i]) {
                    walkNode(i, identity(), nodesJson, nodeWorld, 0);
                }
            }
            return;
        }
        for (Object rootObj : roots) {
            int rootIndex = (int) Math.round(doubleValue(rootObj, -1.0));
            walkNode(rootIndex, identity(), nodesJson, nodeWorld, 0);
        }
    }

    private static void walkNode(int index, float[] parentWorld, List<Object> nodesJson,
            float[][] nodeWorld, int depth) {
        if (index < 0 || index >= nodesJson.size() || depth > nodesJson.size()
                || nodeWorld[index] != null) {
            return;
        }
        Map<String, Object> node = asMap(nodesJson.get(index));
        float[] world = multiply(parentWorld, localMatrix(node));
        nodeWorld[index] = world;
        List<Object> children = asList(node.get("children"));
        if (children != null) {
            for (Object child : children) {
                walkNode((int) Math.round(doubleValue(child, -1.0)), world, nodesJson,
                        nodeWorld, depth + 1);
            }
        }
    }

    private static float[] localMatrix(Map<String, Object> node) {
        if (node == null) {
            return identity();
        }
        List<Object> matrix = asList(node.get("matrix"));
        if (matrix != null && matrix.size() == 16) {
            float[] out = new float[16];
            for (int i = 0; i < 16; i++) {
                out[i] = (float) doubleValue(matrix.get(i), 0.0);
            }
            return out;
        }
        float[] t = vec3Of(node.get("translation"), 0f);
        float[] r = vec4Of(node.get("rotation"), 0f, 0f, 0f, 1f);
        float[] s = vec3Of(node.get("scale"), 1f);
        float[] translation = identity();
        translation[12] = t[0];
        translation[13] = t[1];
        translation[14] = t[2];
        float[] scale = identity();
        scale[0] = s[0];
        scale[5] = s[1];
        scale[10] = s[2];
        return multiply(translation, multiply(quaternionMatrix(r), scale));
    }

    private static float[] quaternionMatrix(float[] q) {
        float x = q[0], y = q[1], z = q[2], w = q[3];
        float norm = (float) Math.sqrt(x * x + y * y + z * z + w * w);
        if (norm <= 0f) {
            return identity();
        }
        x /= norm; y /= norm; z /= norm; w /= norm;
        float[] m = identity();
        m[0] = 1f - 2f * (y * y + z * z);
        m[1] = 2f * (x * y + z * w);
        m[2] = 2f * (x * z - y * w);
        m[4] = 2f * (x * y - z * w);
        m[5] = 1f - 2f * (x * x + z * z);
        m[6] = 2f * (y * z + x * w);
        m[8] = 2f * (x * z + y * w);
        m[9] = 2f * (y * z - x * w);
        m[10] = 1f - 2f * (x * x + y * y);
        return m;
    }

    private static float[] identity() {
        float[] m = new float[16];
        m[0] = 1f;
        m[5] = 1f;
        m[10] = 1f;
        m[15] = 1f;
        return m;
    }

    /** 列優先 4x4 の積 `a * b`（`b` を先に適用する）。 */
    private static float[] multiply(float[] a, float[] b) {
        float[] out = new float[16];
        for (int col = 0; col < 4; col++) {
            for (int row = 0; row < 4; row++) {
                float sum = 0f;
                for (int k = 0; k < 4; k++) {
                    sum += a[k * 4 + row] * b[col * 4 + k];
                }
                out[col * 4 + row] = sum;
            }
        }
        return out;
    }

    private static void transformPositions(float[] positions, float[] m) {
        for (int i = 0; i + 2 < positions.length; i += 3) {
            float x = positions[i];
            float y = positions[i + 1];
            float z = positions[i + 2];
            positions[i] = m[0] * x + m[4] * y + m[8] * z + m[12];
            positions[i + 1] = m[1] * x + m[5] * y + m[9] * z + m[13];
            positions[i + 2] = m[2] * x + m[6] * y + m[10] * z + m[14];
        }
    }

    private static void transformNormals(float[] normals, float[] m) {
        for (int i = 0; i + 2 < normals.length; i += 3) {
            float x = normals[i];
            float y = normals[i + 1];
            float z = normals[i + 2];
            float nx = m[0] * x + m[4] * y + m[8] * z;
            float ny = m[1] * x + m[5] * y + m[9] * z;
            float nz = m[2] * x + m[6] * y + m[10] * z;
            float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (len <= 0f) {
                normals[i] = 0f;
                normals[i + 1] = 1f;
                normals[i + 2] = 0f;
            } else {
                normals[i] = nx / len;
                normals[i + 1] = ny / len;
                normals[i + 2] = nz / len;
            }
        }
    }

    /** 法線が無いメッシュ用に面法線を頂点へ平均して作る。 */
    private static float[] computeVertexNormals(float[] positions, int[] indices) {
        float[] normals = new float[positions.length];
        for (int t = 0; t + 2 < indices.length; t += 3) {
            int a = indices[t] * 3;
            int b = indices[t + 1] * 3;
            int c = indices[t + 2] * 3;
            float ux = positions[b] - positions[a];
            float uy = positions[b + 1] - positions[a + 1];
            float uz = positions[b + 2] - positions[a + 2];
            float vx = positions[c] - positions[a];
            float vy = positions[c + 1] - positions[a + 1];
            float vz = positions[c + 2] - positions[a + 2];
            float nx = uy * vz - uz * vy;
            float ny = uz * vx - ux * vz;
            float nz = ux * vy - uy * vx;
            for (int p : new int[] {a, b, c}) {
                normals[p] += nx;
                normals[p + 1] += ny;
                normals[p + 2] += nz;
            }
        }
        for (int i = 0; i + 2 < normals.length; i += 3) {
            float len = (float) Math.sqrt(normals[i] * normals[i]
                    + normals[i + 1] * normals[i + 1] + normals[i + 2] * normals[i + 2]);
            if (len <= 0f) {
                normals[i + 1] = 1f;
            } else {
                normals[i] /= len;
                normals[i + 1] /= len;
                normals[i + 2] /= len;
            }
        }
        return normals;
    }

    // ------------------------------------------------------------------
    // JSON 値とバイト列の読み取り
    // ------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return value instanceof Map<?, ?> ? (Map<String, Object>) value : null;
    }

    private static List<Object> asList(Object value) {
        return value instanceof List<?> list ? (List<Object>) list : null;
    }

    private static int valueAsInt(Map<String, Object> map, String key, int fallback) {
        if (map == null) {
            return fallback;
        }
        return (int) Math.round(doubleValue(map.get(key), fallback));
    }

    private static long longValue(Map<String, Object> map, String key, long fallback) {
        if (map == null) {
            return fallback;
        }
        Object value = map.get(key);
        return value instanceof Double number ? Math.round(number) : fallback;
    }

    private static double doubleValue(Object value, double fallback) {
        return value instanceof Double number ? number : fallback;
    }

    private static String stringValue(Object value, String fallback) {
        return value instanceof String text ? text : fallback;
    }

    private static float[] vec3Of(Object value, float fallback) {
        float[] out = {fallback, fallback, fallback};
        List<Object> list = asList(value);
        if (list != null) {
            for (int i = 0; i < Math.min(3, list.size()); i++) {
                out[i] = (float) doubleValue(list.get(i), fallback);
            }
        }
        return out;
    }

    private static float[] vec4Of(Object value, float x, float y, float z, float w) {
        float[] out = {x, y, z, w};
        List<Object> list = asList(value);
        if (list != null) {
            float[] dflt = {x, y, z, w};
            for (int i = 0; i < Math.min(4, list.size()); i++) {
                out[i] = (float) doubleValue(list.get(i), dflt[i]);
            }
        }
        return out;
    }

    private static long readU32(byte[] bytes, int at) {
        return ((long) (bytes[at] & 0xFF))
                | ((long) (bytes[at + 1] & 0xFF) << 8)
                | ((long) (bytes[at + 2] & 0xFF) << 16)
                | ((long) (bytes[at + 3] & 0xFF) << 24);
    }

    private static int readS32(byte[] bytes, int at) {
        return (bytes[at] & 0xFF)
                | ((bytes[at + 1] & 0xFF) << 8)
                | ((bytes[at + 2] & 0xFF) << 16)
                | (bytes[at + 3] << 24);
    }

    private static int readU16(byte[] bytes, int at) {
        return (bytes[at] & 0xFF) | ((bytes[at + 1] & 0xFF) << 8);
    }

    private static short readS16(byte[] bytes, int at) {
        return (short) readU16(bytes, at);
    }
}
