package io.github.riiimc.basismc.avatar;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.riiimc.basismc.bee.BeeLayout;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** アバターの見た目の記述（Phase 3 / P3-2）。 */
class AvatarModelTest {

    private static AvatarRig rig() {
        return AvatarRig.of(List.of(
                new AvatarRig.Bone("Hips", -1, 0f, 1f, 0f, 0f, 0f, 0f, 1f),
                new AvatarRig.Bone("Head", 0, 0f, 0.5f, 0f, 0f, 0f, 0f, 1f))).rig();
    }

    private static AvatarModel.Box box(int bone, int texture) {
        return new AvatarModel.Box(bone, 0f, 0f, 0f, 1f, 1f, 1f, 0, 0, texture);
    }

    @Test
    void acceptsBoxesAndTextures() {
        AvatarModel.Result result = AvatarModel.of(rig(),
                List.of(box(0, 0), box(1, 0), box(1, -1)),
                List.of(new AvatarModel.TextureRef("skin.png", 64, 64)));
        assertTrue(result.ok());
        assertEquals(3, result.model().boxes().size());
        assertEquals(1, result.model().textures().size());
        assertArrayEquals(new int[] {1, 2}, result.model().boxesPerBone());
        assertEquals(2, result.model().rig().boneCount());
    }

    @Test
    void rejectsBrokenModels() {
        AvatarRig rig = rig();
        List<AvatarModel.TextureRef> textures = List.of(new AvatarModel.TextureRef("a.png", 8, 8));
        assertEquals(AvatarModel.ERR_BONE, AvatarModel.of(null, List.of(), textures).code());
        assertEquals(AvatarModel.ERR_BONE, AvatarModel.of(rig, List.of(box(2, 0)), textures).code());
        assertEquals(AvatarModel.ERR_BONE, AvatarModel.of(rig, List.of(box(-1, 0)), textures).code());
        assertEquals(AvatarModel.ERR_TEXTURE, AvatarModel.of(rig, List.of(box(0, 1)), textures).code());
        assertEquals(AvatarModel.ERR_TEXTURE, AvatarModel.of(rig, List.of(),
                List.of(new AvatarModel.TextureRef(" ", 8, 8))).code());
        assertEquals(AvatarModel.ERR_TEXTURE, AvatarModel.of(rig, List.of(),
                List.of(new AvatarModel.TextureRef("a.png", 0, 8))).code());
        assertEquals(AvatarModel.ERR_BOX, AvatarModel.of(rig,
                List.of(new AvatarModel.Box(0, 0f, 0f, 0f, 0f, 1f, 1f, 0, 0, -1)), textures).code());
        assertEquals(AvatarModel.ERR_BOX, AvatarModel.of(rig,
                List.of(new AvatarModel.Box(0, Float.NaN, 0f, 0f, 1f, 1f, 1f, 0, 0, -1)), textures).code());
        assertEquals(BeeLayout.MESSAGE, AvatarModel.of(null, List.of(), List.of()).message());
    }

    @Test
    void rejectsTooManyBoxes() {
        List<AvatarModel.Box> many = new ArrayList<>();
        for (int i = 0; i < AvatarModel.MAX_BOXES + 1; i++) {
            many.add(box(0, -1));
        }
        assertEquals(AvatarModel.ERR_COUNT, AvatarModel.of(rig(), many, List.of()).code());
    }

    @Test
    void allowsEmptyModel() {
        AvatarModel.Result result = AvatarModel.of(rig(), null, null);
        assertTrue(result.ok());
        assertEquals(0, result.model().boxes().size());
        assertArrayEquals(new int[] {0, 0}, result.model().boxesPerBone());
    }
}
