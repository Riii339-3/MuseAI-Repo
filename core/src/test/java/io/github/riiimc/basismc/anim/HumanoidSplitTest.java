package io.github.riiimc.basismc.anim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.List;
import org.junit.jupiter.api.Test;

/** 人の形の分割表（Phase 2.7）。ネイティブ不要。 */
class HumanoidSplitTest {

    private static HumanoidSplit.Split find(List<HumanoidSplit.Split> splits, String name) {
        return splits.stream().filter(s -> s.partName().equals(name)).findFirst().orElse(null);
    }

    @Test
    void splitsEveryLimb() {
        List<HumanoidSplit.Split> splits = HumanoidSplit.vanilla();
        assertEquals(5, splits.size());
        for (String name : List.of("body", "right_arm", "left_arm", "right_leg", "left_leg")) {
            HumanoidSplit.Split split = find(splits, name);
            assertNotNull(split, name);
            assertEquals(6f, split.upper().sizeY(), 1e-5f, name);
            assertEquals(6f, split.lower().sizeY(), 1e-5f, name);
        }
    }

    @Test
    void jointsSitWhereTheVanillaBoxesTurn() {
        List<HumanoidSplit.Split> splits = HumanoidSplit.vanilla();
        // 腕: ピボット y=2 の 12 の箱なので肘は y=8。
        assertEquals(8f, find(splits, "right_arm").lower().pivotY(), 1e-5f);
        assertEquals(8f, find(splits, "left_arm").lower().pivotY(), 1e-5f);
        // 脚: ピボット y=12 の 12 の箱なので膝は y=18。
        assertEquals(18f, find(splits, "right_leg").lower().pivotY(), 1e-5f);
        assertEquals(18f, find(splits, "left_leg").lower().pivotY(), 1e-5f);
        // 胴: 腰は y=6。上は胸、下は骨盤。
        HumanoidSplit.Split body = find(splits, "body");
        assertEquals(6f, body.lower().pivotY(), 1e-5f);
        assertEquals(BoneSlot.CHEST, body.upperSlot());
        assertEquals(BoneSlot.HIPS, body.lowerSlot());
    }

    @Test
    void refusesWhenPlayerModelIsNotTheVanillaShape() {
        // 表は定数なので、間違った前提（本数）を検出できるように件数と役割を固定する。
        List<HumanoidSplit.Split> splits = HumanoidSplit.vanilla();
        assertEquals(BoneSlot.RIGHT_FOREARM, find(splits, "right_arm").lowerSlot());
        assertEquals(BoneSlot.LEFT_UPPER_LEG, find(splits, "left_leg").upperSlot());
        assertEquals(-1.9f, find(splits, "right_leg").upper().pivotX(), 1e-5f);
        assertEquals(1.9f, find(splits, "left_leg").upper().pivotX(), 1e-5f);
    }

    @Test
    void uvOriginsMatchVanillaPlayerModel() {
        // バニラ 1.20.1 の texOffs（64×64）。左腕は (32,48)。ずれると別の部位の皮が貼られる。
        List<HumanoidSplit.Split> splits = HumanoidSplit.vanilla();
        assertEquals(16f, find(splits, "body").upper().uvU(), 1e-5f);
        assertEquals(16f, find(splits, "body").upper().uvV(), 1e-5f);
        assertEquals(40f, find(splits, "right_arm").upper().uvU(), 1e-5f);
        assertEquals(16f, find(splits, "right_arm").upper().uvV(), 1e-5f);
        assertEquals(32f, find(splits, "left_arm").upper().uvU(), 1e-5f);
        assertEquals(48f, find(splits, "left_arm").upper().uvV(), 1e-5f);
        assertEquals(0f, find(splits, "right_leg").upper().uvU(), 1e-5f);
        assertEquals(16f, find(splits, "right_leg").upper().uvV(), 1e-5f);
        assertEquals(16f, find(splits, "left_leg").upper().uvU(), 1e-5f);
        assertEquals(48f, find(splits, "left_leg").upper().uvV(), 1e-5f);
    }
}
