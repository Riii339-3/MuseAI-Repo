//? if <26.1 {
package io.github.riiimc.basismc.fabric.gametest;

import io.github.riiimc.basismc.BasisMCMod;
import io.github.riiimc.basismc.client.SplitHumanoidMesh;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;

/**
 * 分割モデルの面を数値で検査する（GameTest から呼ぶ）。
 *
 * <ul>
 *   <li>法線の向き: 基準の箱（外向きと確かめた箱）と同じ向きか。逆向きの面があれば失敗。</li>
 *   <li>テクスチャ座標: 左腕（上・下）の V が左腕の領域（48〜64、下半分は 54〜64）に収まるか。</li>
 * </ul>
 *
 * <p>ModelPart の内部名はマッピングに依存するため、型で探す（リフレクション）。
 */
final class SplitMeshGeometryChecks {

    private SplitMeshGeometryChecks() {
    }

    static void run() {
        int calibration = calibrationSign();
        ModelPart root = SplitHumanoidMesh.definition().bakeRoot();
        Map<String, ModelPart> parts = new java.util.LinkedHashMap<>();
        collect("", root, parts);

        int faces = 0;
        List<String> mismatched = new ArrayList<>();
        for (Map.Entry<String, ModelPart> entry : parts.entrySet()) {
            for (Object cube : cubesOf(entry.getValue())) {
                for (Object polygon : polygonsOf(cube)) {
                    faces++;
                    if (sign(polygon, cube) != calibration) {
                        mismatched.add(entry.getKey());
                    }
                }
            }
        }
        BasisMCMod.logger().info("GameTest: 分割モデルの面 {} 枚 / 向きが違う面 {} 枚 {}",
                faces, mismatched.size(), mismatched.isEmpty() ? "" : mismatched.subList(0, Math.min(5, mismatched.size())));
        if (faces == 0) {
            throw new AssertionError("分割モデルの面が取れませんでした（リフレクションの型が合わない）");
        }
        if (!mismatched.isEmpty()) {
            throw new AssertionError("分割モデルに向きの違う面があります: " + mismatched);
        }

        checkUvRange(parts, "left_arm", 48f, 64f);
        checkUvRange(parts, "left_arm_lower", 54f, 64f);
    }

    /** 基準の箱の法線の向き（+1: 外向き、-1: 内向き）。 */
    private static int calibrationSign() {
        MeshDefinition mesh = new MeshDefinition();
        mesh.getRoot().addOrReplaceChild("box",
                CubeListBuilder.create().texOffs(0, 0).addBox(-1f, -1f, -1f, 2f, 2f, 2f),
                PartPose.ZERO);
        ModelPart box = LayerDefinition.create(mesh, 16, 16).bakeRoot().getChild("box");
        int pos = 0;
        int neg = 0;
        for (Object cube : cubesOf(box)) {
            for (Object polygon : polygonsOf(cube)) {
                if (sign(polygon, cube) > 0) {
                    pos++;
                } else {
                    neg++;
                }
            }
        }
        if (pos == neg) {
            throw new AssertionError("基準の箱の向きが決まりません");
        }
        return pos > neg ? 1 : -1;
    }

    /** 面の法線が「箱の中心から面の中心へ」と同じ向きなら +1、逆なら -1。 */
    private static int sign(Object polygon, Object cube) {
        float[] normal = vector(field(polygon, "Vector3f"));
        List<float[]> cubePoints = new ArrayList<>();
        for (Object polyCube : polygonsOf(cube)) {
            for (Object vertex : verticesOf(polyCube)) {
                cubePoints.add(vector(field(vertex, "Vector3f")));
            }
        }
        float[] cubeCenter = average(cubePoints);
        List<float[]> facePoints = new ArrayList<>();
        for (Object vertex : verticesOf(polygon)) {
            facePoints.add(vector(field(vertex, "Vector3f")));
        }
        float[] faceCenter = average(facePoints);
        float dot = (faceCenter[0] - cubeCenter[0]) * normal[0]
                + (faceCenter[1] - cubeCenter[1]) * normal[1]
                + (faceCenter[2] - cubeCenter[2]) * normal[2];
        return dot >= 0f ? 1 : -1;
    }

    /**
     * 左腕の面の V 座標が範囲に収まるか（テクスチャの取り違え検出）。
     *
     * <p>頂点の UV は、テクスチャの大きさで割った 0〜1 の値（Minecraft の ModelPart の仕様）。
     * 0〜1 のときは 64 倍して、テクセル単位（64×64）の範囲と比べる。
     */
    private static void checkUvRange(Map<String, ModelPart> parts, String name, float min, float max) {
        ModelPart part = parts.get(name);
        if (part == null) {
            throw new AssertionError("部位が見つかりません: " + name);
        }
        List<Float> vs = new ArrayList<>();
        for (Object cube : cubesOf(part)) {
            for (Object polygon : polygonsOf(cube)) {
                for (Object vertex : verticesOf(polygon)) {
                    vs.add(floats(vertex)[1]);
                }
            }
        }
        if (vs.isEmpty()) {
            throw new AssertionError(name + " の面が空です");
        }
        float largest = 0f;
        for (float v : vs) {
            largest = Math.max(largest, v);
        }
        float scale = largest <= 1.0001f ? 64f : 1f;
        for (float v : vs) {
            float texel = v * scale;
            if (texel < min - 0.01f || texel > max + 0.01f) {
                throw new AssertionError(name + " の UV の V が範囲外: " + texel
                        + "（期待 " + min + "〜" + max + "、単位はテクセル）");
            }
        }
        BasisMCMod.logger().info("GameTest: {} の UV の V は {} 件、範囲 {} 〜 {}（テクセル）",
                name, vs.size(), min, max);
    }

    // --- 型による探索 ---

    private static void collect(String name, ModelPart part, Map<String, ModelPart> out) {
        out.put(name, part);
        for (Object value : fieldValues(part)) {
            if (value instanceof Map<?, ?> children) {
                for (Map.Entry<?, ?> child : children.entrySet()) {
                    if (child.getValue() instanceof ModelPart childPart) {
                        collect(String.valueOf(child.getKey()), childPart, out);
                    }
                }
            }
        }
    }

    private static List<Object> cubesOf(ModelPart part) {
        List<Object> cubes = new ArrayList<>();
        for (Object value : fieldValues(part)) {
            if (value instanceof List<?> list) {
                for (Object item : list) {
                    if (item != null && item.getClass().getSimpleName().equals("Cube")) {
                        cubes.add(item);
                    }
                }
            }
        }
        return cubes;
    }

    private static List<Object> polygonsOf(Object cube) {
        return arrayOf(cube, "Polygon");
    }

    private static List<Object> verticesOf(Object polygon) {
        return arrayOf(polygon, "Vertex");
    }

    private static List<Object> arrayOf(Object owner, String componentSimpleName) {
        List<Object> result = new ArrayList<>();
        for (Object value : fieldValues(owner)) {
            if (value != null && value.getClass().isArray()
                    && value.getClass().getComponentType().getSimpleName().equals(componentSimpleName)) {
                for (int i = 0; i < java.lang.reflect.Array.getLength(value); i++) {
                    result.add(java.lang.reflect.Array.get(value, i));
                }
                return result;
            }
        }
        return result;
    }

    private static Object field(Object owner, String typeSimpleName) {
        for (Object value : fieldValues(owner)) {
            if (value != null && value.getClass().getSimpleName().equals(typeSimpleName)) {
                return value;
            }
        }
        throw new AssertionError(owner.getClass().getSimpleName() + " に " + typeSimpleName + " がありません");
    }

    /** 頂点の float（宣言順に u, v）。 */
    private static float[] floats(Object vertex) {
        List<Float> values = new ArrayList<>();
        for (Field f : vertex.getClass().getDeclaredFields()) {
            if (!Modifier.isStatic(f.getModifiers()) && f.getType() == float.class) {
                values.add(readFloat(f, vertex));
            }
        }
        if (values.size() < 2) {
            throw new AssertionError("頂点の UV が取れません");
        }
        return new float[] {values.get(0), values.get(1)};
    }

    private static float readFloat(Field f, Object owner) {
        try {
            f.setAccessible(true);
            return f.getFloat(owner);
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    private static List<Object> fieldValues(Object owner) {
        List<Object> values = new ArrayList<>();
        for (Class<?> c = owner.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                try {
                    f.setAccessible(true);
                    values.add(f.get(owner));
                } catch (IllegalAccessException e) {
                    throw new AssertionError(e);
                }
            }
        }
        return values;
    }

    private static float[] vector(Object v) {
        // org.joml.Vector3f（x, y, z）
        float[] out = new float[3];
        int i = 0;
        for (Field f : v.getClass().getDeclaredFields()) {
            if (!Modifier.isStatic(f.getModifiers()) && f.getType() == float.class && i < 3) {
                out[i++] = readFloat(f, v);
            }
        }
        return out;
    }

    private static float[] average(List<float[]> points) {
        float[] sum = new float[3];
        for (float[] p : points) {
            sum[0] += p[0];
            sum[1] += p[1];
            sum[2] += p[2];
        }
        int n = Math.max(1, points.size());
        return new float[] {sum[0] / n, sum[1] / n, sum[2] / n};
    }
}
//?}
