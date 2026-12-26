package io.github.riiimc.basismc.client;

import io.github.riiimc.basismc.anim.BoneSlot;
import io.github.riiimc.basismc.anim.HumanoidSplit;
import io.github.riiimc.basismc.anim.PartSplit;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;

/**
 * バニラの人の形を分割したメッシュ（U-17 / P2-5 / Phase 2.7）。
 *
 * <p>数値は `core` の {@link HumanoidSplit} にだけ置き、ここは Minecraft の型へ写すだけ。
 * 64×64 のテクスチャ（バニラのプレイヤースキンと同じ座標系）。
 */
@Environment(EnvType.CLIENT)
public final class SplitHumanoidMesh {

    private SplitHumanoidMesh() {
    }

    /** 分割済みのメッシュ定義。 */
    public static LayerDefinition definition() {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();

        root.addOrReplaceChild("head",
                CubeListBuilder.create().texOffs(0, 0).addBox(-4f, -8f, -4f, 8f, 8f, 8f),
                PartPose.ZERO);
        root.addOrReplaceChild("hat",
                CubeListBuilder.create().texOffs(32, 0)
                        .addBox(-4f, -8f, -4f, 8f, 8f, 8f, new CubeDeformation(0.5f)),
                PartPose.ZERO);

        // PlayerModel が期待する子は、分割していないものも空の箱として用意する。
        for (String empty : new String[] {"ear", "cloak", "left_sleeve", "right_sleeve",
                "left_pant", "right_pant", "jacket"}) {
            root.addOrReplaceChild(empty, CubeListBuilder.create(), PartPose.ZERO);
        }

        for (HumanoidSplit.Split split : HumanoidSplit.vanilla()) {
            PartDefinition upper = root.addOrReplaceChild(split.partName(),
                    boxes(split.upper()), pose(split.upper()));
            upper.addOrReplaceChild(split.partName() + "_lower",
                    boxes(split.lower()), relative(split.lower(), split.upper()));
        }
        return LayerDefinition.create(mesh, 64, 64);
    }

    /** 役割 → 部位。分割した下半分は `<部位名>_lower`。 */
    public static BoneSlot slotOf(String partName) {
        // PlayerModel が期待する子は、分割していないものも空の箱として用意する。
        for (String empty : new String[] {"ear", "cloak", "left_sleeve", "right_sleeve",
                "left_pant", "right_pant", "jacket"}) {
            root.addOrReplaceChild(empty, CubeListBuilder.create(), PartPose.ZERO);
        }

        for (HumanoidSplit.Split split : HumanoidSplit.vanilla()) {
            if (split.partName().equals(partName)) {
                return split.upperSlot();
            }
            if ((split.partName() + "_lower").equals(partName)) {
                return split.lowerSlot();
            }
        }
        return "head".equals(partName) ? BoneSlot.HEAD : null;
    }

    private static CubeListBuilder boxes(PartSplit.ChildPart part) {
        return CubeListBuilder.create()
                .texOffs((int) part.uvU(), (int) part.uvV())
                .addBox(part.offsetX(), part.offsetY(), part.offsetZ(),
                        part.sizeX(), part.sizeY(), part.sizeZ());
    }

    private static PartPose pose(PartSplit.ChildPart part) {
        return PartPose.offset(part.pivotX(), part.pivotY(), part.pivotZ());
    }

    /** 下半分は上側の子なので、ピボットの差だけ動かす。 */
    private static PartPose relative(PartSplit.ChildPart lower, PartSplit.ChildPart upper) {
        return PartPose.offset(lower.pivotX() - upper.pivotX(),
                lower.pivotY() - upper.pivotY(),
                lower.pivotZ() - upper.pivotZ());
    }
}
