package io.github.riiimc.createnucleartech.content.reactor;

import net.minecraft.world.level.block.Block;

/** Plain structural blocks used by the multiblock reactors. */
public final class StructuralBlocks {

    /** Graphite moderator of the Chicago Pile. */
    public static class Moderator extends Block {
        public Moderator(Properties properties) {
            super(properties);
        }
    }

    /** Control rod (throttles the pile). */
    public static class ControlRod extends Block {
        public ControlRod(Properties properties) {
            super(properties);
        }
    }

    /** RBMK fuel channel. */
    public static class FuelChannel extends Block {
        public FuelChannel(Properties properties) {
            super(properties);
        }
    }

    private StructuralBlocks() {
    }
}
