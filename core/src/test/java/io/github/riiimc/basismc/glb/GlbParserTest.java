package io.github.riiimc.basismc.glb;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** バイナリ glTF（GLB）の読み取り。 */
class GlbParserTest {

    /** float 列をリトルエンディアンで並べる。 */
    private static byte[] floats(float... values) {
        ByteBuffer buffer = ByteBuffer.allocate(values.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (float value : values) {
            buffer.putFloat(value);
        }
        return buffer.array();
    }

    private static byte[] ushorts(int... values) {
        ByteBuffer buffer = ByteBuffer.allocate(values.length * 2).order(ByteOrder.LITTLE_ENDIAN);
        for (int value : values) {
            buffer.putShort((short) value);
        }
        return buffer.array();
    }

    private static byte[] concat(byte[]... parts) {
        int total = 0;
        for (byte[] part : parts) {
            total += part.length;
        }
        byte[] out = new byte[total];
        int at = 0;
        for (byte[] part : parts) {
            System.arraycopy(part, 0, out, at, part.length);
            at += part.length;
        }
        return out;
    }

    private static void putU32(byte[] out, int at, long value) {
        out[at] = (byte) value;
        out[at + 1] = (byte) (value >>> 8);
        out[at + 2] = (byte) (value >>> 16);
        out[at + 3] = (byte) (value >>> 24);
    }

    private static byte[] pad4(byte[] bytes, byte pad) {
        int padded = (bytes.length + 3) & ~3;
        byte[] out = Arrays.copyOf(bytes, padded);
        Arrays.fill(out, bytes.length, padded, pad);
        return out;
    }

    /** GLB を組み立てる（JSON チャンク＋BIN チャンク）。 */
    private static byte[] glb(String json, byte[] bin) {
        byte[] jsonChunk = pad4(json.getBytes(StandardCharsets.UTF_8), (byte) ' ');
        byte[] binChunk = pad4(bin, (byte) 0);
        byte[] out = new byte[12 + 8 + jsonChunk.length + 8 + binChunk.length];
        out[0] = 'g';
        out[1] = 'l';
        out[2] = 'T';
        out[3] = 'F';
        putU32(out, 4, 2);
        putU32(out, 8, out.length);
        putU32(out, 12, jsonChunk.length);
        putU32(out, 16, 0x4E4F534AL);
        System.arraycopy(jsonChunk, 0, out, 20, jsonChunk.length);
        int binAt = 20 + jsonChunk.length;
        putU32(out, binAt, binChunk.length);
        putU32(out, binAt + 4, 0x004E4942L);
        System.arraycopy(binChunk, 0, out, binAt + 8, binChunk.length);
        return out;
    }

    /** 三角形 1 枚（位置・法線・UV・インデックス・マテリアル・ノード平行移動付き）。 */
    private static byte[] triangleGlb() {
        byte[] positions = floats(0, 0, 0, 1, 0, 0, 0, 1, 0);
        byte[] normals = floats(0, 0, 1, 0, 0, 1, 0, 0, 1);
        byte[] uvs = floats(0, 0, 1, 0, 0, 1);
        byte[] indices = ushorts(0, 1, 2);
        byte[] image = {(byte) 0x89, 'P', 'N', 'G', 'X'};
        byte[] bin = concat(positions, normals, uvs, indices, image);
        int posAt = 0;
        int normalAt = posAt + positions.length;
        int uvAt = normalAt + normals.length;
        int indexAt = uvAt + uvs.length;
        int imageAt = indexAt + indices.length;
        String json = "{\"asset\":{\"version\":\"2.0\"},\"scene\":0,\"scenes\":[{\"nodes\":[0]}],"
                + "\"nodes\":[{\"mesh\":0,\"translation\":[1,2,3]}],"
                + "\"meshes\":[{\"name\":\"tri\",\"primitives\":[{\"attributes\":{"
                + "\"POSITION\":0,\"NORMAL\":1,\"TEXCOORD_0\":2},\"indices\":3,\"material\":0}]}],"
                + "\"materials\":[{\"pbrMetallicRoughness\":{"
                + "\"baseColorFactor\":[0.5,0.25,1,1],\"baseColorTexture\":{\"index\":0}},"
                + "\"doubleSided\":true}],"
                + "\"textures\":[{\"source\":0}],"
                + "\"images\":[{\"bufferView\":4,\"mimeType\":\"image/png\"}],"
                + "\"buffers\":[{\"byteLength\":" + bin.length + "}],"
                + "\"bufferViews\":["
                + "{\"buffer\":0,\"byteOffset\":" + posAt + ",\"byteLength\":" + positions.length + "},"
                + "{\"buffer\":0,\"byteOffset\":" + normalAt + ",\"byteLength\":" + normals.length + "},"
                + "{\"buffer\":0,\"byteOffset\":" + uvAt + ",\"byteLength\":" + uvs.length + "},"
                + "{\"buffer\":0,\"byteOffset\":" + indexAt + ",\"byteLength\":" + indices.length + "},"
                + "{\"buffer\":0,\"byteOffset\":" + imageAt + ",\"byteLength\":" + image.length + "}],"
                + "\"accessors\":["
                + "{\"bufferView\":0,\"componentType\":5126,\"count\":3,\"type\":\"VEC3\"},"
                + "{\"bufferView\":1,\"componentType\":5126,\"count\":3,\"type\":\"VEC3\"},"
                + "{\"bufferView\":2,\"componentType\":5126,\"count\":3,\"type\":\"VEC2\"},"
                + "{\"bufferView\":3,\"componentType\":5123,\"count\":3,\"type\":\"SCALAR\"}]}";
        return glb(json, bin);
    }

    @Test
    void parsesTriangleWithNodeTransformMaterialAndImage() {
        GlbParser.Result result = GlbParser.parse(triangleGlb());
        assertTrue(result.ok());
        assertEquals(1, result.model().meshes().size());
        assertEquals(1, result.model().triangleCount());

        GlbParser.Mesh mesh = result.model().meshes().get(0);
        assertEquals("tri", mesh.name());
        // ノードの平行移動 [1,2,3] が適用される。
        assertArrayEquals(new float[] {1, 2, 3, 2, 2, 3, 1, 3, 3}, mesh.positions(), 1e-6f);
        assertArrayEquals(new float[] {0, 0, 1, 0, 0, 1, 0, 0, 1}, mesh.normals(), 1e-6f);
        assertArrayEquals(new float[] {0, 0, 1, 0, 0, 1}, mesh.uvs(), 1e-6f);
        assertArrayEquals(new int[] {0, 1, 2}, mesh.indices());
        assertEquals(0.5f, mesh.baseColorR(), 1e-6f);
        assertEquals(0.25f, mesh.baseColorG(), 1e-6f);
        assertTrue(mesh.doubleSided());
        assertArrayEquals(new byte[] {(byte) 0x89, 'P', 'N', 'G', 'X'}, mesh.imageBytes());
    }

    @Test
    void computesNormalsWhenAbsentAndUsesSequentialIndices() {
        byte[] positions = floats(0, 0, 0, 1, 0, 0, 0, 1, 0);
        String json = "{\"asset\":{\"version\":\"2.0\"},\"meshes\":[{\"primitives\":[{"
                + "\"attributes\":{\"POSITION\":0}}]}],"
                + "\"buffers\":[{\"byteLength\":" + positions.length + "}],"
                + "\"bufferViews\":[{\"buffer\":0,\"byteLength\":" + positions.length + "}],"
                + "\"accessors\":[{\"bufferView\":0,\"componentType\":5126,\"count\":3,\"type\":\"VEC3\"}]}";
        GlbParser.Result result = GlbParser.parse(glb(json, positions));
        assertTrue(result.ok());
        GlbParser.Mesh mesh = result.model().meshes().get(0);
        assertArrayEquals(new int[] {0, 1, 2}, mesh.indices());
        // XY 平面の三角形の法線は +Z。
        assertArrayEquals(new float[] {0, 0, 1, 0, 0, 1, 0, 0, 1}, mesh.normals(), 1e-6f);
        assertArrayEquals(new float[6], mesh.uvs(), 1e-6f);
        assertNull(mesh.imageBytes());
    }

    @Test
    void rejectsBrokenInputWithoutThrowing() {
        assertEquals(GlbParser.ERR_FORMAT, GlbParser.parse(null).code());
        assertEquals(GlbParser.ERR_FORMAT, GlbParser.parse(new byte[10]).code());
        byte[] badMagic = triangleGlb();
        badMagic[0] = 'x';
        assertEquals(GlbParser.ERR_FORMAT, GlbParser.parse(badMagic).code());
        // 宣言長より短い（切り詰め）。
        byte[] truncated = Arrays.copyOf(triangleGlb(), 40);
        assertEquals(GlbParser.ERR_FORMAT, GlbParser.parse(truncated).code());
        assertEquals(GlbParser.ERR_UNSUPPORTED,
                GlbParser.parse(glb("{\"asset\":{\"version\":\"2.0\"}}", new byte[0])).code());
        assertEquals(GlbParser.ERR_UNSUPPORTED, GlbParser.parse(
                glb("{\"asset\":{\"version\":\"2.0\"},\"meshes\":[{\"primitives\":[{}]}]}",
                        new byte[0])).code());
        assertEquals(GlbParser.ERR_JSON, GlbParser.parse(glb("{broken", new byte[0])).code());
    }
}
