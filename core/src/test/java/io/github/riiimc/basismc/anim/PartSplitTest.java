package io.github.riiimc.basismc.anim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/** 部位の縦分割（Phase 2.7 の下準備）。ネイティブ不要。 */
class PartSplitTest {

    /** バニラの脚に近い箱（ピボット 0,12,0 / 立方体 -2,0,-2 / 4×12×4）。 */
    private static PartSplit.ChildPart[] leg(float fraction) {
        return PartSplit.splitVertical(0f, 12f, 0f, -2f, 0f, -2f, 4f, 12f, 4f, 0f, 16f, fraction);
    }

    @Test
    void splitsIntoSameTotalHeight() {
        PartSplit.ChildPart[] parts = leg(0.5f);
        assertEquals(2, parts.length);
        PartSplit.ChildPart upper = parts[0];
        PartSplit.ChildPart lower = parts[1];

        assertEquals(12f, upper.pivotY(), 1e-6f);
        assertEquals(6f, upper.sizeY(), 1e-6f);
        assertEquals(18f, lower.pivotY(), 1e-6f);
        assertEquals(6f, lower.sizeY(), 1e-6f);
        assertEquals(upper.sizeY() + lower.sizeY(), 12f, 1e-6f);
        // 立方体のオフセットは変わらない（新しいピボットからの相対）。
        assertEquals(-2f, lower.offsetX(), 1e-6f);
        assertEquals(0f, lower.offsetY(), 1e-6f);
    }

    @Test
    void keepsTextureOriginAndShiftsSides() {
        PartSplit.ChildPart[] parts = leg(0.5f);
        assertEquals(0f, parts[0].uvU(), 1e-6f);
        assertEquals(16f, parts[0].uvV(), 1e-6f);
        assertEquals(0f, parts[0].sideVShift(), 1e-6f);
        // 下半分は側面を上側の高さだけ下へずらす（テクスチャが連続する）。
        assertEquals(6f, parts[1].sideVShift(), 1e-6f);
        assertEquals(16f + 4f + 6f, PartSplit.sideUvV(parts[1], 4f), 1e-6f);
        assertEquals(16f + 4f, PartSplit.sideUvV(parts[0], 4f), 1e-6f);
    }

    @Test
    void asymmetricFractionWorks() {
        PartSplit.ChildPart[] parts = leg(0.75f);
        assertEquals(9f, parts[0].sizeY(), 1e-5f);
        assertEquals(3f, parts[1].sizeY(), 1e-5f);
        assertEquals(21f, parts[1].pivotY(), 1e-5f);
        assertEquals(9f, parts[1].sideVShift(), 1e-5f);
    }

    @Test
    void rejectsBadFractions() {
        assertThrows(IllegalArgumentException.class, () -> leg(0f));
        assertThrows(IllegalArgumentException.class, () -> leg(1f));
        assertThrows(IllegalArgumentException.class, () -> leg(0.01f));
        assertThrows(IllegalArgumentException.class,
                () -> PartSplit.splitVertical(0f, 0f, 0f, 0f, 0f, 0f, 4f, 0f, 4f, 0f, 0f, 0.5f));
    }
}
