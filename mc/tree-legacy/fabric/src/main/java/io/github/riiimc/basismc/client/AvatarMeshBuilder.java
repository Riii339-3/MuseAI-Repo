//? if <26.1 {
package io.github.riiimc.basismc.client;

import io.github.riiimc.basismc.avatar.AvatarModel;
import io.github.riiimc.basismc.avatar.AvatarRig;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;

/**
 * アバター記述（`core` の {@link AvatarRig} / {@link AvatarModel}）から Minecraft の部位を組む（Phase 3 / P3-5）。
 *
 * <p>骨は「親の子」として並べ、位置は<b>親からの差</b>で与える。箱は骨に付く。
 * テクスチャは 1 枚（64×64 等）を前提にし、`uvU`/`uvV` をそのまま使う。
 */
public final class AvatarMeshBuilder {

    private AvatarMeshBuilder() {
    }

    /** 焼ける形にする（`bakeRoot()` で `ModelPart` を得る）。 */
    public static LayerDefinition definition(AvatarRig rig, AvatarModel model, int textureWidth,
            int textureHeight) {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();
        Map<Integer, PartDefinition> byBone = new HashMap<>();

        for (int i = 0; i < rig.boneCount(); i++) {
            AvatarRig.Bone bone = rig.bone(i);
            CubeListBuilder cubes = cubesFor(model, i);
            PartPose pose;
            if (bone.parent() < 0) {
                pose = PartPose.offset(bone.px(), bone.py(), bone.pz());
                root.addOrReplaceChild(bone.name(), cubes, pose);
                byBone.put(i, root);
                continue;
            } else {
                AvatarRig.Bone parent = rig.bone(bone.parent());
                pose = PartPose.offset(bone.px() - parent.px(), bone.py() - parent.py(),
                        bone.pz() - parent.pz());
                byBone.get(bone.parent()).addOrReplaceChild(bone.name(), cubes, pose);
            }
            byBone.put(i, byBone.get(bone.parent()));
        }
        return LayerDefinition.create(mesh, Math.max(1, textureWidth), Math.max(1, textureHeight));
    }

    /** 焼いて `ModelPart` を返す。 */
    public static ModelPart bake(AvatarRig rig, AvatarModel model, int textureWidth, int textureHeight) {
        return definition(rig, model, textureWidth, textureHeight).bakeRoot();
    }

    private static CubeListBuilder cubesFor(AvatarModel model, int bone) {
        CubeListBuilder builder = CubeListBuilder.create();
        for (AvatarModel.Box box : model.boxes()) {
            if (box.bone() != bone) {
                continue;
            }
            builder.texOffs(box.uvU(), box.uvV())
                    .addBox(box.x(), box.y(), box.z(), box.sizeX(), box.sizeY(), box.sizeZ(),
                            new CubeDeformation(0f));
        }
        return builder;
    }
}
//?}
