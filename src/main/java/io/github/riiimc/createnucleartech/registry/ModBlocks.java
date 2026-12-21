package io.github.riiimc.createnucleartech.registry;

import io.github.riiimc.createnucleartech.CNT;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * All block registrations.
 *
 * <p>Registration style: classic {@link DeferredRegister} + {@link DeferredHolder}. No Registrate.
 */
public final class ModBlocks {

    public static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(Registries.BLOCK, CNT.ID);

    // Phase 1 - materials -------------------------------------------------
    public static final DeferredHolder<Block, Block> STEEL_BLOCK = metalBlock("steel_block", MapColor.METAL, 5.0f, 6.0f);

    private ModBlocks() {
    }

    // ---------------------------------------------------------------------
    // helpers
    // ---------------------------------------------------------------------

    static DeferredHolder<Block, Block> metalBlock(String name, MapColor color, float hardness, float resistance) {
        return BLOCKS.register(name, () -> new Block(BlockBehaviour.Properties.of()
                .mapColor(color)
                .strength(hardness, resistance)
                .requiresCorrectToolForDrops()
                .sound(SoundType.METAL)));
    }
}
