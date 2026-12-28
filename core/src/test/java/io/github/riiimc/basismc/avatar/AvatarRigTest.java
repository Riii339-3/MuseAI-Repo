package io.github.riiimc.basismc.avatar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.riiimc.basismc.anim.AnimSkeleton;
import io.github.riiimc.basismc.anim.BoneSlot;
import io.github.riiimc.basismc.anim.SkeletonBinding;
import io.github.riiimc.basismc.bee.BeeLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** アバター骨格の記述（Phase 3 / P3-2〜P3-4）。 */
class AvatarRigTest {

    private static AvatarRig.Bone bone(String name, int parent, float y) {
        return new AvatarRig.Bone(name, parent, 0f, y, 0f, 0f, 0f, 0f, 1f);
    }

    private static List<AvatarRig.Bone> humanoid() {
        return List.of(
                bone("Hips", -1, 1.0f),
                bone("Spine", 0, 1.15f),
                bone("Chest", 1, 1.3f),
                bone("Head", 2, 1.5f),
                bone("LeftUpperArm", 2, 1.4f),
                bone("LeftLowerArm", 4, 1.2f));
    }

    @Test
    void acceptsTopologicalOrder() {
        AvatarRig.Result result = AvatarRig.of(humanoid());
        assertTrue(result.ok());
        assertEquals(6, result.rig().boneCount());
        assertEquals(0, result.rig().indexOf("Hips"));
        assertEquals(3, result.rig().indexOf("Head"));
        assertEquals(-1, result.rig().indexOf("RightFoot"));
        assertNull(result.message());
    }

    @Test
    void rejectsBrokenRigs() {
        assertEquals(AvatarRig.ERR_COUNT, AvatarRig.of(List.of()).code());
        assertEquals(AvatarRig.ERR_COUNT, AvatarRig.of(null).code());
        assertEquals(AvatarRig.ERR_PARENT,
                AvatarRig.of(List.of(bone("A", 0, 0f), bone("B", 1, 1f))).code());
        assertEquals(AvatarRig.ERR_PARENT, AvatarRig.of(List.of(bone("A", -2, 0f))).code());
        assertEquals(AvatarRig.ERR_NAME, AvatarRig.of(List.of(bone(" ", -1, 0f))).code());
        assertEquals(AvatarRig.ERR_DUPLICATE,
                AvatarRig.of(List.of(bone("A", -1, 0f), bone("A", 0, 1f))).code());
        List<AvatarRig.Bone> many = new ArrayList<>();
        for (int i = 0; i < AvatarRig.MAX_BONES + 1; i++) {
            many.add(bone("B" + i, i - 1, i));
        }
        assertEquals(AvatarRig.ERR_COUNT, AvatarRig.of(many).code());
        assertEquals(BeeLayout.MESSAGE, AvatarRig.of(List.of()).message());
    }

    @Test
    void writesRestPoseIntoTheSkeleton() {
        AvatarRig rig = AvatarRig.of(humanoid()).rig();
        AnimSkeleton skeleton = new AnimSkeleton(AvatarRig.MAX_BONES);
        rig.writeRest(skeleton);
        assertEquals(1.0f, skeleton.position(0)[1], 1e-6f);
        assertEquals(1.5f, skeleton.position(3)[1], 1e-6f);
        assertEquals(1f, skeleton.rotation(5)[3], 1e-6f);
    }

    @Test
    void buildsBindingFromNames() {
        AvatarRig rig = AvatarRig.of(humanoid()).rig();
        SkeletonBinding binding = rig.bind(Map.of(
                BoneSlot.HIPS, "Hips",
                BoneSlot.HEAD, "Head",
                BoneSlot.LEFT_FOREARM, "LeftLowerArm",
                BoneSlot.RIGHT_HAND, "Missing"));
        assertEquals(0, binding.indexOf(BoneSlot.HIPS));
        assertEquals(3, binding.indexOf(BoneSlot.HEAD));
        assertEquals(5, binding.indexOf(BoneSlot.LEFT_FOREARM));
        assertEquals(-1, binding.indexOf(BoneSlot.RIGHT_HAND));
        assertNull(binding.position(new AnimSkeleton(AvatarRig.MAX_BONES), BoneSlot.RIGHT_HAND));
    }
}
