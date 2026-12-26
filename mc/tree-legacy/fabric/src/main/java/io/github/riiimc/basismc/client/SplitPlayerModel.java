package io.github.riiimc.basismc.client;

import io.github.riiimc.basismc.anim.BoneSlot;
import io.github.riiimc.basismc.anim.HumanoidSplit;
import java.util.HashMap;
import java.util.Map;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;

/**
 * 分割した人の形のプレイヤーモデル（U-17 / P2-5 / Phase 2.7）。
 *
 * <p>`PlayerModel` を継承し、バニラが期待する子（`ear` / `cloak` / 袖 / ズボン / `jacket`）は
 * 空の箱として用意する。分割した下半分（`*_lower`）は上側の子なので、上側が回れば一緒に動く。
 * いまは見た目がバニラと同じまま（分割の受け皿を用意した段階）。
 */
@Environment(EnvType.CLIENT)
public final class SplitPlayerModel extends PlayerModel<net.minecraft.client.player.AbstractClientPlayer> {

    private final Map<BoneSlot, ModelPart> parts = new HashMap<>();

    public SplitPlayerModel(ModelPart root, boolean slim) {
        super(root, slim);
        for (HumanoidSplit.Split split : HumanoidSplit.vanilla()) {
            ModelPart upper = root.getChild(split.partName());
            parts.put(split.upperSlot(), upper);
            parts.put(split.lowerSlot(), upper.getChild(split.partName() + "_lower"));
        }
        parts.put(BoneSlot.HEAD, root.getChild("head"));
    }

    /** 役割 → 部位（未対応は `null`）。 */
    public ModelPart part(BoneSlot slot) {
        return parts.get(slot);
    }

    /** 割り当て済みの役割の数。 */
    public int partCount() {
        return parts.size();
    }
}
