package io.github.riiimc.basismc.avatar;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.jupiter.api.Test;

class GlbPrimitiveTest {

    private static GlbModel model(String json, byte[] bin) {
        GlbModel.Result r = GlbModel.parse(GlbModelTest.triangle(json, bin));
        assertTrue(r.ok(), "GLB 読み取り失敗 code=" + r.code());
        return r.model();
    }

    @Test
    void readsPositionsAndIndices() {
        GlbModel.Primitive p = model(GlbModelTest.JSON, GlbModelTest.triangleBin()).primitive(0, 0);
        assertTrue(p.ok());
        assertEquals(3, p.vertexCount());
        assertArrayEquals(new int[] {0, 1, 2}, p.indices());
        assertEquals(null, p.normals());
        assertEquals(null, p.uvs());
    }

    @Test
    void sequentialIndicesWhenAbsent() {
        String json = GlbModelTest.JSON.replace(",\"indices\":1", "");
        GlbModel.Primitive p = model(json, GlbModelTest.triangleBin()).primitive(0, 0);
        assertTrue(p.ok());
        assertArrayEquals(new int[] {0, 1, 2}, p.indices());
    }

    @Test
    void indexOutOfRangeIsRejected() {
        ByteBuffer bin = ByteBuffer.allocate(42).order(ByteOrder.LITTLE_ENDIAN);
        for (float f : new float[] {0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f}) {
            bin.putFloat(f);
        }
        bin.putShort((short) 0).putShort((short) 1).putShort((short) 7);
        GlbModel.Primitive p = model(GlbModelTest.JSON, bin.array()).primitive(0, 0);
        assertEquals(GlbModel.ERR_INDEX, p.code());
    }

    @Test
    void noSuchMeshOrPrimitive() {
        GlbModel m = model(GlbModelTest.JSON, GlbModelTest.triangleBin());
        assertEquals(GlbModel.ERR_NO_PRIMITIVE, m.primitive(1, 0).code());
        assertEquals(GlbModel.ERR_NO_PRIMITIVE, m.primitive(0, 1).code());
        assertEquals(GlbModel.ERR_NO_PRIMITIVE, m.primitive(-1, 0).code());
    }

    @Test
    void positionMustBeVec3Float() {
        // アクセサ 1 は SCALAR の index。POSITION に使うと拒否する。
        String json = GlbModelTest.JSON.replace("\"POSITION\":0", "\"POSITION\":1");
        assertEquals(GlbModel.ERR_NO_POSITION, model(json, GlbModelTest.triangleBin()).primitive(0, 0).code());
    }

    @Test
    void wrongModeIsRejected() {
        String json = GlbModelTest.JSON.replace("\"indices\":1", "\"indices\":1,\"mode\":1");
        assertEquals(GlbModel.ERR_MODE, model(json, GlbModelTest.triangleBin()).primitive(0, 0).code());
    }

    @Test
    void normalAttributeMustMatchVertexCount() {
        // NORMAL に index 用のアクセサ（SCALAR）を当てると拒否
        String json = GlbModelTest.JSON.replace("\"POSITION\":0", "\"POSITION\":0,\"NORMAL\":1");
        assertEquals(GlbModel.ERR_ATTRIBUTE, model(json, GlbModelTest.triangleBin()).primitive(0, 0).code());
    }
}
