package io.github.riiimc.basismc.avatar;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class RenderMeshTest {

    private static GlbModel.Primitive triangle() {
        GlbModel model = GlbModel.parse(GlbModelTest.triangle(GlbModelTest.JSON, GlbModelTest.triangleBin())).model();
        return model.primitive(0, 0);
    }

    @Test
    void transformsPositionsAndReversesWinding() {
        RenderMesh mesh = RenderMesh.fromPrimitive(triangle()).mesh();
        // glTF の (1,0,0) → モデル空間の (-1, OFFSET_Y, 0)
        assertArrayEquals(new float[] {0f, RenderMesh.OFFSET_Y, 0f,
                -1f, RenderMesh.OFFSET_Y, 0f,
                0f, RenderMesh.OFFSET_Y - 1f, 0f}, mesh.positions(), 1e-6f);
        // 行列式 -1 のため巻き方向を反転: (0,1,2) → (0,2,1)
        assertArrayEquals(new int[] {0, 2, 1}, mesh.indices());
        assertEquals(3, mesh.vertexCount());
        assertEquals(1, mesh.triangleCount());
    }

    @Test
    void faceNormalPointsOutwardAfterTransform() {
        // glTF の三角形（XY 平面、CCW＝外向き +Z）の法線は、変換後 −Z（外向き）になる。
        RenderMesh mesh = RenderMesh.fromPrimitive(triangle()).mesh();
        for (int v = 0; v < 3; v++) {
            assertEquals(0f, mesh.normals()[3 * v], 1e-5f);
            assertEquals(0f, mesh.normals()[3 * v + 1], 1e-5f);
            assertEquals(-1f, mesh.normals()[3 * v + 2], 1e-5f);
        }
    }

    @Test
    void missingUvsBecomeZeros() {
        RenderMesh mesh = RenderMesh.fromPrimitive(triangle()).mesh();
        assertEquals(6, mesh.uvs().length);
        assertEquals(0f, mesh.uvs()[0]);
    }

    @Test
    void failedPrimitiveIsReported() {
        RenderMesh.Result result = RenderMesh.fromPrimitive(null);
        assertEquals(RenderMesh.ERR_NO_PRIMITIVE, result.code());
        assertTrue(!result.ok());
    }

    @Test
    void indicesStayWithinVertexCount() {
        RenderMesh mesh = RenderMesh.fromPrimitive(triangle()).mesh();
        for (int index : mesh.indices()) {
            assertTrue(index >= 0 && index < mesh.vertexCount());
        }
    }
}
