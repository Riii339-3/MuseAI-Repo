package io.github.riiimc.basismc.avatar;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class GlbModelTest {

    /** 三角形 1 枚の GLB を組み立てる（テスト用）。 */
    static byte[] triangle(String json, byte[] bin) {
        byte[] jsonBytes = pad(json.getBytes(StandardCharsets.UTF_8), (byte) ' ');
        byte[] binBytes = pad(bin, (byte) 0);
        int total = 12 + 8 + jsonBytes.length + 8 + binBytes.length;
        ByteBuffer out = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(GlbModel.MAGIC).putInt(GlbModel.VERSION).putInt(total);
        out.putInt(jsonBytes.length).putInt(0x4E4F534A).put(jsonBytes);
        out.putInt(binBytes.length).putInt(0x004E4942).put(binBytes);
        return out.array();
    }

    static byte[] pad(byte[] data, byte fill) {
        int padded = (data.length + 3) & ~3;
        byte[] out = new byte[padded];
        java.util.Arrays.fill(out, fill);
        System.arraycopy(data, 0, out, 0, data.length);
        return out;
    }

    static final String JSON = "{\"asset\":{\"version\":\"2.0\"},"
            + "\"buffers\":[{\"byteLength\":44}],"
            + "\"bufferViews\":[{\"buffer\":0,\"byteOffset\":0,\"byteLength\":36},"
            + "{\"buffer\":0,\"byteOffset\":36,\"byteLength\":6}],"
            + "\"accessors\":[{\"bufferView\":0,\"componentType\":5126,\"count\":3,\"type\":\"VEC3\"},"
            + "{\"bufferView\":1,\"componentType\":5123,\"count\":3,\"type\":\"SCALAR\"}],"
            + "\"meshes\":[{\"primitives\":[{\"attributes\":{\"POSITION\":0},\"indices\":1}]}]}";

    static byte[] triangleBin() {
        ByteBuffer bin = ByteBuffer.allocate(42).order(ByteOrder.LITTLE_ENDIAN);
        float[] positions = {0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f};
        for (float p : positions) {
            bin.putFloat(p);
        }
        bin.putShort((short) 0).putShort((short) 1).putShort((short) 2);
        return bin.array();
    }

    @Test
    void readsTriangle() {
        GlbModel.Result r = GlbModel.parse(triangle(JSON, triangleBin()));
        assertTrue(r.ok());
        GlbModel model = r.model();
        assertEquals(1, model.meshCount());
        assertEquals(2, model.accessorCount());
        assertArrayEquals(new float[] {0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f}, model.readFloats(0));
        assertArrayEquals(new int[] {0, 1, 2}, model.readIndices(1));
    }

    @Test
    void typeMismatchReturnsNull() {
        GlbModel model = GlbModel.parse(triangle(JSON, triangleBin())).model();
        assertNull(model.readFloats(1));   // インデックスを float として読まない
        assertNull(model.readIndices(0));  // float を index として読まない
        assertNull(model.readFloats(9));   // 範囲外
        assertNull(model.readIndices(-1));
    }

    @Test
    void rejectsBadHeader() {
        byte[] good = triangle(JSON, triangleBin());
        byte[] magic = good.clone();
        magic[0] = 'X';
        assertEquals(GlbModel.ERR_MAGIC, GlbModel.parse(magic).code());

        byte[] version = good.clone();
        version[4] = 1;
        assertEquals(GlbModel.ERR_VERSION, GlbModel.parse(version).code());

        byte[] length = good.clone();
        length[8] = (byte) (length[8] + 4);
        assertEquals(GlbModel.ERR_RANGE, GlbModel.parse(length).code());

        assertEquals(GlbModel.ERR_SHORT, GlbModel.parse(new byte[10]).code());
        assertEquals(GlbModel.ERR_SHORT, GlbModel.parse(null).code());
    }

    @Test
    void ignoresTrailingContainerBytesAfterDeclaredLength() {
        // BEE の Section は GLB の後ろに追加データ（サイドカー）を持ち得る。宣言長までを GLB として読む。
        byte[] glb = triangle(JSON, triangleBin());
        byte[] withTrailer = java.util.Arrays.copyOf(glb, glb.length + 64);
        GlbModel.Result r = GlbModel.parse(withTrailer);
        assertTrue(r.ok());
        assertArrayEquals(new float[] {0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f}, r.model().readFloats(0));
    }

    @Test
    void rejectsDeclaredLengthLargerThanData() {
        byte[] glb = triangle(JSON, triangleBin());
        byte[] cut = java.util.Arrays.copyOf(glb, glb.length - 1);
        assertEquals(GlbModel.ERR_RANGE, GlbModel.parse(cut).code());
    }

    @Test
    void rejectsExternalBufferUri() {
        String json = JSON.replace("{\"byteLength\":44}", "{\"byteLength\":44,\"uri\":\"other.bin\"}");
        assertEquals(GlbModel.ERR_UNSUPPORTED, GlbModel.parse(triangle(json, triangleBin())).code());
    }

    @Test
    void rejectsAccessorOutsideView() {
        // 要素 10 個は view（36 バイト）に収まらない
        String json = JSON.replace("\"count\":3,\"type\":\"VEC3\"", "\"count\":10,\"type\":\"VEC3\"");
        GlbModel model = GlbModel.parse(triangle(json, triangleBin())).model();
        assertNull(model.readFloats(0));
    }

    @Test
    void rejectsTruncatedChunk() {
        byte[] good = triangle(JSON, triangleBin());
        byte[] cut = java.util.Arrays.copyOf(good, good.length - 8);
        assertTrue(GlbModel.parse(cut).code() < 0);
    }

    @Test
    void rejectsJsonNotAnObject() {
        assertEquals(GlbModel.ERR_JSON, GlbModel.parse(triangle("[1,2,3]", triangleBin())).code());
    }

    @Test
    void readsLongJsonStrings() {
        // Connector 相当: 1 MiB を超える文字列を含む JSON も GLB の JSON チャンクとして読める
        String big = "x".repeat((1 << 20) + 1000);
        String json = "{\"asset\":{\"version\":\"2.0\"},\"extras\":{\"blob\":\"" + big + "\"}}";
        GlbModel.Result r = GlbModel.parse(triangle(json, new byte[0]));
        assertTrue(r.ok());
    }
}
