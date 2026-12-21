package io.github.riiimc.createnucleartech.registry;

import io.github.riiimc.createnucleartech.CNT;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.extensions.common.IClientFluidTypeExtensions;
import net.neoforged.neoforge.fluids.BaseFlowingFluid;
import net.neoforged.neoforge.fluids.FluidType;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

/**
 * All fluids of the mod.
 *
 * <p>Plain NeoForge fluids ({@link BaseFlowingFluid} + {@link FluidType}); Create's fluid API is not used.
 * This class is deliberately self contained: it owns its own block/item {@code DeferredRegister}s for the
 * liquid blocks and buckets so that no static-initialisation cycle with {@link ModBlocks}/{@link ModItems}
 * can occur. {@code Registries.FLUID} is processed before {@code BLOCK}/{@code ITEM}, so the block and
 * bucket suppliers may resolve their fluid eagerly.
 */
public final class ModFluids {

    public static final DeferredRegister<FluidType> FLUID_TYPES =
            DeferredRegister.create(NeoForgeRegistries.Keys.FLUID_TYPES, CNT.ID);
    public static final DeferredRegister<Fluid> FLUIDS =
            DeferredRegister.create(Registries.FLUID, CNT.ID);
    private static final DeferredRegister<Block> LIQUID_BLOCKS = DeferredRegister.create(Registries.BLOCK, CNT.ID);
    private static final DeferredRegister<Item> BUCKETS = DeferredRegister.create(Registries.ITEM, CNT.ID);

    // --- wet chemistry ----------------------------------------------------
    public static final FluidSet SULFURIC_ACID = new FluidSet("sulfuric_acid", 0xC6D93C, 1200, 1300, true);
    public static final FluidSet UF6 = new FluidSet("uf6", 0x9FE7B4, 1500, 900, false);
    public static final FluidSet UF6_ENRICHED = new FluidSet("uf6_enriched", 0xC4FF7A, 1500, 900, false);
    public static final FluidSet UF6_DEPLETED = new FluidSet("uf6_depleted", 0x8F9AA6, 1600, 900, false);
    public static final FluidSet PUF6 = new FluidSet("puf6", 0xD8B98A, 1600, 900, false);
    public static final FluidSet HEAVY_WATER = new FluidSet("heavy_water", 0x7FB6D9, 1100, 1100, true);
    public static final FluidSet TRITIUM = new FluidSet("tritium", 0x9FF2E0, 900, 700, true);

    // --- steam (three density tiers) --------------------------------------
    public static final FluidSet STEAM = new FluidSet("steam", 0xDCE6EA, -100, 300, false);
    public static final FluidSet DENSE_STEAM = new FluidSet("dense_steam", 0xC7D6DC, 200, 400, false);
    public static final FluidSet SUPERHEATED_STEAM = new FluidSet("superheated_steam", 0xF2EBD2, 500, 500, false);

    /** Steam tiers ordered from low to high pressure. */
    public static final List<FluidSet> STEAM_TIERS = List.of(STEAM, DENSE_STEAM, SUPERHEATED_STEAM);

    public static final List<FluidSet> ALL = new ArrayList<>();
    public static final List<DeferredHolder<Item, BucketItem>> ALL_BUCKETS = new ArrayList<>();

    private ModFluids() {
    }

    public static void register(IEventBus modBus) {
        FLUID_TYPES.register(modBus);
        FLUIDS.register(modBus);
        LIQUID_BLOCKS.register(modBus);
        BUCKETS.register(modBus);
    }

    public static List<FluidSet> all() {
        return Collections.unmodifiableList(ALL);
    }

    /** A fluid together with its flowing variant, type, liquid block and (optional) bucket. */
    public static final class FluidSet {

        private final String name;
        private final boolean bucket;
        private final int tint;

        public final DeferredHolder<FluidType, FluidType> type;
        public final DeferredHolder<Fluid, BaseFlowingFluid.Source> still;
        public final DeferredHolder<Fluid, BaseFlowingFluid.Flowing> flowing;
        public final DeferredHolder<Block, LiquidBlock> block;
        public final DeferredHolder<Item, BucketItem> bucketItem;

        private FluidSet(String name, int tint, int density, int viscosity, boolean bucket) {
            this.name = name;
            this.tint = tint;
            this.bucket = bucket;

            this.type = FLUID_TYPES.register(name, () -> new CNTFluidType(
                    FluidType.Properties.create()
                            .descriptionId("fluid." + CNT.ID + "." + name)
                            .density(density)
                            .viscosity(viscosity)
                            .temperature(name.contains("steam") ? 400 : 300),
                    texture(name, "still"), texture(name, "flow")));
            this.still = FLUIDS.register(name, () -> new BaseFlowingFluid.Source(properties()));
            this.flowing = FLUIDS.register("flowing_" + name, () -> new BaseFlowingFluid.Flowing(properties()));

            if (bucket) {
                this.block = LIQUID_BLOCKS.register(name, () -> new LiquidBlock(still.get(),
                        BlockBehaviour.Properties.ofFullCopy(Blocks.WATER)));
                this.bucketItem = BUCKETS.register(name + "_bucket",
                        () -> new BucketItem(still.get(), new Item.Properties()
                                .stacksTo(1)
                                .craftRemainder(Items.BUCKET)));
                ALL_BUCKETS.add(this.bucketItem);
            } else {
                this.block = null;
                this.bucketItem = null;
            }
            ALL.add(this);
        }

        private BaseFlowingFluid.Properties properties() {
            BaseFlowingFluid.Properties properties = new BaseFlowingFluid.Properties(type, still, flowing)
                    .slopeFindDistance(2)
                    .levelDecreasePerBlock(2)
                    .tickRate(10);
            if (block != null) {
                properties.block(block);
            }
            if (bucketItem != null) {
                properties.bucket(bucketItem);
            }
            return properties;
        }

        public String getName() {
            return name;
        }

        public boolean hasBucket() {
            return bucket;
        }

        public int getTint() {
            return tint;
        }
    }

    /** ARGB tint of the given fluid (falls back to white). */
    public static int tintOf(Fluid fluid) {
        for (FluidSet set : ALL) {
            if (set.still.get() == fluid || set.flowing.get() == fluid) {
                return set.getTint();
            }
        }
        return 0xFFFFFF;
    }

    /** Fluid set matching the given fluid, or {@code null}. */
    public static FluidSet setOf(Fluid fluid) {
        for (FluidSet set : ALL) {
            if (set.still.get() == fluid || set.flowing.get() == fluid) {
                return set;
            }
        }
        return null;
    }

    private static ResourceLocation texture(String name, String kind) {
        return ResourceLocation.fromNamespaceAndPath(CNT.ID, "block/fluid/" + name + "_" + kind);
    }

    /** {@link FluidType} that points the client renderer at our generated 16x16 textures. */
    public static final class CNTFluidType extends FluidType {

        private final ResourceLocation still;
        private final ResourceLocation flowing;

        public CNTFluidType(Properties properties, ResourceLocation still, ResourceLocation flowing) {
            super(properties);
            this.still = still;
            this.flowing = flowing;
        }

        @Override
        public void initializeClient(Consumer<IClientFluidTypeExtensions> consumer) {
            consumer.accept(new IClientFluidTypeExtensions() {
                @Override
                public ResourceLocation getStillTexture() {
                    return still;
                }

                @Override
                public ResourceLocation getFlowingTexture() {
                    return flowing;
                }
            });
        }
    }
}
